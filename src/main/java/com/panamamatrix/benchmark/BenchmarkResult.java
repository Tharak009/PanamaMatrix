package com.panamamatrix.benchmark;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable measurements for one workload configuration.
 *
 * @param name label identifying the workload
 * @param operationsPerTrial number of operations completed by each workload invocation
 * @param warmupRounds number of untimed workload invocations
 * @param measuredTimesNanos positive elapsed times for measured trials, in execution order
 */
public record BenchmarkResult(
        String name,
        int operationsPerTrial,
        int warmupRounds,
        List<Long> measuredTimesNanos) {

    private static final double NANOS_PER_MILLISECOND = 1_000_000.0;
    private static final double NANOS_PER_SECOND = 1_000_000_000.0;

    public BenchmarkResult {
        validateConfiguration(name, operationsPerTrial, warmupRounds);
        measuredTimesNanos = List.copyOf(Objects.requireNonNull(measuredTimesNanos, "measuredTimesNanos"));
        if (measuredTimesNanos.isEmpty()) {
            throw new IllegalArgumentException("at least one measured time is required");
        }
        for (long elapsedNanos : measuredTimesNanos) {
            if (elapsedNanos <= 0) {
                throw new IllegalArgumentException("measured times must be positive");
            }
        }
    }

    /** Returns the number of timed trials. */
    public int measuredRounds() {
        return measuredTimesNanos.size();
    }

    /** Returns the shortest measured trial, in nanoseconds. */
    public long minNanos() {
        return Collections.min(measuredTimesNanos);
    }

    /** Returns the longest measured trial, in nanoseconds. */
    public long maxNanos() {
        return Collections.max(measuredTimesNanos);
    }

    /** Returns the arithmetic mean of the measured trial durations, in nanoseconds. */
    public double averageNanos() {
        return totalMeasuredNanos() / measuredRounds();
    }

    /** Returns the middle sorted duration, averaging the middle pair for an even sample count. */
    public double medianNanos() {
        var sortedTimes = new ArrayList<>(measuredTimesNanos);
        sortedTimes.sort(null);
        int middle = sortedTimes.size() / 2;
        if (sortedTimes.size() % 2 == 1) {
            return sortedTimes.get(middle);
        }
        return (sortedTimes.get(middle - 1) + (double) sortedTimes.get(middle)) / 2.0;
    }

    /** Returns the arithmetic mean of the measured trial durations, in milliseconds. */
    public double averageMillis() {
        return averageNanos() / NANOS_PER_MILLISECOND;
    }

    /** Returns the total measured operations divided by the total measured time in seconds. */
    public double throughputOperationsPerSecond() {
        long totalMeasuredOperations = (long) operationsPerTrial * measuredRounds();
        return totalMeasuredOperations / (totalMeasuredNanos() / NANOS_PER_SECOND);
    }

    static void validateConfiguration(String name, int operationsPerTrial, int warmupRounds) {
        if (Objects.requireNonNull(name, "name").isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (operationsPerTrial <= 0) {
            throw new IllegalArgumentException("operationsPerTrial must be positive");
        }
        if (warmupRounds < 0) {
            throw new IllegalArgumentException("warmupRounds must be non-negative");
        }
    }

    private double totalMeasuredNanos() {
        // Accumulate in double so the sum can exceed Long.MAX_VALUE without wrapping.
        double total = 0.0;
        for (long elapsedNanos : measuredTimesNanos) {
            total += elapsedNanos;
        }
        return total;
    }
}
