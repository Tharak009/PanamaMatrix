package com.panamamatrix.week3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.panamamatrix.week3.Week3BaselineBenchmarkRunner.Config;
import com.panamamatrix.week3.Week3BaselineBenchmarkRunner.Mode;
import com.panamamatrix.week3.Week3BaselineBenchmarkRunner.TrialMetrics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Week3BaselineBenchmarkTest {

    @Test
    void runsSmallFixedWorkloadAndWritesValidMetricsCsv(@TempDir Path tempDir)
            throws IOException, InterruptedException {
        Path csvPath = tempDir.resolve("day4-smoke.csv");
        Config config = new Config(256, 1024, 256, 32, 42L, 1, Mode.VECTOR, csvPath);

        List<TrialMetrics> metricsList = Week3BaselineBenchmarkRunner.runBenchmark(config);
        assertEquals(1, metricsList.size());

        TrialMetrics m = metricsList.getFirst();
        assertEquals("vector", m.mode());
        assertEquals(1280L, m.submittedTicks());
        assertEquals(1280L, m.acceptedTicks());
        assertEquals(1280L, m.processedTicks());
        assertEquals(0L, m.droppedTicks());
        assertEquals(0L, m.failedTicks());
        assertTrue(m.accountingOk());
        assertTrue(m.arenaClosed());

        assertTrue(m.ticksPerSecond() > 0.0);
        assertTrue(m.batchesPerSecond() > 0.0);
        assertTrue(m.latencyP50Ns() >= 0L);
        assertTrue(m.latencyP50Ns() <= m.latencyP95Ns());
        assertTrue(m.latencyP95Ns() <= m.latencyP99Ns());
        assertTrue(m.latencyP99Ns() <= m.latencyMaxNs());
        assertTrue(m.totalAllocatedBytes() >= 0L);
        assertTrue(m.allocatedBytesPerTick() >= 0.0);
        assertTrue(m.gcCount() >= 0L);
        assertTrue(m.gcPauseMs() >= 0L);

        Week3BaselineBenchmarkRunner.writeCsv(csvPath, metricsList);
        List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).startsWith("run_id,trial,mode,seed,"));
        assertTrue(lines.get(1).contains(",vector,42,256,1024,256,32,BLOCK_WITH_TIMEOUT,"));
    }

    @Test
    void validatesConfigurationAndCliArguments() {
        assertThrows(IllegalArgumentException.class,
                () -> new Config(0, 100, 100, 16, 42L, 1, Mode.VECTOR, Path.of("out.csv")));
        assertThrows(IllegalArgumentException.class,
                () -> Week3BaselineBenchmarkRunner.parseArgs(new String[]{"--unknown=1"}));

        Config parsed = Week3BaselineBenchmarkRunner.parseArgs(new String[]{
                "--warmup=256", "--measured=1024", "--ring-capacity=256",
                "--batch-size=32", "--seed=99", "--trials=2", "--mode=both",
                "--output-csv=target/test.csv"
        });
        assertEquals(256, parsed.warmupTicks());
        assertEquals(1024, parsed.measuredTicks());
        assertEquals(256, parsed.ringCapacity());
        assertEquals(32, parsed.batchSize());
        assertEquals(99L, parsed.seed());
        assertEquals(2, parsed.trials());
        assertEquals(Mode.BOTH, parsed.mode());
    }
}
