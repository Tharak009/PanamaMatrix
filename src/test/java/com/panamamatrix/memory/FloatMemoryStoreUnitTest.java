package com.panamamatrix.memory;

import java.lang.foreign.MemorySegment;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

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

    @Test
    void writeBulkCopiesFullArraySliceAndEndAlignedRangesWithSentinelsIntact() {
        try (var manager = OffHeapMemoryManager.allocateFloats(10)) {
            var store = new FloatMemoryStore(manager.segment());

            // Full array copy into matching segment
            float[] all = {1.5f, 2.5f, 3.5f, 4.5f, 5.5f, 6.5f, 7.5f, 8.5f, 9.5f, 10.5f};
            store.writeBulk(0L, all);
            for (int i = 0; i < all.length; i++) {
                assertEquals(all[i], store.get(i));
            }

            // Sentinel markers around nonzero destination slice
            store.set(0L, -111.0f);
            store.set(5L, -222.0f);
            float[] source = {99.0f, 10.25f, 20.5f, 30.75f, 40.0f, 88.0f};
            store.writeBulk(1L, source, 1, 4);

            assertEquals(-111.0f, store.get(0L));
            assertEquals(10.25f, store.get(1L));
            assertEquals(20.5f, store.get(2L));
            assertEquals(30.75f, store.get(3L));
            assertEquals(40.0f, store.get(4L));
            assertEquals(-222.0f, store.get(5L));

            // Copy ending exactly at the last valid index
            float[] tail = {77.0f, 88.5f};
            store.writeBulk(8L, tail);
            assertEquals(77.0f, store.get(8L));
            assertEquals(88.5f, store.get(9L));
        }
    }

    @Test
    void writeBulkValidatesNullSourceRangesAndDestinationWithoutPartialWrites() {
        try (var manager = OffHeapMemoryManager.allocateFloats(6)) {
            var store = new FloatMemoryStore(manager.segment());
            for (int i = 0; i < 6; i++) {
                store.set(i, 100.0f + i);
            }

            assertThrows(NullPointerException.class, () -> store.writeBulk(0L, null));
            assertThrows(NullPointerException.class, () -> store.writeBulk(0L, null, 0, 0));

            float[] data = {1.0f, 2.0f, 3.0f};
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(0L, data, -1, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(0L, data, 0, -1));
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(0L, data, 4, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(0L, data, 2, 2));
            assertThrows(IndexOutOfBoundsException.class,
                    () -> store.writeBulk(0L, data, 2, Integer.MAX_VALUE));

            // Destination overflows & extreme indexes
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(-1L, data));
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(Long.MIN_VALUE, data));
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(Long.MAX_VALUE, data));
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(4L, data)); // 1-element overrun
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(7L, new float[0]));
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(Long.MAX_VALUE, data, 0, 0));

            // Null source takes precedence over invalid indexes
            assertThrows(NullPointerException.class, () -> store.writeBulk(-1L, null, -1, -1));

            // No partial writes after any rejected call
            for (int i = 0; i < 6; i++) {
                assertEquals(100.0f + i, store.get(i));
            }
        }
    }

    @Test
    void writeBulkZeroLengthAndLifecycleConfinementReadOnlyAndMisalignedBehavior() throws InterruptedException {
        try (var manager = OffHeapMemoryManager.allocateFloats(4)) {
            var store = new FloatMemoryStore(manager.segment());
            store.set(0L, 1.0f);
            store.set(3L, 4.0f);

            float[] values = {9.0f, 8.0f};
            // Valid one-past-end zero-length no-op checks
            store.writeBulk(store.capacity(), values, values.length, 0);
            store.writeBulk(0L, new float[0]);
            assertEquals(1.0f, store.get(0L));
            assertEquals(4.0f, store.get(3L));

            // Cross-thread write (including zero-length) rejected and owner unaffected
            var nonZeroFailure = new AtomicReference<Throwable>();
            var zeroLengthFailure = new AtomicReference<Throwable>();
            Thread other = new Thread(() -> {
                try {
                    store.writeBulk(0L, values);
                } catch (Throwable t) {
                    nonZeroFailure.set(t);
                }
                try {
                    store.writeBulk(0L, values, 0, 0);
                } catch (Throwable t) {
                    zeroLengthFailure.set(t);
                }
            });
            other.start();
            other.join();
            assertTrue(nonZeroFailure.get() instanceof WrongThreadException);
            assertTrue(zeroLengthFailure.get() instanceof WrongThreadException);
            assertEquals(1.0f, store.get(0L));

            // Read-only view rejects writes (including zero-length)
            var readOnlyStore = new FloatMemoryStore(manager.segment().asReadOnly());
            assertThrows(IllegalArgumentException.class, () -> readOnlyStore.writeBulk(0L, values));
            assertThrows(IllegalArgumentException.class, () -> readOnlyStore.writeBulk(0L, values, 0, 0));

            // Misaligned slice rejects writes (including zero-length)
            var misalignedStore = new FloatMemoryStore(manager.segment().asSlice(1L, Float.BYTES));
            assertThrows(IllegalArgumentException.class, () -> misalignedStore.writeBulk(0L, new float[]{5.0f}));
            assertThrows(IllegalArgumentException.class, () -> misalignedStore.writeBulk(0L, values, 0, 0));
        }

        // Closed arena rejects both non-empty and zero-length bulk writes
        OffHeapMemoryManager closedManager = OffHeapMemoryManager.allocateFloats(4);
        var closedStore = new FloatMemoryStore(closedManager.segment());
        closedManager.close();
        assertThrows(IllegalStateException.class, () -> closedStore.writeBulk(0L, new float[]{1.0f}));
        assertThrows(IllegalStateException.class, () -> closedStore.writeBulk(0L, new float[0]));
    }

    @Test
    void streamsOneMebibyteInSmallReusableChunksWithoutLargeHeapAllocation() {
        long totalFloats = 262_144L; // 1 MiB = 262,144 floats
        int chunkSize = 4_000; // intentionally non-divisor so final chunk is partial (2,144 floats)
        float[] chunkBuffer = new float[chunkSize];

        try (var manager = OffHeapMemoryManager.allocateFloats(totalFloats)) {
            var store = new FloatMemoryStore(manager.segment());
            writeInChunks(store, chunkBuffer);

            assertEquals(0.5f, store.get(0L));
            assertEquals(3_999.5f, store.get(3_999L));
            assertEquals(4_000.5f, store.get(4_000L));
            assertEquals((totalFloats / 2L) + 0.5f, store.get(totalFloats / 2L));
            assertEquals((totalFloats - 1L) + 0.5f, store.get(totalFloats - 1L));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "panama.scaleTest", matches = "true")
    void scalesProgressivelyUpToOneGibibyteWithChunkedBulkWrites() {
        long[] byteSizes = {
                1L * 1024L * 1024L,      // 1 MiB
                64L * 1024L * 1024L,     // 64 MiB
                256L * 1024L * 1024L,    // 256 MiB
                1024L * 1024L * 1024L    // 1 GiB
        };
        float[] chunkBuffer = new float[65_536];

        for (long byteSize : byteSizes) {
            try (var manager = OffHeapMemoryManager.allocateBytes(byteSize)) {
                var store = new FloatMemoryStore(manager.segment());
                long count = store.capacity();
                assertEquals(byteSize / Float.BYTES, count);

                // Write beginning, middle, and trailing windows in chunks without large heap arrays
                fillChunk(chunkBuffer, 0L, chunkBuffer.length);
                store.writeBulk(0L, chunkBuffer);

                long midStart = (count / 2L) - (chunkBuffer.length / 2L);
                fillChunk(chunkBuffer, midStart, chunkBuffer.length);
                store.writeBulk(midStart, chunkBuffer);

                long tailStart = count - chunkBuffer.length;
                fillChunk(chunkBuffer, tailStart, chunkBuffer.length);
                store.writeBulk(tailStart, chunkBuffer);

                assertEquals(0.5f, store.get(0L));
                assertEquals((count / 2L) + 0.5f, store.get(count / 2L));
                assertEquals((count - 1L) + 0.5f, store.get(count - 1L));
            }
        }
    }

    private static void writeInChunks(FloatMemoryStore store, float[] buffer) {
        long total = store.capacity();
        long written = 0L;
        while (written < total) {
            int batch = (int) Math.min(buffer.length, total - written);
            fillChunk(buffer, written, batch);
            store.writeBulk(written, buffer, 0, batch);
            written += batch;
        }
    }

    private static void fillChunk(float[] buffer, long startIndex, int count) {
        for (int i = 0; i < count; i++) {
            buffer[i] = (startIndex + i) + 0.5f;
        }
    }
}
