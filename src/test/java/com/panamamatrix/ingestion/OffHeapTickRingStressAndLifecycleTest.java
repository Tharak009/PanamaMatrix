package com.panamamatrix.ingestion;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OffHeapTickRingStressAndLifecycleTest {

    @Test
    void splitsWraparoundBatchesIntoContiguousSlicesAcrossRepeatedLaps() {
        var source = SeededTickSource.withDefaults(42L);
        var expected = new ArrayList<MarketTick>();
        var actual = new ArrayList<MarketTick>();
        var observedSlices = new ArrayList<String>();

        // 8-slot ring drained in uneven waves so read/write cursors cross slot 7 -> 0 repeatedly
        try (OffHeapTickRing ring = OffHeapTickRing.allocate(8)) {
            for (int i = 0; i < 5; i++) {
                MarketTick tick = source.nextTick();
                expected.add(tick);
                assertTrue(ring.offer(tick));
            }
            assertEquals(5, ring.drainAvailable(8, (store, startSlot, count) -> {
                observedSlices.add(startSlot + "+" + count);
                assertTrue(startSlot + count <= store.capacity());
                for (int i = 0; i < count; i++) {
                    actual.add(store.read(startSlot + i));
                }
            }));

            // Next 6 ticks start at slot 5 and wrap across 5..7 -> 0..2
            for (int lap = 0; lap < 20; lap++) {
                for (int j = 0; j < 6; j++) {
                    MarketTick tick = source.nextTick();
                    expected.add(tick);
                    assertTrue(ring.offer(tick));
                }
                int drained = ring.drainAvailable(6, (store, startSlot, count) -> {
                    observedSlices.add(startSlot + "+" + count);
                    assertTrue(startSlot + count <= store.capacity(),
                            "Batch must never cross ring wrap boundary");
                    MemorySegment zeroCopySlice = store.slice(startSlot, count);
                    assertEquals(count * OffHeapTickLayout.TICK_BYTE_SIZE, zeroCopySlice.byteSize());
                    for (int i = 0; i < count; i++) {
                        long seq = zeroCopySlice.get(
                                ValueLayout.JAVA_LONG, i * OffHeapTickLayout.TICK_BYTE_SIZE);
                        MarketTick tick = store.read(startSlot + i);
                        assertEquals(tick.sequenceId(), seq);
                        actual.add(tick);
                    }
                });
                assertEquals(6, drained);
            }

            assertTrue(observedSlices.contains("5+3"), "Expected wraparound prefix slice 5+3");
            assertTrue(observedSlices.contains("0+3"), "Expected wraparound suffix slice 0+3");
            assertEquals(expected, actual);
        }

        // Single-slot power-of-two ring (capacity = 1) must wrap cleanly on every tick
        try (OffHeapTickRing singleSlot = OffHeapTickRing.allocate(1)) {
            for (long seq = 1L; seq <= 10L; seq++) {
                long expectedSeq = seq;
                assertTrue(singleSlot.offer(expectedSeq, 100.0 + expectedSeq, 100.0, 0.05, 0.2, 1.0));
                assertFalse(singleSlot.offer(99L, 100.0, 100.0, 0.05, 0.2, 1.0));
                assertEquals(1, singleSlot.drainAvailable(4, (store, startSlot, count) -> {
                    assertEquals(0L, startSlot);
                    assertEquals(1, count);
                    assertEquals(expectedSeq, store.readSequenceId(0L));
                }));
            }
            IngestionMetrics metrics = singleSlot.metrics();
            assertEquals(20L, metrics.submittedTicks());
            assertEquals(10L, metrics.acceptedTicks());
            assertEquals(10L, metrics.droppedTicks());
            assertEquals(10L, metrics.processedTicks());
        }
    }

    @Test
    void handlesConcurrentMultiProducerPressureUnderRejectNewAndBlockWithTimeout() throws Exception {
        // 1. REJECT_NEW under heavy contention on a small 64-slot ring
        int producers = 4;
        int ticksPerProducer = 2_500;
        Set<Long> seenUnderReject = Collections.synchronizedSet(new HashSet<>());
        try (OffHeapTickRing ring = OffHeapTickRing.allocate(64, BackpressurePolicy.REJECT_NEW, Duration.ZERO)) {
            ring.startConsumer(16, (store, startSlot, count) -> {
                for (int i = 0; i < count; i++) {
                    assertTrue(seenUnderReject.add(store.readSequenceId(startSlot + i)),
                            "Duplicate tick sequence observed");
                }
            });

            runConcurrentProducers(ring, producers, ticksPerProducer);
            assertTrue(ring.awaitDrain(Duration.ofSeconds(5)));

            IngestionMetrics m = ring.metrics();
            assertEquals((long) producers * ticksPerProducer, m.submittedTicks());
            assertEquals(m.submittedTicks(), m.acceptedTicks() + m.droppedTicks());
            assertEquals(m.acceptedTicks(), m.processedTicks());
            assertEquals(0L, m.failedTicks());
            assertEquals(0L, m.inFlightTicks());
            assertEquals(m.processedTicks(), seenUnderReject.size());
        }

        // 2. BLOCK_WITH_TIMEOUT delivers zero drops when timeout allows consumer catch-up
        int blockTicksPerProducer = 500;
        Set<Long> seenUnderBlock = Collections.synchronizedSet(new HashSet<>());
        try (OffHeapTickRing ring = OffHeapTickRing.allocate(
                32, BackpressurePolicy.BLOCK_WITH_TIMEOUT, Duration.ofSeconds(2))) {
            ring.startConsumer(8, (store, startSlot, count) -> {
                for (int i = 0; i < count; i++) {
                    assertTrue(seenUnderBlock.add(store.readSequenceId(startSlot + i)));
                }
            });

            runConcurrentProducers(ring, producers, blockTicksPerProducer);
            assertTrue(ring.awaitDrain(Duration.ofSeconds(5)));

            IngestionMetrics m = ring.metrics();
            assertEquals((long) producers * blockTicksPerProducer, m.submittedTicks());
            assertEquals(0L, m.droppedTicks());
            assertEquals(m.submittedTicks(), m.acceptedTicks());
            assertEquals(m.acceptedTicks(), m.processedTicks());
            assertEquals(m.processedTicks(), seenUnderBlock.size());
        }
    }

    @Test
    void rejectsInvalidInputsWithoutUpdatingMetricsOrCorruptingOffHeapSlots() {
        try (OffHeapTickRing ring = OffHeapTickRing.allocate(4)) {
            assertTrue(ring.offer(10L, 100.0, 100.0, 0.05, 0.20, 1.0));

            assertThrows(NullPointerException.class, () -> ring.offer(null));
            assertThrows(IllegalArgumentException.class,
                    () -> ring.offer(-1L, 100.0, 100.0, 0.05, 0.20, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> ring.offer(11L, 0.0, 100.0, 0.05, 0.20, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> ring.offer(11L, 100.0, -10.0, 0.05, 0.20, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> ring.offer(11L, 100.0, 100.0, Double.POSITIVE_INFINITY, 0.20, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> ring.offer(11L, 100.0, 100.0, 0.05, -0.10, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> ring.offer(11L, 100.0, 100.0, 0.05, 0.20, -0.01));

            assertThrows(IllegalArgumentException.class,
                    () -> ring.drainAvailable(0, (s, i, c) -> { }));
            assertThrows(NullPointerException.class,
                    () -> ring.drainAvailable(4, null));
            assertThrows(IllegalArgumentException.class,
                    () -> ring.startConsumer(0, (s, i, c) -> { }));
            assertThrows(NullPointerException.class,
                    () -> ring.startConsumer(4, null));
            assertThrows(NullPointerException.class,
                    () -> ring.awaitDrain(null));

            IngestionMetrics beforeDrain = ring.metrics();
            assertEquals(1L, beforeDrain.submittedTicks());
            assertEquals(1L, beforeDrain.acceptedTicks());
            assertEquals(0L, beforeDrain.droppedTicks());

            var readTicks = new ArrayList<MarketTick>();
            assertEquals(1, ring.drainAvailable(4, (store, startSlot, count) -> {
                for (int i = 0; i < count; i++) {
                    readTicks.add(store.read(startSlot + i));
                }
            }));
            assertEquals(List.of(new MarketTick(10L, 100.0, 100.0, 0.05, 0.20, 1.0)), readTicks);
        }
    }

    @Test
    void drainsAcceptedTicksBeforeClosingSharedArenaAndRejectsPostCloseAccess() throws Exception {
        OffHeapTickRing ring = OffHeapTickRing.allocate(16);
        var capturedStore = new AtomicReference<OffHeapTickStore>();
        var capturedSlice = new AtomicReference<MemorySegment>();
        var consumerFailure = new AtomicReference<Throwable>();
        var consumerStarted = new CountDownLatch(1);
        var stopProducers = new AtomicBoolean(false);

        ring.startConsumer(4, (store, startSlot, count) -> {
            try {
                capturedStore.compareAndSet(null, store);
                capturedSlice.compareAndSet(null, store.slice(startSlot, count));
                assertTrue(store.isOpen());
                consumerStarted.countDown();
            } catch (Throwable failure) {
                consumerFailure.compareAndSet(null, failure);
            }
        });

        try (ExecutorService producers = Executors.newFixedThreadPool(2)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int p = 0; p < 2; p++) {
                final long base = (p + 1L) * 100_000L;
                futures.add(producers.submit(() -> {
                    long i = 0L;
                    while (!stopProducers.get() && i < 2_000L) {
                        try {
                            ring.offer(base + i, 100.0, 100.0, 0.05, 0.20, 1.0);
                        } catch (IllegalStateException closedDuringShutdown) {
                            break;
                        }
                        i++;
                    }
                }));
            }

            assertTrue(consumerStarted.await(2, TimeUnit.SECONDS));
            // Trigger ordered shutdown while producers are active
            ring.close();
            stopProducers.set(true);
            for (Future<?> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }
        }

        // Idempotent second close must be a safe no-op
        ring.close();

        assertEquals(null, consumerFailure.get());
        assertFalse(ring.isOpen());
        assertFalse(ring.isAccepting());

        IngestionMetrics finalMetrics = ring.metrics();
        assertEquals(finalMetrics.submittedTicks(), finalMetrics.acceptedTicks() + finalMetrics.droppedTicks());
        assertEquals(finalMetrics.acceptedTicks(), finalMetrics.processedTicks());
        assertEquals(0L, finalMetrics.inFlightTicks());

        // Captured store & segment slice must reject all access after Arena closes
        OffHeapTickStore store = capturedStore.get();
        MemorySegment slice = capturedSlice.get();
        assertFalse(store.isOpen());
        assertFalse(slice.scope().isAlive());
        assertThrows(IllegalStateException.class, () -> store.read(0L));
        assertThrows(IllegalStateException.class, () -> store.slice(0L, 1L));
        assertThrows(IllegalStateException.class, () -> slice.get(ValueLayout.JAVA_LONG, 0L));
        assertThrows(IllegalStateException.class, () -> ring.offer(1L, 100.0, 100.0, 0.05, 0.20, 1.0));
        assertThrows(IllegalStateException.class, () -> ring.drainAvailable(1, (s, st, c) -> { }));
    }

    private static void runConcurrentProducers(
            OffHeapTickRing ring, int producers, int ticksPerProducer) throws Exception {
        var ready = new CountDownLatch(producers);
        var go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(producers)) {
            List<Future<?>> futures = new ArrayList<>(producers);
            for (int p = 0; p < producers; p++) {
                final long offset = (long) p * ticksPerProducer + 1L;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    for (int i = 0; i < ticksPerProducer; i++) {
                        ring.offer(offset + i, 100.0 + (i % 10), 100.0, 0.05, 0.20, 1.0);
                    }
                    return null;
                }));
            }
            assertTrue(ready.await(2, TimeUnit.SECONDS));
            go.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        }
    }
}
