package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Week 3 Day 4 verification matrix per docs/week3/GREEKS-API-CONTRACT.md:
 *  - Lengths: 0, 1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 4096, 4097, 100000
 *  - Tolerances: SIMD (D:2e-7/2e-6, G:1e-10/1e-5, V:1e-8/5e-6, T:1e-9/1e-5), Scalar (1e-12/1e-11)
 *  - Centered finite-difference cross-checks in S, sigma, T (raw & scaled units)
 *  - Exact boundaries, kinks, negative rates, deep ITM/OTM, tiny positive sigma/T, mixed fallback
 *  - Inactive sentinel preservation, raw-bit repeatability, validation-before-write semantics
 *  - C34 regression: fastLog1p([-0.5, 0.5]) & FastTwoSum compensated adjacent-rate Theta
 */
class Day4VerificationTest {
    private static final double[] ABS_SIMD = {2e-7, 1e-10, 1e-8, 1e-9};
    private static final double[] REL_SIMD = {2e-6, 1e-5, 5e-6, 1e-5};
    private static final double[] ABS_SCAL = {1e-12, 1e-12, 1e-12, 1e-12};
    private static final double[] REL_SCAL = {1e-11, 1e-11, 1e-11, 1e-11};
    private static final double SENTINEL = -99999.123456789;
    private static final int[] LENGTHS = {0, 1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 4096, 4097, 100_000};

    private static double callPrice(double s, double k, double r, double v, double t) {
        if (t == 0.0) return Math.max(s - k, 0.0);
        if (v == 0.0) return Math.max(s - k * Math.exp(-r * t), 0.0);
        double w = v * Math.sqrt(t);
        double d1 = (Math.log(s / k) + (r + 0.5 * v * v) * t) / w;
        double d2 = d1 - w;
        return s * normCdf(d1) - k * Math.exp(-r * t) * normCdf(d2);
    }

    private static double normCdf(double x) {
        double a = Math.abs(x);
        double pdf = 0.39894228040143267794 * Math.exp(-0.5 * a * a);
        if (a < 2.0) {
            double term = a, sum = a;
            for (int n = 3; n < 200; n += 2) {
                term *= a * a / n;
                if (sum + term == sum) break;
                sum += term;
            }
            return 0.5 + Math.copySign(pdf * sum, x);
        }
        double q = 0.0;
        for (int i = 128; i > 0; i--) q = i / (a + q);
        double tail = pdf / (a + q);
        return x < 0 ? tail : 1.0 - tail;
    }

    private static void assertClose(double actual, double ref, double absTol, double relTol, String msg) {
        if (Double.isNaN(ref)) {
            assertTrue(Double.isNaN(actual), msg + " expected NaN, got " + actual);
            return;
        }
        double err = Math.abs(actual - ref);
        double tol = absTol + relTol * Math.abs(ref);
        assertTrue(Double.isFinite(actual) && err <= tol,
                msg + " actual=" + actual + " ref=" + ref + " err=" + err + " tol=" + tol);
    }

    @Test
    void contractLengthsSentinelsAndRepeatability() {
        SplittableRandom rng = new SplittableRandom(20261231L);
        for (int len : LENGTHS) {
            int cap = len + 5;
            double[] s = new double[cap], k = new double[cap], r = new double[cap];
            double[] v = new double[cap], t = new double[cap];
            double[] d1 = new double[cap], g1 = new double[cap], vg1 = new double[cap], th1 = new double[cap];
            double[] d2 = new double[cap], g2 = new double[cap], vg2 = new double[cap], th2 = new double[cap];
            for (int i = 0; i < len; i++) {
                double kk = rng.nextDouble(60, 160);
                double ss = kk * Math.exp(rng.nextDouble(-0.4, 0.4));
                double rr = rng.nextDouble(-0.08, 0.08);
                double vv = rng.nextDouble(0.16, 0.8);
                double tt = rng.nextDouble(0.25, 3.0);
                switch (i % 64) {
                    case 0 -> tt = 0.0;
                    case 1 -> vv = 0.0;
                    case 2 -> { ss = kk; rr = -0.13468192241689525; vv = 0.2; tt = 1.0; }
                    case 3 -> { ss = kk * 0.35; vv = 0.12; tt = 0.5; }
                    case 4 -> { ss = kk; rr = 0.0; }
                    case 5 -> { ss = Math.nextUp(kk); tt = 1e-12; }
                    case 6 -> { ss = kk; tt = 0.0; } // expiry kink
                    case 7 -> { ss = kk; vv = 0.0; rr = 0.0; } // zero-vol zero-rate kink
                }
                s[i] = ss; k[i] = kk; r[i] = rr; v[i] = vv; t[i] = tt;
            }
            for (int i = len; i < cap; i++) {
                d1[i] = g1[i] = vg1[i] = th1[i] = SENTINEL;
                d2[i] = g2[i] = vg2[i] = th2[i] = SENTINEL;
            }
            int simd1 = VectorGreeks.calculateBatch(s, k, r, v, t, len, d1, g1, vg1, th1);
            int simd2 = VectorGreeks.calculateBatch(s, k, r, v, t, len, d2, g2, vg2, th2);
            assertEquals(simd1, simd2, "SIMD count repeatability len=" + len);
            assertTrue(simd1 >= 0 && simd1 <= (len & ~7), "SIMD count bounds len=" + len);
            if (len == 0) assertEquals(0, simd1);
            // Inactive sentinel bits strictly untouched
            for (int i = len; i < cap; i++) {
                assertEquals(SENTINEL, d1[i]);
                assertEquals(SENTINEL, g1[i]);
                assertEquals(SENTINEL, vg1[i]);
                assertEquals(SENTINEL, th1[i]);
            }
            // Bit-for-bit repeatability across calls
            for (int i = 0; i < len; i++) {
                assertEquals(Double.doubleToRawLongBits(d1[i]), Double.doubleToRawLongBits(d2[i]));
                assertEquals(Double.doubleToRawLongBits(g1[i]), Double.doubleToRawLongBits(g2[i]));
                assertEquals(Double.doubleToRawLongBits(vg1[i]), Double.doubleToRawLongBits(vg2[i]));
                assertEquals(Double.doubleToRawLongBits(th1[i]), Double.doubleToRawLongBits(th2[i]));
            }
            // Sample parity against ScalarGreeks within SIMD tolerance budget
            int step = len <= 64 ? 1 : (len <= 5000 ? 7 : 31);
            for (int i = 0; i < len; i += step) {
                GreeksResult ref = ScalarGreeks.calculate(new OptionParameters(s[i], k[i], r[i], v[i], t[i]));
                assertClose(d1[i], ref.delta(), ABS_SIMD[0], REL_SIMD[0], "D len=" + len + " i=" + i);
                assertClose(g1[i], ref.gamma(), ABS_SIMD[1], REL_SIMD[1], "G len=" + len + " i=" + i);
                assertClose(vg1[i], ref.vegaPerPoint(), ABS_SIMD[2], REL_SIMD[2], "V len=" + len + " i=" + i);
                assertClose(th1[i], ref.thetaPerDay(), ABS_SIMD[3], REL_SIMD[3], "T len=" + len + " i=" + i);
                if (t[i] > 0 && v[i] > 0) {
                    assertTrue(d1[i] >= 0.0 && d1[i] <= 1.0, "Delta in [0,1]");
                    assertTrue(g1[i] >= 0.0, "Gamma >= 0");
                }
            }
        }
    }

    @Test
    void centeredFiniteDifferenceCrossChecks() {
        double[][] cases = {
            {100.0, 100.0, 0.05, 0.20, 1.0},
            {120.0, 95.0, -0.02, 0.35, 0.75},
            {80.0, 110.0, 0.03, 0.25, 2.0},
            {100.0, 100.0, 0.0, 0.40, 0.5},
            {100.0, 100.0, -0.10, 0.20, 1.0}
        };
        for (double[] c : cases) {
            double s = c[0], k = c[1], r = c[2], v = c[3], t = c[4];
            GreeksResult sc = ScalarGreeks.calculate(new OptionParameters(s, k, r, v, t));
            double hs = s * 1e-4, hv = 1e-5, ht = 1e-5;
            double fdDelta = (callPrice(s + hs, k, r, v, t) - callPrice(s - hs, k, r, v, t)) / (2.0 * hs);
            double fdGamma = (callPrice(s + hs, k, r, v, t) - 2.0 * callPrice(s, k, r, v, t)
                    + callPrice(s - hs, k, r, v, t)) / (hs * hs);
            double fdVega = 0.01 * (callPrice(s, k, r, v + hv, t) - callPrice(s, k, r, v - hv, t)) / (2.0 * hv);
            double fdTheta = -(callPrice(s, k, r, v, t + ht) - callPrice(s, k, r, v, t - ht)) / (2.0 * ht) / 365.0;
            assertClose(sc.delta(), fdDelta, 1e-7, 1e-6, "FD Delta");
            assertClose(sc.gamma(), fdGamma, 1e-6, 1e-4, "FD Gamma");
            assertClose(sc.vegaPerPoint(), fdVega, 1e-7, 1e-6, "FD Vega");
            assertClose(sc.thetaPerDay(), fdTheta, 1e-7, 1e-5, "FD Theta");
        }
    }

    @Test
    void adjacentRateCancellationAndLog1pRanges() {
        // Tests C34 FastTwoSum compensated() and extended fastLog1p([-0.5, 0.5])
        double[] vs = {0.10, 0.20, 0.30, 0.50};
        double[] rs = {-0.05, -0.10, -0.13468192241689525, -0.134681922416895, -0.134681922416896, -0.20};
        int n = vs.length * rs.length;
        double[] s = new double[n], k = new double[n], r = new double[n], v = new double[n], t = new double[n];
        double[] d = new double[n], g = new double[n], vg = new double[n], th = new double[n];
        int idx = 0;
        for (double vv : vs) {
            for (double rr : rs) {
                s[idx] = 100.0; k[idx] = 100.0; r[idx] = rr; v[idx] = vv; t[idx] = 1.0;
                idx++;
            }
        }
        VectorGreeks.calculateBatch(s, k, r, v, t, n, d, g, vg, th);
        for (int i = 0; i < n; i++) {
            GreeksResult ref = ScalarGreeks.calculate(new OptionParameters(s[i], k[i], r[i], v[i], t[i]));
            assertClose(d[i], ref.delta(), ABS_SIMD[0], REL_SIMD[0], "Cancel SIMD D i=" + i);
            assertClose(g[i], ref.gamma(), ABS_SIMD[1], REL_SIMD[1], "Cancel SIMD G i=" + i);
            assertClose(vg[i], ref.vegaPerPoint(), ABS_SIMD[2], REL_SIMD[2], "Cancel SIMD V i=" + i);
            assertClose(th[i], ref.thetaPerDay(), ABS_SIMD[3], REL_SIMD[3], "Cancel SIMD T i=" + i);
            GreeksResult rec = GreekRecovery.calculate(new OptionParameters(s[i], k[i], r[i], v[i], t[i]));
            assertClose(rec.delta(), ref.delta(), ABS_SCAL[0], REL_SCAL[0], "Cancel Rec D i=" + i);
            assertClose(rec.gamma(), ref.gamma(), ABS_SCAL[1], REL_SCAL[1], "Cancel Rec G i=" + i);
            assertClose(rec.vegaPerPoint(), ref.vegaPerPoint(), ABS_SCAL[2], REL_SCAL[2], "Cancel Rec V i=" + i);
            assertClose(rec.thetaPerDay(), ref.thetaPerDay(), ABS_SCAL[3], REL_SCAL[3], "Cancel Rec T i=" + i);
        }
        // Check fastLog1p boundaries across |diff/k| <= 0.5 (including 1e-4, 0.125, 0.5 transitions)
        double[] ratios = {-0.49, -0.25, -0.125, -0.12499, -1e-4, -1e-5, -1e-8, 0.0,
                1e-8, 1e-5, 1e-4, 0.12499, 0.125, 0.25, 0.49};
        for (double x : ratios) {
            double spot = 100.0 * (1.0 + x);
            GreeksResult rec = GreekRecovery.calculate(new OptionParameters(spot, 100.0, 0.02, 0.25, 0.5));
            GreeksResult ref = ScalarGreeks.calculate(new OptionParameters(spot, 100.0, 0.02, 0.25, 0.5));
            assertClose(rec.delta(), ref.delta(), ABS_SCAL[0], REL_SCAL[0], "Log1p D x=" + x);
            assertClose(rec.gamma(), ref.gamma(), ABS_SCAL[1], REL_SCAL[1], "Log1p G x=" + x);
            assertClose(rec.vegaPerPoint(), ref.vegaPerPoint(), ABS_SCAL[2], REL_SCAL[2], "Log1p V x=" + x);
            assertClose(rec.thetaPerDay(), ref.thetaPerDay(), ABS_SCAL[3], REL_SCAL[3], "Log1p T x=" + x);
        }
    }

    @Test
    void validationBeforeOutputMutationAndSignedZero() {
        double[] s = {100, 100, 100, 100, 100, 100, 100, 100, Double.NaN};
        double[] k = {100, 100, 100, 100, 100, 100, 100, 100, 100};
        double[] r = {0.01, 0.01, 0.01, 0.01, 0.01, 0.01, 0.01, 0.01, 0.01};
        double[] v = {-0.0, 0.2, 0.2, 0.2, 0.2, 0.2, 0.2, 0.2, 0.2};
        double[] t = {1.0, -0.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0};
        double[] d = new double[9], g = new double[9], vg = new double[9], th = new double[9];
        for (int i = 0; i < 9; i++) d[i] = g[i] = vg[i] = th[i] = SENTINEL;
        assertThrows(IllegalArgumentException.class,
                () -> VectorGreeks.calculateBatch(s, k, r, v, t, 9, d, g, vg, th));
        for (int i = 0; i < 9; i++) {
            assertEquals(SENTINEL, d[i], "must not write before validation finishes");
            assertEquals(SENTINEL, g[i]);
            assertEquals(SENTINEL, vg[i]);
            assertEquals(SENTINEL, th[i]);
        }
        // Signed zeros accepted for v and t
        VectorGreeks.calculateBatch(s, k, r, v, t, 8, d, g, vg, th);
        assertEquals(0.0, g[0]);
        assertEquals(0.0, vg[1]);
        // Unrepresentable deep-tail underflow raises ArithmeticException (never silent zero/NaN)
        assertThrows(ArithmeticException.class,
                () -> ScalarGreeks.calculate(new OptionParameters(100.0 * Math.exp(-0.4), 100.0, 0.0, 0.05, 0.02)));
        // Aliasing rejected
        assertThrows(IllegalArgumentException.class,
                () -> VectorGreeks.calculateBatch(s, k, r, v, t, 8, d, d, vg, th));
        assertThrows(IllegalArgumentException.class,
                () -> VectorGreeks.calculateBatch(s, k, r, v, t, 8, s, g, vg, th));
        assertThrows(NullPointerException.class,
                () -> VectorGreeks.calculateBatch(null, k, r, v, t, 8, d, g, vg, th));
    }
}
