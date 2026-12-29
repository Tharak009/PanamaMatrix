package com.panamamatrix.greeks;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.TWO;
import static java.math.BigDecimal.ZERO;

/** Scalar recovery for sensitive differences, extreme exponents and subnormals. */
final class GreekPrecision {
    private static final MathContext MC = new MathContext(90, RoundingMode.HALF_EVEN);
    private static final BigDecimal HALF = new BigDecimal("0.5");
    private static final BigDecimal DAYS = BigDecimal.valueOf(365);
    private static final BigDecimal PDF_ZERO = new BigDecimal(
            "0.398942280401432677939946059934381868475858631164934657665925829670657925899301838501252333");
    private static final BigDecimal SIX = BigDecimal.valueOf(6);

    private GreekPrecision() {
    }

    static double expiryTheta(double r, double k) {
        return result("theta", new BigDecimal(r).multiply(new BigDecimal(k)).negate().divide(DAYS, MC));
    }

    static GreeksResult deterministic(double s, double k, double r, double t) {
        BigDecimal spot = new BigDecimal(s);
        BigDecimal strike = new BigDecimal(k);
        BigDecimal rate = new BigDecimal(r);
        BigDecimal years = new BigDecimal(t);
        BigDecimal rt = rate.multiply(years);
        int side = r == 0 ? Double.compare(s, k) : moneyness(spot, strike, rt).signum();
        if (side < 0) {
            return new GreeksResult(0, 0, 0, 0);
        }
        if (side == 0) {
            BigDecimal vega = spot.multiply(PDF_ZERO, MC).multiply(years.sqrt(MC), MC).movePointLeft(2);
            return new GreeksResult(Double.NaN, Double.NaN, result("vega", vega), r == 0 ? 0 : Double.NaN);
        }
        if (r == 0) {
            return new GreeksResult(1, 0, 0, 0);
        }
        // Even MAX_VALUE squared cannot offset exp(-2000) in the final theta.
        if (rt.compareTo(BigDecimal.valueOf(2000)) > 0) {
            throw new ArithmeticException("Nonzero theta underflows");
        }
        BigDecimal theta = rate.multiply(strike, MC).multiply(exp(rt.negate()), MC).negate().divide(DAYS, MC);
        return new GreeksResult(1, 0, 0, result("theta", theta));
    }

    static GreeksResult regular(double s, double k, double r, double sigma, double t) {
        // The double constructor preserves the exact input, including subnormals.
        BigDecimal spot = new BigDecimal(s);
        BigDecimal strike = new BigDecimal(k);
        BigDecimal rate = new BigDecimal(r);
        BigDecimal vol = new BigDecimal(sigma);
        BigDecimal years = new BigDecimal(t);
        BigDecimal rt = rate.multiply(years);
        BigDecimal root = years.sqrt(MC);
        BigDecimal w = vol.multiply(root, MC);
        BigDecimal center = moneyness(spot, strike, rt).divide(w, MC);
        BigDecimal halfWidth = w.multiply(HALF, MC);
        BigDecimal d1 = center.add(halfWidth, MC);
        BigDecimal d2 = center.subtract(halfWidth, MC);
        // S*w >= 2^-2685. Beyond 90 standard deviations even the largest
        // possible reciprocal of S*w cannot keep gamma above half a MIN_VALUE.
        if (d1.abs().compareTo(BigDecimal.valueOf(90)) > 0) {
            throw new ArithmeticException("Nonzero gamma underflows");
        }
        BigDecimal pdf = density(d1);
        BigDecimal delta = cdf(d1, pdf);
        BigDecimal gamma = pdf.divide(spot.multiply(w, MC), MC);
        BigDecimal weighted = spot.multiply(pdf, MC);
        BigDecimal vega = weighted.multiply(root, MC).movePointLeft(2);
        BigDecimal decay = weighted.multiply(vol, MC).divide(root.multiply(TWO), MC);
        BigDecimal carry = ZERO;
        if (r != 0) {
            BigDecimal discountedCdf;
            if (d2.compareTo(SIX.negate()) < 0) {
                // D*phi(d2) = S*phi(d1). This avoids multiplying an enormous
                // discount by a probability too small even to form separately.
                discountedCdf = weighted.multiply(mills(d2.negate()), MC);
            } else {
                discountedCdf = strike.multiply(exp(rt.negate()), MC).multiply(cdf(d2, density(d2)), MC);
            }
            carry = rate.multiply(discountedCdf, MC);
        }
        BigDecimal sum = decay.add(carry, MC);
        if (sum.abs().compareTo(decay.max(carry.abs()).scaleByPowerOfTen(-60)) < 0) {
            throw new ArithmeticException("Theta cancellation exceeds recovery precision");
        }
        return new GreeksResult(result("delta", delta), result("gamma", gamma),
                result("vega", vega), result("theta", sum.negate().divide(DAYS, MC)));
    }

    private static double result(String field, BigDecimal value) {
        double rounded = value.doubleValue();
        if (!Double.isFinite(rounded) || (rounded == 0 && value.signum() != 0)) {
            throw new ArithmeticException("Unrepresentable " + field);
        }
        return rounded;
    }

    private static BigDecimal moneyness(BigDecimal s, BigDecimal k, BigDecimal rt) {
        if (s.compareTo(k) == 0) {
            return rt;
        }
        // Twelve square roots bring even the largest finite double ratio
        // close to one. Sum the odd log series (DLMF 4.6.4) there.
        BigDecimal ratio = s.divide(k, MC);
        for (int i = 0; i < 12; i++) {
            ratio = ratio.sqrt(MC);
        }
        BigDecimal z = ratio.subtract(ONE).divide(ratio.add(ONE), MC);
        BigDecimal z2 = z.multiply(z, MC);
        BigDecimal power = z;
        BigDecimal sum = z;
        for (int n = 3; ; n += 2) {
            power = power.multiply(z2, MC);
            BigDecimal next = sum.add(power.divide(BigDecimal.valueOf(n), MC), MC);
            if (next.compareTo(sum) == 0) {
                break;
            }
            sum = next;
        }
        BigDecimal log = sum.multiply(BigDecimal.valueOf(8192), MC);
        BigDecimal m = log.add(rt, MC);
        if (m.abs().compareTo(log.abs().scaleByPowerOfTen(-60)) < 0) {
            throw new ArithmeticException("Uncertain exercise boundary");
        }
        return m;
    }

    private static BigDecimal exp(BigDecimal x) {
        // Reduce to |x| <= 1/8 for the Taylor series, then square back.
        int squares = 0;
        while (x.abs().compareTo(new BigDecimal("0.125")) > 0) {
            x = x.multiply(HALF, MC);
            squares++;
        }
        BigDecimal sum = ONE;
        BigDecimal term = ONE;
        for (int n = 1; ; n++) {
            term = term.multiply(x, MC).divide(BigDecimal.valueOf(n), MC);
            BigDecimal next = sum.add(term, MC);
            if (sum.compareTo(next) == 0) {
                break;
            }
            sum = next;
        }
        for (int i = 0; i < squares; i++) {
            sum = sum.multiply(sum, MC);
        }
        return sum;
    }

    private static BigDecimal density(BigDecimal x) {
        return PDF_ZERO.multiply(exp(x.multiply(x, MC).multiply(HALF, MC).negate()), MC);
    }

    private static BigDecimal cdf(BigDecimal x, BigDecimal pdf) {
        BigDecimal a = x.abs();
        if (a.compareTo(SIX) >= 0) {
            BigDecimal tail = pdf.multiply(mills(a), MC);
            return x.signum() < 0 ? tail : ONE.subtract(tail, MC);
        }
        BigDecimal squared = x.multiply(x, MC);
        BigDecimal term = x;
        BigDecimal sum = term;
        for (int n = 3; ; n += 2) {
            term = term.multiply(squared, MC).divide(BigDecimal.valueOf(n), MC);
            BigDecimal next = sum.add(term, MC);
            if (sum.compareTo(next) == 0) {
                return HALF.add(pdf.multiply(sum, MC), MC);
            }
            sum = next;
        }
    }

    // N(-a)/phi(a) for a >= 6, by the continued fraction in DLMF 7.9.1.
    private static BigDecimal mills(BigDecimal a) {
        BigDecimal fraction = ZERO;
        for (int n = 400; n > 0; n--) {
            fraction = BigDecimal.valueOf(n).divide(a.add(fraction, MC), MC);
        }
        return ONE.divide(a.add(fraction, MC), MC);
    }
}
