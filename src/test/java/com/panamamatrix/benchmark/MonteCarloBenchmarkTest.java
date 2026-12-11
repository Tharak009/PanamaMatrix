package com.panamamatrix.benchmark;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MonteCarloBenchmarkTest {
    @Test
    void acceptsTheOfficialDefaultsAndExplicitOverrides() {
        var defaults = MonteCarloBenchmark.parseArguments(new String[0]);
        assertEquals(List.of(1_000, 10_000, 100_000, 1_000_000), defaults.counts());
        assertEquals(42L, defaults.seed());
        assertEquals(3, defaults.warmup());
        assertEquals(5, defaults.measured());
        assertEquals(Path.of("reports"), defaults.outputDirectory());

        var custom = MonteCarloBenchmark.parseArguments(new String[]{
                "--counts=32,16", "--seed=-9", "--warmup=0", "--measured=2", "--output-dir=other reports"
        });
        assertEquals(List.of(32, 16), custom.counts());
        assertEquals(-9L, custom.seed());
        assertEquals(0, custom.warmup());
        assertEquals(2, custom.measured());
        assertEquals(Path.of("other reports"), custom.outputDirectory());
    }

    @ParameterizedTest
    @ValueSource(strings = {"--counts=0", "--counts=-4", "--counts=3,3", "--counts=3,", "--warmup=-1",
            "--measured=0", "--measured=-1", "--seed=invalid", "--output-dir=", "--missing=1"})
    void rejectsInvalidCommandLineOptions(String option) {
        assertThrows(IllegalArgumentException.class, () -> MonteCarloBenchmark.parseArguments(new String[]{option}));
    }

    @Test
    void rejectsInvalidLaterCountsBeforeMeasuringAnyWorkload() {
        var parameters = new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);
        var reads = new AtomicLong();
        assertThrows(IllegalArgumentException.class,
                () -> MonteCarloBenchmark.run(parameters, List.of(16, 0), 42L, 0, 1, reads::incrementAndGet));
        assertEquals(0L, reads.get());
    }

    @Test
    void preservesCountOrderAndAssociatesEachTimingWithItsSeededPremium() {
        var parameters = new OptionParameters(112.0, 96.0, 0.03, 0.28, 0.75);
        var clock = new AtomicLong();
        long seed = 891L;
        var results = MonteCarloBenchmark.run(parameters, List.of(32, 16), seed, 1, 2,
                () -> clock.getAndAdd(100));

        assertEquals(List.of(32, 16), results.stream().map(row -> row.timing().operationsPerTrial()).toList());
        assertNotEquals(results.get(0).estimatedCallPremium(), results.get(1).estimatedCallPremium());
        for (var row : results) {
            assertEquals(1, row.timing().warmupRounds());
            assertEquals(List.of(100L, 100L), row.timing().measuredTimesNanos());
            assertEquals(ScalarMonteCarloPricer.priceEuropeanCall(parameters, row.timing().operationsPerTrial(), seed),
                    row.estimatedCallPremium());
        }
        assertEquals(800L, clock.get());
    }
}
