package com.panamamatrix.greeks;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;

import static com.panamamatrix.greeks.VectorNormal.DOUBLES;

/**
 * Four ordinary rows. The output columns are scratch space until the block succeeds.
 * A zero mask requires the caller to recompute the entire block, including any
 * partially written columns. Splitting the phases keeps vector objects local to C2.
 */
final class GreekFastPath {
    private static final DoubleVector ONE = DoubleVector.broadcast(DOUBLES, 1.0);
    private static final DoubleVector HALF = DoubleVector.broadcast(DOUBLES, 0.5);
    private static final DoubleVector M0 = DoubleVector.broadcast(DOUBLES, 0.4213692293109552);
    private static final DoubleVector M1 = DoubleVector.broadcast(DOUBLES, -0.31452308285585956);
    private static final DoubleVector M2 = DoubleVector.broadcast(DOUBLES, 0.2136922895627328);
    private static final DoubleVector M3 = DoubleVector.broadcast(DOUBLES, -0.13444105211937205);
    private static final DoubleVector M4 = DoubleVector.broadcast(DOUBLES, 0.07925131942962986);
    private static final DoubleVector M5 = DoubleVector.broadcast(DOUBLES, -0.04415187912425655);
    private static final DoubleVector M6 = DoubleVector.broadcast(DOUBLES, 0.023398848106543243);
    private static final DoubleVector M7 = DoubleVector.broadcast(DOUBLES, -0.011858170801563591);
    private static final DoubleVector M8 = DoubleVector.broadcast(DOUBLES, 0.005774067546840585);
    private static final DoubleVector M9 = DoubleVector.broadcast(DOUBLES, -0.0027069442522220017);
    private static final DoubleVector M10 = DoubleVector.broadcast(DOUBLES, 0.0012167649115052003);
    private static final DoubleVector M11 = DoubleVector.broadcast(DOUBLES, -0.0005348532340358962);
    private static final DoubleVector M12 = DoubleVector.broadcast(DOUBLES, 0.00024340039969266986);
    private static final DoubleVector M13 = DoubleVector.broadcast(DOUBLES, -0.00010001192460445354);
    private static final DoubleVector M14 = DoubleVector.broadcast(DOUBLES, 0.00002593127356782114);
    private static final DoubleVector M15 = DoubleVector.broadcast(DOUBLES, -0.000010705194846288789);
    private static final DoubleVector M16 = DoubleVector.broadcast(DOUBLES, 0.000011409573063032744);
    private static final DoubleVector M17 = DoubleVector.broadcast(DOUBLES, -0.000004177694209396363);

    private GreekFastPath() {
    }

    static int calculate(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] delta, double[] gamma, double[] vegaPerPoint,
            double[] thetaPerDay) {
        if (!prepare(spot, strike, rate, volatility, years, offset, delta, vegaPerPoint, thetaPerDay)) {
            return 0;
        }
        probability(delta, gamma, offset);
        return finish(spot, strike, rate, volatility, years, offset, gamma, vegaPerPoint, thetaPerDay);
    }

    private static boolean prepare(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] delta, double[] vegaPerPoint, double[] thetaPerDay) {
        DoubleVector s = DoubleVector.fromArray(DOUBLES, spot, offset);
        DoubleVector k = DoubleVector.fromArray(DOUBLES, strike, offset);
        DoubleVector r = DoubleVector.fromArray(DOUBLES, rate, offset);
        DoubleVector sigma = DoubleVector.fromArray(DOUBLES, volatility, offset);
        DoubleVector t = DoubleVector.fromArray(DOUBLES, years, offset);

        if (!s.min(k).compare(VectorOperators.GE, 1e-100).allTrue()
                || !s.max(k).compare(VectorOperators.LE, 1e100).allTrue()
                || !sigma.compare(VectorOperators.GE, 1e-6).allTrue()
                || !sigma.compare(VectorOperators.LE, 10).allTrue()
                || !t.compare(VectorOperators.GE, 1e-12).allTrue()
                || !t.compare(VectorOperators.LE, 100).allTrue()
                || !r.abs().compare(VectorOperators.LE, 1).allTrue()
                || !r.eq(0).or(r.abs().compare(VectorOperators.GE, 1e-100)).allTrue()
                || !s.sub(k).abs().compare(VectorOperators.LE, s.add(k).mul(0.25)).allTrue()) {
            return false;
        }
        DoubleVector root = t.lanewise(VectorOperators.SQRT);
        DoubleVector w = sigma.mul(root);
        DoubleVector z = s.sub(k).div(s.add(k));
        DoubleVector center = r.fma(t, logRatio(z)).div(w);
        DoubleVector d1 = w.fma(HALF, center);
        DoubleVector d2 = w.fma(HALF.neg(), center);
        DoubleVector rt = r.mul(t);
        if (!w.compare(VectorOperators.GE, 1e-6).allTrue()
                || !d1.abs().max(d2.abs()).compare(VectorOperators.LE, 4).allTrue()
                || !rt.abs().compare(VectorOperators.LE, 18).allTrue()) {
            return false;
        }

        d1.intoArray(delta, offset);
        d2.intoArray(thetaPerDay, offset);
        root.intoArray(vegaPerPoint, offset);
        return true;
    }

    static void probability(double[] delta, double[] gamma, int offset) {
        DoubleVector d1 = DoubleVector.fromArray(DOUBLES, delta, offset);
        DoubleVector pdf = VectorNormal.density(d1);
        DoubleVector tail = pdf.mul(mills(d1));
        DoubleVector probability = tail.blend(ONE.sub(tail), d1.compare(VectorOperators.GE, 0));
        // Around zero, evaluate the linear term directly. The cubic
        // remainder is below 7e-20 for |d| <= 1e-6.
        DoubleVector central = d1.fma(DoubleVector.broadcast(DOUBLES, 0.3989422804014327), HALF);
        probability.blend(central, d1.abs().compare(VectorOperators.LE, 1e-6)).intoArray(delta, offset);
        pdf.intoArray(gamma, offset);
    }

    private static int finish(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] gamma, double[] vegaPerPoint, double[] thetaPerDay) {
        DoubleVector s = DoubleVector.fromArray(DOUBLES, spot, offset);
        DoubleVector k = DoubleVector.fromArray(DOUBLES, strike, offset);
        DoubleVector r = DoubleVector.fromArray(DOUBLES, rate, offset);
        DoubleVector sigma = DoubleVector.fromArray(DOUBLES, volatility, offset);
        DoubleVector t = DoubleVector.fromArray(DOUBLES, years, offset);
        DoubleVector pdf = DoubleVector.fromArray(DOUBLES, gamma, offset);
        DoubleVector root = DoubleVector.fromArray(DOUBLES, vegaPerPoint, offset);
        DoubleVector d2 = DoubleVector.fromArray(DOUBLES, thetaPerDay, offset);
        DoubleVector rt = r.mul(t);
        DoubleVector w = sigma.mul(root);
        DoubleVector weighted = s.mul(pdf);
        DoubleVector discountedStrike = k.mul(VectorNormal.expDouble(rt.neg()));
        // K exp(-rT) phi(d2) = S phi(d1). Compute the discounted small
        // probability directly. For d2 >= 0 it is at most half the discount.
        DoubleVector small = weighted.mul(mills(d2));
        DoubleVector discountedCdf = small.blend(discountedStrike.sub(small), d2.compare(VectorOperators.GE, 0));
        DoubleVector carry = r.mul(discountedCdf);
        DoubleVector decay = weighted.mul(sigma).div(root.mul(2));
        DoubleVector total = decay.add(carry);
        if (!total.abs().compare(VectorOperators.GE, decay.max(carry.abs()).mul(0.1)).allTrue()) {
            return 0;
        }
        pdf.div(s.mul(w)).intoArray(gamma, offset);
        weighted.mul(root).mul(0.01).intoArray(vegaPerPoint, offset);
        total.mul(-1.0 / 365).intoArray(thetaPerDay, offset);
        return 15;
    }

    // Chebyshev-Lobatto interpolation on [0,4]. The degree-17 remainder
    // is bounded by 2.70e-8 using the 18th moment of exp(-t²/2).
    private static DoubleVector mills(DoubleVector d) {
        DoubleVector x = d.abs().sub(2).mul(0.5);
        DoubleVector square = x.mul(x);
        DoubleVector even = M16;
        DoubleVector odd = M17;
        even = even.fma(square, M14);
        odd = odd.fma(square, M15);
        even = even.fma(square, M12);
        odd = odd.fma(square, M13);
        even = even.fma(square, M10);
        odd = odd.fma(square, M11);
        even = even.fma(square, M8);
        odd = odd.fma(square, M9);
        even = even.fma(square, M6);
        odd = odd.fma(square, M7);
        even = even.fma(square, M4);
        odd = odd.fma(square, M5);
        even = even.fma(square, M2);
        odd = odd.fma(square, M3);
        even = even.fma(square, M0);
        odd = odd.fma(square, M1);
        return odd.fma(x, even);
    }

    // At |z| <= 1/4 the omitted terms are at most
    // 2 |z|^23 / (23 (1-z^2)) < 1.4e-15.
    private static DoubleVector logRatio(DoubleVector z) {
        DoubleVector square = z.mul(z);
        DoubleVector p = DoubleVector.broadcast(DOUBLES, 1.0 / 21)
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 19))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 17))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 15))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 13))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 11))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 9))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 7))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 5))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 3))
                .fma(square, ONE);
        return z.mul(p).mul(2);
    }
}
