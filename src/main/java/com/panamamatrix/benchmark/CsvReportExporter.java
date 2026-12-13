package com.panamamatrix.benchmark;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.panamamatrix.OptionParameters;

/** Writes paired UTF-8 summary and measured-trial CSV reports. */
public final class CsvReportExporter {
    private static final String SUMMARY_NAME = "week1-baseline.csv";
    private static final String TRIALS_NAME = "week1-baseline-trials.csv";
    private static final double NANOS_PER_MILLISECOND = 1_000_000.0;

    private CsvReportExporter() {
    }

    /** Publishes reports for one completed run. Both files carry the same generated run ID. */
    public static void export(Path outputDirectory, OptionParameters parameters, long seed,
            List<MonteCarloBenchmark.Measurement> measurements) throws IOException {
        Objects.requireNonNull(parameters, "parameters");
        var rows = List.copyOf(measurements);
        if (rows.isEmpty() || rows.stream().map(row -> row.timing().operationsPerTrial()).distinct().count() != rows.size()) {
            throw new IllegalArgumentException("Reports require one measurement per distinct simulation count");
        }
        Files.createDirectories(outputDirectory);
        Path lock = outputDirectory.resolve(".week1-baseline.lock");
        try {
            Files.createFile(lock);
        } catch (FileAlreadyExistsException failure) {
            throw new IOException("Another export may be using " + outputDirectory + " (found " + lock + ")", failure);
        }
        try {
            writeReports(outputDirectory, parameters, seed, rows);
        } catch (IOException failure) {
            throw new IOException("Could not publish the baseline report pair in " + outputDirectory
                    + ". Only use reports with matching run IDs.", failure);
        } finally {
            Files.deleteIfExists(lock);
        }
    }

    private static void writeReports(Path outputDirectory, OptionParameters parameters, long seed,
            List<MonteCarloBenchmark.Measurement> rows) throws IOException {
        Path summary = outputDirectory.resolve(SUMMARY_NAME);
        Path trials = outputDirectory.resolve(TRIALS_NAME);
        for (Path path : List.of(summary, trials)) {
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Expected a regular report file at " + path);
            }
        }

        Path staging = Files.createTempDirectory(outputDirectory, ".week1-baseline-");
        Path newSummary = staging.resolve(SUMMARY_NAME);
        Path newTrials = staging.resolve(TRIALS_NAME);
        Path previousTrials = staging.resolve("previous-trials.csv");
        try {
            String runId = UUID.randomUUID().toString();
            try (var summaryWriter = Files.newBufferedWriter(newSummary, StandardCharsets.UTF_8);
                    var trialsWriter = Files.newBufferedWriter(newTrials, StandardCharsets.UTF_8)) {
                writeRow(summaryWriter, "run_id", "benchmark_name", "simulation_count", "warmup_rounds", "measured_rounds",
                        "random_seed", "stock_price", "strike_price", "risk_free_rate", "volatility", "maturity_years",
                        "estimated_call_premium", "min_time_ms", "max_time_ms", "average_time_ms", "median_time_ms",
                        "throughput_paths_per_second");
                writeRow(trialsWriter, "run_id", "simulation_count", "measured_trial", "elapsed_nanoseconds");
                for (var row : rows) {
                    var timing = row.timing();
                    writeRow(summaryWriter, runId, timing.name(), timing.operationsPerTrial(), timing.warmupRounds(),
                            timing.measuredRounds(), seed, parameters.currentStockPrice(), parameters.strikePrice(),
                            parameters.annualRiskFreeRate(), parameters.annualVolatility(), parameters.timeToMaturityYears(),
                            row.estimatedCallPremium(), timing.minNanos() / NANOS_PER_MILLISECOND,
                            timing.maxNanos() / NANOS_PER_MILLISECOND, timing.averageMillis(),
                            timing.medianNanos() / NANOS_PER_MILLISECOND, timing.throughputOperationsPerSecond());
                    int trial = 0;
                    for (long elapsedNanos : timing.measuredTimesNanos()) {
                        writeRow(trialsWriter, runId, timing.operationsPerTrial(), ++trial, elapsedNanos);
                    }
                }
            }
            boolean hadPreviousTrials = Files.exists(trials);
            if (hadPreviousTrials) {
                Files.copy(trials, previousTrials);
            }
            replace(newTrials, trials);
            try {
                replace(newSummary, summary);
            } catch (IOException failure) {
                try {
                    if (hadPreviousTrials) {
                        replace(previousTrials, trials);
                    } else {
                        Files.deleteIfExists(trials);
                    }
                } catch (IOException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        } finally {
            Files.deleteIfExists(previousTrials);
            Files.deleteIfExists(newSummary);
            Files.deleteIfExists(newTrials);
            Files.deleteIfExists(staging);
        }
    }

    private static void replace(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException failure) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void writeRow(BufferedWriter writer, Object... fields) throws IOException {
        for (int index = 0; index < fields.length; index++) {
            if (index > 0) {
                writer.write(',');
            }
            String field = fields[index].toString();
            if (field.indexOf(',') >= 0 || field.indexOf('"') >= 0 || field.indexOf('\r') >= 0 || field.indexOf('\n') >= 0) {
                writer.write('"');
                writer.write(field.replace("\"", "\"\""));
                writer.write('"');
            } else {
                writer.write(field);
            }
        }
        writer.write("\r\n");
    }
}
