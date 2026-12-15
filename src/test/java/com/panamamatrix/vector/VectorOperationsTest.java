package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VectorOperationsTest {
    private static final OptionParameters OPTION = new OptionParameters(100, 100, .05, .2, 1);

    @Test
    void comparesEachStageWithIndependentDoubleFormula() {
        for (int n = 0; n <= 17; n++) {
            float[] draws = new float[n];
            for (int i = 0; i < n; i++) draws[i] = (i - 8) * .25f;
            float[] original = draws.clone();
            float[] out = new float[n];
            VectorOperations.gbmExponents(OPTION, draws, out);
            for (int i = 0; i < n; i++) {
                assertEquals(.03 + .2 * draws[i], out[i], 4e-8);
            }
            VectorOperations.terminalPrices(OPTION, draws, out);
            assertArrayEquals(original, draws);
            float[] alias = draws.clone();
            VectorOperations.terminalPrices(OPTION, alias, alias);
            assertArrayEquals(out, alias);
            for (int i = 0; i < n; i++) {
                double stock = 100 * Math.exp(.03 + .2 * draws[i]);
                assertEquals(stock, out[i], 3 * Math.ulp((float) stock));
            }
            VectorOperations.callPayoffs(OPTION, out, out);
            for (int i = 0; i < n; i++) {
                assertEquals(Math.max(100 * Math.exp(.03 + .2 * draws[i]) - 100, 0), out[i], 5e-5);
            }
            VectorOperations.gbmExponents(OPTION, draws, draws);
            for (int i = 0; i < n; i++) assertEquals(.03 + .2 * original[i], draws[i], 4e-8);
        }
    }

    @Test
    void handlesExpiryAndZeroVolatility() {
        float[] draws = new float[9];
        Arrays.fill(draws, -3);
        float[] out = new float[9];
        VectorOperations.terminalPrices(new OptionParameters(125, 110, Double.MAX_VALUE,
                Double.MAX_VALUE, 0), draws, out);
        for (float stock : out) assertEquals(125f, stock);
        VectorOperations.terminalPrices(new OptionParameters(125, 110, -.1, 0, 2), draws, out);
        for (float stock : out) assertEquals(125 * Math.exp(-.2), stock, 2e-5);
    }

    @Test
    void documentsFloatStrikeRounding() {
        float[] prices = {99, 100, Math.nextUp(100f)};
        OptionParameters p = new OptionParameters(100, Math.nextDown(100.0), 0, 0, 1);
        VectorOperations.callPayoffs(p, prices, prices);
        assertArrayEquals(new float[]{0, 0, Math.ulp(100f)}, prices);
    }

    @Test
    void rejectsBadBuffersAndNonFinitePathData() {
        float[] out = new float[9];
        assertThrows(NullPointerException.class, () -> VectorOperations.gbmExponents(null, out, out));
        assertThrows(NullPointerException.class, () -> VectorOperations.terminalPrices(OPTION, null, out));
        assertThrows(NullPointerException.class, () -> VectorOperations.callPayoffs(OPTION, out, null));
        assertThrows(IllegalArgumentException.class, () -> VectorOperations.callPayoffs(OPTION, out, new float[8]));
        for (int index : new int[]{0, 8}) {
            float[] input = new float[9];
            Arrays.fill(input, 1);
            input[index] = Float.NaN;
            assertThrows(IllegalArgumentException.class, () -> VectorOperations.gbmExponents(OPTION, input, out));
            for (float invalid : new float[]{0, -1, Float.POSITIVE_INFINITY, Float.NaN}) {
                input[index] = invalid;
                assertThrows(IllegalArgumentException.class, () -> VectorOperations.callPayoffs(OPTION, input, out));
            }
        }
    }

    @Test
    void rejectsSubnormalExponentialsForDeterministicPrices() {
        var p = new OptionParameters(1e38, 1, -103, 0, 1);
        double reference = p.currentStockPrice() * Math.exp(-103);
        float previousTailPrice = (float) Math.exp(-103) * (float) p.currentStockPrice();
        assertEquals(1.85211677e-7, reference, 1e-15);
        assertEquals(1.40129842e-7, previousTailPrice, 1e-15);
        assertTrue(Math.abs(previousTailPrice - reference) / reference > 0.24);

        for (int n : new int[]{1, 8, 9}) {
            float[] out = new float[n];
            Arrays.fill(out, -1f);
            float[] unchanged = out.clone();
            ArithmeticException error = assertThrows(ArithmeticException.class,
                    () -> VectorOperations.terminalPrices(p, new float[n], out));
            assertEquals("Subnormal GBM exponential at " + (n == 1 ? "index 0" : "block 0"),
                    error.getMessage());
            assertArrayEquals(unchanged, out);
        }
    }

    @Test
    void rejectsOneSubnormalLaneOrTailAfterValidPrices() {
        var p = new OptionParameters(1e38, 1, 0.5, 1, 1);
        float[] draws = new float[9];
        float[] out = new float[9];
        Arrays.fill(draws, -87f);
        VectorOperations.terminalPrices(p, draws, out);
        double reference = p.currentStockPrice() * Math.exp(-87);
        for (float price : out) {
            assertEquals(reference, price, 3 * Math.ulp((float) reference));
        }
        float[] expected = out.clone();

        for (int index = 0; index < draws.length; index++) {
            Arrays.fill(out, -1f);
            draws[index] = -103f;
            ArithmeticException error = assertThrows(ArithmeticException.class,
                    () -> VectorOperations.terminalPrices(p, draws, out));
            assertEquals("Subnormal GBM exponential at " + (index < 8 ? "block 0" : "index 8"),
                    error.getMessage());
            for (int i = 0; i < out.length; i++) {
                assertEquals(index == 8 && i < 8 ? expected[i] : -1f, out[i]);
            }
            draws[index] = -87f;
        }
    }

    @Test
    void rejectsStrikesOutsideFloatRange() {
        for (double strike : new double[]{Double.MIN_VALUE, Double.MAX_VALUE}) {
            var p = new OptionParameters(100, strike, 0, 0, 1);
            ArithmeticException error = assertThrows(ArithmeticException.class,
                    () -> VectorOperations.callPayoffs(p, new float[]{100f}, new float[1]));
            assertEquals("strike outside float domain", error.getMessage());
        }
    }

    @Test
    void rejectsUnsupportedFinancialRange() {
        for (int n : new int[]{1, 8}) {
            float[] draws = new float[n];
            float[] out = new float[n];
            for (double spot : new double[]{Double.MIN_VALUE, Double.MAX_VALUE}) {
                var p = new OptionParameters(spot, 1, 0, 0, 1);
                assertThrows(ArithmeticException.class, () -> VectorOperations.terminalPrices(p, draws, out));
            }
            for (double rate : new double[]{100, -200, Double.MIN_VALUE, Double.MAX_VALUE}) {
                var p = new OptionParameters(1, 1, rate, 0, 1);
                assertThrows(ArithmeticException.class, () -> VectorOperations.terminalPrices(p, draws, out));
            }
            for (double[] pair : new double[][]{{Float.MAX_VALUE, 1}, {Float.MIN_VALUE, -2}}) {
                var p = new OptionParameters(pair[0], 1, pair[1], 0, 1);
                assertThrows(ArithmeticException.class, () -> VectorOperations.terminalPrices(p, draws, out));
            }
        }
    }
}
