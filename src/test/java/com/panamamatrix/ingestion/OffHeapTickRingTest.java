package com.panamamatrix.ingestion;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OffHeapTickRingTest {

    @Test
    void validatesPowerOfTwoCapacityAndArguments() {
        assertThrows(IllegalArgumentException.class, () -> OffHeapTickRing.allocate(0));
        assertThrows(IllegalArgumentException.class, () -> OffHeapTickRing.allocate(-4));
        assertThrows(IllegalArgumentException.class, () -> OffHeapTickRing.allocate(6));
        assertThrows(IllegalArgumentException.class,
                () -> OffHeapTickRing.allocate(OffHeapTickRing.MAX_CAPACITY * 2));
        assertThrows(NullPointerException.class,
                () -> OffHeapTickRing.allocate(8, null, Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> OffHeapTickRing.allocate(8, BackpressurePolicy.REJECT_NEW, Duration.ofMillis(-1)));
    }

    @Test
    void reusesPreallocatedOffHeapSlotsAcrossMultipleLapsWithoutCorruption() {
        var source = SeededTickSource.withDefaults(42L);
        var observedSequences = new ArrayList<Long>();
        var batchSizes = new ArrayList<Integer>();

        try (OffHeapTickRing ring = OffHeapTickRing.allocate(8)) {
            // Submit 20 ticks across an 8-slot ring in waves so slots are reused across 2.5 laps
            for (int wave = 0; wave < 4; wave++) {
                for (int j = 0; j < 5; j++) {
                    assertTrue(ring.offer(source.nextTick()));
                }
                ring.drainAvailable(4, (store, startSlot, count) -> {
                    batchSizes.add(count);
                    assertTrue(startSlot + count <= store.capacity());
                    for (int k = 0; k < count; k++) {
                        observedSequences.add(store.readSequenceId(startSlot + k));
                    }
                });
            }

            IngestionMetrics metrics = ring.metrics();
            assertEquals(20L, metrics.submittedTicks());
            assertEquals(20L, metrics.acceptedTicks());
            assertEquals(0L, metrics.droppedTicks());
            assertEquals(20L, metrics.processedTicks());
            assertEquals(0L, metrics.failedTicks());
            assertEquals(0L, metrics.inFlightTicks());
            assertEquals(20, observedSequences.size());
            for (int i = 0; i < 20; i++) {
                assertEquals(i + 1L, observedSequences.get(i));
            }
            assertTrue(batchSizes.stream().allMatch(size -> size >= 1 && size <= 4));
        }
    }

    @Test
    void rejectsOverflowingTicksWhenRingIsFullUnderRejectNewPolicy() {
        var source = SeededTickSource.withDefaults(7L);

        try (OffHeapTickRing ring = OffHeapTickRing.allocate(4)) {
            for (int i = 0; i < 4; i++) {
                assertTrue(ring.offer(source.nextTick()));
            }
            // Ring is full: 2 additional ticks must drop without heap fallback
            assertFalse(ring.offer(source.nextTick()));
            assertFalse(ring.offer(source.nextTick()));

            var readIds = new ArrayList<Long>();
            ring.drainAvailable(4, (store, startSlot, count) -> {
                for (int i = 0; i < count; i++) {
                    readIds.add(store.readSequenceId(startSlot + i));
                }
            });

            assertEquals(List.of(1L, 2L, 3L, 4L), readIds);

            // Slots are free for reuse after drain
            assertTrue(ring.offer(source.nextTick()));
            ring.drainAvailable(4, (store, startSlot, count) -> {
                for (int i = 0; i < count; i++) {
                    readIds.add(store.readSequenceId(startSlot + i));
                }
            });
            assertEquals(List.of(1L, 2L, 3L, 4L, 7L), readIds);

            IngestionMetrics metrics = ring.metrics();
            assertEquals(7L, metrics.submittedTicks());
            assertEquals(5L, metrics.acceptedTicks());
            assertEquals(2L, metrics.droppedTicks());
            assertEquals(5L, metrics.processedTicks());
            assertEquals(0L, metrics.inFlightTicks());
        }
    }

    @Test
    void tracksArithmeticFailuresWithoutBreakingDrainOrInvariants() {
        try (OffHeapTickRing ring = OffHeapTickRing.allocate(8)) {
            for (long seq = 1L; seq <= 6L; seq++) {
                assertTrue(ring.offer(seq, 100.0 + seq, 100.0, 0.05, 0.20, 1.0));
            }

            AtomicInteger batchNum = new AtomicInteger();
            ring.drainAvailable(2, (store, startSlot, count) -> {
                if (batchNum.incrementAndGet() == 2) {
                    throw new ArithmeticException("Simulated overflow on batch 2");
                }
            });

            IngestionMetrics metrics = ring.metrics();
            assertEquals(6L, metrics.submittedTicks());
            assertEquals(6L, metrics.acceptedTicks());
            assertEquals(0L, metrics.droppedTicks());
            assertEquals(4L, metrics.processedTicks());
            assertEquals(2L, metrics.failedTicks());
            assertEquals(1L, metrics.failedBatches());
            assertEquals(0L, metrics.inFlightTicks());
            assertEquals(metrics.acceptedTicks(), metrics.processedTicks() + metrics.failedTicks());
        }
    }

    @Test
    void waitsForSpaceUnderBlockWithTimeoutAndShutsDownWorkerBeforeClosingArena() throws Exception {
        var source = SeededTickSource.withDefaults(11L);
        var drained = new ArrayList<Long>();
        var firstBatchSeen = new CountDownLatch(1);

        OffHeapTickRing ring = OffHeapTickRing.allocate(
                4, BackpressurePolicy.BLOCK_WITH_TIMEOUT, Duration.ofMillis(500));

        // 1. Timeout expires cleanly if no consumer drains a full ring
        for (int i = 0; i < 4; i++) {
            assertTrue(ring.offer(source.nextTick()));
        }
        OffHeapTickRing fullShortTimeout = OffHeapTickRing.allocate(
                2, BackpressurePolicy.BLOCK_WITH_TIMEOUT, Duration.ofMillis(5));
        try (fullShortTimeout) {
            assertTrue(fullShortTimeout.offer(1L, 100.0, 100.0, 0.05, 0.2, 1.0));
            assertTrue(fullShortTimeout.offer(2L, 100.0, 100.0, 0.05, 0.2, 1.0));
            assertFalse(fullShortTimeout.offer(3L, 100.0, 100.0, 0.05, 0.2, 1.0));
            assertEquals(1L, fullShortTimeout.metrics().droppedTicks());
        }

        // 2. Active consumer frees slots for producer and finishes draining before Arena closes
        try (ring) {
            ring.startConsumer(2, (store, startSlot, count) -> {
                for (int i = 0; i < count; i++) {
                    drained.add(store.readSequenceId(startSlot + i));
                }
                firstBatchSeen.countDown();
            });

            assertTrue(firstBatchSeen.await(2, TimeUnit.SECONDS));
            for (int i = 0; i < 12; i++) {
                assertTrue(ring.offer(source.nextTick()));
            }
            assertTrue(ring.awaitDrain(Duration.ofSeconds(2)));
        }

        assertFalse(ring.isOpen());
        assertFalse(ring.isAccepting());
        assertEquals(16L, ring.metrics().processedTicks());
        assertEquals(16, drained.size());
        assertThrows(IllegalStateException.class, () -> ring.offer(source.nextTick()));
    }
}
