package com.panamamatrix;

import java.util.Objects;
import java.util.Random;

/** Generates scalar risk-neutral geometric Brownian motion terminal stock prices. */
public final class ScalarMonteCarloPricer {

    private ScalarMonteCarloPricer() {
    }

    /**
     * Simulates stock prices at maturity using the risk-neutral GBM formula.
     *
     * @param parameters validated option and underlying parameters
     * @param simulationCount number of simulated paths; must be positive
     * @param seed seed for the reproducible Gaussian random sequence
     * @return one simulated maturity price for each path
     */
    public static double[] simulateTerminalPrices(
            OptionParameters parameters,
            int simulationCount,
            long seed) {
        Objects.requireNonNull(parameters, "parameters must not be null");
        if (simulationCount <= 0) {
            throw new IllegalArgumentException("simulationCount must be positive");
        }

        double initialPrice = parameters.currentStockPrice();
        double volatility = parameters.annualVolatility();
        double maturityYears = parameters.timeToMaturityYears();
        double drift = (parameters.annualRiskFreeRate() - volatility * volatility / 2.0)
                * maturityYears;
        double diffusionScale = volatility * Math.sqrt(maturityYears);

        double[] terminalPrices = new double[simulationCount];
        Random random = new Random(seed);
        for (int i = 0; i < simulationCount; i++) {
            double gaussianDraw = random.nextGaussian();
            // At expiry there is no time for drift or diffusion to act. Handle this
            // explicitly so extreme but finite rates/volatilities cannot create 0*∞.
            double exponent = maturityYears == 0.0
                    ? 0.0
                    : drift + diffusionScale * gaussianDraw;
            if (!Double.isFinite(exponent)) {
                throw new ArithmeticException("Non-finite simulated stock price at simulation index "
                        + i + ": exponent is " + exponent);
            }

            double terminalPrice = initialPrice * Math.exp(exponent);
            if (!Double.isFinite(terminalPrice) || terminalPrice <= 0.0) {
                throw new ArithmeticException("Non-finite or unrepresentable simulated stock price at "
                        + "simulation index " + i + ": " + terminalPrice);
            }
            terminalPrices[i] = terminalPrice;
        }
        return terminalPrices;
    }

    /**
     * Estimates today's premium for a European call under the risk-neutral measure.
     *
     * @param parameters validated option and underlying parameters
     * @param simulationCount number of simulated paths; must be positive
     * @param seed seed for the reproducible Gaussian random sequence
     * @return discounted average call payoff
     * @throws IllegalArgumentException if parameters are null or simulationCount is not positive
     * @throws ArithmeticException if discounting or the resulting premium is non-finite
     */
    public static double priceEuropeanCall(
            OptionParameters parameters,
            int simulationCount,
            long seed) {
        double[] terminalPrices = simulateTerminalPrices(parameters, simulationCount, seed);
        double strikePrice = parameters.strikePrice();

        // An online mean avoids overflowing a sum when many valid finite payoffs are large.
        double averagePayoff = 0.0;
        for (int i = 0; i < terminalPrices.length; i++) {
            double payoff = Math.max(terminalPrices[i] - strikePrice, 0.0);
            averagePayoff += (payoff - averagePayoff) / (i + 1.0);
            if (!Double.isFinite(averagePayoff)) {
                throw new ArithmeticException("Non-finite average call payoff after simulation index " + i);
            }
        }

        if (averagePayoff == 0.0) {
            return 0.0;
        }

        double discountExponent = -parameters.annualRiskFreeRate() * parameters.timeToMaturityYears();
        if (!Double.isFinite(discountExponent)) {
            throw new ArithmeticException("Non-finite discount exponent: " + discountExponent);
        }
        double discountFactor = Math.exp(discountExponent);
        double premium;
        if (Double.isFinite(discountFactor) && discountFactor >= Double.MIN_NORMAL) {
            // Keep the normal discounting path unchanged for ordinary inputs.
            premium = averagePayoff * discountFactor;
        } else {
            // A subnormal, zero, or infinite factor may lose information even when
            // the combined discounted payoff is representable.
            premium = Math.exp(Math.log(averagePayoff) + discountExponent);
        }

        if (!Double.isFinite(premium)) {
            throw new ArithmeticException("European call premium overflowed: " + premium);
        }
        if (premium == 0.0) {
            throw new ArithmeticException("Positive European call premium underflowed to zero");
        }
        return premium;
    }
}
