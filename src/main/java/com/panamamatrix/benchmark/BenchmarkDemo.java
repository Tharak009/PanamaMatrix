package com.panamamatrix.benchmark;

import java.util.Locale;

/** Demonstrates the benchmark runner with a deterministic mathematical loop. */
public final class BenchmarkDemo {
    private static final String BENCHMARK_NAME = "Sum of square roots";
    private static final int WARMUP_ROUNDS = 3;
    private static final int MEASURED_ROUNDS = 5;
    private static final double NANOS_PER_MILLISECOND = 1_000_000.0;

    private BenchmarkDemo() {
    }

    public static void main(String[] args) {
        System.out.println("PanamaMatrix sample mathematical workload (Monte Carlo baseline pending)");
        System.out.println("Benchmark: " + BENCHMARK_NAME);
        System.out.printf(Locale.ROOT, "%12s %8s %9s %12s %12s %12s %12s %18s%n",
                "Operations", "Warm-up", "Measured", "Min (ms)", "Max (ms)",
                "Avg (ms)", "Median (ms)", "Throughput (ops/s)");

        int[] operationCounts = {1_000, 10_000, 100_000, 1_000_000};
        for (int operationCount : operationCounts) {
            BenchmarkResult result = ScalarBenchmark.run(
                    BENCHMARK_NAME, operationCount, WARMUP_ROUNDS, MEASURED_ROUNDS, BenchmarkDemo::sumSquareRoots);
            System.out.printf(Locale.ROOT, "%,12d %8d %9d %12.6f %12.6f %12.6f %12.6f %,18.2f%n",
                    result.operationsPerTrial(), result.warmupRounds(), result.measuredRounds(),
                    result.minNanos() / NANOS_PER_MILLISECOND,
                    result.maxNanos() / NANOS_PER_MILLISECOND,
                    result.averageMillis(), result.medianNanos() / NANOS_PER_MILLISECOND,
                    result.throughputOperationsPerSecond());
        }
    }

    private static double sumSquareRoots(int operationCount) {
        double sum = 0.0;
        for (int index = 0; index < operationCount; index++) {
            sum += Math.sqrt(index + 1.0);
        }
        return sum;
    }
}
