package com.panamamatrix.memory;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryLifecycleTest {
    @Test
    void closingTheOwnerInvalidatesEveryStoreOverTheSegment() {
        FloatMemoryStore first;
        FloatMemoryStore second;
        try (var manager = OffHeapMemoryManager.allocateFloats(4)) {
            first = new FloatMemoryStore(manager.segment());
            second = new FloatMemoryStore(manager.segment());
            first.set(0L, 12.5f);
            assertEquals(12.5f, second.get(0L));
        }

        assertThrows(IllegalStateException.class, () -> first.get(0L));
        assertThrows(IllegalStateException.class, () -> second.set(0L, 19.0f));
    }

    @Test
    void closingOneManagerLeavesTheOtherManagerUsable() {
        try (var survivor = OffHeapMemoryManager.allocateFloats(4)) {
            var survivingStore = new FloatMemoryStore(survivor.segment());
            survivingStore.set(0L, 11.0f);
            FloatMemoryStore closedStore;
            try (var other = OffHeapMemoryManager.allocateFloats(4)) {
                closedStore = new FloatMemoryStore(other.segment());
                closedStore.set(0L, -11.0f);
            }

            assertThrows(IllegalStateException.class, () -> closedStore.get(0L));
            assertTrue(survivor.isOpen());
            assertEquals(11.0f, survivingStore.get(0L));
            survivingStore.set(0L, 17.0f);
            assertEquals(17.0f, survivingStore.get(0L));
        }
    }

    @Test
    void tryWithResourcesClosesTheArenaWhenTheWorkloadThrows() {
        var manager = OffHeapMemoryManager.allocateFloats(4);
        var workloadFailure = new IllegalArgumentException("intentional workload failure");

        var thrown = assertThrows(IllegalArgumentException.class, () -> {
            try (manager) {
                var store = new FloatMemoryStore(manager.segment());
                store.set(0L, 6.0f);
                throw workloadFailure;
            }
        });

        assertSame(workloadFailure, thrown);
        assertFalse(manager.isOpen());
        assertThrows(IllegalStateException.class, manager::segment);
    }

    @Test
    void crossThreadWriteIsRejectedAndOwnerCanStillWrite() {
        try (var manager = OffHeapMemoryManager.allocateFloats(4)) {
            var store = new FloatMemoryStore(manager.segment());
            store.set(0L, 5.0f);

            assertRejectedFromNonOwner(() -> store.set(0L, -5.0f));
            assertEquals(5.0f, store.get(0L));
            store.set(0L, 6.0f);
            assertEquals(6.0f, store.get(0L));
        }
    }

    @Test
    void crossThreadCloseIsRejectedAndOwnerKeepsAccess() {
        try (var manager = OffHeapMemoryManager.allocateFloats(4)) {
            var store = new FloatMemoryStore(manager.segment());
            store.set(0L, 9.0f);

            assertRejectedFromNonOwner(manager::close);
            assertTrue(manager.isOpen());
            assertEquals(9.0f, store.get(0L));
            store.set(0L, 13.0f);
            assertEquals(13.0f, store.get(0L));
        }
    }

    @Test
    void repeatedAllocationsDoNotReviveAPreviouslyClosedStore() {
        FloatMemoryStore oldStore;
        try (var manager = OffHeapMemoryManager.allocateFloats(8)) {
            oldStore = new FloatMemoryStore(manager.segment());
            oldStore.set(0L, 99.0f);
        }

        for (int cycle = 0; cycle < 8; cycle++) {
            FloatMemoryStore newStore;
            try (var manager = OffHeapMemoryManager.allocateFloats(8)) {
                newStore = new FloatMemoryStore(manager.segment());
                newStore.set(0L, (float) cycle);
                assertThrows(IllegalStateException.class, () -> oldStore.get(0L));
                assertEquals((float) cycle, newStore.get(0L));
            }
            assertThrows(IllegalStateException.class, () -> newStore.get(0L));
        }
    }

    private static void assertRejectedFromNonOwner(Runnable operation) {
        var task = new FutureTask<Void>(operation, null);
        Thread.ofVirtual().start(task);
        try {
            var failure = assertThrows(ExecutionException.class, () -> task.get(5, TimeUnit.SECONDS));
            assertInstanceOf(WrongThreadException.class, failure.getCause());
        } finally {
            task.cancel(true);
        }
    }
}
