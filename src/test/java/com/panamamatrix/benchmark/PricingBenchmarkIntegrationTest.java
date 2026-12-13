package com.panamamatrix.benchmark;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.LongStream;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingBenchmarkIntegrationTest {
    @Test
    void measuresTheRealPricerAndPassesTheSameSimulationCountAndSeedEveryRound() {
        var parameters = new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);
        int paths = 10_000;
        int warmupRounds = 3;
        int measuredRounds = 5;
        long seed = 42L;
        var pathCounts = new ArrayList<Integer>();
        var premiums = new ArrayList<Double>();
        var timestamps = LongStream.of(
                0L, 1_000_000L,
                2_000_000L, 4_000_000L,
                5_000_000L, 8_000_000L,
                9_000_000L, 13_000_000L,
                14_000_000L, 24_000_000L).iterator();

        BenchmarkResult result = ScalarBenchmark.run("Scalar Monte Carlo European Call",
                paths, warmupRounds, measuredRounds, count -> {
                    pathCounts.add(count);
                    double premium = ScalarMonteCarloPricer.priceEuropeanCall(parameters, count, seed);
                    premiums.add(premium);
                    return premium;
                }, timestamps::nextLong);

        double directPremium = ScalarMonteCarloPricer.priceEuropeanCall(parameters, paths, seed);
        int totalRounds = warmupRounds + measuredRounds;
        assertTrue(Double.isFinite(directPremium) && directPremium >= 0.0);
        assertEquals(Collections.nCopies(totalRounds, paths), pathCounts);
        assertEquals(Collections.nCopies(totalRounds, directPremium), premiums);
        assertEquals(paths, result.operationsPerTrial());
        assertEquals(warmupRounds, result.warmupRounds());
        assertEquals(measuredRounds, result.measuredRounds());
        assertEquals(List.of(1_000_000L, 2_000_000L, 3_000_000L, 4_000_000L, 10_000_000L),
                result.measuredTimesNanos());
        assertEquals(2_500_000.0, result.throughputOperationsPerSecond());
    }
}
