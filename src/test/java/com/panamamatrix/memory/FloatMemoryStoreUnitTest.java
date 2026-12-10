package com.panamamatrix.memory;

import java.lang.foreign.MemorySegment;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FloatMemoryStoreUnitTest {

    @Test
    void writesAndReadsFirstMiddleAndLastElementsWithoutNeighborCorruption() {
        try (var manager = OffHeapMemoryManager.allocateFloats(1024)) {
            var store = new FloatMemoryStore(manager.segment());
            assertEquals(1024L, store.capacity());

            long first = 0L;
            long middle = store.capacity() / 2L;
            long last = store.capacity() - 1L;

            store.set(first, 100.5f);
            store.set(first + 1L, 120.3f);
            store.set(middle, -42.25f);
            store.set(last - 1L, 0.001f);
            store.set(last, 999.75f);

            assertEquals(100.5f, store.get(first));
            assertEquals(120.3f, store.get(first + 1L));
            assertEquals(-42.25f, store.get(middle));
            assertEquals(0.001f, store.get(last - 1L));
            assertEquals(999.75f, store.get(last));

            // Overwriting middle element must leave neighbors untouched.
            store.set(middle, 314.15f);
            assertEquals(314.15f, store.get(middle));
            assertEquals(0.0f, store.get(middle - 1L));
            assertEquals(0.0f, store.get(middle + 1L));
        }
    }

    @Test
    void supportsSpecialFloatValues() {
        try (var manager = OffHeapMemoryManager.allocateFloats(6)) {
            var store = new FloatMemoryStore(manager.segment());

            store.set(0L, Float.MIN_VALUE);
            store.set(1L, Float.MAX_VALUE);
            store.set(2L, -0.0f);
            store.set(3L, Float.POSITIVE_INFINITY);
            store.set(4L, Float.NEGATIVE_INFINITY);
            store.set(5L, Float.NaN);

            assertEquals(Float.MIN_VALUE, store.get(0L));
            assertEquals(Float.MAX_VALUE, store.get(1L));
            assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(store.get(2L)));
            assertEquals(Float.POSITIVE_INFINITY, store.get(3L));
            assertEquals(Float.NEGATIVE_INFINITY, store.get(4L));
            assertTrue(Float.isNaN(store.get(5L)));
        }
    }

    @Test
    void rejectsInvalidSegmentsInConstructor() {
        assertThrows(NullPointerException.class, () -> new FloatMemoryStore(null));
        assertThrows(IllegalArgumentException.class,
                () -> new FloatMemoryStore(MemorySegment.ofArray(new byte[0])));
        assertThrows(IllegalArgumentException.class,
                () -> new FloatMemoryStore(MemorySegment.ofArray(new byte[6])));

        OffHeapMemoryManager manager = OffHeapMemoryManager.allocateFloats(4);
        MemorySegment closedSegment = manager.segment();
        manager.close();
        assertThrows(IllegalStateException.class, () -> new FloatMemoryStore(closedSegment));
    }

    @Test
    void rejectsOutOfBoundsIndexes() {
        try (var manager = OffHeapMemoryManager.allocateFloats(8)) {
            var store = new FloatMemoryStore(manager.segment());

            assertThrows(IndexOutOfBoundsException.class, () -> store.get(-1L));
            assertThrows(IndexOutOfBoundsException.class, () -> store.get(8L));
            assertThrows(IndexOutOfBoundsException.class, () -> store.get(Long.MAX_VALUE));

            assertThrows(IndexOutOfBoundsException.class, () -> store.set(-1L, 1.0f));
            assertThrows(IndexOutOfBoundsException.class, () -> store.set(8L, 1.0f));
        }
    }

    @Test
    void rejectsOperationsAfterArenaClosureAndFromOtherThreads() throws InterruptedException {
        OffHeapMemoryManager manager = OffHeapMemoryManager.allocateFloats(8);
        var store = new FloatMemoryStore(manager.segment());
        store.set(0L, 12.5f);

        var failure = new AtomicReference<Throwable>();
        Thread otherThread = new Thread(() -> {
            try {
                store.get(0L);
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        otherThread.start();
        otherThread.join();
        assertTrue(failure.get() instanceof WrongThreadException,
                "Expected WrongThreadException, got: " + failure.get());

        manager.close();
        assertThrows(IllegalStateException.class, () -> store.get(0L));
        assertThrows(IllegalStateException.class, () -> store.set(0L, 1.0f));
    }
}
