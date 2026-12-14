package com.panamamatrix.benchmark;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingComparisonBenchmarkTest {
    private static final OptionParameters PARAMETERS = new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);

    @Test
    void acceptsTwoPricingFunctionsAndReturnsMeasuredResults() {
        var results = compare((parameters, count, seed) -> 10.0,
                (parameters, count, seed) -> 10.25, List.of(25), 0, 2, incrementingClock());

        var result = results.getFirst();
        assertEquals("scalar", result.reference().implementationName());
        assertEquals("candidate", result.candidate().implementationName());
        assertEquals(25, result.simulationCount());
        assertEquals(0, result.reference().benchmarkResult().warmupRounds());
        assertEquals(2, result.reference().benchmarkResult().measuredRounds());
        assertEquals(2, result.candidate().benchmarkResult().measuredRounds());
        assertTrue(result.reference().benchmarkResult().measuredTimesNanos().stream().allMatch(time -> time > 0));
        assertTrue(result.candidate().benchmarkResult().measuredTimesNanos().stream().allMatch(time -> time > 0));
        assertEquals(0.25, result.absolutePremiumDifference());
    }

    @Test
    void acceptsTheExistingScalarPricerAsAMethodReference() {
        PricingFunction scalar = ScalarMonteCarloPricer::priceEuropeanCall;
        double expectedPremium = scalar.price(PARAMETERS, 64, 42L);

        var result = PricingComparisonBenchmark.compare(
                PARAMETERS, "scalar reference", scalar, "scalar candidate", scalar,
                List.of(64), 42L, 0, 1, incrementingClock()).getFirst();

        assertEquals(expectedPremium, result.reference().estimatedPremium());
        assertEquals(expectedPremium, result.candidate().estimatedPremium());
        assertEquals(0.0, result.absolutePremiumDifference());
    }

    @Test
    void usesTheSameParametersSeedAndSimulationCountAndPreservesInputOrder() {
        var referenceCalls = new ArrayList<Invocation>();
        var candidateCalls = new ArrayList<Invocation>();
        List<Integer> counts = List.of(20, 5, 12);

        var results = PricingComparisonBenchmark.compare(
                PARAMETERS,
                "scalar",
                (parameters, count, seed) -> {
                    referenceCalls.add(new Invocation(parameters, count, seed));
                    return 8.0;
                },
                "optimized",
                (parameters, count, seed) -> {
                    candidateCalls.add(new Invocation(parameters, count, seed));
                    return 8.0;
                },
                counts,
                9876L,
                1,
                2,
                incrementingClock());

        assertEquals(counts, results.stream().map(PricingComparisonBenchmark.ComparisonResult::simulationCount).toList());
        for (int index = 0; index < counts.size(); index++) {
            int expectedCount = counts.get(index);
            assertTrue(referenceCalls.stream().filter(call -> call.simulationCount() == expectedCount)
                    .allMatch(call -> call.parameters() == PARAMETERS && call.seed() == 9876L));
            assertTrue(candidateCalls.stream().filter(call -> call.simulationCount() == expectedCount)
                    .allMatch(call -> call.parameters() == PARAMETERS && call.seed() == 9876L));
        }
        assertEquals(counts.size() * 4, referenceCalls.size()); // warm-up + two trials + untimed premium probe
        assertEquals(counts.size() * 4, candidateCalls.size());
    }

    @Test
    void alternatesExecutionOrderAndKeepsWarmupsOutOfTiming() {
        var events = new ArrayList<String>();
        var clockCalls = new AtomicInteger();
        var result = PricingComparisonBenchmark.compare(
                PARAMETERS,
                "A",
                (parameters, count, seed) -> {
                    events.add("A");
                    return 1.0;
                },
                "B",
                (parameters, count, seed) -> {
                    events.add("B");
                    return 1.0;
                },
                List.of(4),
                1L,
                1,
                2,
                () -> clockCalls.incrementAndGet() * 10L).getFirst();

        assertEquals(List.of("A", "B", "B", "A", "A", "B", "A", "B"), events);
        assertEquals(2, result.reference().benchmarkResult().measuredTimesNanos().size());
        assertEquals(2, result.candidate().benchmarkResult().measuredTimesNanos().size());
        assertFalse(result.reference().benchmarkResult().measuredTimesNanos().contains(0L));
        assertEquals(8, clockCalls.get()); // Two clock reads per measured invocation; no warm-up/probe timing.
    }

    @Test
    void calculatesSpeedupAndAbsolutePremiumDifferenceFromThePairedResults() {
        var timestamps = LongStream.of(
                0, 40, 100, 120,    // round 1: reference 40 ns, candidate 20 ns
                200, 230, 300, 360, // round 2: candidate 30 ns, reference 60 ns
                400, 450, 500, 525  // round 3: reference 50 ns, candidate 25 ns
        ).iterator();

        var result = PricingComparisonBenchmark.compare(
                PARAMETERS,
                "scalar",
                (parameters, count, seed) -> 10.0,
                "candidate",
                (parameters, count, seed) -> 9.75,
                List.of(10),
                42L,
                0,
                3,
                timestamps::nextLong).getFirst();

        assertEquals(List.of(40L, 60L, 50L), result.reference().benchmarkResult().measuredTimesNanos());
        assertEquals(List.of(20L, 30L, 25L), result.candidate().benchmarkResult().measuredTimesNanos());
        assertEquals(2.0, result.speedupRatio());
        assertEquals(2.0, result.medianSpeedupRatio());
        assertEquals(0.25, result.absolutePremiumDifference());
        assertFalse(timestamps.hasNext());
    }

    @Test
    void calculatesMedianSpeedupDistinctFromMeanSpeedupForOddAndEvenRounds() {
        // Odd rounds (3): reference [10, 20, 90] -> mean 40, median 20; candidate [5, 10, 15] -> mean 10, median 10
        var oddTimestamps = LongStream.of(
                0, 10, 100, 105,
                200, 210, 300, 320,
                400, 490, 500, 515
        ).iterator();
        var oddResult = PricingComparisonBenchmark.compare(
                PARAMETERS, "scalar", (p, n, s) -> 10.0, "candidate", (p, n, s) -> 10.0,
                List.of(10), 42L, 0, 3, oddTimestamps::nextLong).getFirst();

        assertEquals(4.0, oddResult.speedupRatio(), 1e-12);
        assertEquals(2.0, oddResult.medianSpeedupRatio(), 1e-12);

        // Even rounds (4): reference [10, 20, 40, 90] -> mean 40, median 30; candidate [5, 10, 10, 15] -> mean 10, median 10
        var evenTimestamps = LongStream.of(
                0, 10, 100, 105,
                200, 210, 300, 320,
                400, 440, 500, 510,
                600, 615, 700, 790
        ).iterator();
        var evenResult = PricingComparisonBenchmark.compare(
                PARAMETERS, "scalar", (p, n, s) -> 10.0, "candidate", (p, n, s) -> 10.0,
                List.of(10), 42L, 0, 4, evenTimestamps::nextLong).getFirst();

        assertEquals(4.0, evenResult.speedupRatio(), 1e-12);
        assertEquals(3.0, evenResult.medianSpeedupRatio(), 1e-12);
    }

    @Test
    void checksNumericalToleranceInclusivelyAndRejectsInvalidTolerances() {
        var exact = compare((p, n, s) -> 10.5, (p, n, s) -> 10.5,
                List.of(8), 0, 1, incrementingClock()).getFirst();
        assertTrue(exact.isWithinTolerance(0.0));
        assertTrue(exact.isWithinTolerance(1e-6));

        var differed = compare((p, n, s) -> 10.0, (p, n, s) -> 10.25,
                List.of(8), 0, 1, incrementingClock()).getFirst();
        assertTrue(differed.isWithinTolerance(0.25));
        assertTrue(differed.isWithinTolerance(0.5));
        assertFalse(differed.isWithinTolerance(0.249999));
        assertFalse(differed.isWithinTolerance(0.0));

        for (double invalid : new double[]{-0.0001, -1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> differed.isWithinTolerance(invalid));
        }
    }

    @Test
    void executesExpectedWarmupsMeasuredTrialsAndUntimedPremiumProbe() {
        var referenceCalls = new AtomicInteger();
        var candidateCalls = new AtomicInteger();
        var result = PricingComparisonBenchmark.compare(
                PARAMETERS,
                "scalar",
                (parameters, count, seed) -> (double) referenceCalls.incrementAndGet(),
                "candidate",
                (parameters, count, seed) -> (double) candidateCalls.incrementAndGet(),
                List.of(3),
                42L,
                3,
                5,
                incrementingClock()).getFirst();

        assertEquals(3, result.reference().benchmarkResult().warmupRounds());
        assertEquals(5, result.reference().benchmarkResult().measuredRounds());
        assertEquals(3, result.candidate().benchmarkResult().warmupRounds());
        assertEquals(5, result.candidate().benchmarkResult().measuredRounds());
        assertEquals(9, referenceCalls.get());
        assertEquals(9, candidateCalls.get());
    }

    @Test
    void rejectsNullArgumentsAndImplementationFunctions() {
        assertThrows(NullPointerException.class, () -> PricingComparisonBenchmark.compare(
                null, "scalar", (p, n, s) -> 1.0, "candidate", (p, n, s) -> 1.0,
                List.of(1), 0L, 0, 1));
        assertThrows(NullPointerException.class, () -> PricingComparisonBenchmark.compare(
                PARAMETERS, null, (p, n, s) -> 1.0, "candidate", (p, n, s) -> 1.0,
                List.of(1), 0L, 0, 1));
        assertThrows(NullPointerException.class, () -> PricingComparisonBenchmark.compare(
                PARAMETERS, "scalar", null, "candidate", (p, n, s) -> 1.0,
                List.of(1), 0L, 0, 1));
        assertThrows(NullPointerException.class, () -> PricingComparisonBenchmark.compare(
                PARAMETERS, "scalar", (p, n, s) -> 1.0, "candidate", null,
                List.of(1), 0L, 0, 1));
        assertThrows(NullPointerException.class, () -> PricingComparisonBenchmark.compare(
                PARAMETERS, "scalar", (p, n, s) -> 1.0, "candidate", (p, n, s) -> 1.0,
                null, 0L, 0, 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void rejectsBlankImplementationNames(String name) {
        assertThrows(IllegalArgumentException.class, () -> PricingComparisonBenchmark.compare(
                PARAMETERS, name, (p, n, s) -> 1.0, "candidate", (p, n, s) -> 1.0,
                List.of(1), 0L, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> PricingComparisonBenchmark.compare(
                PARAMETERS, "scalar", (p, n, s) -> 1.0, name, (p, n, s) -> 1.0,
                List.of(1), 0L, 0, 1));
    }

    @Test
    void rejectsEmptyNonPositiveNullAndDuplicateSimulationCounts() {
        assertThrows(IllegalArgumentException.class, () -> compare((p, n, s) -> 1, (p, n, s) -> 1,
                List.of(), 0, 1, incrementingClock()));
        assertThrows(IllegalArgumentException.class, () -> compare((p, n, s) -> 1, (p, n, s) -> 1,
                List.of(0), 0, 1, incrementingClock()));
        assertThrows(IllegalArgumentException.class, () -> compare((p, n, s) -> 1, (p, n, s) -> 1,
                List.of(-1), 0, 1, incrementingClock()));
        assertThrows(IllegalArgumentException.class, () -> compare((p, n, s) -> 1, (p, n, s) -> 1,
                List.of(2, 2), 0, 1, incrementingClock()));
        var countsWithNull = new ArrayList<Integer>();
        countsWithNull.add(1);
        countsWithNull.add(null);
        assertThrows(NullPointerException.class, () -> compare((p, n, s) -> 1, (p, n, s) -> 1,
                countsWithNull, 0, 1, incrementingClock()));
    }

    @Test
    void rejectsInvalidWarmupAndMeasuredRoundCounts() {
        assertThrows(IllegalArgumentException.class, () -> compare((p, n, s) -> 1, (p, n, s) -> 1,
                List.of(1), -1, 1, incrementingClock()));
        assertThrows(IllegalArgumentException.class, () -> compare((p, n, s) -> 1, (p, n, s) -> 1,
                List.of(1), 0, 0, incrementingClock()));
        assertThrows(IllegalArgumentException.class, () -> compare((p, n, s) -> 1, (p, n, s) -> 1,
                List.of(1), 0, -1, incrementingClock()));
    }

    @Test
    void propagatesTheOriginalPricingImplementationException() {
        var failure = new ArithmeticException("pricing failed");
        var thrown = assertThrows(ArithmeticException.class, () -> compare(
                (p, n, s) -> { throw failure; }, (p, n, s) -> 1.0,
                List.of(5), 0, 1, incrementingClock()));

        assertSame(failure, thrown);
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.01})
    void rejectsInvalidPremiumResults(double invalidPremium) {
        var thrown = assertThrows(IllegalStateException.class, () -> compare(
                (p, n, s) -> invalidPremium, (p, n, s) -> 1.0,
                List.of(5), 0, 1, incrementingClock()));

        assertTrue(thrown.getMessage().contains("finite, non-negative"));
    }

    @Test
    void rejectsAClockThatCannotMeasurePositiveDurations() {
        assertThrows(IllegalStateException.class, () -> compare(
                (p, n, s) -> 1.0, (p, n, s) -> 1.0,
                List.of(5), 0, 1, () -> 10L));
    }

    private static List<PricingComparisonBenchmark.ComparisonResult> compare(
            PricingFunction reference, PricingFunction candidate, List<Integer> counts,
            int warmups, int measured, java.util.function.LongSupplier clock) {
        return PricingComparisonBenchmark.compare(PARAMETERS, "scalar", reference,
                "candidate", candidate, counts, 42L, warmups, measured, clock);
    }

    private static java.util.function.LongSupplier incrementingClock() {
        var ticks = new AtomicInteger();
        return () -> ticks.incrementAndGet() * 10L;
    }

    private record Invocation(OptionParameters parameters, int simulationCount, long seed) {
    }
}
