package com.panamamatrix.benchmark;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BenchmarkResultTest {
    @Test
    void calculatesMinimumMaximumMeanAndOddMedian() {
        var result = new BenchmarkResult("test", 25, 3, List.of(9L, 1L, 3L));

        assertEquals(1L, result.minNanos());
        assertEquals(9L, result.maxNanos());
        assertEquals(13.0 / 3.0, result.averageNanos());
        assertEquals(3.0, result.medianNanos());
        assertEquals(List.of(9L, 1L, 3L), result.measuredTimesNanos());
    }

    @Test
    void averagesTheTwoMiddleValuesForAnEvenNumberOfTrials() {
        var result = new BenchmarkResult("test", 25, 3, List.of(10L, 4L, 3L, 1L));

        assertEquals(3.5, result.medianNanos());
    }

    @Test
    void convertsAverageNanosecondsToMilliseconds() {
        var result = new BenchmarkResult("test", 25, 3, List.of(1_000_000L, 1_500_000L));

        assertEquals(1.25, result.averageMillis());
    }

    @Test
    void dividesTotalMeasuredOperationsByTotalMeasuredSeconds() {
        var result = new BenchmarkResult("test", 25, 3, List.of(100_000_000L, 400_000_000L));

        assertEquals(100.0, result.throughputOperationsPerSecond());
    }

    @Test
    void avoidsOverflowInTotalOperationsAndDurationCalculations() {
        var result = new BenchmarkResult("test", Integer.MAX_VALUE, 0, List.of(Long.MAX_VALUE, Long.MAX_VALUE));

        assertEquals((double) Long.MAX_VALUE, result.averageNanos());
        assertEquals((double) Long.MAX_VALUE, result.medianNanos());
        double expectedThroughput = Integer.MAX_VALUE / (Long.MAX_VALUE / 1_000_000_000.0);
        assertEquals(expectedThroughput, result.throughputOperationsPerSecond());
    }

    @Test
    void rejectsEmptyTimings() {
        assertThrows(IllegalArgumentException.class, () -> new BenchmarkResult("test", 1, 0, List.of()));
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L})
    void rejectsNonPositiveTimings(long elapsedNanos) {
        assertThrows(IllegalArgumentException.class,
                () -> new BenchmarkResult("test", 1, 0, List.of(10L, elapsedNanos)));
    }

    @Test
    void rejectsNullTimingListAndEntries() {
        assertThrows(NullPointerException.class, () -> new BenchmarkResult("test", 1, 0, null));
        assertThrows(NullPointerException.class,
                () -> new BenchmarkResult("test", 1, 0, Arrays.asList(10L, null)));
    }

    @Test
    void rejectsInvalidBenchmarkMetadata() {
        var timings = List.of(1L);

        assertThrows(NullPointerException.class, () -> new BenchmarkResult(null, 1, 0, timings));
        assertThrows(IllegalArgumentException.class, () -> new BenchmarkResult("  ", 1, 0, timings));
        assertThrows(IllegalArgumentException.class, () -> new BenchmarkResult("test", 0, 0, timings));
        assertThrows(IllegalArgumentException.class, () -> new BenchmarkResult("test", 1, -1, timings));
    }

    @Test
    void keepsAnImmutableSnapshotOfTheTimings() {
        var input = new ArrayList<>(List.of(20L, 10L));
        var result = new BenchmarkResult("test", 25, 3, input);

        input.set(0, 99L);
        input.clear();

        assertEquals(List.of(20L, 10L), result.measuredTimesNanos());
        assertThrows(UnsupportedOperationException.class, () -> result.measuredTimesNanos().set(0, 99L));
    }
}
