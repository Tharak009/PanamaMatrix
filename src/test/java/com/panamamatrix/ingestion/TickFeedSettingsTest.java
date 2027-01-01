package com.panamamatrix.ingestion;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TickFeedSettingsTest {

    @Test
    void providesSafeDefaultsAndFactoryHelpers() {
        TickFeedSettings defaults = TickFeedSettings.defaults();
        assertEquals(TickFeedSettings.DEFAULT_TICK_COUNT, defaults.tickCount());
        assertEquals(TickFeedSettings.DEFAULT_SEED, defaults.seed());
        assertEquals(TickFeedSettings.DEFAULT_CAPACITY, defaults.capacity());
        assertEquals(TickFeedSettings.DEFAULT_BATCH_SIZE, defaults.batchSize());
        assertEquals(BackpressurePolicy.REJECT_NEW, defaults.backpressurePolicy());
        assertEquals(TickFeedSettings.DEFAULT_BACKPRESSURE_TIMEOUT, defaults.backpressureTimeout());
        assertEquals((long) OffHeapTickRing.DEFAULT_CAPACITY * OffHeapTickLayout.TICK_BYTE_SIZE,
                defaults.offHeapBytes());

        TickFeedSettings smallCap = TickFeedSettings.of(500, -7L, 16);
        assertEquals(500, smallCap.tickCount());
        assertEquals(-7L, smallCap.seed());
        assertEquals(16, smallCap.capacity());
        assertEquals(16, smallCap.batchSize());

        try (OffHeapTickRing ring = smallCap.allocateRing()) {
            assertEquals(16, ring.capacity());
            assertTrue(ring.isOpen());
            assertTrue(ring.offer(smallCap.newSeededSource().nextTick()));
        }
    }

    @Test
    void validatesLimitsForTickCountCapacityBatchAndTimeout() {
        // Boundary valid configurations
        TickFeedSettings min = new TickFeedSettings(
                TickFeedSettings.MIN_TICK_COUNT,
                Long.MIN_VALUE,
                TickFeedSettings.MIN_CAPACITY,
                TickFeedSettings.MIN_BATCH_SIZE,
                BackpressurePolicy.REJECT_NEW,
                TickFeedSettings.MIN_BACKPRESSURE_TIMEOUT);
        assertEquals(1, min.tickCount());

        TickFeedSettings max = new TickFeedSettings(
                TickFeedSettings.MAX_TICK_COUNT,
                Long.MAX_VALUE,
                TickFeedSettings.MAX_CAPACITY,
                TickFeedSettings.MAX_BATCH_SIZE,
                BackpressurePolicy.BLOCK_WITH_TIMEOUT,
                TickFeedSettings.MAX_BACKPRESSURE_TIMEOUT);
        assertEquals(TickFeedSettings.MAX_TICK_COUNT, max.tickCount());
        assertEquals(OffHeapTickRing.MAX_CAPACITY, max.capacity());

        // Out-of-bounds tickCount
        assertThrows(IllegalArgumentException.class, () -> TickFeedSettings.validateTickCount(0));
        assertThrows(IllegalArgumentException.class, () -> TickFeedSettings.validateTickCount(-5));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.validateTickCount(TickFeedSettings.MAX_TICK_COUNT + 1));

        // Out-of-bounds / non-power-of-two capacity
        assertThrows(IllegalArgumentException.class, () -> TickFeedSettings.validateCapacity(0));
        assertThrows(IllegalArgumentException.class, () -> TickFeedSettings.validateCapacity(-8));
        assertThrows(IllegalArgumentException.class, () -> TickFeedSettings.validateCapacity(100));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.validateCapacity(TickFeedSettings.MAX_CAPACITY * 2));

        // Out-of-bounds batchSize and timeout
        assertThrows(IllegalArgumentException.class, () -> TickFeedSettings.validateBatchSize(0));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.validateBatchSize(TickFeedSettings.MAX_BATCH_SIZE + 1));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.validateBackpressureTimeout(Duration.ofMillis(-1)));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.validateBackpressureTimeout(
                        TickFeedSettings.MAX_BACKPRESSURE_TIMEOUT.plusMillis(1)));
    }

    @Test
    void parsesStrictAndComposableCliArgumentsIncludingNegativeSeedsAndAliases() {
        TickFeedSettings parsedEquals = TickFeedSettings.parse(new String[]{
                "--ticks=5000",
                "--seed=-99",
                "--capacity=1024",
                "--batch=128",
                "--policy=block",
                "--backpressure-timeout-ms=250"
        });
        assertEquals(5000, parsedEquals.tickCount());
        assertEquals(-99L, parsedEquals.seed());
        assertEquals(1024, parsedEquals.capacity());
        assertEquals(128, parsedEquals.batchSize());
        assertEquals(BackpressurePolicy.BLOCK_WITH_TIMEOUT, parsedEquals.backpressurePolicy());
        assertEquals(Duration.ofMillis(250), parsedEquals.backpressureTimeout());

        // Space-separated values and long aliases
        TickFeedSettings.ParseResult composable = TickFeedSettings.parseKnown(new String[]{
                "--tick-count", "2000",
                "--seed", "-12345",
                "--ring-capacity", "512",
                "--batch-size", "32",
                "--collector=zgc",
                "--pricing", "vector",
                "--help"
        });
        assertTrue(composable.helpRequested());
        assertEquals(List.of("--collector=zgc", "--pricing", "vector"), composable.unrecognizedArgs());
        assertEquals(2000, composable.settings().tickCount());
        assertEquals(-12345L, composable.settings().seed());
        assertEquals(512, composable.settings().capacity());
        assertEquals(32, composable.settings().batchSize());

        assertFalse(TickFeedSettings.helpText().isBlank());
    }

    @Test
    void rejectsMalformedDuplicateOrOutOfRangeCliFlags() {
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--unknown=1"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--ticks=10", "--tick-count=20"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--ticks"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--ticks", "--seed=42"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--ticks="}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--ticks=abc"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--ticks=10000001"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--seed=99999999999999999999999"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--capacity=12"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--backpressure-timeout-ms=60001"}));
        assertThrows(IllegalArgumentException.class,
                () -> TickFeedSettings.parse(new String[]{"--help"}));
    }
}
