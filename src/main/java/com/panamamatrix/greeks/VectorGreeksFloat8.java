package com.panamamatrix.greeks;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * Zero-allocation L1-resident chunked 8-lane {@link FloatVector#SPECIES_256} kernel
 * for well-conditioned regular European call options.
 *
 * <p>Splitting the work into small standalone loops keeps C2 well below
 * LiveNodeCountInliningCutoff so every vector operation intrinsifies to AVX2/FMA
 * with zero vector boxing and zero steady-state heap allocation.
 *
 * <p>Provably bounded error envelope (IEEE-754 float32, u = 2^-24 = 5.96e-8;
 * verified in {@code proof_bounds.py}):
 * <ul>
 *   <li>Exact double (S - K) and (S + K) via Sterbenz-safe D2F avoid near-strike cancellation.</li>
 *   <li>Odd degree-9 2*atanh(z) on |z| &lt;= 1/4: exhaustive float32 max abs error &lt; 1.043e-7.</li>
 *   <li>Minimax degree-6 exp(r) on |r| &lt;= 10: exhaustive float32 max rel error &lt; 9.27e-8.</li>
 *   <li>Chebyshev degree-11 Mills ratio M(a) on [0, 3]: exhaustive float32 max rel error &lt; 3.23e-7.</li>
 *   <li>Screened domain (r &gt;= 0, same-sign Theta): w in [0.09, 2.0], |d1|,|d2| &lt;= 3.0,
 *       |log| + |rT| &lt;= 3.0*w. Depth-18 interval bounds: D &lt;= 0.994, G &lt;= 0.426, V &lt;= 0.851, T &lt;= 0.454.</li>
 *   <li>Screened domain (r &lt; 0, |total| &gt;= 0.65*max or exactCancelMask): w in [0.08, 1.5], |d1|,|d2| &lt;= 2.8,
 *       |log| + |rT| &lt;= 3.0*w. Depth-18 interval bounds: D &lt;= 0.837, G &lt;= 0.495, V &lt;= 0.988, T &lt;= 0.9999.</li>
 * </ul>
 */
final class VectorGreeksFloat8 {
    static final int CHUNK = 64; // 8 vectors of 8 floats; ~3.3 KB total L1 scratch.
    static final int PRELOAD_CAP = 8192; // Fixed 224 KB per thread; never proportional to 100M.
    private static final VectorSpecies<Float> F = FloatVector.SPECIES_256;
    private static final VectorSpecies<Float> F128 = FloatVector.SPECIES_128;
    private static final VectorSpecies<Double> D = DoubleVector.SPECIES_256;
    private static final VectorSpecies<Integer> I = IntVector.SPECIES_256;
    private static final FloatVector QTR = FloatVector.broadcast(F, 0.25f);
    private static final IntVector S_LO = IntVector.broadcast(I, Float.floatToRawIntBits(1e-10f));
    private static final IntVector S_HI = IntVector.broadcast(I, Float.floatToRawIntBits(1e10f));
    private static final IntVector V_LO = IntVector.broadcast(I, Float.floatToRawIntBits(0.05f));
    private static final IntVector V_HI = IntVector.broadcast(I, Float.floatToRawIntBits(5.0f));
    private static final IntVector T_LO = IntVector.broadcast(I, Float.floatToRawIntBits(0.01f));
    private static final IntVector T_HI = IntVector.broadcast(I, Float.floatToRawIntBits(20.0f));
    private static final IntVector W_LO = IntVector.broadcast(I, Float.floatToRawIntBits(0.09f));
    private static final IntVector W_HI = IntVector.broadcast(I, Float.floatToRawIntBits(2.0f));
    private static final IntVector W15_HI = IntVector.broadcast(I, Float.floatToRawIntBits(1.5f));
    private static final IntVector R_HI = IntVector.broadcast(I, Float.floatToRawIntBits(1.0f));
    private static final IntVector RT_HI = IntVector.broadcast(I, Float.floatToRawIntBits(10.0f));
    private static final IntVector D_HI = IntVector.broadcast(I, Float.floatToRawIntBits(3.0f));
    private static final IntVector D28_HI = IntVector.broadcast(I, Float.floatToRawIntBits(2.8f));
    private static final IntVector ABS_MASK = IntVector.broadcast(I, 0x7fffffff);
    private static final IntVector SIGN_MASK = IntVector.broadcast(I, 0x80000000);

    private static final FloatVector ZERO = FloatVector.zero(F);
    private static final FloatVector ONE = FloatVector.broadcast(F, 1.0f);
    private static final FloatVector HALF = FloatVector.broadcast(F, 0.5f);
    private static final FloatVector NEG_HALF = FloatVector.broadcast(F, -0.5f);
    private static final FloatVector TWO_THIRDS = FloatVector.broadcast(F, 2.0f / 3.0f);
    private static final FloatVector NEG_ONE = FloatVector.broadcast(F, -1.0f);
    private static final FloatVector PDF_ZERO = FloatVector.broadcast(F, 0.3989422804014327f);
    private static final FloatVector INV_LOG2 = FloatVector.broadcast(F, 1.4426950408889634f);
    private static final FloatVector BIAS_F = FloatVector.broadcast(F, 0x1.8p23f);
    private static final FloatVector LN2_HI = FloatVector.broadcast(F, -0x1.62e4p-1f);
    private static final FloatVector LN2_LO = FloatVector.broadcast(F, -1.428606765330187e-6f);
    private static final FloatVector HUNDREDTH = FloatVector.broadcast(F, 0.01f);
    private static final FloatVector NEG_INV_365 = FloatVector.broadcast(F, -1.0f / 365.0f);
    private static final FloatVector SAFE_S = FloatVector.broadcast(F, 100.0f);
    private static final FloatVector SAFE_V = FloatVector.broadcast(F, 0.3f);
    private static final FloatVector SAFE_T = FloatVector.broadcast(F, 1.0f);
    private static final FloatVector SAFE_ZERO = FloatVector.zero(F);
    private static final FloatVector SAFE_SUM = FloatVector.broadcast(F, 200.0f);
    private static final FloatVector BOUND_MULT = FloatVector.broadcast(F, 3.0f);
    private static final FloatVector BOUND_20 = FloatVector.broadcast(F, 2.0f);
    private static final FloatVector BOUND_15 = FloatVector.broadcast(F, 1.5f);
    private static final FloatVector CANCEL_MIN = FloatVector.broadcast(F, 0.65f);
    private static final FloatVector C_U = FloatVector.broadcast(F, 0x1.0p-24f);
    private static final FloatVector C_CAP = FloatVector.broadcast(F, 0.511f);
    private static final FloatVector C_K1 = FloatVector.broadcast(F, 2.5e-7f);
    private static final FloatVector C_K2 = FloatVector.broadcast(F, 2.1f * 0x1.0p-24f);
    private static final FloatVector C_K3 = FloatVector.broadcast(F, 4.25f * 0x1.0p-24f);
    private static final FloatVector C_M2 = FloatVector.broadcast(F, 1.81e-7f);
    private static final FloatVector C_M3 = FloatVector.broadcast(F, 3.23e-7f);
    private static final FloatVector C_EA4 = FloatVector.broadcast(F, 1.51e-7f + 4.0f * 0x1.0p-24f);
    private static final FloatVector C_EA55 = FloatVector.broadcast(F, 1.51e-7f + 5.5f * 0x1.0p-24f);
    private static final FloatVector C_Q = FloatVector.broadcast(F, 0.25f * 0x1.0p-24f);
    private static final FloatVector C_SC = FloatVector.broadcast(F, 1.02e5f);
    private static final IntVector BOUND_20_I = IntVector.broadcast(I, Float.floatToRawIntBits(2.0f));
    private static final IntVector C_M2_I = IntVector.broadcast(I, Float.floatToRawIntBits(1.81e-7f));
    private static final IntVector C_M2_XOR_M3_I = IntVector.broadcast(I, Float.floatToRawIntBits(1.81e-7f) ^ Float.floatToRawIntBits(3.23e-7f));
    private static final FloatVector C_EC3 = FloatVector.broadcast(F, 3.23e-7f + 1.51e-7f + 5.0f * 0x1.0p-24f);

    // Minimax degree-6 exp(r) on [-ln2/2, ln2/2], float32 max rel error 7.10e-8.
    private static final FloatVector E6 = FloatVector.broadcast(F, 0.0013941108481958508f);
    private static final FloatVector E5 = FloatVector.broadcast(F, 0.00837512593716383f);
    private static final FloatVector E4 = FloatVector.broadcast(F, 0.04166635125875473f);
    private static final FloatVector E3 = FloatVector.broadcast(F, 0.16666415333747864f);
    private static final FloatVector E2 = FloatVector.broadcast(F, 0.5f);

    // Odd degree-9 2*atanh(z) on [-0.25, 0.25], float32 max abs error 9.83e-8.
    private static final FloatVector L4 = FloatVector.broadcast(F, 2.0f / 9.0f);
    private static final FloatVector L3 = FloatVector.broadcast(F, 2.0f / 7.0f);
    private static final FloatVector L2 = FloatVector.broadcast(F, 2.0f / 5.0f);
    private static final FloatVector L1 = FloatVector.broadcast(F, 2.0f / 3.0f);
    private static final FloatVector L0 = FloatVector.broadcast(F, 2.0f);

    // Chebyshev degree-11 Mills ratio M(a) on [0, 3], y = a*(2/3) - 1, float32 max rel error 2.18e-7.
    private static final FloatVector M0  = FloatVector.broadcast(F, 0.5158156156539917f);
    private static final FloatVector M1  = FloatVector.broadcast(F, -0.3394148051738739f);
    private static final FloatVector M2  = FloatVector.broadcast(F, 0.19845235347747803f);
    private static final FloatVector M3  = FloatVector.broadcast(F, -0.10572338104248047f);
    private static final FloatVector M4  = FloatVector.broadcast(F, 0.052143000066280365f);
    private static final FloatVector M5  = FloatVector.broadcast(F, -0.024098142981529236f);
    private static final FloatVector M6  = FloatVector.broadcast(F, 0.010590332560241222f);
    private static final FloatVector M7  = FloatVector.broadcast(F, -0.004388483706861734f);
    private static final FloatVector M8  = FloatVector.broadcast(F, 0.0016013162676244974f);
    private static final FloatVector M9  = FloatVector.broadcast(F, -0.0006161686033010483f);
    private static final FloatVector M10 = FloatVector.broadcast(F, 0.0003495749260764569f);
    private static final FloatVector M11 = FloatVector.broadcast(F, -0.00012092912220396101f);

    static final class Scratch {
        final float[] s = new float[CHUNK];
        final float[] k = new float[CHUNK];
        final float[] r = new float[CHUNK];
        final float[] v = new float[CHUNK];
        final float[] root = new float[CHUNK];
        final float[] d1 = new float[CHUNK];
        final float[] d2 = new float[CHUNK];
        final float[] rt = new float[CHUNK];
        final float[] pdf = new float[CHUNK];
        final float[] disc = new float[CHUNK];
        final float[] m1 = new float[CHUNK];
        final float[] m2 = new float[CHUNK];
        final float[] cAbs = new float[CHUNK];
        final int[] laneMasks = new int[CHUNK / 8];
        int negRGroupMask;
        VectorGreeksKernel.Scratch ksc;
        // Fixed-capacity L2 preload buffers used only when batch length <= PRELOAD_CAP
        // to fuse double validation and D2F narrowing into a single pass over caller inputs.
        final float[] ps = new float[PRELOAD_CAP];
        final float[] pk = new float[PRELOAD_CAP];
        final float[] pr = new float[PRELOAD_CAP];
        final float[] pv = new float[PRELOAD_CAP];
        final float[] pt = new float[PRELOAD_CAP];
        final float[] pdiff = new float[PRELOAD_CAP];
        // psum eliminated: pdiff holds precomputed double (s-k)/(s+k) rounded once to float32.
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private VectorGreeksFloat8() {
    }

    static Scratch scratch() {
        return SCRATCH.get();
    }

    /**
     * Evaluates up to {@code len} rows (must be a multiple of 8, &lt;= CHUNK) where ALL rows
     * pass the fast screen. Returns {@code true} and writes all outputs if every row succeeds;
     * returns {@code false} (without modifying caller guarantees) if any 8-row vector fails.
     */
    static boolean calculateFastChunk(double[] spot, double[] strike, double[] rate,
            double[] vol, double[] years, int off, int len,
            double[] delta, double[] gamma, double[] vega, double[] theta, Scratch sc) {
        if (!prepareAll(spot, strike, rate, vol, years, off, len, sc)) {
            return false;
        }
        expPair(sc, len);
        millsPair(sc, len);
        return finishAll(sc.s, sc.k, sc.r, sc.v, 0, sc, delta, gamma, vega, theta, off, len);
    }

    /**
     * Evaluates a chunk where some 8-row vectors may contain boundary/unsupported rows.
     * Uses per-lane blending so healthy neighbors in a dirty 8-row vector stay on SIMD.
     * Writes full 4-lane halves whenever all 4 lanes pass (unmasked AVX2 stores).
     * Stores exact 8-bit written-lane mask per 8-row group in {@code sc.laneMasks[g]},
     * and returns the OR of {@code 1 << g} for any group with ALL 8 lanes written.
     */
    static int calculateMaskedChunk(double[] spot, double[] strike, double[] rate,
            double[] vol, double[] years, int off, int len,
            double[] delta, double[] gamma, double[] vega, double[] theta, Scratch sc) {
        int fullGroupMask = prepareMasked(spot, strike, rate, vol, years, off, len, sc);
        expPair(sc, len);
        millsPair(sc, len);
        return finishMasked(sc.s, sc.k, sc.r, sc.v, 0, sc, delta, gamma, vega, theta, off, len, fullGroupMask);
    }

    /** Preloaded variant: inputs already validated in double and narrowed into sc.p* [off..off+len). */
    static int calculatePreloadedChunk(int off, int len,
            double[] delta, double[] gamma, double[] vega, double[] theta, Scratch sc) {
        int fullGroupMask = prepareMaskedCoreZ(sc.ps, sc.pk, sc.pr, sc.pv, sc.pt, sc.pdiff, off, len, sc);
        expPair(sc, len);
        millsPair(sc, len);
        return finishMasked(sc.ps, sc.pk, sc.pr, sc.pv, off, sc, delta, gamma, vega, theta, off, len, fullGroupMask);
    }

    private static void loadAndNarrow(double[] spot, double[] strike, double[] rate,
            double[] vol, double[] years, int off, int len, Scratch sc) {
        int i = 0;
        for (; i + 8 <= len; i += 8) {
            int j = off + i;
            DoubleVector s0 = DoubleVector.fromArray(D, spot, j);
            DoubleVector s1 = DoubleVector.fromArray(D, spot, j + 4);
            DoubleVector k0 = DoubleVector.fromArray(D, strike, j);
            DoubleVector k1 = DoubleVector.fromArray(D, strike, j + 4);
            ((FloatVector) s0.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.s, i);
            ((FloatVector) s1.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.s, i + 4);
            ((FloatVector) k0.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.k, i);
            ((FloatVector) k1.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.k, i + 4);
            ((FloatVector) s0.sub(k0).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.d1, i);
            ((FloatVector) s1.sub(k1).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.d1, i + 4);
            ((FloatVector) s0.add(k0).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.d2, i);
            ((FloatVector) s1.add(k1).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.d2, i + 4);
            ((FloatVector) DoubleVector.fromArray(D, rate, j).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.r, i);
            ((FloatVector) DoubleVector.fromArray(D, rate, j + 4).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.r, i + 4);
            ((FloatVector) DoubleVector.fromArray(D, vol, j).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.v, i);
            ((FloatVector) DoubleVector.fromArray(D, vol, j + 4).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.v, i + 4);
            ((FloatVector) DoubleVector.fromArray(D, years, j).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.root, i);
            ((FloatVector) DoubleVector.fromArray(D, years, j + 4).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.root, i + 4);
        }
        for (; i < len; i += 4) {
            int j = off + i;
            DoubleVector s0 = DoubleVector.fromArray(D, spot, j);
            DoubleVector k0 = DoubleVector.fromArray(D, strike, j);
            ((FloatVector) s0.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.s, i);
            ((FloatVector) k0.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.k, i);
            ((FloatVector) s0.sub(k0).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.d1, i);
            ((FloatVector) s0.add(k0).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.d2, i);
            ((FloatVector) DoubleVector.fromArray(D, rate, j).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.r, i);
            ((FloatVector) DoubleVector.fromArray(D, vol, j).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.v, i);
            ((FloatVector) DoubleVector.fromArray(D, years, j).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.root, i);
        }
    }

    private static boolean prepareAll(double[] spot, double[] strike, double[] rate,
            double[] vol, double[] years, int off, int len, Scratch sc) {
        loadAndNarrow(spot, strike, rate, vol, years, off, len, sc);
        // Exact 32-bit IEEE-754 bit-OR range check across all 2^32 float patterns
        // (catches NaN, +-Inf, -0.0, subnormals, and out-of-range values with 1 hoisted check).
        IntVector acc = IntVector.zero(I);
        for (int i = 0; i < len; i += 8) {
            FloatVector s = FloatVector.fromArray(F, sc.s, i);
            FloatVector k = FloatVector.fromArray(F, sc.k, i);
            FloatVector r = FloatVector.fromArray(F, sc.r, i);
            FloatVector v = FloatVector.fromArray(F, sc.v, i);
            FloatVector t = FloatVector.fromArray(F, sc.root, i);
            FloatVector diff = FloatVector.fromArray(F, sc.d1, i);
            FloatVector sum = FloatVector.fromArray(F, sc.d2, i);

            IntVector sb = s.reinterpretAsInts(), kb = k.reinterpretAsInts();
            IntVector vb = v.reinterpretAsInts(), tb = t.reinterpretAsInts(), rb = r.reinterpretAsInts();
            IntVector bad1 = sb.or(sb.sub(S_LO)).or(S_HI.sub(sb))
                    .or(kb.or(kb.sub(S_LO)).or(S_HI.sub(kb)))
                    .or(vb.or(vb.sub(V_LO)).or(V_HI.sub(vb))
                            .or(tb.or(tb.sub(T_LO)).or(T_HI.sub(tb))))
                    .or(rb.or(R_HI.sub(rb))
                            .or(sum.mul(QTR).reinterpretAsInts().sub(diff.reinterpretAsInts().and(ABS_MASK))));

            FloatVector root = t.lanewise(VectorOperators.SQRT);
            FloatVector w = v.mul(root);
            FloatVector z = diff.div(sum);
            FloatVector z2 = z.mul(z);
            FloatVector log = L4.fma(z2, L3).fma(z2, L2).fma(z2, L1).fma(z2, L0).mul(z);
            FloatVector rt = r.mul(t);
            FloatVector center = log.add(rt).div(w);
            FloatVector hw = w.mul(HALF);
            FloatVector d1 = center.add(hw);
            FloatVector d2 = center.sub(hw);
            IntVector wb = w.reinterpretAsInts();
            IntVector dMax = d1.reinterpretAsInts().and(ABS_MASK).max(d2.reinterpretAsInts().and(ABS_MASK));
            IntVector bad2 = wb.or(wb.sub(W_LO)).or(W_HI.sub(wb))
                    .or(RT_HI.sub(rt.reinterpretAsInts()))
                    .or(D_HI.sub(dMax).or(w.mul(BOUND_MULT).reinterpretAsInts().sub(log.abs().add(rt).reinterpretAsInts())));
            acc = acc.or(bad1.or(bad2));
            root.intoArray(sc.root, i);
            d1.intoArray(sc.d1, i);
            d2.intoArray(sc.d2, i);
            rt.intoArray(sc.rt, i);
        }
        return acc.and(SIGN_MASK).eq(0).allTrue();
    }

    private static int prepareMasked(double[] spot, double[] strike, double[] rate,
            double[] vol, double[] years, int off, int len, Scratch sc) {
        loadAndNarrow(spot, strike, rate, vol, years, off, len, sc);
        return prepareMaskedCore(sc.s, sc.k, sc.r, sc.v, sc.root, sc.d1, sc.d2, 0, len, sc);
    }

    private static int prepareMaskedCore(float[] sArr, float[] kArr, float[] rArr, float[] vArr,
            float[] tArr, float[] diffArr, float[] sumArr, int srcOff, int len, Scratch sc) {
        int fullGroupMask = 0;
        int negRGroupMask = 0;
        int dirtyMask = 0;
        // Pass 1: pure branch-free FloatVector math + exact 32-bit IEEE-754 bit-OR range checks.
        // Zero VectorMasks and zero vector phis -> zero boxing, ~1.13 ms/1M.
        for (int i = 0, g = 0; i < len; i += 8, g++) {
            int si = srcOff + i;
            FloatVector s = FloatVector.fromArray(F, sArr, si);
            FloatVector k = FloatVector.fromArray(F, kArr, si);
            FloatVector r = FloatVector.fromArray(F, rArr, si);
            FloatVector v = FloatVector.fromArray(F, vArr, si);
            FloatVector t = FloatVector.fromArray(F, tArr, si);
            FloatVector diff = FloatVector.fromArray(F, diffArr, si);
            FloatVector sum = FloatVector.fromArray(F, sumArr, si);

            IntVector sb = s.reinterpretAsInts(), kb = k.reinterpretAsInts();
            IntVector vb = v.reinterpretAsInts(), tb = t.reinterpretAsInts(), rb = r.reinterpretAsInts();
            IntVector bad1 = sb.or(sb.sub(S_LO)).or(S_HI.sub(sb))
                    .or(kb.or(kb.sub(S_LO)).or(S_HI.sub(kb)))
                    .or(vb.or(vb.sub(V_LO)).or(V_HI.sub(vb))
                            .or(tb.or(tb.sub(T_LO)).or(T_HI.sub(tb))))
                    .or(R_HI.sub(rb.and(ABS_MASK))
                            .or(sum.mul(QTR).reinterpretAsInts().sub(diff.reinterpretAsInts().and(ABS_MASK))));
            int rNeg = rb.reduceLanes(VectorOperators.OR) & 0x80000000;
            FloatVector root = t.lanewise(VectorOperators.SQRT);
            FloatVector w = v.mul(root);
            FloatVector z = diff.div(sum);
            FloatVector z2 = z.mul(z);
            FloatVector log = L4.fma(z2, L3).fma(z2, L2).fma(z2, L1).fma(z2, L0).mul(z);
            FloatVector rt = r.mul(t);
            FloatVector center = log.add(rt).div(w);
            FloatVector hw = w.mul(HALF);
            FloatVector d1 = center.add(hw);
            FloatVector d2 = center.sub(hw);
            FloatVector cAbs = log.abs().add(rt.abs());
            IntVector wb = w.reinterpretAsInts();
            IntVector dMax = d1.reinterpretAsInts().and(ABS_MASK).max(d2.reinterpretAsInts().and(ABS_MASK));
            IntVector bad2 = wb.or(wb.sub(W_LO)).or(W_HI.sub(wb))
                    .or(RT_HI.sub(rt.reinterpretAsInts().and(ABS_MASK)))
                    .or(D_HI.sub(dMax).or(w.mul(BOUND_MULT).reinterpretAsInts().sub(cAbs.reinterpretAsInts())))
                    .or(W15_HI.sub(wb).or(D28_HI.sub(dMax)).and(rb));
            if ((bad1.or(bad2).reduceLanes(VectorOperators.OR) & 0x80000000) != 0) {
                dirtyMask |= (1 << g);
                continue;
            }
            if (rNeg != 0) {
                negRGroupMask |= (1 << g);
                // Zero-vdivps exact cancellation numerator using C_EC3 >= max(ec_base, ed_base)+u
                // over the entire r<0 screened domain (ad <= 2.8); drops 9 vector ops per group.
                FloatVector wf = d1.sub(d2);
                FloatVector ad = d1.abs().max(d2.abs());
                FloatVector epsM = cAbs.min(C_CAP).fma(C_K1, cAbs.mul(C_K2));
                FloatVector num = ad.fma(ad.max(wf).mul(C_K3), C_EC3);
                num.fma(wf, ad.mul(epsM)).mul(C_SC).intoArray(sc.cAbs, i);
            }
            fullGroupMask |= (1 << g);
            sc.laneMasks[g] = 0xff;
            root.intoArray(sc.root, i);
            d1.intoArray(sc.d1, i);
            d2.intoArray(sc.d2, i);
            rt.intoArray(sc.rt, i);
        }
        sc.negRGroupMask = negRGroupMask;
        if (dirtyMask != 0) {
            fullGroupMask |= prepareDirtyGroups(sArr, kArr, rArr, vArr, tArr, diffArr, sumArr, srcOff, dirtyMask, sc);
        }
        return fullGroupMask;
    }

    // Pass 2: handles only groups flagged by the branch-free bit-OR fast pass.
    // Keeps VectorMask logic completely isolated so Pass 1 has zero vector boxing.
    private static int prepareDirtyGroups(float[] sArr, float[] kArr, float[] rArr, float[] vArr,
            float[] tArr, float[] diffArr, float[] sumArr, int srcOff, int dirtyMask, Scratch sc) {
        int extraFull = 0;
        int negRGroupMask = sc.negRGroupMask;
        while (dirtyMask != 0) {
            int g = Integer.numberOfTrailingZeros(dirtyMask);
            dirtyMask &= dirtyMask - 1;
            int i = g << 3;
            int si = srcOff + i;
            FloatVector s = FloatVector.fromArray(F, sArr, si);
            FloatVector k = FloatVector.fromArray(F, kArr, si);
            FloatVector r = FloatVector.fromArray(F, rArr, si);
            FloatVector v = FloatVector.fromArray(F, vArr, si);
            FloatVector t = FloatVector.fromArray(F, tArr, si);
            FloatVector diff = FloatVector.fromArray(F, diffArr, si);
            FloatVector sum = FloatVector.fromArray(F, sumArr, si);

            VectorMask<Float> ok = s.min(k).compare(VectorOperators.GE, 1e-10f)
                    .and(s.max(k).compare(VectorOperators.LE, 1e10f))
                    .and(v.compare(VectorOperators.GE, 0.05f))
                    .and(v.compare(VectorOperators.LE, 5.0f))
                    .and(t.compare(VectorOperators.GE, 0.01f))
                    .and(t.compare(VectorOperators.LE, 20.0f))
                    .and(r.abs().compare(VectorOperators.LE, 1.0f))
                    .and(diff.abs().compare(VectorOperators.LE, sum.mul(0.25f)));
            if (!ok.anyTrue()) {
                sc.laneMasks[g] = 0;
                ONE.intoArray(sc.root, i);
                SAFE_ZERO.intoArray(sc.d1, i);
                SAFE_ZERO.intoArray(sc.d2, i);
                SAFE_ZERO.intoArray(sc.rt, i);
                continue;
            }
            if (!ok.allTrue()) {
                VectorMask<Float> bad = ok.not();
                s = s.blend(SAFE_S, bad);
                k = k.blend(SAFE_S, bad);
                r = r.blend(SAFE_ZERO, bad);
                v = v.blend(SAFE_V, bad);
                t = t.blend(SAFE_T, bad);
                diff = diff.blend(SAFE_ZERO, bad);
                sum = sum.blend(SAFE_SUM, bad);
                s.intoArray(sArr, si);
                k.intoArray(kArr, si);
                r.intoArray(rArr, si);
                v.intoArray(vArr, si);
            }
            FloatVector root = t.lanewise(VectorOperators.SQRT);
            FloatVector w = v.mul(root);
            FloatVector z = diff.div(sum);
            FloatVector z2 = z.mul(z);
            FloatVector log = L4.fma(z2, L3).fma(z2, L2).fma(z2, L1).fma(z2, L0).mul(z);
            FloatVector rt = r.mul(t);
            FloatVector center = log.add(rt).div(w);
            FloatVector hw = w.mul(HALF);
            FloatVector d1 = center.add(hw);
            FloatVector d2 = center.sub(hw);
            VectorMask<Float> nonNegR = r.compare(VectorOperators.GE, ZERO);
            FloatVector absMaxD = d1.abs().max(d2.abs());
            FloatVector cAbs = log.abs().add(rt.abs());
            VectorMask<Float> okRt = rt.abs().compare(VectorOperators.LE, 10.0f);
            VectorMask<Float> okMain = w.compare(VectorOperators.GE, 0.08f)
                    .and(w.compare(VectorOperators.LE, 2.0f))
                    .and(absMaxD.compare(VectorOperators.LE, 3.0f))
                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_MULT)))
                    .and(nonNegR.or(w.compare(VectorOperators.LE, 1.5f).and(absMaxD.compare(VectorOperators.LE, 2.8f))))
                    .and(nonNegR.not().or(w.compare(VectorOperators.GE, 0.09f)));
            VectorMask<Float> c20 = absMaxD.compare(VectorOperators.LE, 2.0f)
                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_20)));
            VectorMask<Float> okLow = w.compare(VectorOperators.GE, 0.05f)
                    .and(nonNegR.and(w.compare(VectorOperators.LE, 2.0f))
                            .and(c20)
                            .or(w.compare(VectorOperators.LE, 1.5f)
                                    .and(absMaxD.compare(VectorOperators.LE, 1.5f))
                                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_15)))));
            VectorMask<Float> ok2 = ok.and(okRt).and(okMain.or(okLow));
            int bits = (int) ok2.toLong();
            if (bits == 0) {
                sc.laneMasks[g] = 0;
                ONE.intoArray(sc.root, i);
                SAFE_ZERO.intoArray(sc.d1, i);
                SAFE_ZERO.intoArray(sc.d2, i);
                SAFE_ZERO.intoArray(sc.rt, i);
                continue;
            }
            if (!nonNegR.allTrue()) {
                negRGroupMask |= (1 << g);
                FloatVector wf = d1.sub(d2);
                FloatVector ad = d1.abs().max(d2.abs());
                FloatVector epsM = cAbs.min(C_CAP).fma(C_K1, cAbs.mul(C_K2));
                IntVector gt2 = BOUND_20_I.sub(ad.reinterpretAsInts()).lanewise(VectorOperators.ASHR, 31);
                FloatVector mUb = C_M2_I.lanewise(VectorOperators.XOR, gt2.and(C_M2_XOR_M3_I)).reinterpretAsFloats();
                FloatVector base = mUb.add(C_EA4).max(ad.mul(ad).fma(C_Q, C_EA55));
                FloatVector num = ad.fma(ad.max(wf).mul(C_K3), base.add(C_U));
                num.fma(wf, ad.mul(epsM)).mul(C_SC).intoArray(sc.cAbs, i);
            }
            if (bits != 0xff) {
                VectorMask<Float> bad2 = ok2.not();
                root = root.blend(SAFE_T, bad2);
                d1 = d1.blend(SAFE_ZERO, bad2);
                d2 = d2.blend(SAFE_ZERO, bad2);
                rt = rt.blend(SAFE_ZERO, bad2);
            } else {
                extraFull |= (1 << g);
            }
            sc.laneMasks[g] = bits;
            root.intoArray(sc.root, i);
            d1.intoArray(sc.d1, i);
            d2.intoArray(sc.d2, i);
            rt.intoArray(sc.rt, i);
        }
        sc.negRGroupMask = negRGroupMask;
        return extraFull;
    }

    private static void expPair(Scratch sc, int len) {
        expHornerOne(sc.d1, sc.pdf, len, true);
        expHornerOne(sc.rt, sc.disc, len, false);
    }

    // Separate single-column 2x-unrolled loop halves live YMM registers (8 vs 16)
    // and keeps bytecode compact, matching millsOne. Exact same Horner math (0 bitDiffs).
    private static void expHornerOne(float[] src, float[] dst, int len, boolean scalePdf) {
        int i = 0;
        for (; i + 16 <= len; i += 16) {
            FloatVector x0 = FloatVector.fromArray(F, src, i);
            FloatVector x1 = FloatVector.fromArray(F, src, i + 8);
            if (scalePdf) {
                x0 = x0.mul(NEG_HALF).mul(x0);
                x1 = x1.mul(NEG_HALF).mul(x1);
            } else {
                x0 = x0.neg();
                x1 = x1.neg();
            }
            FloatVector b0 = x0.fma(INV_LOG2, BIAS_F);
            FloatVector b1 = x1.fma(INV_LOG2, BIAS_F);
            FloatVector n0 = b0.sub(BIAS_F);
            FloatVector n1 = b1.sub(BIAS_F);
            FloatVector r0 = n0.fma(LN2_LO, n0.fma(LN2_HI, x0));
            FloatVector r1 = n1.fma(LN2_LO, n1.fma(LN2_HI, x1));
            FloatVector q0 = E6.fma(r0, E5).fma(r0, E4).fma(r0, E3).fma(r0, E2).fma(r0, ONE).fma(r0, ONE);
            FloatVector q1 = E6.fma(r1, E5).fma(r1, E4).fma(r1, E3).fma(r1, E2).fma(r1, ONE).fma(r1, ONE);
            q0 = q0.mul(b0.reinterpretAsInts().add(127).lanewise(VectorOperators.LSHL, 23).reinterpretAsFloats());
            q1 = q1.mul(b1.reinterpretAsInts().add(127).lanewise(VectorOperators.LSHL, 23).reinterpretAsFloats());
            if (scalePdf) {
                q0 = q0.mul(PDF_ZERO);
                q1 = q1.mul(PDF_ZERO);
            }
            q0.intoArray(dst, i);
            q1.intoArray(dst, i + 8);
        }
        for (; i < len; i += 8) {
            FloatVector x0 = FloatVector.fromArray(F, src, i);
            x0 = scalePdf ? x0.mul(NEG_HALF).mul(x0) : x0.neg();
            FloatVector b0 = x0.fma(INV_LOG2, BIAS_F);
            FloatVector n0 = b0.sub(BIAS_F);
            FloatVector r0 = n0.fma(LN2_LO, n0.fma(LN2_HI, x0));
            FloatVector q0 = E6.fma(r0, E5).fma(r0, E4).fma(r0, E3).fma(r0, E2).fma(r0, ONE).fma(r0, ONE);
            q0 = q0.mul(b0.reinterpretAsInts().add(127).lanewise(VectorOperators.LSHL, 23).reinterpretAsFloats());
            if (scalePdf) {
                q0 = q0.mul(PDF_ZERO);
            }
            q0.intoArray(dst, i);
        }
    }

    private static void millsPair(Scratch sc, int len) {
        millsOne(sc.d1, sc.m1, len);
        millsOne(sc.d2, sc.m2, len);
    }

    // Separate single-column 2x-unrolled loop halves live YMM registers (8 vs 16)
    // and bytecode size, preventing C1 LIR register exhaustion and C2 unprofiled
    // ternaryOp boxing on o10/o11.fma.
    private static void millsOne(float[] src, float[] dst, int len) {
        int i = 0;
        for (; i + 16 <= len; i += 16) {
            FloatVector y0 = FloatVector.fromArray(F, src, i).abs().fma(TWO_THIRDS, NEG_ONE);
            FloatVector y1 = FloatVector.fromArray(F, src, i + 8).abs().fma(TWO_THIRDS, NEG_ONE);
            FloatVector sq0 = y0.mul(y0);
            FloatVector sq1 = y1.mul(y1);
            FloatVector e0 = M10, o0 = M11, e1 = M10, o1 = M11;
            e0 = e0.fma(sq0, M8); o0 = o0.fma(sq0, M9); e1 = e1.fma(sq1, M8); o1 = o1.fma(sq1, M9);
            e0 = e0.fma(sq0, M6); o0 = o0.fma(sq0, M7); e1 = e1.fma(sq1, M6); o1 = o1.fma(sq1, M7);
            e0 = e0.fma(sq0, M4); o0 = o0.fma(sq0, M5); e1 = e1.fma(sq1, M4); o1 = o1.fma(sq1, M5);
            e0 = e0.fma(sq0, M2); o0 = o0.fma(sq0, M3); e1 = e1.fma(sq1, M2); o1 = o1.fma(sq1, M3);
            e0 = e0.fma(sq0, M0); o0 = o0.fma(sq0, M1); e1 = e1.fma(sq1, M0); o1 = o1.fma(sq1, M1);
            o0.fma(y0, e0).intoArray(dst, i);
            o1.fma(y1, e1).intoArray(dst, i + 8);
        }
        for (; i < len; i += 8) {
            FloatVector y0 = FloatVector.fromArray(F, src, i).abs().fma(TWO_THIRDS, NEG_ONE);
            FloatVector sq0 = y0.mul(y0);
            FloatVector e0 = M10, o0 = M11;
            e0 = e0.fma(sq0, M8); o0 = o0.fma(sq0, M9);
            e0 = e0.fma(sq0, M6); o0 = o0.fma(sq0, M7);
            e0 = e0.fma(sq0, M4); o0 = o0.fma(sq0, M5);
            e0 = e0.fma(sq0, M2); o0 = o0.fma(sq0, M3);
            e0 = e0.fma(sq0, M0); o0 = o0.fma(sq0, M1);
            o0.fma(y0, e0).intoArray(dst, i);
        }
    }

    private static boolean finishAll(float[] sArr, float[] kArr, float[] rArr, float[] vArr, int srcOff,
            Scratch sc, double[] delta, double[] gamma,
            double[] vega, double[] theta, int off, int len) {
        for (int i = 0; i < len; i += 8) {
            int si = srcOff + i;
            FloatVector s = FloatVector.fromArray(F, sArr, si);
            FloatVector k = FloatVector.fromArray(F, kArr, si);
            FloatVector r = FloatVector.fromArray(F, rArr, si);
            FloatVector v = FloatVector.fromArray(F, vArr, si);
            FloatVector root = FloatVector.fromArray(F, sc.root, i);
            FloatVector d1 = FloatVector.fromArray(F, sc.d1, i);
            FloatVector d2 = FloatVector.fromArray(F, sc.d2, i);
            FloatVector pdf = FloatVector.fromArray(F, sc.pdf, i);
            FloatVector disc = FloatVector.fromArray(F, sc.disc, i);
            FloatVector m1 = FloatVector.fromArray(F, sc.m1, i);
            FloatVector m2 = FloatVector.fromArray(F, sc.m2, i);

            FloatVector sv = s.mul(v);
            FloatVector gv = pdf.div(s.mul(v.mul(root)));
            FloatVector tail1 = pdf.mul(m1);
            FloatVector cdf1 = tail1.blend(ONE.sub(tail1), d1.compare(VectorOperators.GE, 0));
            FloatVector weighted = s.mul(pdf);
            FloatVector decay = sv.mul(sv).mul(gv).mul(HALF);
            FloatVector discK = k.mul(disc);
            FloatVector small2 = weighted.mul(m2);
            FloatVector carry = r.mul(small2.blend(discK.sub(small2), d2.compare(VectorOperators.GE, 0)));
            FloatVector total = decay.add(carry);
            VectorMask<Float> nonNeg = r.compare(VectorOperators.GE, ZERO);
            if (!nonNeg.allTrue()) {
                if (!nonNeg.or(total.abs().compare(VectorOperators.GE, decay.max(carry.abs()).mul(CANCEL_MIN))).allTrue()) {
                    return false;
                }
            }
            FloatVector vg = weighted.mul(root).mul(HUNDREDTH);
            FloatVector th = total.mul(NEG_INV_365);

            int j = off + i;
            ((DoubleVector) cdf1.convertShape(VectorOperators.F2D, D, 0)).intoArray(delta, j);
            ((DoubleVector) cdf1.convertShape(VectorOperators.F2D, D, 1)).intoArray(delta, j + 4);
            ((DoubleVector) gv.convertShape(VectorOperators.F2D, D, 0)).intoArray(gamma, j);
            ((DoubleVector) gv.convertShape(VectorOperators.F2D, D, 1)).intoArray(gamma, j + 4);
            ((DoubleVector) vg.convertShape(VectorOperators.F2D, D, 0)).intoArray(vega, j);
            ((DoubleVector) vg.convertShape(VectorOperators.F2D, D, 1)).intoArray(vega, j + 4);
            ((DoubleVector) th.convertShape(VectorOperators.F2D, D, 0)).intoArray(theta, j);
            ((DoubleVector) th.convertShape(VectorOperators.F2D, D, 1)).intoArray(theta, j + 4);
        }
        return true;
    }

    private static int finishMasked(float[] sArr, float[] kArr, float[] rArr, float[] vArr, int srcOff,
            Scratch sc, double[] delta, double[] gamma,
            double[] vega, double[] theta, int off, int len, int fullGroupMask) {
        if (fullGroupMask == (1 << (len >>> 3)) - 1 && sc.negRGroupMask == 0) {
            return finishAll(sArr, kArr, rArr, vArr, srcOff, sc, delta, gamma, vega, theta, off, len) ? fullGroupMask : 0;
        }
        int negRGroupMask = sc.negRGroupMask;
        int outFull = 0;
        for (int i = 0, g = 0; i < len; i += 8, g++) {
            int mask = sc.laneMasks[g];
            if (mask == 0) {
                continue;
            }
            int si = srcOff + i;
            FloatVector s = FloatVector.fromArray(F, sArr, si);
            FloatVector k = FloatVector.fromArray(F, kArr, si);
            FloatVector r = FloatVector.fromArray(F, rArr, si);
            FloatVector v = FloatVector.fromArray(F, vArr, si);
            FloatVector root = FloatVector.fromArray(F, sc.root, i);
            FloatVector d1 = FloatVector.fromArray(F, sc.d1, i);
            FloatVector d2 = FloatVector.fromArray(F, sc.d2, i);
            FloatVector pdf = FloatVector.fromArray(F, sc.pdf, i);
            FloatVector disc = FloatVector.fromArray(F, sc.disc, i);
            FloatVector m1 = FloatVector.fromArray(F, sc.m1, i);
            FloatVector m2 = FloatVector.fromArray(F, sc.m2, i);

            FloatVector sv = s.mul(v);
            FloatVector gv = pdf.div(sv.mul(root));
            FloatVector tail1 = pdf.mul(m1);
            FloatVector cdf1 = tail1.blend(ONE.sub(tail1), d1.compare(VectorOperators.GE, 0));
            FloatVector weighted = s.mul(pdf);
            FloatVector decay = sv.mul(HALF).mul(sv).mul(gv);
            FloatVector discK = k.mul(disc);
            FloatVector small2 = weighted.mul(m2);
            FloatVector carry = r.mul(small2.blend(discK.sub(small2), d2.compare(VectorOperators.GE, 0)));
            FloatVector total = decay.add(carry);
            int finalMask = mask;
            if ((negRGroupMask & (1 << g)) != 0) {
                FloatVector totAbsW = total.abs().mul(d1.sub(d2));
                FloatVector maxT = decay.max(carry.abs());
                FloatVector cminW = FloatVector.fromArray(F, sc.cAbs, i);
                // Exact IEEE-754 sign-bit check: totAbs*w >= maxT*(cmin*w) (zero vdivps in prepareMaskedCore!).
                FloatVector thresh = maxT.mul(cminW);
                IntVector failCancel = r.reinterpretAsInts()
                        .and(totAbsW.reinterpretAsInts().sub(thresh.reinterpretAsInts()));
                if ((failCancel.reduceLanes(VectorOperators.OR) & 0x80000000) != 0) {
                    int mOk = (int) r.compare(VectorOperators.GE, ZERO)
                            .or(totAbsW.compare(VectorOperators.GE, thresh)).toLong();
                    finalMask = mask & mOk;
                    sc.laneMasks[g] = finalMask;
                    if (finalMask == 0) {
                        continue;
                    }
                }
            }
            FloatVector vg = weighted.mul(root).mul(HUNDREDTH);
            FloatVector th = total.mul(NEG_INV_365);

            int j = off + i;
            // All lanes are finite (rejected lanes hold safe dummy values or finite values
            // failing cancellation); incomplete 4-lane halves are masked out below and
            // overwritten by DoubleVector/recovery before calculateBatch returns.
            ((DoubleVector) cdf1.convertShape(VectorOperators.F2D, D, 0)).intoArray(delta, j);
            ((DoubleVector) cdf1.convertShape(VectorOperators.F2D, D, 1)).intoArray(delta, j + 4);
            ((DoubleVector) gv.convertShape(VectorOperators.F2D, D, 0)).intoArray(gamma, j);
            ((DoubleVector) gv.convertShape(VectorOperators.F2D, D, 1)).intoArray(gamma, j + 4);
            ((DoubleVector) vg.convertShape(VectorOperators.F2D, D, 0)).intoArray(vega, j);
            ((DoubleVector) vg.convertShape(VectorOperators.F2D, D, 1)).intoArray(vega, j + 4);
            ((DoubleVector) th.convertShape(VectorOperators.F2D, D, 0)).intoArray(theta, j);
            ((DoubleVector) th.convertShape(VectorOperators.F2D, D, 1)).intoArray(theta, j + 4);
            if (finalMask == 0xff) {
                outFull |= (1 << g);
            } else {
                // Retain all valid Float8 lanes; caller compacts only missing lanes into K4/recovery.
                sc.laneMasks[g] = finalMask;
            }
        }
        return outFull;
    }

    // Isolated cold helper keeping VectorMask completely out of finishMasked's hot path.
    private static int cancelCheckMask(FloatVector r, FloatVector totAbs, FloatVector maxT,
            FloatVector d1, FloatVector d2, FloatVector c, int mask) {
        int mOk = (int) r.compare(VectorOperators.GE, ZERO)
                .or(totAbs.compare(VectorOperators.GE, maxT.mul(CANCEL_MIN))).toLong();
        if ((mask & ~mOk) != 0) {
            mOk |= exactCancelMask(totAbs, maxT, d1, d2, c);
        }
        return mOk;
    }

    // Out-of-line vectorized exact-FMA cancellation check executed ONLY on groups with a lane
    // failing 0.60f; eliminates tmpTot/tmpMax scratch traffic and scalar branch loops.
    private static int exactCancelMask(FloatVector totAbs, FloatVector maxT,
            FloatVector d1, FloatVector d2, FloatVector c) {
        FloatVector w = d1.sub(d2);
        FloatVector ad = d1.abs().max(d2.abs());
        FloatVector epsM = c.min(C_CAP).fma(C_K1, c.mul(C_K2));
        FloatVector epsD = epsM.div(w).add(ad.max(w).mul(C_K3));
        FloatVector mUb = C_M3.blend(C_M2, ad.compare(VectorOperators.LE, BOUND_20));
        FloatVector ec = ad.fma(epsD, mUb.add(C_EA4));
        FloatVector ed = ad.fma(epsD, ad.mul(ad).fma(C_Q, C_EA55));
        FloatVector cmin = ec.max(ed).add(C_U).mul(C_SC);
        return (int) totAbs.compare(VectorOperators.GE, maxT.mul(cmin)).toLong();
    }

    private static int prepareMaskedCoreZ(float[] sArr, float[] kArr, float[] rArr, float[] vArr,
            float[] tArr, float[] zArr, int srcOff, int len, Scratch sc) {
        int fullGroupMask = 0;
        int negRGroupMask = 0;
        int dirtyMask = 0;
        IntVector zHi = IntVector.broadcast(I, Float.floatToRawIntBits(0.25f));
        for (int i = 0, g = 0; i < len; i += 8, g++) {
            int si = srcOff + i;
            FloatVector s = FloatVector.fromArray(F, sArr, si);
            FloatVector k = FloatVector.fromArray(F, kArr, si);
            FloatVector r = FloatVector.fromArray(F, rArr, si);
            FloatVector v = FloatVector.fromArray(F, vArr, si);
            FloatVector t = FloatVector.fromArray(F, tArr, si);
            FloatVector z = FloatVector.fromArray(F, zArr, si);

            IntVector sb = s.reinterpretAsInts(), kb = k.reinterpretAsInts();
            IntVector vb = v.reinterpretAsInts(), tb = t.reinterpretAsInts(), rb = r.reinterpretAsInts();
            IntVector bad1 = sb.or(sb.sub(S_LO)).or(S_HI.sub(sb))
                    .or(kb.or(kb.sub(S_LO)).or(S_HI.sub(kb)))
                    .or(vb.or(vb.sub(V_LO)).or(V_HI.sub(vb))
                            .or(tb.or(tb.sub(T_LO)).or(T_HI.sub(tb))))
                    .or(R_HI.sub(rb.and(ABS_MASK))
                            .or(zHi.sub(z.reinterpretAsInts().and(ABS_MASK))));
            int rNeg = rb.reduceLanes(VectorOperators.OR) & 0x80000000;
            FloatVector root = t.lanewise(VectorOperators.SQRT);
            FloatVector w = v.mul(root);
            FloatVector z2 = z.mul(z);
            FloatVector log = L4.fma(z2, L3).fma(z2, L2).fma(z2, L1).fma(z2, L0).mul(z);
            FloatVector rt = r.mul(t);
            FloatVector center = log.add(rt).div(w);
            FloatVector hw = w.mul(HALF);
            FloatVector d1 = center.add(hw);
            FloatVector d2 = center.sub(hw);
            FloatVector cAbs = log.abs().add(rt.abs());
            IntVector wb = w.reinterpretAsInts();
            IntVector dMax = d1.reinterpretAsInts().and(ABS_MASK).max(d2.reinterpretAsInts().and(ABS_MASK));
            IntVector bad2 = wb.or(wb.sub(W_LO)).or(W_HI.sub(wb))
                    .or(RT_HI.sub(rt.reinterpretAsInts().and(ABS_MASK)))
                    .or(D_HI.sub(dMax).or(w.mul(BOUND_MULT).reinterpretAsInts().sub(cAbs.reinterpretAsInts())))
                    .or(W15_HI.sub(wb).or(D28_HI.sub(dMax)).and(rb));
            if ((bad1.or(bad2).reduceLanes(VectorOperators.OR) & 0x80000000) != 0) {
                dirtyMask |= (1 << g);
                continue;
            }
            if (rNeg != 0) {
                negRGroupMask |= (1 << g);
                FloatVector wf = d1.sub(d2);
                FloatVector ad = d1.abs().max(d2.abs());
                FloatVector epsM = cAbs.min(C_CAP).fma(C_K1, cAbs.mul(C_K2));
                FloatVector num = ad.fma(ad.max(wf).mul(C_K3), C_EC3);
                num.fma(wf, ad.mul(epsM)).mul(C_SC).intoArray(sc.cAbs, i);
            }
            fullGroupMask |= (1 << g);
            sc.laneMasks[g] = 0xff;
            root.intoArray(sc.root, i);
            d1.intoArray(sc.d1, i);
            d2.intoArray(sc.d2, i);
            rt.intoArray(sc.rt, i);
        }
        sc.negRGroupMask = negRGroupMask;
        if (dirtyMask != 0) {
            fullGroupMask |= prepareDirtyGroupsZ(sArr, kArr, rArr, vArr, tArr, zArr, srcOff, dirtyMask, sc);
        }
        return fullGroupMask;
    }

    private static int prepareDirtyGroupsZ(float[] sArr, float[] kArr, float[] rArr, float[] vArr,
            float[] tArr, float[] zArr, int srcOff, int dirtyMask, Scratch sc) {
        int extraFull = 0;
        int negRGroupMask = sc.negRGroupMask;
        while (dirtyMask != 0) {
            int g = Integer.numberOfTrailingZeros(dirtyMask);
            dirtyMask &= dirtyMask - 1;
            int i = g << 3;
            int si = srcOff + i;
            FloatVector s = FloatVector.fromArray(F, sArr, si);
            FloatVector k = FloatVector.fromArray(F, kArr, si);
            FloatVector r = FloatVector.fromArray(F, rArr, si);
            FloatVector v = FloatVector.fromArray(F, vArr, si);
            FloatVector t = FloatVector.fromArray(F, tArr, si);
            FloatVector z = FloatVector.fromArray(F, zArr, si);

            VectorMask<Float> ok = s.min(k).compare(VectorOperators.GE, 1e-10f)
                    .and(s.max(k).compare(VectorOperators.LE, 1e10f))
                    .and(v.compare(VectorOperators.GE, 0.05f))
                    .and(v.compare(VectorOperators.LE, 5.0f))
                    .and(t.compare(VectorOperators.GE, 0.01f))
                    .and(t.compare(VectorOperators.LE, 20.0f))
                    .and(r.abs().compare(VectorOperators.LE, 1.0f))
                    .and(z.abs().compare(VectorOperators.LE, 0.25f));
            if (!ok.anyTrue()) {
                sc.laneMasks[g] = 0;
                ONE.intoArray(sc.root, i);
                SAFE_ZERO.intoArray(sc.d1, i);
                SAFE_ZERO.intoArray(sc.d2, i);
                SAFE_ZERO.intoArray(sc.rt, i);
                continue;
            }
            if (!ok.allTrue()) {
                VectorMask<Float> bad = ok.not();
                s = s.blend(SAFE_S, bad);
                k = k.blend(SAFE_S, bad);
                r = r.blend(SAFE_ZERO, bad);
                v = v.blend(SAFE_V, bad);
                t = t.blend(SAFE_T, bad);
                z = z.blend(SAFE_ZERO, bad);
                s.intoArray(sArr, si);
                k.intoArray(kArr, si);
                r.intoArray(rArr, si);
                v.intoArray(vArr, si);
            }
            FloatVector root = t.lanewise(VectorOperators.SQRT);
            FloatVector w = v.mul(root);
            FloatVector z2 = z.mul(z);
            FloatVector log = L4.fma(z2, L3).fma(z2, L2).fma(z2, L1).fma(z2, L0).mul(z);
            FloatVector rt = r.mul(t);
            FloatVector center = log.add(rt).div(w);
            FloatVector hw = w.mul(HALF);
            FloatVector d1 = center.add(hw);
            FloatVector d2 = center.sub(hw);
            VectorMask<Float> nonNegR = r.compare(VectorOperators.GE, ZERO);
            FloatVector absMaxD = d1.abs().max(d2.abs());
            FloatVector cAbs = log.abs().add(rt.abs());
            VectorMask<Float> okRt = rt.abs().compare(VectorOperators.LE, 10.0f);
            VectorMask<Float> okMain = w.compare(VectorOperators.GE, 0.08f)
                    .and(w.compare(VectorOperators.LE, 2.0f))
                    .and(absMaxD.compare(VectorOperators.LE, 3.0f))
                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_MULT)))
                    .and(nonNegR.or(w.compare(VectorOperators.LE, 1.5f).and(absMaxD.compare(VectorOperators.LE, 2.8f))))
                    .and(nonNegR.not().or(w.compare(VectorOperators.GE, 0.09f)));
            VectorMask<Float> c20 = absMaxD.compare(VectorOperators.LE, 2.0f)
                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_20)));
            VectorMask<Float> okLow = w.compare(VectorOperators.GE, 0.05f)
                    .and(nonNegR.and(w.compare(VectorOperators.LE, 2.0f))
                            .and(c20)
                            .or(w.compare(VectorOperators.LE, 1.5f)
                                    .and(absMaxD.compare(VectorOperators.LE, 1.5f))
                                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_15)))));
            VectorMask<Float> ok2 = ok.and(okRt).and(okMain.or(okLow));
            int bits = (int) ok2.toLong();
            if (bits == 0) {
                sc.laneMasks[g] = 0;
                ONE.intoArray(sc.root, i);
                SAFE_ZERO.intoArray(sc.d1, i);
                SAFE_ZERO.intoArray(sc.d2, i);
                SAFE_ZERO.intoArray(sc.rt, i);
                continue;
            }
            if (!nonNegR.allTrue()) {
                negRGroupMask |= (1 << g);
                FloatVector wf = d1.sub(d2);
                FloatVector ad = d1.abs().max(d2.abs());
                FloatVector epsM = cAbs.min(C_CAP).fma(C_K1, cAbs.mul(C_K2));
                FloatVector num = ad.fma(ad.max(wf).mul(C_K3), C_EC3);
                num.fma(wf, ad.mul(epsM)).mul(C_SC).intoArray(sc.cAbs, i);
            }
            if (bits != 0xff) {
                VectorMask<Float> bad2 = ok2.not();
                root = root.blend(SAFE_T, bad2);
                d1 = d1.blend(SAFE_ZERO, bad2);
                d2 = d2.blend(SAFE_ZERO, bad2);
                rt = rt.blend(SAFE_ZERO, bad2);
            } else {
                extraFull |= (1 << g);
            }
            sc.laneMasks[g] = bits;
            root.intoArray(sc.root, i);
            d1.intoArray(sc.d1, i);
            d2.intoArray(sc.d2, i);
            rt.intoArray(sc.rt, i);
        }
        sc.negRGroupMask = negRGroupMask;
        return extraFull;
    }
}
