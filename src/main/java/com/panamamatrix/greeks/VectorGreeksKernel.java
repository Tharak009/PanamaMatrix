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

    private static final class Scratch {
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
    }

    static int calculate(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] delta, double[] gamma, double[] vegaPerPoint,
            double[] thetaPerDay) {
        Scratch sc = SCRATCH.get();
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
        return finish(sc, offset, mask, delta, gamma, vegaPerPoint, thetaPerDay);
    }

    private static int screen(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, Scratch sc) {
        DoubleVector s = DoubleVector.fromArray(DOUBLES, spot, offset);
        DoubleVector k = DoubleVector.fromArray(DOUBLES, strike, offset);
        DoubleVector r = DoubleVector.fromArray(DOUBLES, rate, offset);
        DoubleVector sigma = DoubleVector.fromArray(DOUBLES, volatility, offset);
        DoubleVector t = DoubleVector.fromArray(DOUBLES, years, offset);

        // Conservative ranges keep all products and denominators normal.
        // Adjacent prices are compared before narrowing or forming a ratio.
        VectorMask<Double> valid = inRange(s, 1e-100, 1e100)
                .and(inRange(k, 1e-100, 1e100))
                .and(inRange(sigma, 1e-6, 10))
                .and(inRange(t, 1e-12, 100))
                .and(r.abs().compare(VectorOperators.LE, 1))
                .and(r.eq(0).or(r.abs().compare(VectorOperators.GE, 1e-100)));
        DoubleVector sum = s.add(k);
        DoubleVector difference = s.sub(k);
        valid = valid.and(difference.abs().compare(VectorOperators.LE, sum.mul(0.5)));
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

    private static void normal(Scratch sc) {
        DoubleVector d1 = DoubleVector.fromArray(DOUBLES, sc.d1, 0);
        DoubleVector pdf = VectorNormal.density(d1);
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
        DoubleVector discountedStrike = k.mul(VectorNormal.expDouble(rt.neg()));
        DoubleVector pdf2 = weighted.div(discountedStrike);
        DoubleVector carry = r.mul(discountedStrike).mul(VectorNormal.cdf(d2, pdf2));
        carry.intoArray(sc.carry, 0);
    }

    private static int finish(Scratch sc, int offset, int mask,
            double[] delta, double[] gamma, double[] vegaPerPoint, double[] thetaPerDay) {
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
        DoubleVector decay = weighted.mul(sigma).div(root.mul(2));
        DoubleVector total = decay.add(carry);
        valid = valid.and(total.abs().compare(VectorOperators.GE, decay.max(carry.abs()).mul(0.01)));
        DoubleVector theta = total.mul(-1.0 / 365);
        if (valid.allTrue()) {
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

    // z = tanh(log(S/K)/2). Halve the argument three times when |z| > 1/8.
    // This keeps the odd series inside the Stage 1 interval even at |z| = 1/2.
    private static DoubleVector logRatio(DoubleVector z) {
        VectorMask<Double> reduce = z.abs().compare(VectorOperators.GT, 0.125);
        if (reduce.anyTrue()) {
            DoubleVector reduced = z;
            for (int i = 0; i < 3; i++) {
                DoubleVector root = reduced.neg().fma(reduced, ONE).lanewise(VectorOperators.SQRT);
                reduced = reduced.div(root.add(1));
            }
            z = z.blend(reduced, reduce);
        }
        DoubleVector square = z.mul(z);
        DoubleVector p = DoubleVector.broadcast(DOUBLES, 1.0 / 13)
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 11))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 9))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 7))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 5))
                .fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 3))
                .fma(square, ONE);
        return z.mul(p).mul(ONE.blend(8.0, reduce)).mul(2);
    }
}
