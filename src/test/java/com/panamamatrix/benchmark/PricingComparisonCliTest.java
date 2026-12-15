package com.panamamatrix.benchmark;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingComparisonCliTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void acceptsDefaultsAndExplicitOptionOverrides() {
        var defaults = PricingComparisonCli.parseArguments(new String[0]);
        assertEquals(List.of(1_000, 10_000, 100_000, 1_000_000), defaults.counts());
        assertEquals(42L, defaults.seed());
        assertEquals(3, defaults.warmup());
        assertEquals(5, defaults.measured());
        assertEquals(0.0, defaults.tolerance());
        assertEquals(Path.of("target", "week2-comparison"), defaults.outputDirectory());

        var custom = PricingComparisonCli.parseArguments(new String[]{
                "--counts=64,32",
                "--seed=99",
                "--warmup=1",
                "--measured=2",
                "--tolerance=1e-4",
                "--output-dir=target/custom-week2"
        });
        assertEquals(List.of(64, 32), custom.counts());
        assertEquals(99L, custom.seed());
        assertEquals(1, custom.warmup());
        assertEquals(2, custom.measured());
        assertEquals(1e-4, custom.tolerance());
        assertEquals(Path.of("target/custom-week2"), custom.outputDirectory());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "--counts=0",
            "--counts=-5",
            "--counts=10,10",
            "--counts=10,",
            "--counts=abc",
            "--seed=not-a-number",
            "--warmup=-1",
            "--measured=0",
            "--measured=-2",
            "--tolerance=-0.001",
            "--tolerance=NaN",
            "--tolerance=Infinity",
            "--tolerance=bad",
            "--output-dir=",
            "--unknown=1",
            "missing-equals"
    })
    void rejectsInvalidCliArguments(String option) {
        assertThrows(IllegalArgumentException.class,
                () -> PricingComparisonCli.parseArguments(new String[]{option}));
    }

    @Test
    void rejectsDuplicateOptionsAndNullArguments() {
        assertThrows(NullPointerException.class, () -> PricingComparisonCli.parseArguments(null));
        assertThrows(IllegalArgumentException.class, () -> PricingComparisonCli.parseArguments(new String[]{null}));
        assertThrows(IllegalArgumentException.class,
                () -> PricingComparisonCli.parseArguments(new String[]{"--seed=1", "--seed=2"}));
    }

    @Test
    void printsHelpWithoutCreatingReportFiles() throws IOException {
        var outBytes = new ByteArrayOutputStream();
        var errBytes = new ByteArrayOutputStream();
        int exitCode = PricingComparisonCli.run(
                new String[]{"--help"},
                new PrintStream(outBytes, true, StandardCharsets.UTF_8),
                new PrintStream(errBytes, true, StandardCharsets.UTF_8));

        assertEquals(0, exitCode);
        assertTrue(outBytes.toString(StandardCharsets.UTF_8).contains("Usage: PricingComparisonCli"));
        assertEquals("", errBytes.toString(StandardCharsets.UTF_8));
    }

    @Test
    void returnsExitCodeTwoForInvalidCommandLineFlags() throws IOException {
        var outBytes = new ByteArrayOutputStream();
        var errBytes = new ByteArrayOutputStream();
        int exitCode = PricingComparisonCli.run(
                new String[]{"--tolerance=-1"},
                new PrintStream(outBytes, true, StandardCharsets.UTF_8),
                new PrintStream(errBytes, true, StandardCharsets.UTF_8));

        assertEquals(2, exitCode);
        assertTrue(errBytes.toString(StandardCharsets.UTF_8).contains("Usage: PricingComparisonCli"));
    }

    @Test
    void runsScalarVerificationAndWritesComparisonCsvFiles() throws IOException {
        var outBytes = new ByteArrayOutputStream();
        var errBytes = new ByteArrayOutputStream();
        Path outputDir = temporaryDirectory.resolve("cli-out");

        int exitCode = PricingComparisonCli.run(
                new String[]{
                        "--counts=250,500",
                        "--seed=42",
                        "--warmup=0",
                        "--measured=2",
                        "--tolerance=0.0",
                        "--output-dir=" + outputDir
                },
                new PrintStream(outBytes, true, StandardCharsets.UTF_8),
                new PrintStream(errBytes, true, StandardCharsets.UTF_8));

        assertEquals(0, exitCode, () -> errBytes.toString(StandardCharsets.UTF_8));
        assertEquals("", errBytes.toString(StandardCharsets.UTF_8));

        String stdout = outBytes.toString(StandardCharsets.UTF_8);
        assertTrue(stdout.contains("PanamaMatrix Week 2 pricing comparison"));
        assertTrue(stdout.contains("Summary CSV:"));
        assertTrue(stdout.contains("Trials CSV:"));

        var summaryLines = Files.readAllLines(outputDir.resolve(ComparisonCsvExporter.SUMMARY_FILE_NAME));
        var trialLines = Files.readAllLines(outputDir.resolve(ComparisonCsvExporter.TRIALS_FILE_NAME));
        assertEquals(3, summaryLines.size());
        assertEquals(9, trialLines.size());
        assertTrue(summaryLines.get(1).endsWith(",0.0,0.0,true"));
        assertTrue(summaryLines.get(2).endsWith(",0.0,0.0,true"));
    }

    @Test
    void returnsNonZeroWhenCandidateExceedsToleranceWhileStillSavingReports() throws IOException {
        var outBytes = new ByteArrayOutputStream();
        var errBytes = new ByteArrayOutputStream();
        Path outputDir = temporaryDirectory.resolve("tolerance-fail");

        int exitCode = PricingComparisonCli.run(
                new String[]{
                        "--counts=500",
                        "--warmup=0",
                        "--measured=1",
                        "--tolerance=0.012345678901234567",
                        "--output-dir=" + outputDir
                },
                "Reference",
                (params, count, seed) -> {
                    spinDelay();
                    return 10.0;
                },
                "Candidate",
                (params, count, seed) -> {
                    spinDelay();
                    return 10.5;
                },
                new PrintStream(outBytes, true, StandardCharsets.UTF_8),
                new PrintStream(errBytes, true, StandardCharsets.UTF_8));

        assertEquals(1, exitCode);
        assertTrue(errBytes.toString(StandardCharsets.UTF_8).contains("exceeded maximum absolute tolerance"));
        var summaryLines = Files.readAllLines(outputDir.resolve(ComparisonCsvExporter.SUMMARY_FILE_NAME));
        assertTrue(summaryLines.get(1).endsWith(",0.5,0.012345678901234567,false"));
        assertTrue(Files.exists(outputDir.resolve(ComparisonCsvExporter.TRIALS_FILE_NAME)));
    }

    private static void spinDelay() {
        long start = System.nanoTime();
        while (System.nanoTime() - start < 50_000L) {
            Thread.onSpinWait();
        }
    }
}
