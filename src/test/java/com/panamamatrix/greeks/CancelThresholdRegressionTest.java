package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression test for the corrected CANCEL_MIN = 0.60f fast-pass threshold in
 * VectorGreeksFloat8. Prior 0.50f allowed r < 0 rows in Main with
 * 0.50 <= |total|/max(|decay|,|carry|) < cmin (where global max cmin = 0.5936 near
 * w=0.151, |d|=2.800, |log|+|rT|=0.453) to bypass exactCancelMask.
 */
class CancelThresholdRegressionTest {
    private static final double THETA_ABS = 1e-9;
    private static final double THETA_REL = 1e-5;
    private static final double DELTA_ABS = 2e-7;
    private static final double DELTA_REL = 2e-6;
    private static final double GAMMA_ABS = 1e-10;
    private static final double GAMMA_REL = 1e-5;
    private static final double VEGA_ABS = 1e-8;
    private static final double VEGA_REL = 5e-6;

    @Test
    void negativeRateNearMaxCminStaysAccurateWithSignPreserved() {
        // Construct an 8-row group covering w near 0.151..0.22, |d| near 2.4..2.79, r < 0,
        // where float32 cmin can exceed 0.50f and |total|/max sits in [0.50, 0.60].
        double[] spot = new double[8];
        double[] strike = new double[8];
        double[] rate = new double[8];
        double[] vol = new double[8];
        double[] years = new double[8];
        double[] delta = new double[8];
        double[] gamma = new double[8];
        double[] vega = new double[8];
        double[] theta = new double[8];

        double[] ws = {0.151, 0.151, 0.16, 0.17, 0.18, 0.19, 0.20, 0.155};
        double[] d1s = {2.79, 2.75, 2.70, 2.65, 2.60, 2.55, 2.50, 2.78};
        for (int i = 0; i < 8; i++) {
            double t = 1.0;
            double v = ws[i];
            double k = 100.0;
            double logSk = 0.453; // near max |log|+|rT| = 3*w at w=0.151
            double s = k * Math.exp(logSk);
            double rt = (d1s[i] - 0.5 * v) * v - logSk;
            if (rt >= 0) {
                logSk = 0.50;
                s = k * Math.exp(logSk);
                rt = (d1s[i] - 0.5 * v) * v - logSk;
            }
            spot[i] = s;
            strike[i] = k;
            rate[i] = rt / t;
            vol[i] = v;
            years[i] = t;
            assertTrue(rate[i] < 0, "row " + i + " must have negative rate");
        }

        VectorGreeks.calculateBatch(spot, strike, rate, vol, years, 8, delta, gamma, vega, theta);

        for (int i = 0; i < 8; i++) {
            GreeksResult ref = ScalarGreeks.calculate(
                    new OptionParameters(spot[i], strike[i], rate[i], vol[i], years[i]));
            check("delta", i, delta[i], ref.delta(), DELTA_ABS, DELTA_REL);
            check("gamma", i, gamma[i], ref.gamma(), GAMMA_ABS, GAMMA_REL);
            check("vega", i, vega[i], ref.vegaPerPoint(), VEGA_ABS, VEGA_REL);
            check("theta", i, theta[i], ref.thetaPerDay(), THETA_ABS, THETA_REL);
        }
    }

    @Test
    void negativeRateCancellationRatioBetweenHalfAndPointSixPassesExactMask() {
        // Explicit exact case with r < 0 and |total|/max(|decay|,|carry|) strictly in (0.50, 0.60)
        // plus deep cancellation near r = -0.13468192241689525.
        int n = 16;
        double[] spot = new double[n];
        double[] strike = new double[n];
        double[] rate = new double[n];
        double[] vol = new double[n];
        double[] years = new double[n];
        Arrays.fill(spot, 100.0);
        Arrays.fill(strike, 100.0);
        Arrays.fill(rate, -0.02);
        Arrays.fill(vol, 0.30);
        Arrays.fill(years, 1.0);

        // Sweep negative rates at w=0.151, s/k=exp(0.453) to hit exact (0.50, 0.60) cancellation band
        double t = 1.0, v = 0.151, k = 100.0, s = k * Math.exp(0.45);
        for (int i = 0; i < 8; i++) {
            spot[i] = s;
            strike[i] = k;
            rate[i] = -0.03 - i * 0.015;
            vol[i] = v;
            years[i] = t;
        }
        // Extreme exact cancellation row (theta near 0)
        spot[8] = 100.0;
        strike[8] = 100.0;
        rate[8] = -0.13468192241689525;
        vol[8] = 0.20;
        years[8] = 1.0;

        double[] delta = new double[n];
        double[] gamma = new double[n];
        double[] vega = new double[n];
        double[] theta = new double[n];
        VectorGreeks.calculateBatch(spot, strike, rate, vol, years, n, delta, gamma, vega, theta);

        for (int i = 0; i < n; i++) {
            GreeksResult ref = ScalarGreeks.calculate(
                    new OptionParameters(spot[i], strike[i], rate[i], vol[i], years[i]));
            check("delta", i, delta[i], ref.delta(), DELTA_ABS, DELTA_REL);
            check("gamma", i, gamma[i], ref.gamma(), GAMMA_ABS, GAMMA_REL);
            check("vega", i, vega[i], ref.vegaPerPoint(), VEGA_ABS, VEGA_REL);
            check("theta", i, theta[i], ref.thetaPerDay(), THETA_ABS, THETA_REL);
        }
        // Verify exact row 8 keeps valid non-NaN tiny value with matching sign
        assertFalse(Double.isNaN(theta[8]));
    }

    @Test
    void exhaustivePrimitivePeakErrorCornersRemainWithinTolerance() {
        // Construct an 8-row batch hitting the exhaustive float32 peak-error locations
        // discovered across 498,186,683 inputs:
        //   - M11[0,2] peak near a = 1.55748308 (1.803e-7)
        //   - M11[2,3] peak near a = 2.99861050 (3.227e-7)
        //   - log9 peak near z = 0.24988770 (maxAbs 1.042e-7, |log| ~= 0.5106)
        //   - exp peak near |x| = 5.19911528 (9.264e-8)
        //   - negative-rate Main cancellation near w = 0.13, |d| = 2.78 (cmin_ub = 0.6473 <= 0.65)
        double[] spot = new double[8];
        double[] strike = new double[8];
        double[] rate = new double[8];
        double[] vol = new double[8];
        double[] years = new double[8];

        double k = 100.0;
        double zPeak = 0.24988770;
        double sLogPeak = k * (1.0 + zPeak) / (1.0 - zPeak);
        double[] sRows = {
                k * Math.exp(1.55748308 * 0.5),
                k * Math.exp(2.99861050 * 0.5),
                sLogPeak,
                sLogPeak,
                k * Math.exp(0.10),
                k * Math.exp(-0.20),
                k * Math.exp(0.38),
                k * Math.exp(-0.35)
        };
        double[] rRows = {0.0, 0.0, 0.05, -0.05, 0.52, -0.10, -0.08, 0.02};
        double[] vRows = {0.50, 0.50, 0.25, 0.25, 1.00, 0.14, 0.13, 0.18};
        double[] tRows = {1.0, 1.0, 1.0, 1.0, 10.0, 1.0, 1.0, 1.0};
        for (int i = 0; i < 8; i++) {
            spot[i] = sRows[i];
            strike[i] = k;
            rate[i] = rRows[i];
            vol[i] = vRows[i];
            years[i] = tRows[i];
        }

        double[] delta = new double[8];
        double[] gamma = new double[8];
        double[] vega = new double[8];
        double[] theta = new double[8];
        VectorGreeks.calculateBatch(spot, strike, rate, vol, years, 8, delta, gamma, vega, theta);

        for (int i = 0; i < 8; i++) {
            GreeksResult ref = ScalarGreeks.calculate(
                    new OptionParameters(spot[i], strike[i], rate[i], vol[i], years[i]));
            check("delta", i, delta[i], ref.delta(), DELTA_ABS, DELTA_REL);
            check("gamma", i, gamma[i], ref.gamma(), GAMMA_ABS, GAMMA_REL);
            check("vega", i, vega[i], ref.vegaPerPoint(), VEGA_ABS, VEGA_REL);
            check("theta", i, theta[i], ref.thetaPerDay(), THETA_ABS, THETA_REL);
        }
    }

    private static void check(String name, int row, double got, double ref, double absTol, double relTol) {
        double tol = absTol + relTol * Math.abs(ref);
        double err = Math.abs(got - ref);
        assertEquals(Double.isNaN(ref), Double.isNaN(got), name + " NaN mismatch at row " + row);
        assertTrue(err <= tol, name + " row " + row + " err=" + err + " > tol=" + tol + " got=" + got + " ref=" + ref);
        if (ref != 0.0) {
            assertTrue(got != 0.0, name + " row " + row + " underflowed to zero");
            assertEquals(Math.signum(ref), Math.signum(got), name + " row " + row + " wrong sign");
        }
    }
}
