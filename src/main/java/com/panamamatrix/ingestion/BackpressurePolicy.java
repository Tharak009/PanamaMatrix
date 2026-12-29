package com.panamamatrix.ingestion;

/**
 * Policy applied when the bounded off-heap tick ring has no free slot for reuse.
 */
public enum BackpressurePolicy {
    /**
     * Immediately reject and drop the incoming tick (incrementing {@code droppedTicks})
     * without blocking the producer or spilling onto the JVM heap.
     */
    REJECT_NEW,

    /**
     * Wait up to the configured timeout for a consumer to free a slot before dropping
     * the incoming tick (incrementing {@code droppedTicks}).
     */
    BLOCK_WITH_TIMEOUT
}
