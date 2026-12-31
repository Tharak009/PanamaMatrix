package com.panamamatrix.ingestion;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.locks.LockSupport;

/**
 * Preallocated Disruptor-style ring buffer backed by an off-heap {@link MemorySegment}.
 *
 * <p>Slots are preallocated once inside an {@link Arena#ofShared()} and reused across laps
 * without per-tick heap allocation. Producers claim a monotonic sequence only when
 * {@code seq - capacity <= consumerSeq}, write the 48-byte tick directly off-heap, and
 * publish via release semantics. Consumers process contiguous batches (splitting across
 * ring wraparound) and advance {@code consumerSeq} only after batch completion.
 */
public final class OffHeapTickRing implements AutoCloseable {

    /**
     * Default bounded ring capacity in slots (4096 × 48 B = 192 KiB off-heap).
     */
    public static final int DEFAULT_CAPACITY = 4096;

    /**
     * Upper bound on configurable ring slots (1,048,576 × 48 B = 48 MiB off-heap).
     */
    public static final int MAX_CAPACITY = 1 << 20;

    private static final long UNPUBLISHED = -1L;

    private final Arena arena;
    private final OffHeapTickStore store;
    private final int capacity;
    private final int indexMask;
    private final BackpressurePolicy backpressurePolicy;
    private final long backpressureTimeoutNanos;

    private final Object claimLock = new Object();
    private final Object drainLock = new Object();
    private final AtomicLong nextClaimSeq = new AtomicLong(0L);
    private final AtomicLong consumerSeq = new AtomicLong(-1L);
    private final AtomicLong nextDrainSeq = new AtomicLong(0L);
    private final AtomicLongArray slotSequences;

    private final AtomicLong submittedTicks = new AtomicLong(0L);
    private final AtomicLong acceptedTicks = new AtomicLong(0L);
    private final AtomicLong droppedTicks = new AtomicLong(0L);
    private final AtomicLong processedTicks = new AtomicLong(0L);
    private final AtomicLong failedTicks = new AtomicLong(0L);
    private final AtomicLong failedBatches = new AtomicLong(0L);

    private final AtomicBoolean accepting = new AtomicBoolean(true);
    private final AtomicBoolean shutdownRequested = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicInteger activeProducers = new AtomicInteger(0);

    private final Object workerLock = new Object();
    private Thread consumerThread;

    private OffHeapTickRing(
            Arena arena,
            OffHeapTickStore store,
            int capacity,
            BackpressurePolicy backpressurePolicy,
            long backpressureTimeoutNanos) {
        this.arena = arena;
        this.store = store;
        this.capacity = capacity;
        this.indexMask = capacity - 1;
        this.backpressurePolicy = backpressurePolicy;
        this.backpressureTimeoutNanos = backpressureTimeoutNanos;
        this.slotSequences = new AtomicLongArray(capacity);
        for (int i = 0; i < capacity; i++) {
            this.slotSequences.setPlain(i, UNPUBLISHED);
        }
    }

    /**
     * Allocates a bounded off-heap tick ring using {@link BackpressurePolicy#REJECT_NEW}.
     *
     * @param capacity power-of-two slot count in {@code [1, MAX_CAPACITY]}
     * @return new open {@link OffHeapTickRing}
     */
    public static OffHeapTickRing allocate(int capacity) {
        return allocate(capacity, BackpressurePolicy.REJECT_NEW, Duration.ZERO);
    }

    /**
     * Allocates a bounded off-heap tick ring with an explicit backpressure policy and wait timeout.
     *
     * @param capacity            power-of-two slot count in {@code [1, MAX_CAPACITY]}
     * @param backpressurePolicy  action taken when the ring is full
     * @param backpressureTimeout maximum wait duration for {@link BackpressurePolicy#BLOCK_WITH_TIMEOUT}
     * @return new open {@link OffHeapTickRing}
     */
    public static OffHeapTickRing allocate(
            int capacity, BackpressurePolicy backpressurePolicy, Duration backpressureTimeout) {
        validateCapacity(capacity);
        Objects.requireNonNull(backpressurePolicy, "backpressurePolicy must not be null");
        Objects.requireNonNull(backpressureTimeout, "backpressureTimeout must not be null");
        if (backpressureTimeout.isNegative()) {
            throw new IllegalArgumentException(
                    "backpressureTimeout must be nonnegative: " + backpressureTimeout);
        }

        long byteSize = (long) capacity * OffHeapTickLayout.TICK_BYTE_SIZE;
        Arena sharedArena = Arena.ofShared();
        try {
            MemorySegment segment = sharedArena.allocate(byteSize, OffHeapTickLayout.TICK_ALIGNMENT);
            OffHeapTickStore store = OffHeapTickStore.wrap(segment);
            return new OffHeapTickRing(
                    sharedArena, store, capacity, backpressurePolicy, backpressureTimeout.toNanos());
        } catch (Throwable failure) {
            sharedArena.close();
            throw failure;
        }
    }

    /**
     * Attempts to ingest a validated {@link MarketTick} into the next available ring slot.
     */
    public boolean offer(MarketTick tick) {
        Objects.requireNonNull(tick, "tick must not be null");
        return offer(
                tick.sequenceId(),
                tick.spot(),
                tick.strike(),
                tick.rate(),
                tick.volatility(),
                tick.timeToMaturityYears());
    }

    /**
     * Attempts to ingest a tick directly via primitive fields without heap allocation.
     *
     * <p>Inputs are validated before claiming any slot or updating ingress counters. If ingress
     * has stopped ({@link #stopAccepting()} or {@link #close()}), returns {@code false} without
     * claiming a slot. When full, applies {@link #backpressurePolicy()}.
     *
     * @return {@code true} if written and published to an off-heap slot; {@code false} if stopped or dropped
     */
    public boolean offer(
            long sequenceId,
            double spot,
            double strike,
            double rate,
            double volatility,
            double timeToMaturityYears) {
        OffHeapTickLayout.validateTickInputs(
                sequenceId, spot, strike, rate, volatility, timeToMaturityYears);
        activeProducers.incrementAndGet();
        try {
            if (closed.get()) {
                throw new IllegalStateException("OffHeapTickRing has already been closed.");
            }
            if (!accepting.get()) {
                return false;
            }

            final long claimedSeq;
            synchronized (claimLock) {
                if (closed.get()) {
                    throw new IllegalStateException("OffHeapTickRing has already been closed.");
                }
                if (!accepting.get()) {
                    return false;
                }
                submittedTicks.incrementAndGet();

                long candidateSeq = nextClaimSeq.getPlain();
                long requiredMinConsumer = candidateSeq - capacity;

                if (consumerSeq.get() < requiredMinConsumer) {
                    if (backpressurePolicy == BackpressurePolicy.REJECT_NEW
                            || !waitForSlot(requiredMinConsumer)) {
                        droppedTicks.incrementAndGet();
                        return false;
                    }
                }

                claimedSeq = candidateSeq;
                nextClaimSeq.setPlain(candidateSeq + 1L);
            }

            int slotIndex = (int) (claimedSeq & indexMask);
            store.write(slotIndex, sequenceId, spot, strike, rate, volatility, timeToMaturityYears);
            slotSequences.setRelease(slotIndex, claimedSeq);
            acceptedTicks.incrementAndGet();
            return true;
        } finally {
            activeProducers.decrementAndGet();
        }
    }

    /**
     * Drains up to {@code maxBatchSize} contiguous published ticks on the calling thread,
     * splitting across the ring wraparound boundary if necessary.
     *
     * @param maxBatchSize positive maximum number of ticks per {@link TickBatchHandler} callback
     * @param handler      consumer callback receiving contiguous off-heap slot slices
     * @return number of ticks drained (including ticks in batches that threw {@link ArithmeticException})
     */
    public int drainAvailable(int maxBatchSize, TickBatchHandler handler) {
        if (maxBatchSize <= 0) {
            throw new IllegalArgumentException("maxBatchSize must be positive: " + maxBatchSize);
        }
        Objects.requireNonNull(handler, "handler must not be null");
        if (closed.get()) {
            throw new IllegalStateException("OffHeapTickRing has already been closed.");
        }

        int totalDrained = 0;
        synchronized (drainLock) {
            while (true) {
                long startSeq = nextDrainSeq.get();
                int startSlot = (int) (startSeq & indexMask);
                int maxContiguous = Math.min(maxBatchSize, capacity - startSlot);

                int readyCount = 0;
                while (readyCount < maxContiguous) {
                    long targetSeq = startSeq + readyCount;
                    int slot = startSlot + readyCount;
                    if (slotSequences.getAcquire(slot) != targetSeq) {
                        break;
                    }
                    readyCount++;
                }

                if (readyCount == 0) {
                    break;
                }

                try {
                    handler.onBatch(store, startSlot, readyCount);
                    processedTicks.addAndGet(readyCount);
                } catch (ArithmeticException arithmeticFailure) {
                    failedBatches.incrementAndGet();
                    failedTicks.addAndGet(readyCount);
                }

                long lastConsumed = startSeq + readyCount - 1L;
                nextDrainSeq.set(lastConsumed + 1L);
                consumerSeq.setRelease(lastConsumed);
                totalDrained += readyCount;
            }
        }
        return totalDrained;
    }

    /**
     * Starts a single background consumer worker draining published ticks until shutdown.
     *
     * @param maxBatchSize positive batch ceiling per callback
     * @param handler      consumer callback
     * @throws IllegalStateException if a consumer is already running, shutdown started, or ring is closed
     */
    public void startConsumer(int maxBatchSize, TickBatchHandler handler) {
        if (maxBatchSize <= 0) {
            throw new IllegalArgumentException("maxBatchSize must be positive: " + maxBatchSize);
        }
        Objects.requireNonNull(handler, "handler must not be null");

        synchronized (workerLock) {
            if (closed.get() || shutdownRequested.get()) {
                throw new IllegalStateException("Cannot start consumer after shutdown/close.");
            }
            if (consumerThread != null && consumerThread.isAlive()) {
                throw new IllegalStateException("Consumer worker is already running.");
            }

            consumerThread = new Thread(() -> runConsumerLoop(maxBatchSize, handler), "offheap-tick-consumer");
            consumerThread.setDaemon(false);
            consumerThread.start();
        }
    }

    /**
     * Closes the ingress gate so future {@link #offer} calls return {@code false}.
     */
    public void stopAccepting() {
        accepting.set(false);
    }

    /**
     * Waits until all accepted ticks have been drained ({@code inFlightTicks() == 0}) or timeout elapses.
     *
     * @return {@code true} if fully drained before timeout, {@code false} otherwise
     */
    public boolean awaitDrain(Duration timeout) throws InterruptedException {
        Objects.requireNonNull(timeout, "timeout must not be null");
        long deadlineNanos = System.nanoTime() + Math.max(0L, timeout.toNanos());
        while (metrics().inFlightTicks() > 0L) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (System.nanoTime() >= deadlineNanos) {
                return false;
            }
            LockSupport.parkNanos(50_000L);
        }
        return true;
    }

    /**
     * Stops ingress, drains and joins any active consumer worker, and releases the shared {@link Arena}.
     * Idempotent when called multiple times.
     */
    @Override
    public void close() {
        stopAccepting();
        boolean interrupted = false;
        while (activeProducers.get() > 0) {
            Thread.onSpinWait();
            LockSupport.parkNanos(10_000L);
            if (Thread.interrupted()) {
                interrupted = true;
            }
        }
        shutdownRequested.set(true);

        Thread worker;
        synchronized (workerLock) {
            worker = consumerThread;
        }
        if (worker != null && worker != Thread.currentThread()) {
            while (worker.isAlive()) {
                try {
                    worker.join();
                } catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }

        if (closed.compareAndSet(false, true) && arena.scope().isAlive()) {
            arena.close();
        }
    }

    public int capacity() {
        return capacity;
    }

    public BackpressurePolicy backpressurePolicy() {
        return backpressurePolicy;
    }

    public boolean isAccepting() {
        return accepting.get() && !closed.get();
    }

    public boolean isOpen() {
        return !closed.get() && arena.scope().isAlive();
    }

    /**
     * Returns a point-in-time accounting snapshot of tick counters.
     */
    public IngestionMetrics metrics() {
        return new IngestionMetrics(
                submittedTicks.get(),
                acceptedTicks.get(),
                droppedTicks.get(),
                processedTicks.get(),
                failedTicks.get(),
                failedBatches.get(),
                capacity,
                backpressurePolicy);
    }

    private boolean waitForSlot(long requiredMinConsumer) {
        long deadlineNanos = System.nanoTime() + backpressureTimeoutNanos;
        while (consumerSeq.get() < requiredMinConsumer) {
            if (!accepting.get()
                    || closed.get()
                    || Thread.currentThread().isInterrupted()
                    || System.nanoTime() >= deadlineNanos) {
                return false;
            }
            Thread.onSpinWait();
            LockSupport.parkNanos(1_000L);
        }
        return true;
    }

    private void runConsumerLoop(int maxBatchSize, TickBatchHandler handler) {
        while (true) {
            int drained = drainAvailable(maxBatchSize, handler);
            if (drained == 0) {
                if (shutdownRequested.get() && metrics().inFlightTicks() == 0L) {
                    break;
                }
                LockSupport.parkNanos(50_000L);
            }
        }
    }

    private static void validateCapacity(int capacity) {
        if (capacity <= 0 || capacity > MAX_CAPACITY) {
            throw new IllegalArgumentException(
                    "capacity must be in [1, " + MAX_CAPACITY + "]: " + capacity);
        }
        if ((capacity & (capacity - 1)) != 0) {
            throw new IllegalArgumentException(
                    "capacity must be a power of two: " + capacity);
        }
    }
}
