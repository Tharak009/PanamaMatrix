package com.panamamatrix.ingestion;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OffHeapTickStoreTest {

    @Test
    void verifiesFixed48ByteLayoutAlignmentAndDayCountConversion() {
        assertEquals(48L, OffHeapTickLayout.TICK_BYTE_SIZE);
        assertEquals(8L, OffHeapTickLayout.TICK_ALIGNMENT);
        assertEquals(0L, OffHeapTickLayout.SEQUENCE_ID_OFFSET);
        assertEquals(8L, OffHeapTickLayout.SPOT_OFFSET);
        assertEquals(16L, OffHeapTickLayout.STRIKE_OFFSET);
        assertEquals(24L, OffHeapTickLayout.RATE_OFFSET);
        assertEquals(32L, OffHeapTickLayout.VOLATILITY_OFFSET);
        assertEquals(40L, OffHeapTickLayout.MATURITY_OFFSET);

        assertEquals(1.0, OffHeapTickLayout.maturityYearsFromDays(10.0, 375.0), 1e-15);
        assertEquals(0.0, OffHeapTickLayout.maturityYearsFromDays(375.0, 375.0), 1e-15);
        assertThrows(IllegalArgumentException.class,
                () -> OffHeapTickLayout.maturityYearsFromDays(376.0, 375.0));
        assertThrows(IllegalArgumentException.class,
                () -> OffHeapTickLayout.maturityYearsFromDays(Double.NaN, 375.0));
    }

    @Test
    void writesReadsSlicesAndUnpacksTicksWithoutNeighborCorruption() {
        try (OffHeapTickStore store = OffHeapTickStore.allocate(16L)) {
            assertEquals(16L, store.capacity());
            assertEquals(16L * 48L, store.byteSize());
            assertTrue(store.isOpen());
            assertEquals(0L, store.segment().address() % 8L);

            var tick0 = new MarketTick(1001L, 100.0, 100.0, 0.05, 0.20, 1.0);
            var tick1 = new MarketTick(1002L, 105.5, 100.0, -0.01, 0.0, 0.25);
            var tickLast = new MarketTick(1016L, 250.25, 100.0, 0.0, 0.60, 0.0);

            store.write(0L, tick0);
            store.write(1L, tick1);
            store.write(15L, tickLast);

            assertEquals(tick0, store.read(0L));
            assertEquals(tick1, store.read(1L));
            assertEquals(tickLast, store.read(15L));

            assertEquals(1002L, store.readSequenceId(1L));
            assertEquals(105.5, store.readSpot(1L));
            assertEquals(100.0, store.readStrike(1L));
            assertEquals(-0.01, store.readRate(1L));
            assertEquals(0.0, store.readVolatility(1L));
            assertEquals(0.25, store.readTimeToMaturityYears(1L));

            // Zero-copy bounded slice
            MemorySegment slice = store.slice(0L, 2L);
            assertEquals(96L, slice.byteSize());
            assertEquals(1001L, slice.get(ValueLayout.JAVA_LONG, 0L));
            assertEquals(105.5, slice.get(ValueLayout.JAVA_DOUBLE, 48L + 8L));

            // Zero-allocation SoA unpack
            long[] seqs = new long[2];
            double[] spots = new double[2];
            double[] strikes = new double[2];
            double[] rates = new double[2];
            double[] vols = new double[2];
            double[] mats = new double[2];
            int unpacked = store.unpackBatch(0L, 2, seqs, spots, strikes, rates, vols, mats);
            assertEquals(2, unpacked);
            assertEquals(1001L, seqs[0]);
            assertEquals(1002L, seqs[1]);
            assertEquals(100.0, spots[0]);
            assertEquals(105.5, spots[1]);
            assertEquals(-0.01, rates[1]);
            assertEquals(0.0, vols[1]);
        }
    }

    @Test
    void rejectsInvalidInputsAndBoundsBeforeModifyingSlotMemory() {
        try (OffHeapTickStore store = OffHeapTickStore.allocate(4L)) {
            var sentinel = new MarketTick(42L, 110.0, 100.0, 0.03, 0.25, 0.5);
            store.write(1L, sentinel);

            assertThrows(IllegalArgumentException.class,
                    () -> store.write(1L, -1L, 100.0, 100.0, 0.05, 0.2, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> store.write(1L, 1L, 0.0, 100.0, 0.05, 0.2, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> store.write(1L, 1L, 100.0, -5.0, 0.05, 0.2, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> store.write(1L, 1L, 100.0, 100.0, Double.NaN, 0.2, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> store.write(1L, 1L, 100.0, 100.0, 0.05, -0.01, 1.0));
            assertThrows(IllegalArgumentException.class,
                    () -> store.write(1L, 1L, 100.0, 100.0, 0.05, 0.2, -0.1));

            // Existing slot value must remain intact after failed validation
            assertEquals(sentinel, store.read(1L));

            assertThrows(IndexOutOfBoundsException.class, () -> store.read(-1L));
            assertThrows(IndexOutOfBoundsException.class, () -> store.read(4L));
            assertThrows(IndexOutOfBoundsException.class, () -> store.read(Long.MAX_VALUE));
            assertThrows(IndexOutOfBoundsException.class, () -> store.read(Long.MIN_VALUE));
            assertThrows(IndexOutOfBoundsException.class, () -> store.slice(3L, 2L));
        }

        assertThrows(IllegalArgumentException.class, () -> OffHeapTickStore.allocate(0L));
        assertThrows(IllegalArgumentException.class, () -> OffHeapTickStore.allocate(-2L));
        assertThrows(IllegalArgumentException.class, () -> OffHeapTickStore.allocate(Long.MAX_VALUE));
    }

    @Test
    void enforcesWrapperValidationReadOnlyClosureAndThreadConfinement() throws InterruptedException {
        assertThrows(NullPointerException.class, () -> OffHeapTickStore.wrap(null));
        assertThrows(IllegalArgumentException.class,
                () -> OffHeapTickStore.wrap(MemorySegment.ofArray(new byte[40])));

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment raw = arena.allocate(96L, 8L);
            MemorySegment misaligned = arena.allocate(104L, 8L).asSlice(4L, 96L);
            assertThrows(IllegalArgumentException.class, () -> OffHeapTickStore.wrap(misaligned));

            OffHeapTickStore wrapped = OffHeapTickStore.wrap(raw);
            wrapped.write(0L, new MarketTick(1L, 100.0, 100.0, 0.05, 0.2, 1.0));
            // Closing non-owning wrapper leaves caller arena intact
            wrapped.close();
            assertTrue(arena.scope().isAlive());
            assertEquals(1L, wrapped.readSequenceId(0L));

            OffHeapTickStore readOnlyView = OffHeapTickStore.wrap(raw.asReadOnly());
            assertEquals(100.0, readOnlyView.readSpot(0L));
            assertThrows(IllegalArgumentException.class,
                    () -> readOnlyView.write(0L, 2L, 101.0, 100.0, 0.05, 0.2, 1.0));
        }

        OffHeapTickStore store = OffHeapTickStore.allocate(2L);
        store.write(0L, new MarketTick(7L, 99.0, 100.0, 0.04, 0.15, 0.5));

        var threadFailure = new AtomicReference<Throwable>();
        Thread other = new Thread(() -> {
            try {
                store.read(0L);
            } catch (Throwable t) {
                threadFailure.set(t);
            }
        });
        other.start();
        other.join();
        assertTrue(threadFailure.get() instanceof WrongThreadException);

        store.close();
        assertFalse(store.isOpen());
        assertThrows(IllegalStateException.class, () -> store.read(0L));
        assertThrows(IllegalStateException.class, () -> store.slice(0L, 1L));
        assertThrows(IllegalStateException.class, store::segment);
    }
}
