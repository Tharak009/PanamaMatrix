package com.panamamatrix.benchmark;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

import com.panamamatrix.OptionParameters;

/**
 * Compares two complete pricing implementations with identical inputs and trial counts.
 *
 * <p>The first implementation is the reference (normally the scalar pricer) and the
 * second is the candidate being evaluated. Workloads run sequentially on the calling
 * thread. Trial order alternates between the implementations to reduce a consistent
 * first-or-second position bias.</p>
 */
public final class PricingComparisonBenchmark {
    // Retain the numeric output after each call so the workload stays observable without
    // retaining any of the pricing implementation's temporary working arrays.
    private static volatile double workloadResult;

    private PricingComparisonBenchmark() {
    }

    /**
     * Timing and premium for one implementation at one simulation count.
     *
     * @param implementationName display name supplied by the caller
     * @param benchmarkResult measured trial statistics for this implementation
     * @param estimatedPremium premium from an additional untimed invocation after all trials
     */
    public record ImplementationResult(
            String implementationName,
            BenchmarkResult benchmarkResult,
            double estimatedPremium) {
        public ImplementationResult {
            if (Objects.requireNonNull(implementationName, "implementationName").isBlank()) {
                throw new IllegalArgumentException("implementationName must not be blank");
            }
            Objects.requireNonNull(benchmarkResult, "benchmarkResult");
            if (!implementationName.equals(benchmarkResult.name())) {
                throw new IllegalArgumentException("implementationName must match benchmarkResult.name");
            }
            requireValidPremium(estimatedPremium, implementationName);
        }

        /** Returns the simulation paths completed by each measured trial. */
        public int simulationCount() {
            return benchmarkResult.operationsPerTrial();
        }
    }

    /**
     * Paired results for one simulation count.
     *
     * @param reference first implementation supplied to {@link #compare}
     * @param candidate second implementation supplied to {@link #compare}
     */
    public record ComparisonResult(ImplementationResult reference, ImplementationResult candidate) {
        public ComparisonResult {
            Objects.requireNonNull(reference, "reference");
            Objects.requireNonNull(candidate, "candidate");
            BenchmarkResult referenceTiming = reference.benchmarkResult();
            BenchmarkResult candidateTiming = candidate.benchmarkResult();
            if (reference.simulationCount() != candidate.simulationCount()
                    || referenceTiming.warmupRounds() != candidateTiming.warmupRounds()
                    || referenceTiming.measuredRounds() != candidateTiming.measuredRounds()) {
                throw new IllegalArgumentException("Both implementations must use the same trial configuration");
            }
        }

        /** Returns the common number of paths in each trial. */
        public int simulationCount() {
            return reference.simulationCount();
        }

        /**
         * Returns reference mean time divided by candidate mean time.
         * Values greater than one mean the candidate took less time in this run.
         */
        public double speedupRatio() {
            return reference.benchmarkResult().averageNanos() / candidate.benchmarkResult().averageNanos();
        }

        /**
         * Returns reference median time divided by candidate median time.
         * Values greater than one mean the candidate had a shorter median duration in this run.
         */
        public double medianSpeedupRatio() {
            return reference.benchmarkResult().medianNanos() / candidate.benchmarkResult().medianNanos();
        }

        /** Returns the absolute difference between the two estimated premiums. */
        public double absolutePremiumDifference() {
            double difference = Math.abs(reference.estimatedPremium() - candidate.estimatedPremium());
            if (!Double.isFinite(difference)) {
                throw new ArithmeticException("Absolute premium difference is not finite");
            }
            return difference;
        }

        /**
         * Returns whether the reference and candidate premiums agree within {@code maxAbsoluteDifference}.
         *
         * @param maxAbsoluteDifference finite, non-negative maximum allowed absolute premium difference
         * @return {@code true} if {@link #absolutePremiumDifference()} is less than or equal to {@code maxAbsoluteDifference}
         * @throws IllegalArgumentException if {@code maxAbsoluteDifference} is negative or non-finite
         */
        public boolean isWithinTolerance(double maxAbsoluteDifference) {
            if (!Double.isFinite(maxAbsoluteDifference) || maxAbsoluteDifference < 0.0) {
                throw new IllegalArgumentException(
                        "maxAbsoluteDifference must be finite and non-negative: " + maxAbsoluteDifference);
            }
            return absolutePremiumDifference() <= maxAbsoluteDifference;
        }
    }

    /**
     * Compares the reference and candidate for each distinct simulation count.
     *
     * <p>Each configured warm-up and measured round invokes both implementations once.
     * The comparison performs one additional untimed invocation per implementation and
     * count to obtain the reported premiums. Those premium probes happen after all timed
     * trials, so they cannot warm later measured trials.</p>
     *
     * @param parameters validated financial inputs shared by both implementations
     * @param referenceName non-blank name for the reference implementation
     * @param reference reference pricing implementation
     * @param candidateName non-blank name for the candidate implementation
     * @param candidate candidate pricing implementation
     * @param simulationCounts nonempty, positive, distinct path counts; order is preserved
     * @param seed identical random seed passed to every invocation
     * @param warmupRounds non-negative untimed rounds per count
     * @param measuredRounds positive timed rounds per count
     * @return immutable paired results in the input simulation-count order
     * @throws NullPointerException if a required argument or a simulation count is null
     * @throws IllegalArgumentException if a name, path count, or round count is invalid
     * @throws IllegalStateException if an implementation returns an invalid premium or a trial has no positive duration
     */
    public static List<ComparisonResult> compare(
            OptionParameters parameters,
            String referenceName,
            PricingFunction reference,
            String candidateName,
            PricingFunction candidate,
            List<Integer> simulationCounts,
            long seed,
            int warmupRounds,
            int measuredRounds) {
        return compare(parameters, referenceName, reference, candidateName, candidate,
                simulationCounts, seed, warmupRounds, measuredRounds, System::nanoTime);
    }

    /** Package-private clock injection for deterministic timing tests. */
    static List<ComparisonResult> compare(
            OptionParameters parameters,
            String referenceName,
            PricingFunction reference,
            String candidateName,
            PricingFunction candidate,
            List<Integer> simulationCounts,
            long seed,
            int warmupRounds,
            int measuredRounds,
            LongSupplier nanoTime) {
        Objects.requireNonNull(parameters, "parameters");
        validateName(referenceName, "referenceName");
        validateName(candidateName, "candidateName");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(candidate, "candidate");
        Objects.requireNonNull(nanoTime, "nanoTime");
        List<Integer> counts = validateSimulationCounts(simulationCounts);
        if (warmupRounds < 0) {
            throw new IllegalArgumentException("warmupRounds must be non-negative");
        }
        if (measuredRounds <= 0) {
            throw new IllegalArgumentException("measuredRounds must be positive");
        }

        var pendingResults = new ArrayList<PendingResult>(counts.size());
        try {
            for (int simulationCount : counts) {
                var referenceTimes = new ArrayList<Long>(measuredRounds);
                var candidateTimes = new ArrayList<Long>(measuredRounds);
                long totalRounds = (long) warmupRounds + measuredRounds;

                for (long round = 0; round < totalRounds; round++) {
                    boolean measured = round >= warmupRounds;
                    int measuredTrial = measured ? (int) (round - warmupRounds) + 1 : 0;
                    if (round % 2 == 0) {
                        runOne(referenceName, reference, parameters, simulationCount, seed,
                                measured, measuredTrial, nanoTime, referenceTimes);
                        runOne(candidateName, candidate, parameters, simulationCount, seed,
                                measured, measuredTrial, nanoTime, candidateTimes);
                    } else {
                        runOne(candidateName, candidate, parameters, simulationCount, seed,
                                measured, measuredTrial, nanoTime, candidateTimes);
                        runOne(referenceName, reference, parameters, simulationCount, seed,
                                measured, measuredTrial, nanoTime, referenceTimes);
                    }
                }

                pendingResults.add(new PendingResult(
                        simulationCount,
                        new BenchmarkResult(referenceName, simulationCount, warmupRounds, referenceTimes),
                        new BenchmarkResult(candidateName, simulationCount, warmupRounds, candidateTimes)));
            }

            // Like the Week 1 baseline, obtain display premiums only after all timed work.
            var results = new ArrayList<ComparisonResult>(pendingResults.size());
            for (PendingResult pending : pendingResults) {
                double referencePremium = runUntimed(referenceName, reference, parameters, pending.simulationCount(), seed);
                double candidatePremium = runUntimed(candidateName, candidate, parameters, pending.simulationCount(), seed);
                results.add(new ComparisonResult(
                        new ImplementationResult(referenceName, pending.referenceTiming(), referencePremium),
                        new ImplementationResult(candidateName, pending.candidateTiming(), candidatePremium)));
            }
            return List.copyOf(results);
        } finally {
            // PricingFunction returns a scalar, so clearing this sink cannot retain arrays.
            workloadResult = 0.0;
        }
    }

    private static void runOne(
            String name,
            PricingFunction pricingFunction,
            OptionParameters parameters,
            int simulationCount,
            long seed,
            boolean measured,
            int measuredTrial,
            LongSupplier nanoTime,
            List<Long> measuredTimes) {
        if (!measured) {
            double premium = pricingFunction.price(parameters, simulationCount, seed);
            workloadResult = premium;
            requireValidPremium(premium, name);
            return;
        }

        long startNanos = nanoTime.getAsLong();
        double premium = pricingFunction.price(parameters, simulationCount, seed);
        long elapsedNanos = nanoTime.getAsLong() - startNanos;
        workloadResult = premium;
        requireValidPremium(premium, name);
        if (elapsedNanos <= 0) {
            throw new IllegalStateException("Measured trial " + measuredTrial + " for " + name
                    + " did not produce a positive duration. Increase the simulation count.");
        }
        measuredTimes.add(elapsedNanos);
    }

    private static double runUntimed(
            String name,
            PricingFunction pricingFunction,
            OptionParameters parameters,
            int simulationCount,
            long seed) {
        double premium = pricingFunction.price(parameters, simulationCount, seed);
        workloadResult = premium;
        return requireValidPremium(premium, name);
    }

    private static double requireValidPremium(double premium, String implementationName) {
        if (!Double.isFinite(premium) || premium < 0.0) {
            throw new IllegalStateException("Pricing implementation '" + implementationName
                    + "' must return a finite, non-negative premium; received " + premium);
        }
        return premium;
    }

    private static List<Integer> validateSimulationCounts(List<Integer> simulationCounts) {
        List<Integer> counts = List.copyOf(Objects.requireNonNull(simulationCounts, "simulationCounts"));
        if (counts.isEmpty()) {
            throw new IllegalArgumentException("simulationCounts must not be empty");
        }
        var seen = new HashSet<Integer>();
        for (int count : counts) {
            if (count <= 0) {
                throw new IllegalArgumentException("simulation counts must be positive");
            }
            if (!seen.add(count)) {
                throw new IllegalArgumentException("simulation counts must be distinct: " + count);
            }
        }
        return counts;
    }

    private static void validateName(String name, String parameterName) {
        if (Objects.requireNonNull(name, parameterName).isBlank()) {
            throw new IllegalArgumentException(parameterName + " must not be blank");
        }
    }

    private record PendingResult(int simulationCount, BenchmarkResult referenceTiming,
            BenchmarkResult candidateTiming) {
    }
}
