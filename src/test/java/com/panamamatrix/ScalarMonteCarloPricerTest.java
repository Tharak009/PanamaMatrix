package com.panamamatrix;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScalarMonteCarloPricerTest {

    @Test
    void pricesCallAtExpiryFromIntrinsicValue() {
        assertEquals(15.0, price(125.0, 110.0, 0.0, 0.2, 0.0, 10, 1L));
        assertEquals(0.0, price(100.0, 110.0, 0.0, 0.2, 0.0, 10, 1L));
        assertEquals(0.0, price(110.0, 110.0, 0.0, 0.2, 0.0, 10, 1L));
    }

    @Test
    void discountsDeterministicZeroVolatilityPayoff() {
        double premium = price(100.0, 90.0, 0.05, 0.0, 1.0, 10, 42L);

        // Independent deterministic terminal value and discount calculation.
        double expected = (100.0 * Math.exp(0.05) - 90.0) * Math.exp(-0.05);
        assertEquals(14.38935179, premium, 1.0e-8);
        assertEquals(expected, premium, 1.0e-12);
    }

    @Test
    void millionPathEstimateIsNearBlackScholesReference() {
        double premium = price(100.0, 100.0, 0.05, 0.20, 1.0, 1_000_000, 42L);

        assertEquals(10.45058, premium, 0.10);
    }

    @Test
    void sameInputsAndSeedProduceSamePremium() {
        double first = price(100.0, 100.0, 0.05, 0.20, 1.0, 25_000, 42L);
        double second = price(100.0, 100.0, 0.05, 0.20, 1.0, 25_000, 42L);

        assertEquals(first, second);
    }

    @Test
    void rejectsNonpositiveSimulationCount() {
        OptionParameters parameters = new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);

        assertThrows(IllegalArgumentException.class,
                () -> ScalarMonteCarloPricer.priceEuropeanCall(parameters, 0, 42L));
        assertThrows(IllegalArgumentException.class,
                () -> ScalarMonteCarloPricer.priceEuropeanCall(parameters, -1, 42L));
    }

    @Test
    void recoversRepresentablePremiumWhenDiscountFactorUnderflows() {
        OptionParameters parameters = new OptionParameters(
                1.0e200,
                1.0e-200,
                746.0,
                Math.sqrt(1492.0),
                1.0);
        double expected = 3.0130105444238e-111;

        double actual = ScalarMonteCarloPricer.priceEuropeanCall(parameters, 1, 0L);

        assertTrue(actual > 0.0, "positive representable premium must not underflow to zero");
        assertEquals(expected, actual, expected * 1.0e-12);
    }

    private static double price(
            double stock,
            double strike,
            double rate,
            double volatility,
            double maturity,
            int simulations,
            long seed) {
        OptionParameters parameters = new OptionParameters(stock, strike, rate, volatility, maturity);
        return ScalarMonteCarloPricer.priceEuropeanCall(parameters, simulations, seed);
    }
}
