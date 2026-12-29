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
 *   <li>Odd degree-9 2*atanh(z) on |z| &lt;= 1/4: max abs error &lt; 9.83e-8.</li>
 *   <li>Minimax degree-6 exp(r) on |r| &lt;= ln(2)/2: max rel error &lt; 7.10e-8.</li>
 *   <li>Chebyshev degree-11 Mills ratio M(a) on [0, 3]: max rel error &lt; 2.18e-7.</li>
 *   <li>Screened domain (r &gt;= 0, same-sign Theta): w in [0.15, 2.0], |d1|,|d2| &lt;= 3.0,
 *       |log| + |rT| &lt;= 3.0*w. Worst analytical budget fractions:
 *       Delta &lt;= 0.687, Gamma &lt;= 0.477, Vega &lt;= 0.947, Theta &lt;= 0.498.</li>
 *   <li>Screened domain (r &lt; 0, |total| &gt;= 0.65*max): w in [0.15, 1.5], |d1|,|d2| &lt;= 2.8,
 *       |log| + |rT| &lt;= 3.0*w. Worst analytical budget fractions:
 *       Delta &lt;= 0.687, Gamma &lt;= 0.444, Vega &lt;= 0.883, Theta &lt;= 0.712.</li>
 * </ul>
 */
final class VectorGreeksFloat8 {
    static final int CHUNK = 64; // 8 vectors of 8 floats; ~3.0 KB total L1 scratch.
    private static final VectorSpecies<Float> F = FloatVector.SPECIES_256;
    private static final VectorSpecies<Float> F128 = FloatVector.SPECIES_128;
    private static final VectorSpecies<Double> D = DoubleVector.SPECIES_256;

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
    private static final FloatVector BOUND_MULT_TIGHT = FloatVector.broadcast(F, 2.5f);
    private static final FloatVector CANCEL_MIN = FloatVector.broadcast(F, 0.65f);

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
        final int[] laneMasks = new int[CHUNK / 8];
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
        return finishAll(sc, delta, gamma, vega, theta, off, len);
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
        return finishMasked(sc, delta, gamma, vega, theta, off, len, fullGroupMask);
    }

    private static boolean prepareAll(double[] spot, double[] strike, double[] rate,
            double[] vol, double[] years, int off, int len, Scratch sc) {
        for (int i = 0; i < len; i += 4) {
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
        for (int i = 0; i < len; i += 8) {
            FloatVector s = FloatVector.fromArray(F, sc.s, i);
            FloatVector k = FloatVector.fromArray(F, sc.k, i);
            FloatVector r = FloatVector.fromArray(F, sc.r, i);
            FloatVector v = FloatVector.fromArray(F, sc.v, i);
            FloatVector t = FloatVector.fromArray(F, sc.root, i);
            FloatVector diff = FloatVector.fromArray(F, sc.d1, i);
            FloatVector sum = FloatVector.fromArray(F, sc.d2, i);

            VectorMask<Float> ok = s.min(k).compare(VectorOperators.GE, 1e-10f)
                    .and(s.max(k).compare(VectorOperators.LE, 1e10f))
                    .and(v.compare(VectorOperators.GE, 0.05f))
                    .and(v.compare(VectorOperators.LE, 5.0f))
                    .and(t.compare(VectorOperators.GE, 0.01f))
                    .and(t.compare(VectorOperators.LE, 20.0f))
                    .and(r.abs().compare(VectorOperators.LE, 1.0f))
                    .and(diff.abs().compare(VectorOperators.LE, sum.mul(0.25f)));
            if (!ok.allTrue()) {
                return false;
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
            VectorMask<Float> okMain = w.compare(VectorOperators.GE, 0.15f)
                    .and(w.compare(VectorOperators.LE, 2.0f))
                    .and(absMaxD.compare(VectorOperators.LE, 3.0f))
                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_MULT)))
                    .and(nonNegR.or(w.compare(VectorOperators.LE, 1.5f).and(absMaxD.compare(VectorOperators.LE, 2.8f))));
            VectorMask<Float> okTight = nonNegR
                    .and(w.compare(VectorOperators.GE, 0.12f))
                    .and(w.compare(VectorOperators.LE, 2.0f))
                    .and(absMaxD.compare(VectorOperators.LE, 2.5f))
                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_MULT_TIGHT)));
            VectorMask<Float> ok2 = rt.abs().compare(VectorOperators.LE, 10.0f)
                    .and(okMain.or(okTight));
            if (!ok2.allTrue()) {
                return false;
            }
            root.intoArray(sc.root, i);
            d1.intoArray(sc.d1, i);
            d2.intoArray(sc.d2, i);
            rt.intoArray(sc.rt, i);
        }
        return true;
    }

    private static int prepareMasked(double[] spot, double[] strike, double[] rate,
            double[] vol, double[] years, int off, int len, Scratch sc) {
        for (int i = 0; i < len; i += 4) {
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
        int fullGroupMask = 0;
        for (int i = 0, g = 0; i < len; i += 8, g++) {
            FloatVector s = FloatVector.fromArray(F, sc.s, i);
            FloatVector k = FloatVector.fromArray(F, sc.k, i);
            FloatVector r = FloatVector.fromArray(F, sc.r, i);
            FloatVector v = FloatVector.fromArray(F, sc.v, i);
            FloatVector t = FloatVector.fromArray(F, sc.root, i);
            FloatVector diff = FloatVector.fromArray(F, sc.d1, i);
            FloatVector sum = FloatVector.fromArray(F, sc.d2, i);

            VectorMask<Float> ok = s.min(k).compare(VectorOperators.GE, 1e-10f)
                    .and(s.max(k).compare(VectorOperators.LE, 1e10f))
                    .and(v.compare(VectorOperators.GE, 0.05f))
                    .and(v.compare(VectorOperators.LE, 5.0f))
                    .and(t.compare(VectorOperators.GE, 0.01f))
                    .and(t.compare(VectorOperators.LE, 20.0f))
                    .and(r.abs().compare(VectorOperators.LE, 1.0f))
                    .and(diff.abs().compare(VectorOperators.LE, sum.mul(0.25f)));
            if (!ok.allTrue()) {
                if (!ok.anyTrue()) {
                    sc.laneMasks[g] = 0;
                    ONE.intoArray(sc.root, i);
                    SAFE_ZERO.intoArray(sc.d1, i);
                    SAFE_ZERO.intoArray(sc.d2, i);
                    SAFE_ZERO.intoArray(sc.rt, i);
                    continue;
                }
                VectorMask<Float> bad = ok.not();
                s = s.blend(SAFE_S, bad);
                k = k.blend(SAFE_S, bad);
                r = r.blend(SAFE_ZERO, bad);
                v = v.blend(SAFE_V, bad);
                t = t.blend(SAFE_T, bad);
                diff = diff.blend(SAFE_ZERO, bad);
                sum = sum.blend(SAFE_SUM, bad);
                s.intoArray(sc.s, i);
                k.intoArray(sc.k, i);
                r.intoArray(sc.r, i);
                v.intoArray(sc.v, i);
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
            VectorMask<Float> okMain = w.compare(VectorOperators.GE, 0.15f)
                    .and(w.compare(VectorOperators.LE, 2.0f))
                    .and(absMaxD.compare(VectorOperators.LE, 3.0f))
                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_MULT)))
                    .and(nonNegR.or(w.compare(VectorOperators.LE, 1.5f).and(absMaxD.compare(VectorOperators.LE, 2.8f))));
            VectorMask<Float> okTight = nonNegR
                    .and(w.compare(VectorOperators.GE, 0.12f))
                    .and(w.compare(VectorOperators.LE, 2.0f))
                    .and(absMaxD.compare(VectorOperators.LE, 2.5f))
                    .and(cAbs.compare(VectorOperators.LE, w.mul(BOUND_MULT_TIGHT)));
            VectorMask<Float> ok2 = ok
                    .and(rt.abs().compare(VectorOperators.LE, 10.0f))
                    .and(okMain.or(okTight));
            int bits = (int) ok2.toLong();
            if (bits != 0xff) {
                if (bits == 0) {
                    sc.laneMasks[g] = 0;
                    ONE.intoArray(sc.root, i);
                    SAFE_ZERO.intoArray(sc.d1, i);
                    SAFE_ZERO.intoArray(sc.d2, i);
                    SAFE_ZERO.intoArray(sc.rt, i);
                    continue;
                }
                VectorMask<Float> bad2 = ok2.not();
                root = root.blend(SAFE_T, bad2);
                d1 = d1.blend(SAFE_ZERO, bad2);
                d2 = d2.blend(SAFE_ZERO, bad2);
                rt = rt.blend(SAFE_ZERO, bad2);
            } else {
                fullGroupMask |= (1 << g);
            }
            sc.laneMasks[g] = bits;
            root.intoArray(sc.root, i);
            d1.intoArray(sc.d1, i);
            d2.intoArray(sc.d2, i);
            rt.intoArray(sc.rt, i);
        }
        return fullGroupMask;
    }

    private static void expPair(Scratch sc, int len) {
        for (int i = 0; i < len; i += 8) {
            FloatVector a = FloatVector.fromArray(F, sc.d1, i);
            FloatVector x0 = a.mul(NEG_HALF).mul(a);
            FloatVector x1 = FloatVector.fromArray(F, sc.rt, i).neg();

            FloatVector b0 = x0.fma(INV_LOG2, BIAS_F);
            FloatVector b1 = x1.fma(INV_LOG2, BIAS_F);
            FloatVector n0 = b0.sub(BIAS_F);
            FloatVector n1 = b1.sub(BIAS_F);
            FloatVector r0 = n0.fma(LN2_LO, n0.fma(LN2_HI, x0));
            FloatVector r1 = n1.fma(LN2_LO, n1.fma(LN2_HI, x1));
            FloatVector q0 = E6.fma(r0, E5).fma(r0, E4).fma(r0, E3).fma(r0, E2).fma(r0, ONE).fma(r0, ONE);
            FloatVector q1 = E6.fma(r1, E5).fma(r1, E4).fma(r1, E3).fma(r1, E2).fma(r1, ONE).fma(r1, ONE);
            q0.mul(b0.reinterpretAsInts().add(127).lanewise(VectorOperators.LSHL, 23).reinterpretAsFloats()).mul(PDF_ZERO).intoArray(sc.pdf, i);
            q1.mul(b1.reinterpretAsInts().add(127).lanewise(VectorOperators.LSHL, 23).reinterpretAsFloats()).intoArray(sc.disc, i);
        }
    }

    private static void millsPair(Scratch sc, int len) {
        for (int i = 0; i < len; i += 8) {
            FloatVector y0 = FloatVector.fromArray(F, sc.d1, i).abs().fma(TWO_THIRDS, NEG_ONE);
            FloatVector y1 = FloatVector.fromArray(F, sc.d2, i).abs().fma(TWO_THIRDS, NEG_ONE);
            FloatVector sq0 = y0.mul(y0);
            FloatVector sq1 = y1.mul(y1);
            FloatVector e0 = M10, o0 = M11, e1 = M10, o1 = M11;
            e0 = e0.fma(sq0, M8); o0 = o0.fma(sq0, M9); e1 = e1.fma(sq1, M8); o1 = o1.fma(sq1, M9);
            e0 = e0.fma(sq0, M6); o0 = o0.fma(sq0, M7); e1 = e1.fma(sq1, M6); o1 = o1.fma(sq1, M7);
            e0 = e0.fma(sq0, M4); o0 = o0.fma(sq0, M5); e1 = e1.fma(sq1, M4); o1 = o1.fma(sq1, M5);
            e0 = e0.fma(sq0, M2); o0 = o0.fma(sq0, M3); e1 = e1.fma(sq1, M2); o1 = o1.fma(sq1, M3);
            e0 = e0.fma(sq0, M0); o0 = o0.fma(sq0, M1); e1 = e1.fma(sq1, M0); o1 = o1.fma(sq1, M1);
            o0.fma(y0, e0).intoArray(sc.m1, i);
            o1.fma(y1, e1).intoArray(sc.m2, i);
        }
    }

    private static boolean finishAll(Scratch sc, double[] delta, double[] gamma,
            double[] vega, double[] theta, int off, int len) {
        for (int i = 0; i < len; i += 8) {
            FloatVector s = FloatVector.fromArray(F, sc.s, i);
            FloatVector k = FloatVector.fromArray(F, sc.k, i);
            FloatVector r = FloatVector.fromArray(F, sc.r, i);
            FloatVector v = FloatVector.fromArray(F, sc.v, i);
            FloatVector root = FloatVector.fromArray(F, sc.root, i);
            FloatVector d1 = FloatVector.fromArray(F, sc.d1, i);
            FloatVector d2 = FloatVector.fromArray(F, sc.d2, i);
            FloatVector pdf = FloatVector.fromArray(F, sc.pdf, i);
            FloatVector disc = FloatVector.fromArray(F, sc.disc, i);
            FloatVector m1 = FloatVector.fromArray(F, sc.m1, i);
            FloatVector m2 = FloatVector.fromArray(F, sc.m2, i);

            FloatVector tail1 = pdf.mul(m1);
            FloatVector cdf1 = tail1.blend(ONE.sub(tail1), d1.compare(VectorOperators.GE, 0));
            FloatVector weighted = s.mul(pdf);
            FloatVector gv = pdf.div(s.mul(v.mul(root)));
            FloatVector sv = s.mul(v);
            FloatVector decay = sv.mul(sv).mul(gv).mul(HALF);
            FloatVector discK = k.mul(disc);
            FloatVector small2 = weighted.mul(m2);
            FloatVector carry = r.mul(small2.blend(discK.sub(small2), d2.compare(VectorOperators.GE, 0)));
            FloatVector total = decay.add(carry);
            if (!r.compare(VectorOperators.GE, ZERO)
                    .or(total.abs().compare(VectorOperators.GE, decay.max(carry.abs()).mul(CANCEL_MIN))).allTrue()) {
                return false;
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

    private static int finishMasked(Scratch sc, double[] delta, double[] gamma,
            double[] vega, double[] theta, int off, int len, int fullGroupMask) {
        int outFull = 0;
        for (int i = 0, g = 0; i < len; i += 8, g++) {
            int mask = sc.laneMasks[g];
            if (mask == 0) {
                continue;
            }
            FloatVector s = FloatVector.fromArray(F, sc.s, i);
            FloatVector k = FloatVector.fromArray(F, sc.k, i);
            FloatVector r = FloatVector.fromArray(F, sc.r, i);
            FloatVector v = FloatVector.fromArray(F, sc.v, i);
            FloatVector root = FloatVector.fromArray(F, sc.root, i);
            FloatVector d1 = FloatVector.fromArray(F, sc.d1, i);
            FloatVector d2 = FloatVector.fromArray(F, sc.d2, i);
            FloatVector pdf = FloatVector.fromArray(F, sc.pdf, i);
            FloatVector disc = FloatVector.fromArray(F, sc.disc, i);
            FloatVector m1 = FloatVector.fromArray(F, sc.m1, i);
            FloatVector m2 = FloatVector.fromArray(F, sc.m2, i);

            FloatVector tail1 = pdf.mul(m1);
            FloatVector cdf1 = tail1.blend(ONE.sub(tail1), d1.compare(VectorOperators.GE, 0));
            FloatVector weighted = s.mul(pdf);
            FloatVector gv = pdf.div(s.mul(v.mul(root)));
            FloatVector sv = s.mul(v);
            FloatVector decay = sv.mul(sv).mul(gv).mul(HALF);
            FloatVector discK = k.mul(disc);
            FloatVector small2 = weighted.mul(m2);
            FloatVector carry = r.mul(small2.blend(discK.sub(small2), d2.compare(VectorOperators.GE, 0)));
            FloatVector total = decay.add(carry);
            VectorMask<Float> okCancel = r.compare(VectorOperators.GE, ZERO)
                    .or(total.abs().compare(VectorOperators.GE, decay.max(carry.abs()).mul(CANCEL_MIN)));
            int finalMask = mask & (int) okCancel.toLong();
            sc.laneMasks[g] = finalMask;
            if (finalMask == 0) {
                continue;
            }
            FloatVector vg = weighted.mul(root).mul(HUNDREDTH);
            FloatVector th = total.mul(NEG_INV_365);

            int j = off + i;
            if (finalMask == 0xff) {
                ((DoubleVector) cdf1.convertShape(VectorOperators.F2D, D, 0)).intoArray(delta, j);
                ((DoubleVector) cdf1.convertShape(VectorOperators.F2D, D, 1)).intoArray(delta, j + 4);
                ((DoubleVector) gv.convertShape(VectorOperators.F2D, D, 0)).intoArray(gamma, j);
                ((DoubleVector) gv.convertShape(VectorOperators.F2D, D, 1)).intoArray(gamma, j + 4);
                ((DoubleVector) vg.convertShape(VectorOperators.F2D, D, 0)).intoArray(vega, j);
                ((DoubleVector) vg.convertShape(VectorOperators.F2D, D, 1)).intoArray(vega, j + 4);
                ((DoubleVector) th.convertShape(VectorOperators.F2D, D, 0)).intoArray(theta, j);
                ((DoubleVector) th.convertShape(VectorOperators.F2D, D, 1)).intoArray(theta, j + 4);
                outFull |= (1 << g);
            } else {
                // Write only full 4-lane halves cleanly (zero AVX2 vmaskmovpd overhead).
                if ((finalMask & 0x0f) == 0x0f) {
                    ((DoubleVector) cdf1.convertShape(VectorOperators.F2D, D, 0)).intoArray(delta, j);
                    ((DoubleVector) gv.convertShape(VectorOperators.F2D, D, 0)).intoArray(gamma, j);
                    ((DoubleVector) vg.convertShape(VectorOperators.F2D, D, 0)).intoArray(vega, j);
                    ((DoubleVector) th.convertShape(VectorOperators.F2D, D, 0)).intoArray(theta, j);
                } else {
                    finalMask &= ~0x0f;
                }
                if ((finalMask & 0xf0) == 0xf0) {
                    ((DoubleVector) cdf1.convertShape(VectorOperators.F2D, D, 1)).intoArray(delta, j + 4);
                    ((DoubleVector) gv.convertShape(VectorOperators.F2D, D, 1)).intoArray(gamma, j + 4);
                    ((DoubleVector) vg.convertShape(VectorOperators.F2D, D, 1)).intoArray(vega, j + 4);
                    ((DoubleVector) th.convertShape(VectorOperators.F2D, D, 1)).intoArray(theta, j + 4);
                } else {
                    finalMask &= ~0xf0;
                }
                sc.laneMasks[g] = finalMask;
            }
        }
        return outFull;
    }
}
