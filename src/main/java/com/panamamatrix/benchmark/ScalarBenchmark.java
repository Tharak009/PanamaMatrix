package com.panamamatrix.benchmark;

import java.util.ArrayList;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;

/** Runs a caller-supplied workload sequentially on the calling thread. */
public final class ScalarBenchmark {
    // Publishing each output makes it observable to the JVM outside the workload call.
    private static volatile Object workloadResult;

    private ScalarBenchmark() {
    }

    /**
     * Runs untimed warm-up rounds, then measures each trial using {@link System#nanoTime()}.
     * Any workload exception propagates to the caller and ends the benchmark.
     *
     * @param name non-blank benchmark label
     * @param operationsPerTrial positive operation count passed to every workload invocation
     * @param warmupRounds number of untimed rounds, zero or greater
     * @param measuredRounds positive number of timed trials
     * @param workload synchronous function that performs the requested operations and returns its output
     * @return timings for the completed measured trials
     * @throws IllegalArgumentException if the name is blank or a count is invalid
     * @throws NullPointerException if the name or workload is null
     * @throws IllegalStateException if a measured trial has no positive elapsed time
     */
    public static BenchmarkResult run(
            String name, int operationsPerTrial, int warmupRounds, int measuredRounds,
            IntFunction<?> workload) {
        return run(name, operationsPerTrial, warmupRounds, measuredRounds, workload, System::nanoTime);
    }

    static BenchmarkResult run(
            String name, int operationsPerTrial, int warmupRounds, int measuredRounds,
            IntFunction<?> workload, LongSupplier nanoTime) {
        BenchmarkResult.validateConfiguration(name, operationsPerTrial, warmupRounds);
        if (measuredRounds <= 0) {
            throw new IllegalArgumentException("measuredRounds must be positive");
        }
        Objects.requireNonNull(workload, "workload");

        var measuredTimesNanos = new ArrayList<Long>(measuredRounds);
        try {
            for (int round = 0; round < warmupRounds; round++) {
                workloadResult = workload.apply(operationsPerTrial);
            }
            for (int round = 0; round < measuredRounds; round++) {
                long startNanos = nanoTime.getAsLong();
                Object result = workload.apply(operationsPerTrial);
                long elapsedNanos = nanoTime.getAsLong() - startNanos;
                workloadResult = result;

                if (elapsedNanos <= 0) {
                    throw new IllegalStateException("Measured trial " + (round + 1)
                            + " did not produce a positive duration. Increase operationsPerTrial.");
                }
                measuredTimesNanos.add(elapsedNanos);
            }
        } finally {
            workloadResult = null;
        }
        return new BenchmarkResult(name, operationsPerTrial, warmupRounds, measuredTimesNanos);
    }
}
