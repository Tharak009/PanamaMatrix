package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class VectorGreeksTest {
    private static final double[] ABS = {2e-7, 1e-10, 1e-8, 1e-9};
    private static final double[] REL = {2e-6, 1e-5, 5e-6, 1e-5};

    private static double[][] columns(int size) {
        double[][] c = new double[9][size];
        for (int i = 0; i < size; i++) {
            c[0][i] = 85 + i % 31;
            c[1][i] = 100;
            c[2][i] = .025;
            c[3][i] = .2;
            c[4][i] = 1;
        }
        for (int j = 5; j < 9; j++) {
            Arrays.fill(c[j], -999);
        }
        return c;
    }

    private static int calculate(double[][] c, int n) {
        return VectorGreeks.calculateBatch(c[0], c[1], c[2], c[3], c[4], n,
                c[5], c[6], c[7], c[8]);
    }

    private static void verify(double[][] c, int i, boolean scalar) {
        var g = ScalarGreeks.calculate(new OptionParameters(c[0][i], c[1][i], c[2][i], c[3][i], c[4][i]));
        double[] expected = {g.delta(), g.gamma(), g.vegaPerPoint(), g.thetaPerDay()};
        for (int j = 0; j < 4; j++) {
            double actual = c[j + 5][i];
            if (scalar) {
                assertEquals(Double.doubleToRawLongBits(expected[j]), Double.doubleToRawLongBits(actual));
            } else {
                assertEquals(Math.signum(expected[j]), Math.signum(actual));
                assertEquals(expected[j], actual, ABS[j] + REL[j] * Math.abs(expected[j]));
            }
        }
    }

    private static void untouched(double[][] c) {
        for (int j = 5; j < 9; j++) {
            if (c[j] != null) {
                for (double value : c[j]) {
                    assertEquals(-999, value);
                }
            }
        }
    }

    @Test
    void countsOnlyFullBlocksAndPreservesInactiveElements() {
        for (int n : new int[]{0, 1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 4096, 4097, 100000, 100003}) {
            double[][] c = columns(n + 1);
            for (int j = 0; j < 5; j++) {
                c[j][n] = Double.NaN;
            }
            assertEquals(n - n % 8, calculate(c, n));
            for (int i = 0; i < n; i++) {
                verify(c, i, i >= n - n % 8);
            }
            for (int j = 5; j < 9; j++) {
                assertEquals(-999, c[j][n]);
            }
        }
        assertEquals(0, calculate(columns(0), 0));
    }

    @Test
    void permitsSharedInputsAndReusesOutputsWithoutChangingInactiveBits() {
        double[][] c = columns(17);
        c[1] = c[0];
        c[4] = c[3];
        assertEquals(16, calculate(c, 17));
        double[][] first = Arrays.stream(c).map(double[]::clone).toArray(double[][]::new);
        assertEquals(8, calculate(c, 8));
        for (int j = 0; j < 9; j++) {
            assertArrayEquals(first[j], c[j]);
        }
    }

    @Test
    void rejectsEveryNullAndShortColumnBeforeWriting() {
        for (int j = 0; j < 9; j++) {
            double[][] c = columns(9);
            c[j] = null;
            assertThrows(NullPointerException.class, () -> calculate(c, 9));
            untouched(c);
            c[j] = Arrays.copyOf(columns(9)[j], 8);
            assertThrows(IllegalArgumentException.class, () -> calculate(c, 9));
            untouched(c);
        }
        double[][] c = columns(9);
        assertThrows(IllegalArgumentException.class, () -> calculate(c, -1));
        assertThrows(IllegalArgumentException.class, () -> calculate(c, Integer.MAX_VALUE));
        untouched(c);
    }

    @Test
    void rejectsEachOutputAliasEvenForEmptyRequests() {
        for (int j = 5; j < 9; j++) {
            for (int k = 0; k < j; k++) {
                double[][] c = columns(9);
                c[j] = c[k];
                double[][] original = Arrays.stream(c).map(double[]::clone).toArray(double[][]::new);
                assertThrows(IllegalArgumentException.class, () -> calculate(c, 9));
                assertThrows(IllegalArgumentException.class, () -> calculate(c, 0));
                for (int i = 0; i < 9; i++) {
                    assertArrayEquals(original[i], c[i]);
                }
            }
        }
    }

    @Test
    void validatesTheLastRowBeforeAnyCalculation() {
        for (int j = 0; j < 5; j++) {
            for (double invalid : new double[]{Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, -1}) {
                if (j == 2 && invalid == -1) {
                    continue;
                }
                double[][] c = columns(17);
                c[j][16] = invalid;
                assertThrows(IllegalArgumentException.class, () -> calculate(c, 17));
                untouched(c);
            }
        }
        double[][] c = columns(17);
        c[3][0] = Double.MIN_VALUE;
        c[0][16] = -0.0;
        assertThrows(IllegalArgumentException.class, () -> calculate(c, 17));
        untouched(c);
    }

    @Test
    void recoversBothExerciseKinksAndKeepsNeighboringLanes() {
        double[][] c = columns(17);
        c[0][1] = c[0][9] = 100;
        c[4][1] = -0.0;
        c[2][9] = c[3][9] = -0.0;
        c[0][14] = 40;
        c[2][14] = .05;
        c[3][14] = .15;
        assertEquals(14, calculate(c, 17));
        for (int i = 0; i < 17; i++) {
            verify(c, i, i == 1 || i == 9 || i == 16);
        }
        assertTrue(Double.isNaN(c[5][1]) && Double.isNaN(c[6][9]));
        Arrays.fill(c[4], 0);
        assertEquals(0, calculate(c, 17));
    }

    @Test
    void propagatesArithmeticFailureFromBlocksAndTails() {
        for (int i : new int[]{3, 16}) {
            double[][] c = columns(17);
            c[0][i] = 100;
            c[2][i] = 0;
            c[3][i] = Double.MIN_VALUE;
            assertThrows(ArithmeticException.class, () -> calculate(c, 17));
        }
    }
}
