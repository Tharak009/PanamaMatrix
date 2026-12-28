package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import java.util.Objects;

/** Analytical Black-Scholes sensitivities for a dividend-free European call. */
public final class ScalarGreeks {
    private static final double INV_SQRT_TWO_PI = 0.3989422804014327;
    private static final GreeksResult ZERO = new GreeksResult(0, 0, 0, 0);

    private ScalarGreeks() {
    }

    /**
     * Evaluates the four sensitivities in the units of {@link GreeksResult}.
     * @throws NullPointerException if parameters is null
     * @throws ArithmeticException if a defined result cannot be represented reliably
     */
    public static GreeksResult calculate(OptionParameters parameters) {
        Objects.requireNonNull(parameters, "parameters must not be null");
        double s = parameters.currentStockPrice();
        double k = parameters.strikePrice();
        double r = parameters.annualRiskFreeRate();
        double sigma = parameters.annualVolatility();
        double t = parameters.timeToMaturityYears();

        if (t == 0.0) {
            if (s < k) {
                return ZERO;
            }
            if (s == k) {
                return new GreeksResult(Double.NaN, Double.NaN, 0, Double.NaN);
            }
            return new GreeksResult(1, 0, 0, GreekPrecision.expiryTheta(r, k));
        }
        if (sigma == 0.0) {
            return GreekPrecision.deterministic(s, k, r, t);
        }

        double root = StrictMath.sqrt(t);
        double w = sigma * root;
        double difference = s - k;
        double logRatio;
        double logError;
        if (Math.abs(difference) <= k / 2) {
            logRatio = StrictMath.log1p(difference / k);
            logError = 3 * Math.ulp(logRatio);
        } else {
            double logSpot = StrictMath.log(s);
            double logStrike = StrictMath.log(k);
            logRatio = logSpot - logStrike;
            logError = Math.ulp(logSpot) + Math.ulp(logStrike) + Math.ulp(logRatio);
        }
        double m = Math.fma(r, t, logRatio);
        double center = m / w;
        double d1 = center + w / 2;
        double d2 = center - w / 2;

        // Bound the effect of rounding log(S/K) and r*T before dividing by w.
        // A small residual can be significant even when both inputs are ordinary.
        double dError = (logError + Math.ulp(m)) / w;
        if (!(w >= Double.MIN_NORMAL && Math.abs(d1) <= 8 && Math.abs(d2) <= 8
                && dError * (1 + Math.max(Math.abs(d1), Math.abs(d2))) < 1e-13
                && Math.abs(r * t) <= 32)) {
            return GreekPrecision.regular(s, k, r, sigma, t);
        }

        double density = density(d1);
        double denominator = s * w;
        double weighted = s * density;
        double gamma = density / denominator;
        double vega = weighted * 0.01 * root;
        double decay = weighted * sigma / (2 * root);
        double discountedRate = r * k * StrictMath.exp(-r * t);
        double carry = discountedRate * cdf(d2);
        double theta = -(decay + carry) / 365.0;
        // Retry from the original doubles if a product lost range or the two
        // terms of theta nearly cancel. Never use a rounded zero as a result.
        if (!normal(denominator) || !normal(weighted) || !normal(weighted * 0.01)
                || !normal(weighted * sigma)
                || !normal(gamma) || !normal(vega) || !normal(decay) || !normal(theta)
                || (r != 0 && (!normal(r * k) || !normal(discountedRate) || !normal(carry)))
                || Math.abs(decay + carry) < 0.1 * Math.max(decay, Math.abs(carry))) {
            return GreekPrecision.regular(s, k, r, sigma, t);
        }
        return new GreeksResult(cdf(d1), gamma, vega, theta);
    }

    private static boolean normal(double value) {
        return Double.isFinite(value) && Math.abs(value) >= Double.MIN_NORMAL;
    }

    private static double density(double x) {
        return INV_SQRT_TWO_PI * StrictMath.exp(-0.5 * x * x);
    }

    // NIST DLMF 7.6.2 near zero and 7.9.1 in the tails, with z = |x|/sqrt(2).
    // Evaluate the small probability directly when x is negative.
    private static double cdf(double x) {
        double a = Math.abs(x);
        double pdf = density(a);
        if (a < 2) {
            double term = a;
            double sum = term;
            for (int n = 3; ; n += 2) {
                term *= a * a / n;
                if (sum + term == sum) {
                    return Math.fma(pdf, Math.copySign(sum, x), 0.5);
                }
                sum += term;
            }
        }
        double fraction = 0;
        for (int n = 128; n > 0; n--) {
            fraction = n / (a + fraction);
        }
        double tail = pdf / (a + fraction);
        return x < 0 ? tail : 1 - tail;
    }
}
