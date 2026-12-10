package com.panamamatrix;

/**
 * Inputs to a European option pricing simulation.
 *
 * @param currentStockPrice current underlying stock price
 * @param strikePrice option strike price
 * @param annualRiskFreeRate annual continuously compounded risk-free rate, as a decimal
 * @param annualVolatility annualized volatility, as a decimal
 * @param timeToMaturityYears time to maturity in years
 */
public record OptionParameters(
        double currentStockPrice,
        double strikePrice,
        double annualRiskFreeRate,
        double annualVolatility,
        double timeToMaturityYears) {

    public OptionParameters {
        requireFinite("currentStockPrice", currentStockPrice);
        requireFinite("strikePrice", strikePrice);
        requireFinite("annualRiskFreeRate", annualRiskFreeRate);
        requireFinite("annualVolatility", annualVolatility);
        requireFinite("timeToMaturityYears", timeToMaturityYears);

        if (currentStockPrice <= 0.0) {
            throw new IllegalArgumentException("currentStockPrice must be positive");
        }
        if (strikePrice <= 0.0) {
            throw new IllegalArgumentException("strikePrice must be positive");
        }
        if (annualVolatility < 0.0) {
            throw new IllegalArgumentException("annualVolatility must be nonnegative");
        }
        if (timeToMaturityYears < 0.0) {
            throw new IllegalArgumentException("timeToMaturityYears must be nonnegative");
        }
    }

    private static void requireFinite(String name, double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
    }
}
