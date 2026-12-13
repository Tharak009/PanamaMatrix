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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CsvReportExporterTest {
    private static final OptionParameters PARAMETERS = new OptionParameters(101.25, 99.0, 0.05, 0.2, 1.0);
    private static final String SUMMARY = "week1-baseline.csv";
    private static final String TRIALS = "week1-baseline-trials.csv";

    @TempDir
    Path temporaryDirectory;

    @Test
    void createsSummaryAndRawRowsThatReproduceStatistics() throws IOException {
        Path output = temporaryDirectory.resolve("nested").resolve("reports");
        var first = measurement("Scalar price", 200, 13.125, List.of(3_000_000L, 1_000_000L, 2_000_000L));
        var second = measurement("Scalar price", 400, 12.75, List.of(4_000_000L));
        CsvReportExporter.export(output, PARAMETERS, -17L, List.of(first, second));

        var summary = Files.readAllLines(output.resolve(SUMMARY));
        var raw = Files.readAllLines(output.resolve(TRIALS));
        assertEquals("run_id,benchmark_name,simulation_count,warmup_rounds,measured_rounds,random_seed,"
                + "stock_price,strike_price,risk_free_rate,volatility,maturity_years,estimated_call_premium,"
                + "min_time_ms,max_time_ms,average_time_ms,median_time_ms,throughput_paths_per_second", summary.getFirst());
        assertEquals("run_id,simulation_count,measured_trial,elapsed_nanoseconds", raw.getFirst());
        assertEquals(3, summary.size());
        assertEquals(5, raw.size());
        for (String line : summary) {
            assertEquals(17, line.split(",", -1).length);
        }
        for (String line : raw) {
            assertEquals(4, line.split(",", -1).length);
        }

        String[] firstRow = summary.get(1).split(",");
        String runId = firstRow[0];
        assertEquals(List.of("Scalar price", "200", "3", "3", "-17", "101.25", "99.0", "0.05", "0.2", "1.0", "13.125"),
                List.of(firstRow).subList(1, 12));
        assertEquals(List.of(runId + ",200,1,3000000", runId + ",200,2,1000000",
                runId + ",200,3,2000000", runId + ",400,1,4000000"), raw.subList(1, raw.size()));
        assertTrue(summary.get(2).startsWith(runId + ",Scalar price,400,3,1,"));
        long sumNanos = raw.subList(1, 4).stream().mapToLong(line -> Long.parseLong(line.split(",")[3])).sum();
        assertEquals(List.of("1.0", "3.0", "2.0", "2.0"), List.of(firstRow).subList(12, 16));
        assertEquals(600 / (sumNanos / 1_000_000_000.0), Double.parseDouble(firstRow[16]));
    }

    @Test
    @ResourceLock(Resources.LOCALE)
    void escapesUnicodeQuotesCommasAndNewlinesAndUsesDecimalPoints() throws IOException {
        Locale original = Locale.getDefault(Locale.Category.FORMAT);
        Locale.setDefault(Locale.Category.FORMAT, Locale.GERMANY);
        try {
            var row = measurement("Café, \"quoted\"\r\nsecond line", 1, 15.25, List.of(1_250_000L));
            CsvReportExporter.export(temporaryDirectory, PARAMETERS, 42L, List.of(row));
            String summary = Files.readString(temporaryDirectory.resolve(SUMMARY), StandardCharsets.UTF_8);
            assertTrue(summary.contains("\"Café, \"\"quoted\"\"\r\nsecond line\",1,3,1,42,101.25"));
            assertTrue(summary.contains(",15.25,1.25,1.25,1.25,1.25,"));
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, original);
        }
    }

    @Test
    void replacesBothFilesWithTheSameNewRunId() throws IOException {
        var row = measurement("Scalar price", 100, 1.0, List.of(10L));
        CsvReportExporter.export(temporaryDirectory, PARAMETERS, 42L, List.of(row));
        String initialId = firstRunId(SUMMARY);

        CsvReportExporter.export(temporaryDirectory, PARAMETERS, 43L, List.of(row));
        String publishedId = firstRunId(SUMMARY);
        assertNotEquals(initialId, publishedId);
        assertEquals(publishedId, firstRunId(TRIALS));
        try (var paths = Files.list(temporaryDirectory)) {
            assertEquals(2L, paths.count());
        }
    }

    @Test
    void rejectsAnInvalidSummaryTargetWithoutChangingAnExistingTrialFile() throws IOException {
        Path existingTrials = temporaryDirectory.resolve(TRIALS);
        Files.writeString(existingTrials, "previous trial data");
        Files.createDirectory(temporaryDirectory.resolve(SUMMARY));
        var row = measurement("Scalar price", 100, 1.0, List.of(10L));

        assertThrows(IOException.class, () -> CsvReportExporter.export(temporaryDirectory, PARAMETERS, 42L, List.of(row)));
        assertEquals("previous trial data", Files.readString(existingTrials));
    }

    @Test
    void rejectsAFileInPlaceOfAnOutputDirectory() throws IOException {
        Path file = Files.createFile(temporaryDirectory.resolve("regular-file"));
        var row = measurement("Scalar price", 100, 1.0, List.of(10L));
        assertThrows(IOException.class, () -> CsvReportExporter.export(file, PARAMETERS, 42L, List.of(row)));
    }

    private String firstRunId(String file) throws IOException {
        return Files.readAllLines(temporaryDirectory.resolve(file)).get(1).split(",")[0];
    }

    private static MonteCarloBenchmark.Measurement measurement(String name, int paths, double premium, List<Long> times) {
        return new MonteCarloBenchmark.Measurement(new BenchmarkResult(name, paths, 3, times), premium);
    }
}
