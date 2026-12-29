package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class GreekBlocksTest {
    private final double[][] x = new double[5][10];
    private final double[][] y = new double[4][10];

    GreekBlocksTest() {
        for (int i = 0; i < 10; i++) {
            row(i, 100 + i, 100, .03, .2, 1);
        }
        for (double[] column : y) {
            Arrays.fill(column, -999);
        }
    }

    private void row(int i, double s, double k, double r, double sigma, double t) {
        x[0][i] = s;
        x[1][i] = k;
        x[2][i] = r;
        x[3][i] = sigma;
        x[4][i] = t;
    }

    private int calculate() {
        return GreekBlocks.calculate(x[0], x[1], x[2], x[3], x[4], 1, y[0], y[1], y[2], y[3]);
    }

    private void verify(int expectedMask) {
        double[][] original = Arrays.stream(x).map(double[]::clone).toArray(double[][]::new);
        assertEquals(expectedMask, calculate());
        for (int j = 0; j < x.length; j++) {
            assertArrayEquals(original[j], x[j]);
        }
        double[] abs = {2e-7, 1e-10, 1e-8, 1e-9};
        double[] rel = {2e-6, 1e-5, 5e-6, 1e-5};
        for (int i = 1; i <= 8; i++) {
            var g = ScalarGreeks.calculate(new OptionParameters(x[0][i], x[1][i], x[2][i], x[3][i], x[4][i]));
            double[] reference = {g.delta(), g.gamma(), g.vegaPerPoint(), g.thetaPerDay()};
            for (int j = 0; j < y.length; j++) {
                if ((expectedMask & (1 << (i - 1))) == 0) {
                    assertEquals(Double.doubleToRawLongBits(reference[j]), Double.doubleToRawLongBits(y[j][i]));
                } else {
                    assertTrue(Double.isFinite(y[j][i]));
                    assertEquals(Math.signum(reference[j]), Math.signum(y[j][i]));
                    assertEquals(reference[j], y[j][i], abs[j] + rel[j] * Math.abs(reference[j]));
                }
            }
        }
        for (double[] column : y) {
            assertEquals(-999, column[0]);
            assertEquals(-999, column[9]);
        }
    }

    @Test
    void preservesEligibleNeighborsAndRecoversSignedZeroBoundaries() {
        row(1, 100, 100, .05, .2, -0.0);
        row(3, Math.nextDown(100.0), 100, 0, -0.0, 1);
        row(5, 100, 100, 0, -0.0, 1);
        row(8, Math.nextUp(100.0), 100, -.05, .2, 0);
        verify(0x6a);
        assertTrue(Double.isNaN(y[0][1]));
        assertTrue(Double.isNaN(y[1][5]));
        assertTrue(y[2][5] > 0);
        assertEquals(0, y[3][5]);
    }

    @Test
    void handlesAllScalarRecoveryAndExtremeRepresentableResults() {
        row(1, 1, 1, -38.25, 1, 1);
        row(2, 1e308, 1e308, 0, .2, 1);
        row(3, 1e-308, 1e-308, 0, 1, 1);
        row(4, 1, 1, 0, 1, Double.MIN_VALUE);
        row(5, 1, 1, 0, 1e-300, 1);
        row(6, Math.nextUp(1.0), 1, -0x1p-52, 1e-32, 1);
        row(7, 100, 100, 0, .2, 1e-20);
        row(8, 1, 1, -800, 0, 1);
        verify(0);
        assertTrue(y[0][1] > 0 && y[0][1] < Double.MIN_NORMAL);
        assertTrue(y[1][2] > 0 && y[1][2] < Double.MIN_NORMAL);
    }

    @Test
    void overwritesScratchValuesAfterLateThetaRejection() {
        row(2, 100, 100, -.13468192241689525, .2, 1);
        row(6, 100, 100, 0, .2, 1e-10);
        row(8, 40, 100, .05, .15, 1);
        verify(0xfd);
        assertTrue(y[3][2] < 0);
    }

    @Test
    void propagatesUnrepresentableResultsAndInvalidInputs() {
        row(7, 1, 1, 0, Double.MIN_VALUE, 1);
        assertThrows(ArithmeticException.class, this::calculate);
        row(7, 1, 1, 0, .2, 1);
        row(4, 1, 1, Double.NaN, .2, 1);
        assertThrows(IllegalArgumentException.class, this::calculate);
    }

    @Test
    void keepsOrdinaryOutputsDeterministicAndOrderedNearTheStrike() {
        row(1, Math.nextDown(100.0), 100, 0, .2, 1e-10);
        row(2, 100, 100, 0, .2, 1e-10);
        row(3, Math.nextUp(100.0), 100, 0, .2, 1e-10);
        row(4, 100, 100, -.02, .2, 1);
        verify(0xff);
        assertTrue(y[0][1] < y[0][2] && y[0][2] < y[0][3]);
        assertEquals(.5, y[0][4], 1e-15);
        double[][] first = Arrays.stream(y).map(double[]::clone).toArray(double[][]::new);
        assertEquals(0xff, calculate());
        for (int j = 0; j < y.length; j++) {
            assertArrayEquals(first[j], y[j]);
        }
    }

    @Test
    void keepsCentralCdfMonotoneAcrossZeroAndAdjacentFloats() {
        double[] d = new double[4], pdf = new double[4];
        for (int i = 0; i <= 4096; i++) {
            float x = i * (4f / 4096);
            float next = Math.min(4f, Math.nextUp(x));
            d[0] = -next;
            d[1] = -x;
            d[2] = x;
            d[3] = next;
            GreekFastPath.probability(d, pdf, 0);
            assertTrue(d[0] <= d[1] && d[1] <= d[2] && d[2] <= d[3]);
            assertEquals(1, d[0] + d[3], 2e-16);
        }
    }
}
