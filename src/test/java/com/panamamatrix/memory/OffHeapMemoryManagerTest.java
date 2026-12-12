package com.panamamatrix.memory;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OffHeapMemoryManagerTest {

    @Test
    void allocatesFloatsWithExpectedCapacityAndAlignment() {
        try (var manager = OffHeapMemoryManager.allocateFloats(256)) {
            assertTrue(manager.isOpen());
            assertEquals(256L, manager.floatCapacity());
            assertEquals(1024L, manager.byteSize());

            MemorySegment segment = manager.segment();
            assertTrue(segment.isNative());
            assertEquals(1024L, segment.byteSize());
            assertEquals(0L, segment.address() % ValueLayout.JAVA_FLOAT.byteAlignment());

            segment.set(ValueLayout.JAVA_FLOAT, 0L, 42.5f);
            assertEquals(42.5f, segment.get(ValueLayout.JAVA_FLOAT, 0L));
        }
    }

    @Test
    void allocatesBytesAndReportsFloatCapacity() {
        try (var manager = OffHeapMemoryManager.allocateBytes(4096L)) {
            assertTrue(manager.isOpen());
            assertEquals(4096L, manager.byteSize());
            assertEquals(1024L, manager.floatCapacity());
            assertEquals(4096L, manager.segment().byteSize());
        }
    }

    @Test
    void rejectsInvalidAllocationSizes() {
        assertThrows(IllegalArgumentException.class, () -> OffHeapMemoryManager.allocateFloats(0));
        assertThrows(IllegalArgumentException.class, () -> OffHeapMemoryManager.allocateFloats(-16));
        assertThrows(IllegalArgumentException.class,
                () -> OffHeapMemoryManager.allocateFloats(Long.MAX_VALUE));

        assertThrows(IllegalArgumentException.class, () -> OffHeapMemoryManager.allocateBytes(0));
        assertThrows(IllegalArgumentException.class, () -> OffHeapMemoryManager.allocateBytes(-4));
        assertThrows(IllegalArgumentException.class, () -> OffHeapMemoryManager.allocateBytes(6));
    }

    @Test
    void closesArenaDeterministicallyAndPreventsPostCloseAccess() {
        OffHeapMemoryManager manager = OffHeapMemoryManager.allocateFloats(16);
        MemorySegment segment = manager.segment();

        assertTrue(manager.isOpen());
        manager.close();
        assertFalse(manager.isOpen());

        // Idempotent close on the owning thread should succeed cleanly.
        manager.close();

        assertThrows(IllegalStateException.class, manager::segment);
        assertThrows(IllegalStateException.class, () -> segment.get(ValueLayout.JAVA_FLOAT, 0L));
    }

    @Test
    void enforcesConfinedThreadOwnership() throws InterruptedException {
        try (var manager = OffHeapMemoryManager.allocateFloats(8)) {
            MemorySegment segment = manager.segment();
            var failure = new AtomicReference<Throwable>();

            Thread otherThread = new Thread(() -> {
                try {
                    segment.get(ValueLayout.JAVA_FLOAT, 0L);
                } catch (Throwable t) {
                    failure.set(t);
                }
            });
            otherThread.start();
            otherThread.join();

            assertTrue(failure.get() instanceof WrongThreadException,
                    "Expected WrongThreadException on cross-thread access, got: " + failure.get());
        }
    }
}
