package com.panamamatrix.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComparisonCsvExporterTest {
    private static final OptionParameters PARAMETERS = new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);
    private static final String SUMMARY = "week2-comparison.csv";
    private static final String TRIALS = "week2-comparison-trials.csv";

    @TempDir
    Path temporaryDirectory;

    @Test
    void writesPairedSummaryAndRawTrialRowsMatchingMetrics() throws IOException {
        Path output = temporaryDirectory.resolve("nested").resolve("week2");
        var first = comparison("Scalar", 200, 10.5, List.of(1_000_000L, 2_000_000L, 9_000_000L),
                "Vector", 10.25, List.of(500_000L, 1_000_000L, 1_500_000L));
        var second = comparison("Scalar", 400, 10.4, List.of(4_000_000L),
                "Vector", 10.4, List.of(2_000_000L));

        String runId = ComparisonCsvExporter.export(output, PARAMETERS, 42L, List.of(first, second));

        var summary = Files.readAllLines(output.resolve(SUMMARY), StandardCharsets.UTF_8);
        var raw = Files.readAllLines(output.resolve(TRIALS), StandardCharsets.UTF_8);

        assertEquals(
                "run_id,timestamp,java_version,os_name,os_arch,"
                        + "simulation_count,warmup_rounds,measured_rounds,random_seed,"
                        + "stock_price,strike_price,risk_free_rate,volatility,maturity_years,"
                        + "reference_name,reference_estimated_premium,"
                        + "reference_min_time_ms,reference_max_time_ms,"
                        + "reference_mean_time_ms,reference_median_time_ms,"
                        + "reference_throughput_paths_per_second,"
                        + "candidate_name,candidate_estimated_premium,"
                        + "candidate_min_time_ms,candidate_max_time_ms,"
                        + "candidate_mean_time_ms,candidate_median_time_ms,"
                        + "candidate_throughput_paths_per_second,"
                        + "mean_speedup_ratio,median_speedup_ratio,absolute_premium_difference,"
                        + "max_absolute_premium_difference,within_tolerance",
                summary.getFirst());
        assertEquals("run_id,simulation_count,role,implementation_name,measured_trial,elapsed_nanoseconds",
                raw.getFirst());
        assertEquals(3, summary.size());
        assertEquals(9, raw.size());
        for (String line : summary) {
            assertEquals(33, line.split(",", -1).length);
        }
        for (String line : raw) {
            assertEquals(6, line.split(",", -1).length);
        }

        String[] row1 = summary.get(1).split(",", -1);
        assertEquals(runId, row1[0]);
        assertFalse(row1[1].isBlank()); // timestamp
        assertEquals(List.of("200", "3", "3", "42", "100.0", "100.0", "0.05", "0.2", "1.0"),
                List.of(row1).subList(5, 14));
        assertEquals("Scalar", row1[14]);
        assertEquals(10.5, Double.parseDouble(row1[15]));
        assertEquals(List.of("1.0", "9.0", "4.0", "2.0"), List.of(row1).subList(16, 20));
        assertEquals(600 / (12_000_000L / 1_000_000_000.0), Double.parseDouble(row1[20]), 1e-6);

        assertEquals("Vector", row1[21]);
        assertEquals(10.25, Double.parseDouble(row1[22]));
        assertEquals(List.of("0.5", "1.5", "1.0", "1.0"), List.of(row1).subList(23, 27));
        assertEquals(600 / (3_000_000L / 1_000_000_000.0), Double.parseDouble(row1[27]), 1e-6);

        assertEquals(4.0, Double.parseDouble(row1[28]), 1e-12); // mean speedup: 4.0 / 1.0
        assertEquals(2.0, Double.parseDouble(row1[29]), 1e-12); // median speedup: 2.0 / 1.0
        assertEquals(0.25, Double.parseDouble(row1[30]), 1e-12);
        assertEquals("", row1[31]);
        assertEquals("", row1[32]);

        assertEquals(List.of(
                runId + ",200,reference,Scalar,1,1000000",
                runId + ",200,reference,Scalar,2,2000000",
                runId + ",200,reference,Scalar,3,9000000",
                runId + ",200,candidate,Vector,1,500000",
                runId + ",200,candidate,Vector,2,1000000",
                runId + ",200,candidate,Vector,3,1500000",
                runId + ",400,reference,Scalar,1,4000000",
                runId + ",400,candidate,Vector,1,2000000"),
                raw.subList(1, raw.size()));
    }

    @Test
    @ResourceLock(Resources.LOCALE)
    void escapesSpecialCharactersAndFormatsNumbersIndependentOfLocale() throws IOException {
        Locale original = Locale.getDefault(Locale.Category.FORMAT);
        Locale.setDefault(Locale.Category.FORMAT, Locale.GERMANY);
        try {
            var row = comparison("Scalar, \"ref\"\r\nline2", 10, 11.25, List.of(2_500_000L),
                    "Vector (AVX2), \"cand\"", 11.0, List.of(1_250_000L));
            ComparisonCsvExporter.export(temporaryDirectory, PARAMETERS, 42L, List.of(row));

            String summary = Files.readString(temporaryDirectory.resolve(SUMMARY), StandardCharsets.UTF_8);
            assertTrue(summary.contains("\"Scalar, \"\"ref\"\"\r\nline2\",11.25,2.5,2.5,2.5,2.5,"));
            assertTrue(summary.contains("\"Vector (AVX2), \"\"cand\"\"\",11.0,1.25,1.25,1.25,1.25,"));
            assertTrue(summary.endsWith(",2.0,2.0,0.25,,\r\n"));
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, original);
        }
    }

    @Test
    void rejectsInvalidToleranceBeforeCreatingOutputDirectory() {
        Path output = temporaryDirectory.resolve("invalid-tolerance");
        var row = comparison("Scalar", 100, 10.0, List.of(20L), "Vector", 10.0, List.of(10L));

        for (double tolerance : new double[]{-0.01, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class,
                    () -> ComparisonCsvExporter.export(output, PARAMETERS, 42L, List.of(row), tolerance));
        }
        assertFalse(Files.exists(output));
    }

    @Test
    void replacesExistingFilesWithNewRunIdAndNeverTouchesWeek1Files() throws IOException {
        Path week1Summary = Files.writeString(temporaryDirectory.resolve("week1-baseline.csv"), "week1-summary");
        Path week1Trials = Files.writeString(temporaryDirectory.resolve("week1-baseline-trials.csv"), "week1-trials");

        var first = comparison("Scalar", 100, 10.0, List.of(20L), "Vector", 10.0, List.of(10L));
        String initialId = ComparisonCsvExporter.export(temporaryDirectory, PARAMETERS, 42L, List.of(first));
        String secondId = ComparisonCsvExporter.export(temporaryDirectory, PARAMETERS, 43L, List.of(first));

        assertNotEquals(initialId, secondId);
        assertEquals(secondId, firstRunId(SUMMARY));
        assertEquals(secondId, firstRunId(TRIALS));
        assertEquals("week1-summary", Files.readString(week1Summary));
        assertEquals("week1-trials", Files.readString(week1Trials));
        try (var paths = Files.list(temporaryDirectory)) {
            assertEquals(4L, paths.count());
        }
    }

    @Test
    void rejectsInvalidTargetsAndPreservesExistingTrialsOnSummaryFailure() throws IOException {
        Path existingTrials = temporaryDirectory.resolve(TRIALS);
        Files.writeString(existingTrials, "previous trial data");
        Files.createDirectory(temporaryDirectory.resolve(SUMMARY));
        var row = comparison("Scalar", 100, 10.0, List.of(20L), "Vector", 10.0, List.of(10L));

        assertThrows(IOException.class,
                () -> ComparisonCsvExporter.export(temporaryDirectory, PARAMETERS, 42L, List.of(row)));
        assertEquals("previous trial data", Files.readString(existingTrials));

        Path regularFile = Files.createFile(temporaryDirectory.resolve("not-a-directory"));
        assertThrows(IOException.class,
                () -> ComparisonCsvExporter.export(regularFile, PARAMETERS, 42L, List.of(row)));
    }

    @Test
    void rejectsNullEmptyAndDuplicateSimulationCounts() {
        var row = comparison("Scalar", 100, 10.0, List.of(20L), "Vector", 10.0, List.of(10L));
        var duplicate = comparison("Scalar", 100, 10.0, List.of(20L), "Vector", 10.0, List.of(10L));

        assertThrows(NullPointerException.class,
                () -> ComparisonCsvExporter.export(null, PARAMETERS, 42L, List.of(row)));
        assertThrows(NullPointerException.class,
                () -> ComparisonCsvExporter.export(temporaryDirectory, null, 42L, List.of(row)));
        assertThrows(NullPointerException.class,
                () -> ComparisonCsvExporter.export(temporaryDirectory, PARAMETERS, 42L, null));
        assertThrows(IllegalArgumentException.class,
                () -> ComparisonCsvExporter.export(temporaryDirectory, PARAMETERS, 42L, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> ComparisonCsvExporter.export(temporaryDirectory, PARAMETERS, 42L, List.of(row, duplicate)));
    }

    private String firstRunId(String file) throws IOException {
        return Files.readAllLines(temporaryDirectory.resolve(file)).get(1).split(",", -1)[0];
    }

    private static PricingComparisonBenchmark.ComparisonResult comparison(
            String refName, int count, double refPremium, List<Long> refTimes,
            String candName, double candPremium, List<Long> candTimes) {
        return new PricingComparisonBenchmark.ComparisonResult(
                new PricingComparisonBenchmark.ImplementationResult(
                        refName, new BenchmarkResult(refName, count, 3, refTimes), refPremium),
                new PricingComparisonBenchmark.ImplementationResult(
                        candName, new BenchmarkResult(candName, count, 3, candTimes), candPremium));
    }
}
