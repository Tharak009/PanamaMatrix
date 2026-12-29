package com.panamamatrix.ingestion;

import java.util.Objects;

import com.panamamatrix.OptionParameters;

/**
 * Immutable value representation of a validated market option tick.
 *
 * <p>Hot-path off-heap writers and readers should prefer primitive field methods on
 * {@link OffHeapTickStore} to avoid per-tick object allocations.
 *
 * @param sequenceId          nonnegative monotonic sequence identifier
 * @param spot                strictly positive finite underlying price
 * @param strike              strictly positive finite option strike price
 * @param rate                finite continuously compounded annual risk-free rate
 * @param volatility          nonnegative finite annualized volatility
 * @param timeToMaturityYears nonnegative finite time to maturity in years
 */
public record MarketTick(
        long sequenceId,
        double spot,
        double strike,
        double rate,
        double volatility,
        double timeToMaturityYears) {

    public MarketTick {
        OffHeapTickLayout.validateTickInputs(
                sequenceId, spot, strike, rate, volatility, timeToMaturityYears);
    }

    /**
     * Converts this tick's financial fields into a validated {@link OptionParameters} instance.
     */
    public OptionParameters toOptionParameters() {
        return new OptionParameters(spot, strike, rate, volatility, timeToMaturityYears);
    }

    /**
     * Creates a {@link MarketTick} from a sequence ID and {@link OptionParameters}.
     */
    public static MarketTick fromOptionParameters(long sequenceId, OptionParameters parameters) {
        Objects.requireNonNull(parameters, "parameters must not be null");
        return new MarketTick(
                sequenceId,
                parameters.currentStockPrice(),
                parameters.strikePrice(),
                parameters.annualRiskFreeRate(),
                parameters.annualVolatility(),
                parameters.timeToMaturityYears());
    }
}
