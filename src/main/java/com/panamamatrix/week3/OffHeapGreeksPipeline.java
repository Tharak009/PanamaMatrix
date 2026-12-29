package com.panamamatrix.week3;

import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import com.panamamatrix.greeks.GreeksResult;
import com.panamamatrix.greeks.VectorGreeks;
import com.panamamatrix.ingestion.BackpressurePolicy;
import com.panamamatrix.ingestion.IngestionMetrics;
import com.panamamatrix.ingestion.MarketTick;
import com.panamamatrix.ingestion.OffHeapTickRing;
import com.panamamatrix.ingestion.OffHeapTickStore;
import com.panamamatrix.week3.OffHeapGreeksBridge.BatchGreeksEvaluator;
import com.panamamatrix.week3.OffHeapGreeksBridge.IndexedGreeks;
import com.panamamatrix.week3.OffHeapGreeksBridge.ScratchBuffers;

/**
 * End-to-end Week 3 pipeline connecting {@link OffHeapTickRing} off-heap ingestion to batch
 * Black-Scholes Greeks evaluation via {@link OffHeapGreeksBridge}.
 *
 * <p>Preserves strict 1:1 {@code sequenceId} order across full 8-lane SIMD batches, tail
 * batches, and ring-wraparound splits; commits batch results transactionally only on success;
 * and enforces worker drain/join before releasing the underlying shared {@link java.lang.foreign.Arena}.
 */
public final class OffHeapGreeksPipeline implements AutoCloseable {

    private final OffHeapTickRing ring;
    private final int batchSize;
    private final BatchGreeksEvaluator evaluator;
    private final ScratchBuffers bridgeScratch;
    private final ScratchBuffers commitScratch;

    private final Object resultsLock = new Object();
    private final List<IndexedGreeks> committedResults = new ArrayList<>();
    private final AtomicInteger totalSimdRows = new AtomicInteger(0);
    private final AtomicInteger batchInvocations = new AtomicInteger(0);

    private OffHeapGreeksPipeline(
            OffHeapTickRing ring,
            int batchSize,
            BatchGreeksEvaluator evaluator) {
        this.ring = ring;
        this.batchSize = batchSize;
        this.evaluator = evaluator;
        this.bridgeScratch = new ScratchBuffers(batchSize);
        this.commitScratch = new ScratchBuffers(batchSize);
    }

    /** Creates a pipeline backed by {@link VectorGreeks#calculateBatch} and {@link BackpressurePolicy#REJECT_NEW}. */
    public static OffHeapGreeksPipeline create(int ringCapacity, int batchSize) {
        return create(
                ringCapacity,
                batchSize,
                BackpressurePolicy.REJECT_NEW,
                Duration.ZERO,
                VectorGreeks::calculateBatch);
    }

    /** Creates a configurable pipeline using a custom {@link BatchGreeksEvaluator} (e.g., scalar parity or fault injection). */
    public static OffHeapGreeksPipeline create(
            int ringCapacity,
            int batchSize,
            BackpressurePolicy backpressurePolicy,
            Duration backpressureTimeout,
            BatchGreeksEvaluator evaluator) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize must be positive: " + batchSize);
        }
        Objects.requireNonNull(evaluator, "evaluator must not be null");
        OffHeapTickRing ring = OffHeapTickRing.allocate(ringCapacity, backpressurePolicy, backpressureTimeout);
        return new OffHeapGreeksPipeline(ring, batchSize, evaluator);
    }

    /** Submits a validated {@link MarketTick} into the off-heap ring. */
    public boolean submit(MarketTick tick) {
        return ring.offer(tick);
    }

    /** Submits primitive tick fields directly into the off-heap ring without heap object allocation. */
    public boolean submit(
            long sequenceId,
            double spot,
            double strike,
            double rate,
            double volatility,
            double timeToMaturityYears) {
        return ring.offer(sequenceId, spot, strike, rate, volatility, timeToMaturityYears);
    }

    /** Synchronously drains all currently published ticks in contiguous batches up to {@code batchSize}. */
    public int drain() {
        return ring.drainAvailable(batchSize, this::handleContiguousBatch);
    }

    /** Starts the background Disruptor-style consumer worker draining up to {@code batchSize} ticks per batch. */
    public void startConsumer() {
        ring.startConsumer(batchSize, this::handleContiguousBatch);
    }

    /** Closes the ingress gate so subsequent submissions return {@code false}. */
    public void stopAccepting() {
        ring.stopAccepting();
    }

    /** Waits until all accepted ticks have been processed or failed, or {@code timeout} expires. */
    public boolean awaitDrain(Duration timeout) throws InterruptedException {
        return ring.awaitDrain(timeout);
    }

    /** Returns an immutable snapshot of all committed tick Greeks in exact processed order. */
    public List<IndexedGreeks> results() {
        synchronized (resultsLock) {
            return List.copyOf(committedResults);
        }
    }

    /** Returns the ring's current tick accounting counters. */
    public IngestionMetrics metrics() {
        return ring.metrics();
    }

    public int totalSimdRows() {
        return totalSimdRows.get();
    }

    public int batchInvocations() {
        return batchInvocations.get();
    }

    public int batchSize() {
        return batchSize;
    }

    public int ringCapacity() {
        return ring.capacity();
    }

    public boolean isOpen() {
        return ring.isOpen();
    }

    /** Stops ingress, drains and joins any active consumer worker, and closes the shared off-heap arena. */
    @Override
    public void close() {
        ring.close();
    }

    private void handleContiguousBatch(OffHeapTickStore store, long startSlot, int count) {
        batchInvocations.incrementAndGet();
        commitScratch.ensureCapacity(count);

        MemorySegment slice = store.slice(startSlot, count);
        int simdRows = OffHeapGreeksBridge.evaluateSliceWithScratch(
                slice, count, 0,
                commitScratch.sequenceIds,
                commitScratch.delta,
                commitScratch.gamma,
                commitScratch.vegaPerPoint,
                commitScratch.thetaPerDay,
                evaluator,
                bridgeScratch);

        totalSimdRows.addAndGet(simdRows);
        synchronized (resultsLock) {
            for (int i = 0; i < count; i++) {
                committedResults.add(new IndexedGreeks(
                        commitScratch.sequenceIds[i],
                        new GreeksResult(
                                commitScratch.delta[i],
                                commitScratch.gamma[i],
                                commitScratch.vegaPerPoint[i],
                                commitScratch.thetaPerDay[i])));
            }
        }
    }
}
