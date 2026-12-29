package com.panamamatrix.ingestion;

/**
 * Callback invoked for a contiguous batch of published ticks inside {@link OffHeapTickRing}.
 *
 * <p>Every range {@code [startSlot, startSlot + count)} is guaranteed contiguous within the
 * ring's off-heap {@link java.lang.foreign.MemorySegment} without crossing the wrap boundary.
 */
@FunctionalInterface
public interface TickBatchHandler {

    /**
     * Processes {@code count} contiguous ticks starting at {@code startSlot}.
     *
     * @param store     shared off-heap tick store (valid for the duration of this callback)
     * @param startSlot zero-based starting slot index in {@code [0, store.capacity())}
     * @param count     positive number of contiguous slots in this batch
     */
    void onBatch(OffHeapTickStore store, long startSlot, int count);
}
