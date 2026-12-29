package com.panamamatrix.ingestion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeededTickSourceTest {

    @Test
    void generatesBitIdenticalTicksAcrossRunsForSameSeed() {
        var sourceA = SeededTickSource.withDefaults(42L);
        var sourceB = SeededTickSource.withDefaults(42L);

        try (OffHeapTickStore storeA = OffHeapTickStore.allocate(32L);
             OffHeapTickStore storeB = OffHeapTickStore.allocate(32L)) {
            sourceA.writeBatch(storeA, 0L, 24);
            for (int i = 0; i < 24; i++) {
                long seq = sourceB.writeNext(storeB, i);
                assertEquals(i + 1L, seq);
                assertEquals(storeA.read(i), storeB.read(i));
            }
            assertEquals(25L, sourceA.nextSequenceId());
            assertEquals(sourceA.nextTick(), sourceB.nextTick());
        }
    }

    @Test
    void producesValidOptionParametersAndDistinctSequencesAcrossSeeds() {
        var seed42 = SeededTickSource.withDefaults(42L);
        var seed99 = SeededTickSource.withDefaults(99L);

        boolean anySpotDiffers = false;
        for (int i = 0; i < 20; i++) {
            MarketTick t42 = seed42.nextTick();
            MarketTick t99 = seed99.nextTick();

            assertEquals(i + 1L, t42.sequenceId());
            assertTrue(Double.isFinite(t42.spot()) && t42.spot() > 0.0);
            assertTrue(t42.toOptionParameters().currentStockPrice() == t42.spot());

            if (Double.compare(t42.spot(), t99.spot()) != 0) {
                anySpotDiffers = true;
            }
        }
        assertTrue(anySpotDiffers);
        assertNotEquals(seed42.nextTick(), seed99.nextTick());
    }

    @Test
    void preservesZeroVolatilityAndZeroMaturityAndValidatesBounds() {
        var boundarySource = new SeededTickSource(7L, 100L, 100.0, 100.0, 0.0, 0.0, 0.0);
        MarketTick tick = boundarySource.nextTick();
        assertEquals(100L, tick.sequenceId());
        assertEquals(0.0, tick.volatility());
        assertEquals(0.0, tick.timeToMaturityYears());
        assertEquals(0.0, tick.rate());

        try (OffHeapTickStore store = OffHeapTickStore.allocate(4L)) {
            assertThrows(NullPointerException.class, () -> boundarySource.writeNext(null, 0L));
            assertThrows(IllegalArgumentException.class, () -> boundarySource.writeBatch(store, 0L, -1));
            assertThrows(IndexOutOfBoundsException.class, () -> boundarySource.writeBatch(store, 2L, 3));
        }
    }
}
