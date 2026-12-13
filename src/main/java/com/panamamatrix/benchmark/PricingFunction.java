package com.panamamatrix.benchmark;

import com.panamamatrix.OptionParameters;

/**
 * A complete option-pricing implementation that can be supplied to a benchmark.
 *
 * <p>Implementations receive the same validated inputs from the comparison harness.
 * The simulation count is the number of paths to price, and the seed identifies the
 * random sequence when the implementation uses randomness.</p>
 */
@FunctionalInterface
public interface PricingFunction {

    /**
     * Prices an option using the supplied parameters, path count, and random seed.
     *
     * @param parameters validated financial inputs
     * @param simulationCount positive number of simulated paths
     * @param seed random seed for reproducible implementations
     * @return estimated option premium
     */
    double price(OptionParameters parameters, int simulationCount, long seed);
}
