package com.panamamatrix.greeks;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;

import static com.panamamatrix.greeks.VectorNormal.DOUBLES;

/**
 * Internal full-block kernel. Input and output columns are distinct and have
 * room for four lanes at offset. Returns the mask of rows written. The caller
 * owns validation, tails and scalar recovery from the original double inputs.
 */
final class VectorGreeksKernel {
    private static final DoubleVector ZERO = DoubleVector.zero(DOUBLES);
    private static final DoubleVector ONE = DoubleVector.broadcast(DOUBLES, 1.0);
    private static final DoubleVector HALF = DoubleVector.broadcast(DOUBLES, 0.5);

    private VectorGreeksKernel() {
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    static final class Scratch {
        final double[] d1 = new double[4];
        final double[] d2 = new double[4];
        final double[] root = new double[4];
        final double[] rt = new double[4];
        final double[] s = new double[4];
        final double[] k = new double[4];
        final double[] r = new double[4];
        final double[] sigma = new double[4];
        final double[] pdf = new double[4];
        final double[] prob1 = new double[4];
        final double[] carry = new double[4];
        // Fixed-capacity 4-lane stream-compaction buffer for missing Float8 lanes.
        final int[] packIdx = new int[4];
        final double[] packS = new double[4];
        final double[] packK = new double[4];
        final double[] packR = new double[4];
        final double[] packV = new double[4];
        final double[] packT = new double[4];
        final double[] packD = new double[4];
        final double[] packG = new double[4];
        final double[] packVg = new double[4];
        final double[] packTh = new double[4];
    }

    static Scratch scratch() {
        return SCRATCH.get();
    }

    /**
     * Evaluates {@code count} (1..4) compacted missing lanes through the 4-lane double SIMD kernel,
     * scatters valid outputs to caller arrays at {@code sc.packIdx[0..count-1]}, and recovers any
     * lane rejected by the double kernel from its original double inputs. Returns exact SIMD count.
     */
    static int flushPacked(int count, double[] delta, double[] gamma, double[] vegaPerPoint,
            double[] thetaPerDay, Scratch sc) {
        for (int b = count; b < 4; b++) {
            sc.packS[b] = 100.0;
            sc.packK[b] = 100.0;
            sc.packR[b] = 0.0;
            sc.packV[b] = 0.2;
            sc.packT[b] = 1.0;
        }
        int mask = calculateOverwrite(sc.packS, sc.packK, sc.packR, sc.packV, sc.packT,
                0, sc.packD, sc.packG, sc.packVg, sc.packTh, sc);
        int real = (1 << count) - 1;
        int ok = mask & real;
        int w = ok;
        while (w != 0) {
            int b = Integer.numberOfTrailingZeros(w);
            w &= w - 1;
            int idx = sc.packIdx[b];
            delta[idx] = sc.packD[b];
            gamma[idx] = sc.packG[b];
            vegaPerPoint[idx] = sc.packVg[b];
            thetaPerDay[idx] = sc.packTh[b];
        }
        int miss = real ^ ok;
        while (miss != 0) {
            int b = Integer.numberOfTrailingZeros(miss);
            miss &= miss - 1;
            GreekRecovery.calculateInto(sc.packS[b], sc.packK[b], sc.packR[b], sc.packV[b], sc.packT[b],
                    delta, gamma, vegaPerPoint, thetaPerDay, sc.packIdx[b]);
        }
        return Integer.bitCount(ok);
    }

    static int calculate(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] delta, double[] gamma, double[] vegaPerPoint,
            double[] thetaPerDay) {
        return calculate(spot, strike, rate, volatility, years, offset, delta, gamma, vegaPerPoint,
                thetaPerDay, SCRATCH.get());
    }

    static int calculate(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] delta, double[] gamma, double[] vegaPerPoint,
            double[] thetaPerDay, Scratch sc) {
        int mask = screen(spot, strike, rate, volatility, years, offset, sc);
        if (mask == 0) {
            return 0;
        }
        mask = angles(sc, mask);
        if (mask == 0) {
            return 0;
        }
        normal(sc);
        discount(sc);
        return finish(sc, offset, mask, delta, gamma, vegaPerPoint, thetaPerDay, false);
    }

    /** Internal VectorGreeks variant: writes all 4 finite lanes unmasked (caller overwrites rejected lanes). */
    static int calculateOverwrite(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] delta, double[] gamma, double[] vegaPerPoint,
            double[] thetaPerDay, Scratch sc) {
        int mask = screen(spot, strike, rate, volatility, years, offset, sc);
        if (mask == 0) {
            return 0;
        }
        mask = angles(sc, mask);
        if (mask == 0) {
            return 0;
        }
        normal(sc);
        discount(sc);
        return finish(sc, offset, mask, delta, gamma, vegaPerPoint, thetaPerDay, true);
    }

    private static final jdk.incubator.vector.LongVector L_ABS = jdk.incubator.vector.LongVector.broadcast(
            jdk.incubator.vector.LongVector.SPECIES_256, 0x7fff_ffff_ffff_ffffL);
    private static final jdk.incubator.vector.LongVector L_S_LO = jdk.incubator.vector.LongVector.broadcast(
            jdk.incubator.vector.LongVector.SPECIES_256, Double.doubleToRawLongBits(1e-100));
    private static final jdk.incubator.vector.LongVector L_S_HI = jdk.incubator.vector.LongVector.broadcast(
            jdk.incubator.vector.LongVector.SPECIES_256, Double.doubleToRawLongBits(1e100));
    private static final jdk.incubator.vector.LongVector L_V_LO = jdk.incubator.vector.LongVector.broadcast(
            jdk.incubator.vector.LongVector.SPECIES_256, Double.doubleToRawLongBits(1e-6));
    private static final jdk.incubator.vector.LongVector L_V_HI = jdk.incubator.vector.LongVector.broadcast(
            jdk.incubator.vector.LongVector.SPECIES_256, Double.doubleToRawLongBits(10.0));
    private static final jdk.incubator.vector.LongVector L_T_LO = jdk.incubator.vector.LongVector.broadcast(
            jdk.incubator.vector.LongVector.SPECIES_256, Double.doubleToRawLongBits(1e-12));
    private static final jdk.incubator.vector.LongVector L_T_HI = jdk.incubator.vector.LongVector.broadcast(
            jdk.incubator.vector.LongVector.SPECIES_256, Double.doubleToRawLongBits(100.0));
    private static final jdk.incubator.vector.LongVector L_R_HI = jdk.incubator.vector.LongVector.broadcast(
            jdk.incubator.vector.LongVector.SPECIES_256, Double.doubleToRawLongBits(1.0));
    private static final jdk.incubator.vector.LongVector L_R_LO = jdk.incubator.vector.LongVector.broadcast(
            jdk.incubator.vector.LongVector.SPECIES_256, Double.doubleToRawLongBits(1e-100));
    private static final jdk.incubator.vector.VectorSpecies<Long> LONGS = jdk.incubator.vector.LongVector.SPECIES_256;

    private static int screen(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, Scratch sc) {
        DoubleVector s = DoubleVector.fromArray(DOUBLES, spot, offset);
        DoubleVector k = DoubleVector.fromArray(DOUBLES, strike, offset);
        DoubleVector r = DoubleVector.fromArray(DOUBLES, rate, offset);
        DoubleVector sigma = DoubleVector.fromArray(DOUBLES, volatility, offset);
        DoubleVector t = DoubleVector.fromArray(DOUBLES, years, offset);

        // Exact 64-bit IEEE-754 bit-OR range check (compact, zero VectorMask forest -> inlines cleanly!).
        var sb = s.reinterpretAsLongs();
        var kb = k.reinterpretAsLongs();
        var rb = r.reinterpretAsLongs().and(L_ABS);
        var vb = sigma.reinterpretAsLongs();
        var tb = t.reinterpretAsLongs();
        DoubleVector sum = s.add(k);
        DoubleVector difference = s.sub(k);
        var bad = sb.or(sb.sub(L_S_LO)).or(L_S_HI.sub(sb))
                .or(kb.or(kb.sub(L_S_LO)).or(L_S_HI.sub(kb)))
                .or(vb.or(vb.sub(L_V_LO)).or(L_V_HI.sub(vb)))
                .or(tb.or(tb.sub(L_T_LO)).or(L_T_HI.sub(tb)))
                .or(L_R_HI.sub(rb))
                .or(rb.sub(L_R_LO).and(rb.neg()))
                .or(sum.mul(0.5).reinterpretAsLongs().sub(difference.reinterpretAsLongs().and(L_ABS)));
        if ((bad.reduceLanes(VectorOperators.OR) & Long.MIN_VALUE) == 0L) {
            s.intoArray(sc.s, 0);
            k.intoArray(sc.k, 0);
            r.intoArray(sc.r, 0);
            sigma.intoArray(sc.sigma, 0);
            t.intoArray(sc.root, 0);
            difference.div(sum).intoArray(sc.d1, 0);
            return 0xf;
        }
        return screenPartial(s, k, r, sigma, t, sum, difference, sc);
    }

    private static int screenPartial(DoubleVector s, DoubleVector k, DoubleVector r,
            DoubleVector sigma, DoubleVector t, DoubleVector sum, DoubleVector difference, Scratch sc) {
        VectorMask<Double> valid = inRange(s, 1e-100, 1e100)
                .and(inRange(k, 1e-100, 1e100))
                .and(inRange(sigma, 1e-6, 10))
                .and(inRange(t, 1e-12, 100))
                .and(r.abs().compare(VectorOperators.LE, 1))
                .and(r.eq(0).or(r.abs().compare(VectorOperators.GE, 1e-100)))
                .and(difference.abs().compare(VectorOperators.LE, sum.mul(0.5)));
        if (!valid.anyTrue()) {
            return 0;
        }
        if (!valid.allTrue()) {
            s = s.blend(ONE, valid.not());
            k = k.blend(ONE, valid.not());
            r = r.blend(ZERO, valid.not());
            sigma = sigma.blend(ONE, valid.not());
            t = t.blend(ONE, valid.not());
            sum = s.add(k);
            difference = s.sub(k);
        }
        s.intoArray(sc.s, 0);
        k.intoArray(sc.k, 0);
        r.intoArray(sc.r, 0);
        sigma.intoArray(sc.sigma, 0);
        t.intoArray(sc.root, 0);
        difference.div(sum).intoArray(sc.d1, 0);
        return (int) valid.toLong();
    }

    private static int angles(Scratch sc, int mask) {
        VectorMask<Double> valid = VectorMask.fromLong(DOUBLES, mask);
        DoubleVector r = DoubleVector.fromArray(DOUBLES, sc.r, 0);
        DoubleVector sigma = DoubleVector.fromArray(DOUBLES, sc.sigma, 0);
        DoubleVector t = DoubleVector.fromArray(DOUBLES, sc.root, 0);
        DoubleVector z = DoubleVector.fromArray(DOUBLES, sc.d1, 0);
        DoubleVector root = t.lanewise(VectorOperators.SQRT);
        DoubleVector w = sigma.mul(root);
        DoubleVector log = logRatio(z);
        DoubleVector center = r.fma(t, log).div(w);
        DoubleVector d1 = w.fma(HALF, center);
        DoubleVector d2 = w.fma(HALF.neg(), center);
        DoubleVector rt = r.mul(t);
        valid = valid.and(VectorNormal.supported(d1)).and(VectorNormal.supported(d2))
                .and(rt.abs().compare(VectorOperators.LE, 18))
                .and(w.compare(VectorOperators.GE, 1e-6));
        if (!valid.anyTrue()) {
            return 0;
        }
        if (!valid.allTrue()) {
            d1 = d1.blend(ZERO, valid.not());
            d2 = d2.blend(ZERO, valid.not());
            rt = rt.blend(ZERO, valid.not());
        }
        d1.intoArray(sc.d1, 0);
        d2.intoArray(sc.d2, 0);
        root.intoArray(sc.root, 0);
        rt.intoArray(sc.rt, 0);
        return (int) valid.toLong();
    }

    private static final double PDF_ZERO = 0.39894228040143267794;
    private static final DoubleVector INV_L2 = DoubleVector.broadcast(DOUBLES, 1.4426950408889634);
    private static final DoubleVector BIAS_D = DoubleVector.broadcast(DOUBLES, 0x1.8p52);
    private static final DoubleVector NLN2_HI = DoubleVector.broadcast(DOUBLES, -0x1.62e42fee00000p-1);
    private static final DoubleVector NLN2_LO = DoubleVector.broadcast(DOUBLES, -1.9082149292705877e-10);
    private static final DoubleVector E12 = DoubleVector.broadcast(DOUBLES, 2.08767569878681e-9);
    private static final DoubleVector E11 = DoubleVector.broadcast(DOUBLES, 2.505210838544172e-8);
    private static final DoubleVector E10 = DoubleVector.broadcast(DOUBLES, 2.755731922398589e-7);
    private static final DoubleVector E9  = DoubleVector.broadcast(DOUBLES, 0.0000027557319223985893);
    private static final DoubleVector E8  = DoubleVector.broadcast(DOUBLES, 0.0000248015873015873);
    private static final DoubleVector E7  = DoubleVector.broadcast(DOUBLES, 0.0001984126984126984);
    private static final DoubleVector E6  = DoubleVector.broadcast(DOUBLES, 0.001388888888888889);
    private static final DoubleVector E5  = DoubleVector.broadcast(DOUBLES, 0.008333333333333333);
    private static final DoubleVector E4  = DoubleVector.broadcast(DOUBLES, 0.041666666666666664);
    private static final DoubleVector E3  = DoubleVector.broadcast(DOUBLES, 0.16666666666666666);
    private static final DoubleVector E2  = DoubleVector.broadcast(DOUBLES, 0.5);

    private static DoubleVector expDoubleEO(DoubleVector x) {
        DoubleVector biased = x.fma(INV_L2, BIAS_D);
        DoubleVector n = biased.sub(BIAS_D);
        DoubleVector r = n.fma(NLN2_LO, n.fma(NLN2_HI, x));
        DoubleVector r2 = r.mul(r);
        DoubleVector ev = E12.fma(r2, E10).fma(r2, E8).fma(r2, E6).fma(r2, E4).fma(r2, E2).fma(r2, ONE);
        DoubleVector od = E11.fma(r2, E9).fma(r2, E7).fma(r2, E5).fma(r2, E3).fma(r2, ONE);
        DoubleVector scale = biased.reinterpretAsLongs().add(1023)
                .lanewise(VectorOperators.LSHL, 52).reinterpretAsDoubles();
        return od.fma(r, ev).mul(scale);
    }

    private static void normal(Scratch sc) {
        DoubleVector d1 = DoubleVector.fromArray(DOUBLES, sc.d1, 0);
        DoubleVector pdf = expDoubleEO(d1.mul(-0.5).mul(d1)).mul(PDF_ZERO);
        DoubleVector probability = VectorNormal.cdf(d1, pdf);
        pdf.intoArray(sc.pdf, 0);
        probability.intoArray(sc.prob1, 0);
    }

    private static void discount(Scratch sc) {
        DoubleVector s = DoubleVector.fromArray(DOUBLES, sc.s, 0);
        DoubleVector k = DoubleVector.fromArray(DOUBLES, sc.k, 0);
        DoubleVector r = DoubleVector.fromArray(DOUBLES, sc.r, 0);
        DoubleVector d2 = DoubleVector.fromArray(DOUBLES, sc.d2, 0);
        DoubleVector rt = DoubleVector.fromArray(DOUBLES, sc.rt, 0);
        DoubleVector weighted = s.mul(DoubleVector.fromArray(DOUBLES, sc.pdf, 0));
        // S phi(d1) = K exp(-rT) phi(d2). Reuse the discount and the
        // weighted density. The screened ranges keep the division normal.
        DoubleVector discountedStrike = k.mul(expDoubleEO(rt.neg()));
        DoubleVector pdf2 = weighted.div(discountedStrike);
        DoubleVector carry = r.mul(discountedStrike).mul(VectorNormal.cdf(d2, pdf2));
        carry.intoArray(sc.carry, 0);
    }

    private static int finish(Scratch sc, int offset, int mask,
            double[] delta, double[] gamma, double[] vegaPerPoint, double[] thetaPerDay, boolean overwrite) {
        VectorMask<Double> valid = VectorMask.fromLong(DOUBLES, mask);
        DoubleVector s = DoubleVector.fromArray(DOUBLES, sc.s, 0);
        DoubleVector sigma = DoubleVector.fromArray(DOUBLES, sc.sigma, 0);
        DoubleVector root = DoubleVector.fromArray(DOUBLES, sc.root, 0);
        DoubleVector pdf = DoubleVector.fromArray(DOUBLES, sc.pdf, 0);
        DoubleVector probability = DoubleVector.fromArray(DOUBLES, sc.prob1, 0);
        DoubleVector carry = DoubleVector.fromArray(DOUBLES, sc.carry, 0);
        DoubleVector w = sigma.mul(root);
        DoubleVector weighted = s.mul(pdf);
        DoubleVector curvature = pdf.div(s.mul(w));
        DoubleVector vega = weighted.mul(root).mul(0.01);
        DoubleVector sv = s.mul(sigma);
        // SharedDiv identity: decay = S*phi*sigma/(2*sqrt(T)) = 0.5*(S*sigma)^2*gamma.
        // Safe for all screened inputs (S <= 1e100, sigma <= 10 => (S*sigma)^2 <= 1e202).
        DoubleVector decay = sv.mul(sv).mul(curvature).mul(HALF);
        DoubleVector total = decay.add(carry);
        valid = valid.and(total.abs().compare(VectorOperators.GE, decay.max(carry.abs()).mul(0.01)));
        DoubleVector theta = total.mul(-1.0 / 365);
        if (overwrite || valid.allTrue()) {
            probability.intoArray(delta, offset);
            curvature.intoArray(gamma, offset);
            vega.intoArray(vegaPerPoint, offset);
            theta.intoArray(thetaPerDay, offset);
        } else {
            probability.intoArray(delta, offset, valid);
            curvature.intoArray(gamma, offset, valid);
            vega.intoArray(vegaPerPoint, offset, valid);
            theta.intoArray(thetaPerDay, offset, valid);
        }
        return (int) valid.toLong();
    }

    private static VectorMask<Double> inRange(DoubleVector x, double min, double max) {
        return x.compare(VectorOperators.GE, min).and(x.compare(VectorOperators.LE, max));
    }

    // Coefficients 1/(2k+1) for k = 12..0 (degree-25 odd polynomial for 2*atanh(z)).
    // On |z| <= 0.25, remainder < 7.6e-17 (max abs err < 2.8e-16). Loop form keeps
    // angles() well below C2 NodeCountInliningCutoff with zero vector boxing.
    private static final double[] LOG_COEFFS = {
        1.0 / 25, 1.0 / 23, 1.0 / 21, 1.0 / 19, 1.0 / 17, 1.0 / 15,
        1.0 / 13, 1.0 / 11, 1.0 / 9,  1.0 / 7,  1.0 / 5,  1.0 / 3, 1.0
    };

    // z = tanh(log(S/K)/2). Direct degree-25 polynomial for |z| <= 0.25 (zero sqrt, zero div);
    // 3-step argument halving for 0.25 < |z| <= 0.5 (remainder < 1e-19).
    private static DoubleVector logRatio(DoubleVector z) {
        if (!z.abs().compare(VectorOperators.GT, 0.25).anyTrue()) {
            DoubleVector sq = z.mul(z);
            DoubleVector sq2 = sq.mul(sq);
            DoubleVector ev = DoubleVector.broadcast(DOUBLES, LOG_COEFFS[0]);
            DoubleVector od = DoubleVector.broadcast(DOUBLES, LOG_COEFFS[1]);
            for (int i = 2; i < LOG_COEFFS.length; i += 2) {
                ev = ev.fma(sq2, DoubleVector.broadcast(DOUBLES, LOG_COEFFS[i]));
                if (i + 1 < LOG_COEFFS.length) {
                    od = od.fma(sq2, DoubleVector.broadcast(DOUBLES, LOG_COEFFS[i + 1]));
                }
            }
            return z.mul(od.fma(sq, ev)).mul(2.0);
        }
        DoubleVector reduced = z;
        for (int i = 0; i < 3; i++) {
            DoubleVector root = reduced.neg().fma(reduced, ONE).lanewise(VectorOperators.SQRT);
            reduced = reduced.div(root.add(1));
        }
        DoubleVector square = reduced.mul(reduced);
        DoubleVector p = DoubleVector.broadcast(DOUBLES, LOG_COEFFS[6]);
        for (int i = 7; i < LOG_COEFFS.length; i++) {
            p = p.fma(square, DoubleVector.broadcast(DOUBLES, LOG_COEFFS[i]));
        }
        return reduced.mul(p).mul(16.0);
    }
}
