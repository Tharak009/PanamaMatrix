package com.panamamatrix.memory;

import java.lang.foreign.ValueLayout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MemoryIntegrationTest {
    @Test
    void mapsFloatIndexesToByteOffsetsInBothDirections() {
        try (var manager = OffHeapMemoryManager.allocateFloats(8)) {
            var segment = manager.segment();
            var store = new FloatMemoryStore(segment);

            store.set(2L, -12.5f);
            assertEquals(-12.5f, segment.get(ValueLayout.JAVA_FLOAT, 2L * Float.BYTES));

            segment.set(ValueLayout.JAVA_FLOAT, 6L * Float.BYTES, 31.25f);
            assertEquals(31.25f, store.get(6L));
        }
    }

    @Test
    void wrappersOverTheSameSegmentSeeEachOthersWrites() {
        try (var manager = OffHeapMemoryManager.allocateFloats(4)) {
            var first = new FloatMemoryStore(manager.segment());
            var second = new FloatMemoryStore(manager.segment());

            first.set(1L, 12.5f);
            assertEquals(12.5f, second.get(1L));
            second.set(1L, -4.0f);
            assertEquals(-4.0f, first.get(1L));
        }
    }

    @Test
    void separateAllocationsKeepDifferentValuesAtTheSameIndex() {
        try (var firstManager = OffHeapMemoryManager.allocateFloats(4);
                var secondManager = OffHeapMemoryManager.allocateFloats(4)) {
            var first = new FloatMemoryStore(firstManager.segment());
            var second = new FloatMemoryStore(secondManager.segment());

            first.set(1L, 6.25f);
            second.set(1L, -8.5f);
            assertEquals(6.25f, first.get(1L));
            assertEquals(-8.5f, second.get(1L));
        }
    }

    @Test
    void alignedSliceUsesItsOwnIndexOriginAndPreservesNeighboringFloats() {
        try (var manager = OffHeapMemoryManager.allocateFloats(4)) {
            var segment = manager.segment();
            var slice = new FloatMemoryStore(segment.asSlice(Float.BYTES, 2L * Float.BYTES));
            segment.set(ValueLayout.JAVA_FLOAT, 0L, 10.0f);
            segment.set(ValueLayout.JAVA_FLOAT, 3L * Float.BYTES, 40.0f);

            assertEquals(2L, slice.capacity());
            slice.set(0L, 20.0f);
            slice.set(1L, 30.0f);
            assertThrows(IndexOutOfBoundsException.class, () -> slice.set(slice.capacity(), -1.0f));

            assertEquals(10.0f, segment.get(ValueLayout.JAVA_FLOAT, 0L));
            assertEquals(20.0f, segment.get(ValueLayout.JAVA_FLOAT, Float.BYTES));
            assertEquals(30.0f, segment.get(ValueLayout.JAVA_FLOAT, 2L * Float.BYTES));
            assertEquals(40.0f, segment.get(ValueLayout.JAVA_FLOAT, 3L * Float.BYTES));
        }
    }

    @Test
    void rejectsExtremeIndexesBeforeTheyCanWrapToValidByteOffsets() {
        try (var manager = OffHeapMemoryManager.allocateFloats(2)) {
            var store = new FloatMemoryStore(manager.segment());
            store.set(0L, 3.5f);
            store.set(1L, 7.5f);

            assertThrows(IndexOutOfBoundsException.class, () -> store.get(Long.MIN_VALUE));
            assertThrows(IndexOutOfBoundsException.class, () -> store.set(Long.MIN_VALUE, 99.0f));
            assertThrows(IndexOutOfBoundsException.class, () -> store.set(Long.MAX_VALUE, 99.0f));

            assertEquals(3.5f, store.get(0L));
            assertEquals(7.5f, store.get(1L));
        }
    }

    @Test
    void readOnlyViewAllowsReadsAndFfmRejectsWrites() {
        try (var manager = OffHeapMemoryManager.allocateFloats(4)) {
            var segment = manager.segment();
            segment.set(ValueLayout.JAVA_FLOAT, Float.BYTES, 16.0f);
            var store = new FloatMemoryStore(segment.asReadOnly());

            assertEquals(16.0f, store.get(1L));
            assertThrows(IllegalArgumentException.class, () -> store.set(1L, 99.0f));
            assertEquals(16.0f, segment.get(ValueLayout.JAVA_FLOAT, Float.BYTES));
        }
    }

    @Test
    void ffmRejectsFloatAccessOnAMisalignedNativeSlice() {
        try (var manager = OffHeapMemoryManager.allocateFloats(2)) {
            var segment = manager.segment();
            segment.set(ValueLayout.JAVA_FLOAT, 0L, 16.0f);
            segment.set(ValueLayout.JAVA_FLOAT, Float.BYTES, 24.0f);
            var store = new FloatMemoryStore(segment.asSlice(1L, Float.BYTES));

            assertThrows(IllegalArgumentException.class, () -> store.get(0L));
            assertThrows(IllegalArgumentException.class, () -> store.set(0L, 99.0f));
            assertEquals(16.0f, segment.get(ValueLayout.JAVA_FLOAT, 0L));
            assertEquals(24.0f, segment.get(ValueLayout.JAVA_FLOAT, Float.BYTES));
        }
    }
}
