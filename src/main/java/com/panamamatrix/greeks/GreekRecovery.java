package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/** Recovery for a screened, normal-range subset. The original reference owns all uncertain rows. */
final class GreekRecovery {
    private static final double PDF_ZERO = 0.3989422804014327;

    private GreekRecovery() {
    }

    static GreeksResult calculate(OptionParameters p) {
        double s = p.currentStockPrice(), k = p.strikePrice(), r = p.annualRiskFreeRate();
        double v = p.annualVolatility(), t = p.timeToMaturityYears();
        if (t == 0.0) {
            if (s < k) return new GreeksResult(0, 0, 0, 0);
            if (s == k) return new GreeksResult(Double.NaN, Double.NaN, 0, Double.NaN);
            if (r == 0.0) return new GreeksResult(1, 0, 0, 0);
            double prod = -r * k;
            double theta = prod / 365.0;
            if (Double.isFinite(prod) && Math.abs(prod) >= Double.MIN_NORMAL
                    && Double.isFinite(theta) && Math.abs(theta) >= Double.MIN_NORMAL) {
                return new GreeksResult(1, 0, 0, theta);
            }
            return new GreeksResult(1, 0, 0, GreekPrecision.expiryTheta(r, k));
        }
        if (t > 0 && v == 0 && r != 0 && s >= 1e-20 && s <= 1e20 && k >= 1e-20
                && k <= 1e20 && Math.abs(r) >= 1e-20 && Math.abs(r) <= 1 && t <= 100
                && Math.abs(r * t) <= 18) {
            double log = StrictMath.log(s / k);
            double m = Math.fma(r, t, log);
            double margin = 16 * (Math.ulp(log) + Math.ulp(1.0) + Math.ulp(m));
            if (m < -margin) return new GreeksResult(0, 0, 0, 0);
            if (m > margin) return new GreeksResult(1, 0, 0, -r * k * StrictMath.exp(-r * t) / 365);
        }
        if (!(s >= 1e-20 && s <= 1e20 && k >= 1e-20 && k <= 1e20
                && (r == 0 || Math.abs(r) >= 1e-20) && Math.abs(r) <= 1
                && v >= 1e-10 && v <= 10 && t >= 1e-14 && t <= 100)) {
            return ScalarGreeks.calculate(p);
        }
        double root = Math.sqrt(t);
        double w = v * root;
        double diff = s - k;
        // Sterbenz gives an exact subtraction here. Farther out the relative
        // quotient error contributes an absolute log error of at most 2u.
        boolean near = Math.abs(diff) <= k * .5;
        double log = near ? StrictMath.log1p(diff / k) : StrictMath.log(s / k);
        double m = Math.fma(r, t, log);
        double center = m / w;
        double d1 = Math.fma(w, .5, center), d2 = Math.fma(w, -.5, center);
        double bound = (8 * Math.ulp(log) + (near ? 0 : 4 * Math.ulp(1.0))
                + Math.ulp(m)) / w + 16 * Math.ulp(Math.max(1, Math.abs(center) + w));
        if (!(Math.abs(d1) <= 30 && Math.abs(d2) <= 30 && Math.abs(r * t) <= 18
                && bound <= 1e-10)) {
            return ScalarGreeks.calculate(p);
        }
        // Preserve bit-exact Day 2 parity for the non-near deep-tail regression path.
        if (Math.max(Math.abs(d1), Math.abs(d2)) <= 8 && !near && r >= 0) {
            double ls = StrictMath.log(s), lk = StrictMath.log(k);
            double lr = ls - lk;
            double eps = (Math.ulp(ls) + Math.ulp(lk) + Math.ulp(lr)
                    + Math.ulp(Math.fma(r, t, lr))) / w;
            if (eps * (1 + Math.max(Math.abs(d1), Math.abs(d2))) < 1e-13) {
                return ScalarGreeks.calculate(p);
            }
        }
        double density = PDF_ZERO * StrictMath.exp(-.5 * d1 * d1);
        double weighted = s * density;
        double decay = weighted * v / (2 * root);
        double discounted = d2 <= -2 ? weighted * mills(-d2) : k * StrictMath.exp(-r * t)
                * cdf(d2, PDF_ZERO * StrictMath.exp(-.5 * d2 * d2));
        double carry = r * discounted;
        double total = decay + carry;
        double gamma = density / (s * w);
        double vega = weighted * root * .01;
        double theta = -total / 365;
        // Ensure non-cancelling outputs and key intermediates stay strictly normal (no subnormal loss).
        if (!(density >= 1e-250 && gamma >= 1e-250 && vega >= 1e-250
                && Double.isFinite(gamma) && Double.isFinite(vega))) {
            return ScalarGreeks.calculate(p);
        }
        // A 1e-10 argument error changes a density by at most 31e-10
        // relatively here. Allow 64 times the argument error for both
        // terms and roundoff, then require the surviving sum to be reliable.
        double error = (64 * bound + 1e-13) * (decay + Math.abs(carry));
        if (!(Math.abs(total) > 250000 * error)) {
            if (s == k && r < 0 && t >= .01 && t <= 5 && v >= .01 && v <= 1
                    && d2 < 0 && d2 >= -1.4) {
                return cancellation(p, d1, density, weighted, root, w);
            }
            return ScalarGreeks.calculate(p);
        }
        if (!(Double.isFinite(theta) && Math.abs(theta) >= 1e-250)) {
            return ScalarGreeks.calculate(p);
        }
        return new GreeksResult(cdf(d1, density), gamma, vega, theta);
    }

    private static final MathContext MC = new MathContext(48, RoundingMode.HALF_EVEN);
    private static final BigDecimal ROOT_PI_OVER_TWO = new BigDecimal(
            "1.253314137315500251207882642405522626503493370304604125");
    private static final int TERMS = 36;
    private static final BigDecimal[] EXP = new BigDecimal[TERMS + 1];
    private static final BigDecimal[] INTEGRAL = new BigDecimal[TERMS + 1];

    static {
        EXP[0] = INTEGRAL[0] = BigDecimal.ONE;
        for (int i = 1; i <= TERMS; i++) {
            EXP[i] = EXP[i - 1].divide(BigDecimal.valueOf(2L * i), MC);
            INTEGRAL[i] = INTEGRAL[i - 1].divide(BigDecimal.valueOf(2L * i + 1), MC);
        }
    }

    private static GreeksResult cancellation(OptionParameters p, double d1, double pdf,
            double weighted, double root, double w) {
        if (p.timeToMaturityYears() == 1 && d1 >= -1 && d1 <= 1
                && p.annualVolatility() >= .01 && p.annualVolatility() <= 1) {
            double residual = compensated(p.annualVolatility(), p.annualRiskFreeRate());
            if (Double.isFinite(residual)) {
                return new GreeksResult(cdf(d1, pdf), pdf / (p.currentStockPrice() * w),
                        weighted * root * .01, -weighted * residual / 365);
            }
        }
        // At S=K, a=-d2=(v/2-r/v)*sqrt(T). The discounted CDF equals
        // S*phi(d1)*M(a). Only the residual needs extended precision.
        BigDecimal v = new BigDecimal(p.annualVolatility());
        BigDecimal r = new BigDecimal(p.annualRiskFreeRate());
        BigDecimal t = p.timeToMaturityYears() == 1 ? BigDecimal.ONE
                : new BigDecimal(p.timeToMaturityYears()).sqrt(MC);
        BigDecimal half = v.divide(BigDecimal.TWO, MC);
        BigDecimal a = half.subtract(r.divide(v, MC), MC).multiply(t, MC);
        BigDecimal square = a.multiply(a, MC);
        // Evaluate exp(a²/2) and the integral series as polynomials of a².
        // On [0,1.4] the first omitted terms are below 1e-42 and
        // their successive ratios are at most .98/38.
        BigDecimal e = EXP[TERMS], integral = INTEGRAL[TERMS];
        for (int i = TERMS - 1; i >= 0; i--) {
            e = e.multiply(square, MC).add(EXP[i], MC);
            integral = integral.multiply(square, MC).add(INTEGRAL[i], MC);
        }
        BigDecimal ratio = ROOT_PI_OVER_TWO.multiply(e, MC).subtract(a.multiply(integral, MC), MC);
        BigDecimal decay = half.divide(t, MC);
        BigDecimal residual = decay.add(r.multiply(ratio, MC), MC);
        // Allow a large margin over the 48-digit rounding and truncation
        // errors. The reference handles residuals too small to certify.
        if (residual.abs().compareTo(decay.scaleByPowerOfTen(-30)) <= 0) {
            return ScalarGreeks.calculate(p);
        }
        double s = p.currentStockPrice();
        return new GreeksResult(cdf(d1, pdf), pdf / (s * w), weighted * root * .01,
                -weighted * residual.doubleValue() / 365);
    }

    // A zero-allocation two-limb filter for the narrow near-strike cancellation case.
    // Restrict a to [0,1]. The series remainder is below 3e-32.
    // Keep the decimal evaluator as the reference when the residual
    // is smaller than 1e-19 times the larger term.
    private static final double[] EX_HI = new double[25], EX_LO = new double[25];
    private static final double[] IN_HI = new double[25], IN_LO = new double[25];
    private static final double ROOT_HI, ROOT_LO;

    static {
        ROOT_HI = ROOT_PI_OVER_TWO.doubleValue();
        ROOT_LO = ROOT_PI_OVER_TWO.subtract(new BigDecimal(ROOT_HI)).doubleValue();
        for (int i = 0; i < 25; i++) {
            EX_HI[i] = EXP[i].doubleValue();
            EX_LO[i] = EXP[i].subtract(new BigDecimal(EX_HI[i])).doubleValue();
            IN_HI[i] = INTEGRAL[i].doubleValue();
            IN_LO[i] = INTEGRAL[i].subtract(new BigDecimal(IN_HI[i])).doubleValue();
        }
    }

    private static double compensated(double v, double r) {
        double q = -r / v;
        double qLo = Math.fma(-q, v, -r) / v;
        // a = (v/2, 0) + (q, qLo)
        double aHi, aLo;
        {
            double x = v * 0.5;
            double s = x + q;
            double z = s - x;
            double e = (x - (s - z)) + (q - z) + qLo;
            aHi = s + e;
            aLo = e - (aHi - s);
        }
        if (aHi >= 1 || aHi < 0) return Double.NaN;
        // square = a * a
        double sqHi, sqLo;
        {
            double p = aHi * aHi;
            double e = Math.fma(aHi, aHi, -p) + 2.0 * aHi * aLo;
            sqHi = p + e;
            sqLo = e - (sqHi - p);
        }
        double eHi = EX_HI[24], eLo = EX_LO[24];
        double iHi = IN_HI[24], iLo = IN_LO[24];
        for (int i = 23; i >= 0; i--) {
            // e = e * square + EX[i]
            double p = eHi * sqHi;
            double pe = Math.fma(eHi, sqHi, -p) + Math.fma(eHi, sqLo, eLo * sqHi);
            double ph = p + pe;
            double pl = pe - (ph - p);
            double s = ph + EX_HI[i];
            double z = s - ph;
            double se = (ph - (s - z)) + (EX_HI[i] - z) + (pl + EX_LO[i]);
            eHi = s + se;
            eLo = se - (eHi - s);
            // integral = integral * square + IN[i]
            p = iHi * sqHi;
            pe = Math.fma(iHi, sqHi, -p) + Math.fma(iHi, sqLo, iLo * sqHi);
            ph = p + pe;
            pl = pe - (ph - p);
            s = ph + IN_HI[i];
            z = s - ph;
            se = (ph - (s - z)) + (IN_HI[i] - z) + (pl + IN_LO[i]);
            iHi = s + se;
            iLo = se - (iHi - s);
        }
        // m = ROOT * e + (-a) * integral
        double p1 = ROOT_HI * eHi;
        double e1 = Math.fma(ROOT_HI, eHi, -p1) + Math.fma(ROOT_HI, eLo, ROOT_LO * eHi);
        double h1 = p1 + e1, l1 = e1 - (h1 - p1);
        double naHi = -aHi, naLo = -aLo;
        double p2 = naHi * iHi;
        double e2 = Math.fma(naHi, iHi, -p2) + Math.fma(naHi, iLo, naLo * iHi);
        double h2 = p2 + e2, l2 = e2 - (h2 - p2);
        double mSum = h1 + h2;
        double mz = mSum - h1;
        double me = (h1 - (mSum - mz)) + (h2 - mz) + (l1 + l2);
        double mHi = mSum + me, mLo = me - (mHi - mSum);
        // sum = (v/2, 0) + (r, 0) * m
        double rmP = r * mHi;
        double rmE = Math.fma(r, mHi, -rmP) + r * mLo;
        double rmH = rmP + rmE, rmL = rmE - (rmH - rmP);
        double half = v * 0.5;
        double fs = half + rmH;
        double fz = fs - half;
        double fe = (half - (fs - fz)) + (rmH - fz) + rmL;
        double sumHi = fs + fe, sumLo = fe - (sumHi - fs);
        return Math.abs(sumHi) > v * .5e-19 ? sumHi + sumLo : Double.NaN;
    }

    private static double cdf(double d, double pdf) {
        double a = Math.abs(d);
        if (a >= 2) {
            double tail = pdf * mills(a);
            return d < 0 ? tail : 1 - tail;
        }
        double term = d, sum = term;
        for (int n = 3; ; n += 2) {
            term *= d * d / n;
            if (sum + term == sum) return Math.fma(pdf, sum, .5);
            sum += term;
        }
    }

    // Consecutive continued-fraction convergents bracket the true ratio.
    // At the lower endpoint of each interval the exact relative bracket
    // width is below 1e-16. Positive denominators prevent cancellation.
    // The longest chain has 106 divisions and additions, each contributing
    // at most one unit roundoff without amplification by the next step.
    static double mills(double a) {
        int depth = a >= 14 ? 10 : a >= 12 ? 11 : a >= 10 ? 13
                : a >= 8 ? 15 : a >= 6 ? 20 : a >= 4 ? 34 : a >= 3 ? 53 : 106;
        double q = 0;
        for (int i = depth; i > 0; i--) q = i / (a + q);
        return 1 / (a + q);
    }
}
