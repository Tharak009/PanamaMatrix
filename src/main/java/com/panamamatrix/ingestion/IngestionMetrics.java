package com.panamamatrix.ingestion;

/**
 * Immutable accounting snapshot for {@link OffHeapTickRing}.
 *
 * <p>Under normal operation and after quiescent drain:
 * <ul>
 *   <li>{@code submittedTicks == acceptedTicks + droppedTicks}</li>
 *   <li>{@code acceptedTicks == processedTicks + failedTicks} (when {@code inFlightTicks() == 0})</li>
 * </ul>
 */
public record IngestionMetrics(
        long submittedTicks,
        long acceptedTicks,
        long droppedTicks,
        long processedTicks,
        long failedTicks,
        long failedBatches,
        int ringCapacity,
        BackpressurePolicy backpressurePolicy) {

    /**
     * Returns ticks currently accepted into off-heap slots awaiting consumer completion.
     */
    public long inFlightTicks() {
        return acceptedTicks - processedTicks - failedTicks;
    }
}
