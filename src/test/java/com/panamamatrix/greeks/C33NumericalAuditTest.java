package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class C33NumericalAuditTest {
    private static final double[] ABS = {2e-7, 1e-10, 1e-8, 1e-9};
    private static final double[] REL = {2e-6, 1e-5, 5e-6, 1e-5};

    @Test
    void validationCompletesBeforeAnyOutputMutation() {
        int n = 64;
        double[] s = new double[n], k = new double[n], r = new double[n], v = new double[n], t = new double[n];
        double[] d = new double[n], g = new double[n], vg = new double[n], th = new double[n];
        Arrays.fill(s, 100.0); Arrays.fill(k, 100.0); Arrays.fill(r, 0.05); Arrays.fill(v, 0.2); Arrays.fill(t, 1.0);
        Arrays.fill(d, -999.0); Arrays.fill(g, -999.0); Arrays.fill(vg, -999.0); Arrays.fill(th, -999.0);
        s[n - 1] = Double.NaN;
        assertThrows(IllegalArgumentException.class, () -> VectorGreeks.calculateBatch(s, k, r, v, t, n, d, g, vg, th));
        for (int i = 0; i < n; i++) {
            assertEquals(-999.0, d[i]); assertEquals(-999.0, g[i]);
            assertEquals(-999.0, vg[i]); assertEquals(-999.0, th[i]);
        }
    }

    @Test
    void singleReduceLanesAndNegativeZeroAndCornersMatchReference() {
        double[][] rows = {
            {100.0, 100.0, -0.0, 0.2, 1.0},
            {100.0, 100.0, -0.03, 0.2, 1.0},
            {100.0, 100.0, -0.05, 1.6, 1.0},      // r<0, w>1.5
            {128.0, 100.0, -0.05, 0.06, 0.5},     // r<0, |d|>2.8
            {100.0, 100.0, 0.0, 0.0, 1.0},
            {100.0, 100.0, 0.05, 0.2, 0.0},
            {100.0, 100.0, 0.05, 0.2, 1e-12},
            {Math.nextUp(100.0), 100.0, 0.02, 0.2, 1e-12},
            {100.0 * (1.0 + 1e-4), 100.0, 0.02, 0.2, 1e-4},   // fastLog1p +1e-4 boundary (well-conditioned gamma)
            {100.0 * (1.0 - 1e-4), 100.0, -0.02, 0.2, 1e-4},  // fastLog1p -1e-4 boundary
            {100.0 * (1.0 + Math.nextUp(1e-4)), 100.0, 0.02, 0.2, 1e-4},
            {100.0, 100.0, -0.13468192241689525, 0.2, 1.0},
            {100.0, 100.0, -1e-101, 0.2, 1.0},    // K4 sub-1e-100 rate screen
            {100.0, 100.0, 1e-100, 0.2, 1.0},
        };
        // Subnormal vol throws ArithmeticException (matching ScalarGreeks); subnormal t returns exact ScalarGreeks parity.
        assertThrows(ArithmeticException.class, () -> VectorGreeks.calculateBatch(
                new double[]{100.0}, new double[]{100.0}, new double[]{0.05},
                new double[]{Double.MIN_VALUE}, new double[]{1.0}, 1,
                new double[1], new double[1], new double[1], new double[1]));
        double[] d1 = new double[1], g1 = new double[1], vg1 = new double[1], th1 = new double[1];
        VectorGreeks.calculateBatch(new double[]{100.0}, new double[]{100.0}, new double[]{0.05},
                new double[]{0.2}, new double[]{Double.MIN_VALUE}, 1, d1, g1, vg1, th1);
        GreeksResult tMinRef = ScalarGreeks.calculate(new OptionParameters(100.0, 100.0, 0.05, 0.2, Double.MIN_VALUE));
        assertEquals(tMinRef.delta(), d1[0], 0.0);
        assertEquals(tMinRef.gamma(), g1[0], 0.0);
        assertEquals(tMinRef.vegaPerPoint(), vg1[0], 0.0);
        assertEquals(tMinRef.thetaPerDay(), th1[0], 0.0);
        int n = rows.length;
        double[] s = new double[n], k = new double[n], r = new double[n], v = new double[n], t = new double[n];
        double[] d = new double[n], g = new double[n], vg = new double[n], th = new double[n];
        for (int i = 0; i < n; i++) {
            s[i] = rows[i][0]; k[i] = rows[i][1]; r[i] = rows[i][2]; v[i] = rows[i][3]; t[i] = rows[i][4];
        }
        VectorGreeks.calculateBatch(s, k, r, v, t, n, d, g, vg, th);
        for (int i = 0; i < n; i++) {
            GreeksResult ref = ScalarGreeks.calculate(new OptionParameters(s[i], k[i], r[i], v[i], t[i]));
            double[] rv = {ref.delta(), ref.gamma(), ref.vegaPerPoint(), ref.thetaPerDay()};
            double[] gv = {d[i], g[i], vg[i], th[i]};
            for (int c = 0; c < 4; c++) {
                if (Double.isNaN(rv[c])) { assertTrue(Double.isNaN(gv[c])); continue; }
                double tol = ABS[c] + REL[c] * Math.abs(rv[c]);
                assertEquals(rv[c], gv[c], tol, "row=" + i + " c=" + c);
            }
        }
    }

    @Test
    void inactiveRegionsAndTailsPreservedAndAliasesRejected() {
        int cap = 70;
        double[] s = new double[cap], k = new double[cap], r = new double[cap], v = new double[cap], t = new double[cap];
        double[] d = new double[cap], g = new double[cap], vg = new double[cap], th = new double[cap];
        Arrays.fill(s, 100.0); Arrays.fill(k, 100.0); Arrays.fill(r, 0.05); Arrays.fill(v, 0.25); Arrays.fill(t, 1.0);
        for (int len : new int[]{1, 7, 8, 9, 15, 16, 17, 63, 64, 65}) {
            Arrays.fill(d, 123.456); Arrays.fill(g, 123.456); Arrays.fill(vg, 123.456); Arrays.fill(th, 123.456);
            VectorGreeks.calculateBatch(s, k, r, v, t, len, d, g, vg, th);
            for (int i = len; i < cap; i++) {
                assertEquals(123.456, d[i]); assertEquals(123.456, g[i]);
                assertEquals(123.456, vg[i]); assertEquals(123.456, th[i]);
            }
        }
        assertThrows(IllegalArgumentException.class, () -> VectorGreeks.calculateBatch(s, k, r, v, t, 8, s, g, vg, th));
        assertThrows(IllegalArgumentException.class, () -> VectorGreeks.calculateBatch(s, k, r, v, t, 8, d, d, vg, th));
    }
}
