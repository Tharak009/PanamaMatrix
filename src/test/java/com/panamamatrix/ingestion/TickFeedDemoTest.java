package com.panamamatrix.ingestion;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TickFeedDemoTest {

    @Test
    void runsPacedDemoDeterministicallyWithZeroDropsAndCleanShutdown() throws Exception {
        var config = new TickFeedDemo.Config(
                200, 42L, 64, 16, BackpressurePolicy.REJECT_NEW, TickFeedDemo.Mode.PACED);

        var bytesA = new ByteArrayOutputStream();
        var bytesB = new ByteArrayOutputStream();
        TickFeedDemo.DemoResult resultA;
        TickFeedDemo.DemoResult resultB;
        try (var outA = new PrintStream(bytesA, true, StandardCharsets.UTF_8);
             var outB = new PrintStream(bytesB, true, StandardCharsets.UTF_8)) {
            resultA = TickFeedDemo.runDemo(config, outA);
            resultB = TickFeedDemo.runDemo(config, outB);
        }

        assertTrue(resultA.invariantsSatisfied());
        assertTrue(resultA.arenaClosed());
        assertEquals(200L, resultA.metrics().submittedTicks());
        assertEquals(200L, resultA.metrics().acceptedTicks());
        assertEquals(0L, resultA.metrics().droppedTicks());
        assertEquals(200L, resultA.metrics().processedTicks());
        assertEquals(0L, resultA.metrics().failedTicks());
        assertEquals(0L, resultA.metrics().inFlightTicks());

        assertEquals(1L, resultA.firstProcessed().sequenceId());
        assertEquals(200L, resultA.lastProcessed().sequenceId());
        assertEquals(resultA.firstProcessed(), resultB.firstProcessed());
        assertEquals(resultA.lastProcessed(), resultB.lastProcessed());

        String output = bytesA.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("Accounting invariants: PASSED"));
        assertTrue(output.contains("Arena closed: SUCCESS"));
    }

    @Test
    void runsSaturateModeVerifyingExactDropCountsAndAccounting() throws Exception {
        var config = new TickFeedDemo.Config(
                32, 42L, 8, 4, BackpressurePolicy.REJECT_NEW, TickFeedDemo.Mode.SATURATE);
        var bytes = new ByteArrayOutputStream();
        TickFeedDemo.DemoResult result;
        try (var out = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            result = TickFeedDemo.runDemo(config, out);
        }

        assertTrue(result.invariantsSatisfied());
        assertTrue(result.arenaClosed());
        assertEquals(32L, result.metrics().submittedTicks());
        assertEquals(8L, result.metrics().acceptedTicks());
        assertEquals(24L, result.metrics().droppedTicks());
        assertEquals(8L, result.metrics().processedTicks());
        assertEquals(8L, result.lastProcessed().sequenceId());
    }

    @Test
    void runsBlockWithTimeoutModeAndValidatesCliArguments() throws Exception {
        TickFeedDemo.Config parsed = TickFeedDemo.parseArguments(new String[]{
                "--ticks=100", "--seed=7", "--capacity=16", "--batch=8", "--policy=block", "--mode=paced"
        });
        assertEquals(100, parsed.ticks());
        assertEquals(7L, parsed.seed());
        assertEquals(16, parsed.capacity());
        assertEquals(8, parsed.batchSize());
        assertEquals(BackpressurePolicy.BLOCK_WITH_TIMEOUT, parsed.policy());
        assertEquals(TickFeedDemo.Mode.PACED, parsed.mode());

        var bytes = new ByteArrayOutputStream();
        TickFeedDemo.DemoResult result;
        try (var out = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            result = TickFeedDemo.runDemo(parsed, out);
        }
        assertTrue(result.invariantsSatisfied());
        assertTrue(result.arenaClosed());
        assertEquals(100L, result.metrics().processedTicks());
        assertEquals(0L, result.metrics().droppedTicks());

        // Help flag exits cleanly
        TickFeedDemo.main(new String[]{"--help"});

        assertThrows(IllegalArgumentException.class,
                () -> TickFeedDemo.parseArguments(new String[]{"--ticks=0"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedDemo.parseArguments(new String[]{"--ticks=10000001"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedDemo.parseArguments(new String[]{"--capacity=10"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedDemo.parseArguments(new String[]{"--policy=unknown"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedDemo.parseArguments(new String[]{"--mode=invalid"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedDemo.parseArguments(new String[]{"--ticks=10", "--ticks=20"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedDemo.parseArguments(new String[]{"--unknown=1"}));

        TickFeedDemo.Config spaceArgs = TickFeedDemo.parseArguments(new String[]{
                "--tick-count", "40", "--seed", "9", "--ring-capacity", "32", "--mode", "saturate"
        });
        assertEquals(40, spaceArgs.ticks());
        assertEquals(9L, spaceArgs.seed());
        assertEquals(32, spaceArgs.capacity());
        assertEquals(TickFeedDemo.Mode.SATURATE, spaceArgs.mode());
    }
}
