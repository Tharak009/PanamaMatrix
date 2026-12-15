package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VectorMonteCarloPricerTest {
    private static final OptionParameters STANDARD = new OptionParameters(100, 100, .05, .2, 1);
    private static final int BATCH = VectorMonteCarloPricer.BATCH_CAPACITY;

    @Test
    void validatesInputsLikeScalarPricer() {
        assertThrows(NullPointerException.class, () -> price(null, 1, 42));
        for (int count : new int[]{0, -1}) {
            assertThrows(IllegalArgumentException.class, () -> price(STANDARD, count, 42));
        }
    }

    @Test
    void supportedRequestsUseSimdAndPreserveSeededDrawOrder() {
        for (int count : new int[]{1, 7, 8, 9, 15, 16, 17, BATCH - 1, BATCH, BATCH + 1,
                100_003}) {
            double vector = VectorMonteCarloPricer.tryVectorPrice(STANDARD, count, 42);
            assertTrue(Double.isFinite(vector), "expected SIMD for count " + count);
            assertEquals(vector, price(STANDARD, count, 42));
            assertEquals(vector, price(STANDARD, count, 42));
            double expected = reference(STANDARD, count, 42);
            assertEquals(expected, vector, expected * 1e-5, "count " + count);
        }
        assertNotEquals(price(STANDARD, 17, 42), price(STANDARD, 17, 43));
    }

    @Test
    void pricesMoneynessAndDiscountsPositiveAndNegativeRates() {
        for (double rate : new double[]{-.05, .05}) {
            for (double strike : new double[]{80, 100, 120}) {
                for (double volatility : new double[]{.2, .35}) {
                    var parameters = new OptionParameters(100, strike, rate, volatility, 1.5);
                    double expected = reference(parameters, 10_003, 77);
                    double vector = VectorMonteCarloPricer.tryVectorPrice(parameters, 10_003, 77);
                    // A small out-of-the-money premium may exceed the float error budget.
                    if (strike <= 100) {
                        assertTrue(Double.isFinite(vector), "expected SIMD for rate " + rate
                                + ", strike " + strike + ", volatility " + volatility);
                    }
                    assertEquals(expected, price(parameters, 10_003, 77), expected * 1e-5);
                }
            }
        }
        var deepOut = new OptionParameters(100, 10_000, .05, .2, 1);
        assertEquals(0.0, VectorMonteCarloPricer.tryVectorPrice(deepOut, 17, 42));
    }

    @Test
    void preservesDeterministicExpiryAndZeroVolatilityPrices() {
        for (double strike : new double[]{90, 100, 110}) {
            var expiry = new OptionParameters(100, strike, Double.MAX_VALUE, Double.MAX_VALUE, 0);
            assertEquals(Math.max(100 - strike, 0), price(expiry, BATCH + 1, 12));
            for (double rate : new double[]{-.05, .05}) {
                var deterministic = new OptionParameters(100, strike, rate, 0, 2);
                double expected = Math.max(100 * Math.exp(2 * rate) - strike, 0) * Math.exp(-2 * rate);
                assertEquals(expected, price(deterministic, 17, 42));
                assertEquals(expected, price(deterministic, BATCH + 1, 43));
            }
        }
    }

    @Test
    void replaysOriginalScalarRequestForUnsupportedRangesAndDiscounting() {
        var largeSpot = new OptionParameters(1e40, 1e40, .05, .2, 1);
        var tinyStrike = new OptionParameters(100, Double.MIN_VALUE, .05, .2, 1);
        var subnormalExp = new OptionParameters(1e38, 1e-9, -103, .05, 1);
        var overflowExp = new OptionParameters(1e-30, 1, 100, .05, 1);
        var zeroExp = new OptionParameters(1e38, 1e-90, -200, .05, 1);
        var extremeDiscount = new OptionParameters(1e200, 1e-200, 746, Math.sqrt(1492), 1);
        for (var p : new OptionParameters[]{largeSpot, tinyStrike, subnormalExp, overflowExp, zeroExp}) {
            assertTrue(Double.isNaN(VectorMonteCarloPricer.tryVectorPrice(p, 9, 42)));
            assertEquals(ScalarMonteCarloPricer.priceEuropeanCall(p, 9, 42), price(p, 9, 42));
        }
        assertEquals(3.0130105444238e-111, price(extremeDiscount, 1, 0), 4e-123);
        var discountOnly = new OptionParameters(100, 90, 746, Math.sqrt(1492), 1);
        assertTrue(Double.isNaN(VectorMonteCarloPricer.tryVectorPrice(discountOnly, 1, 0)));
        assertEquals(ScalarMonteCarloPricer.priceEuropeanCall(discountOnly, 1, 0), price(discountOnly, 1, 0));
        var invalidTerminal = new OptionParameters(100, 100, 0, Double.MAX_VALUE, 1);
        assertThrows(ArithmeticException.class, () -> price(invalidTerminal, 9, 42));
    }

    @Test
    void replaysWhenFloatRoundingCouldEraseASmallPositivePayoff() {
        long seed = 42;
        var nearStrike = new OptionParameters(100, Math.nextDown(100.0), 0, 1e-18, 1);
        double referencePrice = ScalarMonteCarloPricer.priceEuropeanCall(nearStrike, 1, seed);
        assertTrue(referencePrice > 0.0);
        assertTrue(Double.isNaN(VectorMonteCarloPricer.tryVectorPrice(nearStrike, 1, seed)));
        assertEquals(referencePrice, price(nearStrike, 1, seed));
    }

    private static double price(OptionParameters p, int count, long seed) {
        return VectorMonteCarloPricer.priceEuropeanCall(p, count, seed);
    }

    private static double reference(OptionParameters p, int count, long seed) {
        var random = new Random(seed);
        double sigma = p.annualVolatility();
        double time = p.timeToMaturityYears();
        double sum = 0;
        for (int i = 0; i < count; i++) {
            double exponent = (p.annualRiskFreeRate() - sigma * sigma / 2) * time
                    + (sigma * Math.sqrt(time)) * random.nextGaussian();
            sum += Math.max(p.currentStockPrice() * Math.exp(exponent) - p.strikePrice(), 0);
        }
        return (sum / count) * Math.exp(-p.annualRiskFreeRate() * time);
    }
}
