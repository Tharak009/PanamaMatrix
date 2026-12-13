package com.panamamatrix.memory;

import java.lang.foreign.ValueLayout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BulkMemoryIntegrationTest {
    @Test
    void bulkWritesThroughAnAlignedSliceAreVisibleInTheParentAndAlias() {
        try (var manager = OffHeapMemoryManager.allocateFloats(6)) {
            var parent = manager.segment();
            var slice = parent.asSlice(Float.BYTES, 4L * Float.BYTES);
            var store = new FloatMemoryStore(slice);
            var alias = new FloatMemoryStore(slice);
            parent.set(ValueLayout.JAVA_FLOAT, 0L, -11.0f);
            parent.set(ValueLayout.JAVA_FLOAT, Float.BYTES, -22.0f);
            parent.set(ValueLayout.JAVA_FLOAT, 5L * Float.BYTES, -33.0f);

            float[] source = {99.0f, 1.25f, 2.5f, -3.75f, 88.0f};
            store.writeBulk(1L, source, 1, 3);
            source[2] = -100.0f;

            assertArrayEquals(new float[]{-11.0f, -22.0f, 1.25f, 2.5f, -3.75f, -33.0f},
                    parent.toArray(ValueLayout.JAVA_FLOAT));
            assertEquals(1.25f, alias.get(1L));
            assertEquals(2.5f, alias.get(2L));
            assertEquals(-3.75f, alias.get(3L));
        }
    }

    @Test
    void bulkCopiesIntoDifferentAllocationsRemainIndependent() {
        try (var first = OffHeapMemoryManager.allocateFloats(3);
                var second = OffHeapMemoryManager.allocateFloats(3)) {
            var firstStore = new FloatMemoryStore(first.segment());
            var secondStore = new FloatMemoryStore(second.segment());
            firstStore.writeBulk(0L, new float[]{-1.0f, -2.0f, -3.0f});
            secondStore.writeBulk(0L, new float[]{4.0f, 5.0f, 6.0f});
            firstStore.writeBulk(1L, new float[]{-7.0f});

            assertArrayEquals(new float[]{-1.0f, -7.0f, -3.0f}, first.segment().toArray(ValueLayout.JAVA_FLOAT));
            assertArrayEquals(new float[]{4.0f, 5.0f, 6.0f}, second.segment().toArray(ValueLayout.JAVA_FLOAT));
        }
    }

    @Test
    void rejectedBulkWritesLeaveEveryParentByteIntact() {
        try (var manager = OffHeapMemoryManager.allocateFloats(6)) {
            var parent = manager.segment().fill((byte) 0x35);
            var store = new FloatMemoryStore(parent.asSlice(Float.BYTES, 3L * Float.BYTES));
            byte[] original = parent.toArray(ValueLayout.JAVA_BYTE);
            float[] values = {6.25f, 7.5f};

            // The write would fit in the parent, but would overrun the slice.
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(2L, values));
            assertArrayEquals(original, parent.toArray(ValueLayout.JAVA_BYTE));
            assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(0L, values, 1, 2));
            assertArrayEquals(original, parent.toArray(ValueLayout.JAVA_BYTE));
        }
    }

    @Test
    void bulkArgumentChecksPrecedeLivenessAndValidEmptyEndCopyStillChecksScope() {
        FloatMemoryStore store;
        try (var manager = OffHeapMemoryManager.allocateFloats(4)) {
            store = new FloatMemoryStore(manager.segment());
        }
        float[] source = {2.0f};
        assertThrows(NullPointerException.class, () -> store.writeBulk(-1L, null, 0, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(0L, source, 2, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> store.writeBulk(5L, source, 1, 0));
        assertThrows(IllegalStateException.class, () -> store.writeBulk(4L, source, 1, 0));
    }
}
