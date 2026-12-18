package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import java.util.Arrays;
import jdk.incubator.vector.FloatVector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VectorOperationsTest {
    private static final OptionParameters OPTION = new OptionParameters(100, 100, .05, .2, 1);

    @Test
    void rejectsInvalidFinancialCoefficientsAtDirectConstruction() {
        for (double spot : new double[]{0.0, -100, Double.POSITIVE_INFINITY, Double.NaN}) {
            var error = assertThrowsExactly(IllegalArgumentException.class,
                    () -> new VectorOperations.GbmCoefficients(spot, 100, 0, 0));
            assertEquals("Spot must be positive and finite", error.getMessage());
        }
        for (double strike : new double[]{0.0, -100, Double.POSITIVE_INFINITY, Double.NaN}) {
            var error = assertThrowsExactly(IllegalArgumentException.class,
                    () -> new VectorOperations.GbmCoefficients(100, strike, 0, 0));
            assertEquals("Strike must be positive and finite", error.getMessage());
        }
        var error = assertThrowsExactly(IllegalArgumentException.class,
                () -> new VectorOperations.GbmCoefficients(100, 100, 0, -.2));
        assertEquals("Diffusion scale must be nonnegative", error.getMessage());
    }

    @Test
    void rejectsUnsupportedFloatCoefficientsAtDirectConstruction() {
        for (double value : new double[]{Double.MIN_VALUE, Double.MAX_VALUE}) {
            assertFloatCoefficientRejection(value, 100, 0, 0);
            assertFloatCoefficientRejection(100, value, 0, 0);
        }
        for (double value : new double[]{Double.MIN_VALUE, Double.MAX_VALUE, Double.NaN,
                Double.POSITIVE_INFINITY}) {
            assertFloatCoefficientRejection(100, 100, value, 0);
            assertFloatCoefficientRejection(100, 100, 0, value);
        }
    }

    private static void assertFloatCoefficientRejection(double spot, double strike, double drift, double scale) {
        var error = assertThrowsExactly(VectorOperations.UnsupportedFloatPath.class,
                () -> new VectorOperations.GbmCoefficients(spot, strike, drift, scale));
        assertEquals("GBM coefficients outside the normal float range", error.getMessage());
    }

    @Test
    void directlyConstructedZeroScaleCoefficientsPriceBlocksAndTails() {
        var coefficients = new VectorOperations.GbmCoefficients(125, 100, 0, 0);
        float[] draws = {-4, -3, -2, -1, 0, 1, 2, 3, 4};
        assertEquals(225.0, VectorOperations.sumCallPayoffs(draws, draws.length, coefficients));
    }

    @Test
    void rejectsTerminalUnderflowAndOverflowWithNormalExponentials() {
        assertTerminalRangeRejection(Float.MIN_NORMAL, -1f);
        assertTerminalRangeRejection(Float.MAX_VALUE, 1f);
    }

    private static void assertTerminalRangeRejection(float spot, float offendingDraw) {
        var coefficients = new VectorOperations.GbmCoefficients(spot, 1, 0, 1);
        float exponential = (float) Math.exp(offendingDraw);
        assertTrue(Float.isFinite(exponential) && exponential >= Float.MIN_NORMAL);
        float terminal = spot * exponential;
        if (offendingDraw < 0) {
            assertTrue(terminal > 0.0f && terminal < Float.MIN_NORMAL);
        } else {
            assertEquals(Float.POSITIVE_INFINITY, terminal);
        }
        for (int index : new int[]{7, 8}) {
            float[] draws = new float[9];
            draws[index] = offendingDraw;
            var error = assertThrowsExactly(VectorOperations.UnsupportedFloatPath.class,
                    () -> VectorOperations.sumCallPayoffs(draws, draws.length, coefficients));
            assertEquals("Terminal price outside the normal float range at "
                    + (index == 7 ? "block 0" : "index 8"), error.getMessage());
        }
    }

    @Test
    void fusedPayoffSumMatchesStagedKernelsAcrossEveryTail() {
        float[] draws = new float[24];
        for (int i = 0; i < draws.length; i++) {
            draws[i] = (i - 8) * .25f;
        }
        var coefficients = VectorOperations.GbmCoefficients.from(OPTION);
        for (int n = 0; n <= 17; n++) {
            float[] prefix = Arrays.copyOf(draws, n);
            float[] prices = new float[n];
            VectorOperations.terminalPrices(OPTION, prefix, prices);
            VectorOperations.callPayoffs(OPTION, prices, prices);
            double sum = VectorOperations.sumCallPayoffs(draws, n, coefficients);
            // The staged kernel uses JDK EXP, whose last bits can differ from the fused kernel.
            assertEquals(VectorMathEngine.sumToDouble(prices), sum, n * 2e-5);
            double reference = 0.0;
            for (float draw : prefix) {
                reference += Math.max(100.0 * Math.exp(.03 + .2 * draw) - 100.0, 0.0);
            }
            assertEquals(reference, sum, n * 2e-5);
        }
        assertEquals(-2f, draws[0]);
    }

    @Test
    void deterministicExponentialsStayWithinTheReferenceErrorEnvelope() {
        float[] exponents = new float[8];
        double relativeBound = 6 * 0x1p-24;
        for (int index = 0; index < 200_000; index += exponents.length) {
            for (int lane = 0; lane < exponents.length; lane++) {
                exponents[lane] = (float) (-87.0 + 175.0 * (index + lane) / 199_999);
            }
            var result = VectorOperations.deterministicExp(
                    FloatVector.fromArray(FloatVector.SPECIES_256, exponents, 0));
            for (int lane = 0; lane < exponents.length; lane++) {
                double expected = StrictMath.exp(exponents[lane]);
                assertTrue(Float.isFinite(result.lane(lane))
                                && result.lane(lane) >= Float.MIN_NORMAL,
                        "fast exponential must remain finite and normal at " + exponents[lane]);
                assertEquals(expected, result.lane(lane), expected * relativeBound);
            }
        }
        float[] boundaries = {-103f, -88f, Math.nextDown(-87f), 0f, 88f, Math.nextUp(88f),
                89f, Float.NaN};
        var result = VectorOperations.deterministicExp(
                FloatVector.fromArray(FloatVector.SPECIES_256, boundaries, 0));
        for (int lane = 0; lane < boundaries.length; lane++) {
            assertEquals(Float.floatToIntBits((float) StrictMath.exp(boundaries[lane])),
                    Float.floatToIntBits(result.lane(lane)));
        }
    }

    @Test
    void fusedSumWidensBeforeAccumulatingAndIgnoresInactiveElements() {
        var p = new OptionParameters(0x1p126, 1, 0, 0, 0);
        var coefficients = VectorOperations.GbmCoefficients.from(p);
        float[] draws = new float[10];
        draws[9] = Float.NaN;
        assertEquals(9 * 0x1p126, VectorOperations.sumCallPayoffs(draws, 9, coefficients));
        assertThrows(IllegalArgumentException.class,
                () -> VectorOperations.sumCallPayoffs(draws, 10, coefficients));
        assertThrows(IndexOutOfBoundsException.class,
                () -> VectorOperations.sumCallPayoffs(draws, 11, coefficients));
    }

    @Test
    void payoffClampPreservesPositiveSubnormalsAndClearsLosses() {
        float min = Float.MIN_NORMAL;
        for (float spot : new float[]{min, Math.nextUp(min), 1f, Float.MAX_VALUE}) {
            for (float strike : new float[]{min, Math.nextUp(min), 1f, Float.MAX_VALUE}) {
                var c = new VectorOperations.GbmCoefficients(spot, strike, 0, 0);
                double expected = 9.0 * Math.max(spot - strike, 0f);
                assertEquals(Double.doubleToRawLongBits(expected),
                        Double.doubleToRawLongBits(VectorOperations.sumCallPayoffs(new float[9], 9, c)));
            }
        }
    }

    @Test
    void widensEachPayoffLaneOnceAndPreservesTheReductionOrder() {
        var c = new VectorOperations.GbmCoefficients(1, 1, 0, 1);
        float[] draws = {40, -1, 1, 2, 3, 4, 5, 6, 1, 39, -2, 3, 4, 5, 6, 7,
                2, 3, 4, 5, 6, 7, 8, 38, 1};
        double[] lanes = new double[8];
        for (int i = 0; i < 24; i += 8) {
            FloatVector exp = VectorOperations.deterministicExp(
                    FloatVector.fromArray(FloatVector.SPECIES_256, draws, i));
            for (int lane = 0; lane < 8; lane++) {
                lanes[lane] += Math.max(exp.lane(lane) - 1f, 0f);
            }
        }
        double expected = 0.0;
        for (int lane = 0; lane < 4; lane++) {
            expected += lanes[lane] + lanes[lane + 4];
        }
        expected += VectorOperations.referenceExp(draws[24]) - 1f;
        assertEquals(Double.doubleToRawLongBits(expected),
                Double.doubleToRawLongBits(VectorOperations.sumCallPayoffs(draws, draws.length, c)));
    }

    @Test
    void rejectsNonFiniteDrawsInExceptionalBlocksEvenAtZeroScale() {
        for (double scale : new double[]{0, .2}) {
            var c = new VectorOperations.GbmCoefficients(100, 100, .03, scale);
            for (float bad : new float[]{Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY}) {
                float[] draws = new float[16];
                draws[13] = bad;
                assertTrue(VectorOperations.sumCallPayoffs(draws, 8, c) > 0.0);
                assertThrows(IllegalArgumentException.class, () -> VectorOperations.sumCallPayoffs(draws, 16, c));
            }
        }
    }

    @Test
    void fusedSumRejectsSubnormalExponentialsInBlocksAndTails() {
        var p = new OptionParameters(1e38, 1, .5, 1, 1);
        var coefficients = VectorOperations.GbmCoefficients.from(p);
        for (int lane = 0; lane < 9; lane++) {
            float[] draws = new float[9];
            draws[lane] = -103;
            assertThrows(VectorOperations.UnsupportedFloatPath.class,
                    () -> VectorOperations.sumCallPayoffs(draws, draws.length, coefficients));
        }
    }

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
