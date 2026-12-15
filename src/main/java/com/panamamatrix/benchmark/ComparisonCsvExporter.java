package com.panamamatrix.benchmark;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.UUID;

import com.panamamatrix.OptionParameters;

/**
 * Writes paired UTF-8 Week 2 comparison summary and raw-trial CSV reports.
 *
 * <p>Uses distinct filenames ({@value #SUMMARY_FILE_NAME} and {@value #TRIALS_FILE_NAME})
 * so published Week 1 baseline CSV files are never overwritten.</p>
 */
public final class ComparisonCsvExporter {
    static final String SUMMARY_FILE_NAME = "week2-comparison.csv";
    static final String TRIALS_FILE_NAME = "week2-comparison-trials.csv";

    private static final double NANOS_PER_MILLISECOND = 1_000_000.0;

    private ComparisonCsvExporter() {
    }

    /**
     * Publishes paired summary and raw-trial CSV files without a tolerance assessment.
     *
     * @param outputDirectory destination directory for {@value #SUMMARY_FILE_NAME} and {@value #TRIALS_FILE_NAME}
     * @param parameters shared option parameters used during the comparison
     * @param seed common random seed passed to both implementations
     * @param comparisons nonempty comparison results with distinct simulation counts
     * @return generated run identifier shared across both CSV files
     * @throws NullPointerException if any argument or element is {@code null}
     * @throws IllegalArgumentException if {@code comparisons} is empty or has duplicate simulation counts
     * @throws IOException if the output directory or files cannot be created or atomically published
     */
    public static String export(
            Path outputDirectory,
            OptionParameters parameters,
            long seed,
            List<PricingComparisonBenchmark.ComparisonResult> comparisons) throws IOException {
        return export(outputDirectory, parameters, seed, comparisons, OptionalDouble.empty());
    }

    /** Publishes the comparison and records the applied absolute tolerance and each row's outcome. */
    public static String export(
            Path outputDirectory,
            OptionParameters parameters,
            long seed,
            List<PricingComparisonBenchmark.ComparisonResult> comparisons,
            double maxAbsolutePremiumDifference) throws IOException {
        if (!Double.isFinite(maxAbsolutePremiumDifference) || maxAbsolutePremiumDifference < 0.0) {
            throw new IllegalArgumentException("Maximum absolute premium difference must be finite and non-negative");
        }
        return export(outputDirectory, parameters, seed, comparisons, OptionalDouble.of(maxAbsolutePremiumDifference));
    }

    private static String export(
            Path outputDirectory,
            OptionParameters parameters,
            long seed,
            List<PricingComparisonBenchmark.ComparisonResult> comparisons,
            OptionalDouble tolerance) throws IOException {
        Objects.requireNonNull(outputDirectory, "outputDirectory");
        Objects.requireNonNull(parameters, "parameters");
        var rows = List.copyOf(Objects.requireNonNull(comparisons, "comparisons"));
        if (rows.isEmpty() || rows.stream()
                .map(PricingComparisonBenchmark.ComparisonResult::simulationCount)
                .distinct()
                .count() != rows.size()) {
            throw new IllegalArgumentException("Comparison reports require one result per distinct simulation count");
        }

        Files.createDirectories(outputDirectory);
        Path lock = outputDirectory.resolve(".week2-comparison.lock");
        try {
            Files.createFile(lock);
        } catch (FileAlreadyExistsException failure) {
            throw new IOException("Another comparison export may be using " + outputDirectory + " (found " + lock + ")",
                    failure);
        }
        try {
            return writeReports(outputDirectory, parameters, seed, rows, tolerance);
        } catch (IOException failure) {
            throw new IOException("Could not publish the Week 2 comparison report pair in " + outputDirectory
                    + ". Only use reports with matching run IDs.", failure);
        } finally {
            Files.deleteIfExists(lock);
        }
    }

    private static String writeReports(
            Path outputDirectory,
            OptionParameters parameters,
            long seed,
            List<PricingComparisonBenchmark.ComparisonResult> rows,
            OptionalDouble tolerance) throws IOException {
        Path summary = outputDirectory.resolve(SUMMARY_FILE_NAME);
        Path trials = outputDirectory.resolve(TRIALS_FILE_NAME);
        for (Path path : List.of(summary, trials)) {
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Expected a regular report file at " + path);
            }
        }

        Path staging = Files.createTempDirectory(outputDirectory, ".week2-comparison-");
        Path newSummary = staging.resolve(SUMMARY_FILE_NAME);
        Path newTrials = staging.resolve(TRIALS_FILE_NAME);
        Path previousTrials = staging.resolve("previous-trials.csv");
        try {
            String runId = UUID.randomUUID().toString();
            String timestamp = OffsetDateTime.now().toString();
            String javaVersion = propertyOrUnknown("java.runtime.version");
            String osName = propertyOrUnknown("os.name");
            String osArch = propertyOrUnknown("os.arch");

            try (var summaryWriter = Files.newBufferedWriter(newSummary, StandardCharsets.UTF_8);
                    var trialsWriter = Files.newBufferedWriter(newTrials, StandardCharsets.UTF_8)) {
                CsvReportExporter.writeRow(summaryWriter,
                        "run_id", "timestamp", "java_version", "os_name", "os_arch",
                        "simulation_count", "warmup_rounds", "measured_rounds", "random_seed",
                        "stock_price", "strike_price", "risk_free_rate", "volatility", "maturity_years",
                        "reference_name", "reference_estimated_premium",
                        "reference_min_time_ms", "reference_max_time_ms",
                        "reference_mean_time_ms", "reference_median_time_ms",
                        "reference_throughput_paths_per_second",
                        "candidate_name", "candidate_estimated_premium",
                        "candidate_min_time_ms", "candidate_max_time_ms",
                        "candidate_mean_time_ms", "candidate_median_time_ms",
                        "candidate_throughput_paths_per_second",
                        "mean_speedup_ratio", "median_speedup_ratio", "absolute_premium_difference",
                        "max_absolute_premium_difference", "within_tolerance");
                CsvReportExporter.writeRow(trialsWriter,
                        "run_id", "simulation_count", "role", "implementation_name",
                        "measured_trial", "elapsed_nanoseconds");

                for (var comparison : rows) {
                    var ref = comparison.reference();
                    var refTiming = ref.benchmarkResult();
                    var cand = comparison.candidate();
                    var candTiming = cand.benchmarkResult();

                    CsvReportExporter.writeRow(summaryWriter,
                            runId, timestamp, javaVersion, osName, osArch,
                            comparison.simulationCount(), refTiming.warmupRounds(), refTiming.measuredRounds(), seed,
                            parameters.currentStockPrice(), parameters.strikePrice(),
                            parameters.annualRiskFreeRate(), parameters.annualVolatility(),
                            parameters.timeToMaturityYears(),
                            ref.implementationName(), ref.estimatedPremium(),
                            refTiming.minNanos() / NANOS_PER_MILLISECOND,
                            refTiming.maxNanos() / NANOS_PER_MILLISECOND,
                            refTiming.averageMillis(),
                            refTiming.medianNanos() / NANOS_PER_MILLISECOND,
                            refTiming.throughputOperationsPerSecond(),
                            cand.implementationName(), cand.estimatedPremium(),
                            candTiming.minNanos() / NANOS_PER_MILLISECOND,
                            candTiming.maxNanos() / NANOS_PER_MILLISECOND,
                            candTiming.averageMillis(),
                            candTiming.medianNanos() / NANOS_PER_MILLISECOND,
                            candTiming.throughputOperationsPerSecond(),
                            comparison.speedupRatio(),
                            comparison.medianSpeedupRatio(),
                            comparison.absolutePremiumDifference(),
                            tolerance.isPresent() ? Double.toString(tolerance.getAsDouble()) : "",
                            tolerance.isPresent() ? Boolean.toString(comparison.isWithinTolerance(tolerance.getAsDouble())) : "");

                    writeImplementationTrials(trialsWriter, runId, comparison.simulationCount(), "reference", ref);
                    writeImplementationTrials(trialsWriter, runId, comparison.simulationCount(), "candidate", cand);
                }
            }

            boolean hadPreviousTrials = Files.exists(trials);
            if (hadPreviousTrials) {
                Files.copy(trials, previousTrials);
            }
            CsvReportExporter.replace(newTrials, trials);
            try {
                CsvReportExporter.replace(newSummary, summary);
            } catch (IOException failure) {
                try {
                    if (hadPreviousTrials) {
                        CsvReportExporter.replace(previousTrials, trials);
                    } else {
                        Files.deleteIfExists(trials);
                    }
                } catch (IOException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
            return runId;
        } finally {
            Files.deleteIfExists(previousTrials);
            Files.deleteIfExists(newSummary);
            Files.deleteIfExists(newTrials);
            Files.deleteIfExists(staging);
        }
    }

    private static void writeImplementationTrials(
            BufferedWriter writer,
            String runId,
            int simulationCount,
            String role,
            PricingComparisonBenchmark.ImplementationResult implementation) throws IOException {
        int trial = 0;
        for (long elapsedNanos : implementation.benchmarkResult().measuredTimesNanos()) {
            CsvReportExporter.writeRow(writer,
                    runId, simulationCount, role, implementation.implementationName(), ++trial, elapsedNanos);
        }
    }

    private static String propertyOrUnknown(String key) {
        String value = System.getProperty(key);
        return (value == null || value.isBlank()) ? "unknown" : value;
    }
}
