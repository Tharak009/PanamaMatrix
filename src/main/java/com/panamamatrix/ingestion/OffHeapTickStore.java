package com.panamamatrix.ingestion;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

/**
 * Fixed-width off-heap storage for {@value OffHeapTickLayout#TICK_BYTE_SIZE}-byte
 * market option ticks backed by a Project Panama {@link MemorySegment}.
 *
 * <p>When created via {@link #allocate(long)}, this store owns a confined {@link Arena}
 * and releases native memory deterministically on {@link #close()}. When created via
 * {@link #wrap(MemorySegment)}, the caller retains ownership of the backing segment's arena.
 */
public final class OffHeapTickStore implements AutoCloseable {

    private final Arena ownedArena;
    private final MemorySegment segment;
    private final long capacity;

    private OffHeapTickStore(Arena ownedArena, MemorySegment segment, long capacity) {
        this.ownedArena = ownedArena;
        this.segment = segment;
        this.capacity = capacity;
    }

    /**
     * Allocates a new 8-byte-aligned off-heap tick store sized for {@code slotCapacity} ticks
     * inside a confined {@link Arena}.
     *
     * @param slotCapacity positive number of tick slots
     * @return an {@link OffHeapTickStore} owning its native memory
     * @throws IllegalArgumentException if {@code slotCapacity <= 0} or byte size overflows {@code long}
     */
    public static OffHeapTickStore allocate(long slotCapacity) {
        if (slotCapacity <= 0L) {
            throw new IllegalArgumentException("slotCapacity must be positive: " + slotCapacity);
        }
        final long byteSize;
        try {
            byteSize = Math.multiplyExact(slotCapacity, OffHeapTickLayout.TICK_BYTE_SIZE);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("slotCapacity overflows byte size: " + slotCapacity, ex);
        }

        Arena arena = Arena.ofConfined();
        try {
            MemorySegment segment = arena.allocate(byteSize, OffHeapTickLayout.TICK_ALIGNMENT);
            return new OffHeapTickStore(arena, segment, slotCapacity);
        } catch (Throwable failure) {
            arena.close();
            throw failure;
        }
    }

    /**
     * Wraps an existing live {@link MemorySegment} whose size is a positive multiple of
     * {@value OffHeapTickLayout#TICK_BYTE_SIZE} bytes and whose base address is 8-byte aligned.
     *
     * @param segment non-null live memory segment
     * @return a non-owning {@link OffHeapTickStore} view over {@code segment}
     * @throws NullPointerException     if {@code segment} is {@code null}
     * @throws IllegalArgumentException if size is non-positive/unaligned or base address is misaligned
     * @throws IllegalStateException    if {@code segment}'s arena scope is already closed
     */
    public static OffHeapTickStore wrap(MemorySegment segment) {
        Objects.requireNonNull(segment, "segment must not be null");
        long byteSize = segment.byteSize();
        if (byteSize <= 0L || byteSize % OffHeapTickLayout.TICK_BYTE_SIZE != 0L) {
            throw new IllegalArgumentException(
                    "segment byteSize must be a positive multiple of "
                            + OffHeapTickLayout.TICK_BYTE_SIZE + " bytes: " + byteSize);
        }
        if (segment.isNative() && segment.address() % OffHeapTickLayout.TICK_ALIGNMENT != 0L) {
            throw new IllegalArgumentException(
                    "native segment address must be " + OffHeapTickLayout.TICK_ALIGNMENT
                            + "-byte aligned: " + segment.address());
        }
        if (!segment.scope().isAlive()) {
            throw new IllegalStateException("Memory segment arena has already been closed.");
        }
        return new OffHeapTickStore(null, segment, byteSize / OffHeapTickLayout.TICK_BYTE_SIZE);
    }

    /**
     * Writes a validated tick into {@code slotIndex} without heap allocation.
     * All inputs are validated before modifying off-heap memory.
     */
    public void write(
            long slotIndex,
            long sequenceId,
            double spot,
            double strike,
            double rate,
            double volatility,
            double timeToMaturityYears) {
        OffHeapTickLayout.validateTickInputs(
                sequenceId, spot, strike, rate, volatility, timeToMaturityYears);
        long baseOffset = OffHeapTickLayout.slotByteOffset(slotIndex, capacity);

        // Validate scope/thread/writability with first write; remaining offsets stay within the same 48B slot.
        segment.set(ValueLayout.JAVA_LONG, baseOffset + OffHeapTickLayout.SEQUENCE_ID_OFFSET, sequenceId);
        segment.set(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.SPOT_OFFSET, spot);
        segment.set(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.STRIKE_OFFSET, strike);
        segment.set(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.RATE_OFFSET, rate);
        segment.set(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.VOLATILITY_OFFSET, volatility);
        segment.set(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.MATURITY_OFFSET, timeToMaturityYears);
    }

    /**
     * Writes a {@link MarketTick} into {@code slotIndex}.
     */
    public void write(long slotIndex, MarketTick tick) {
        Objects.requireNonNull(tick, "tick must not be null");
        write(
                slotIndex,
                tick.sequenceId(),
                tick.spot(),
                tick.strike(),
                tick.rate(),
                tick.volatility(),
                tick.timeToMaturityYears());
    }

    /**
     * Reads all fields at {@code slotIndex} into a {@link MarketTick}.
     */
    public MarketTick read(long slotIndex) {
        long baseOffset = OffHeapTickLayout.slotByteOffset(slotIndex, capacity);
        long sequenceId = segment.get(ValueLayout.JAVA_LONG, baseOffset + OffHeapTickLayout.SEQUENCE_ID_OFFSET);
        double spot = segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.SPOT_OFFSET);
        double strike = segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.STRIKE_OFFSET);
        double rate = segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.RATE_OFFSET);
        double volatility = segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.VOLATILITY_OFFSET);
        double maturity = segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.MATURITY_OFFSET);
        return new MarketTick(sequenceId, spot, strike, rate, volatility, maturity);
    }

    public long readSequenceId(long slotIndex) {
        long baseOffset = OffHeapTickLayout.slotByteOffset(slotIndex, capacity);
        return segment.get(ValueLayout.JAVA_LONG, baseOffset + OffHeapTickLayout.SEQUENCE_ID_OFFSET);
    }

    public double readSpot(long slotIndex) {
        long baseOffset = OffHeapTickLayout.slotByteOffset(slotIndex, capacity);
        return segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.SPOT_OFFSET);
    }

    public double readStrike(long slotIndex) {
        long baseOffset = OffHeapTickLayout.slotByteOffset(slotIndex, capacity);
        return segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.STRIKE_OFFSET);
    }

    public double readRate(long slotIndex) {
        long baseOffset = OffHeapTickLayout.slotByteOffset(slotIndex, capacity);
        return segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.RATE_OFFSET);
    }

    public double readVolatility(long slotIndex) {
        long baseOffset = OffHeapTickLayout.slotByteOffset(slotIndex, capacity);
        return segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.VOLATILITY_OFFSET);
    }

    public double readTimeToMaturityYears(long slotIndex) {
        long baseOffset = OffHeapTickLayout.slotByteOffset(slotIndex, capacity);
        return segment.get(ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.MATURITY_OFFSET);
    }

    /**
     * Returns a bounded zero-copy {@link MemorySegment} slice covering {@code slotCount} consecutive
     * ticks starting at {@code startSlot}.
     */
    public MemorySegment slice(long startSlot, long slotCount) {
        Objects.checkFromIndexSize(startSlot, slotCount, capacity);
        if (!isOpen()) {
            throw new IllegalStateException("Off-heap tick store arena has already been closed.");
        }
        return segment.asSlice(
                startSlot * OffHeapTickLayout.TICK_BYTE_SIZE,
                slotCount * OffHeapTickLayout.TICK_BYTE_SIZE);
    }

    /**
     * Unpacks {@code count} consecutive ticks starting at {@code startSlot} into caller-owned
     * primitive Structure-of-Arrays (SoA) buffers without heap allocations.
     *
     * @return {@code count} unpacked rows
     */
    public int unpackBatch(
            long startSlot,
            int count,
            long[] outSequenceIds,
            double[] outSpot,
            double[] outStrike,
            double[] outRate,
            double[] outVolatility,
            double[] outTimeToMaturityYears) {
        if (count < 0) {
            throw new IllegalArgumentException("count must be nonnegative: " + count);
        }
        Objects.requireNonNull(outSequenceIds, "outSequenceIds must not be null");
        Objects.requireNonNull(outSpot, "outSpot must not be null");
        Objects.requireNonNull(outStrike, "outStrike must not be null");
        Objects.requireNonNull(outRate, "outRate must not be null");
        Objects.requireNonNull(outVolatility, "outVolatility must not be null");
        Objects.requireNonNull(outTimeToMaturityYears, "outTimeToMaturityYears must not be null");

        Objects.checkFromIndexSize(startSlot, (long) count, capacity);
        requireBufferLength(outSequenceIds.length, count, "outSequenceIds");
        requireBufferLength(outSpot.length, count, "outSpot");
        requireBufferLength(outStrike.length, count, "outStrike");
        requireBufferLength(outRate.length, count, "outRate");
        requireBufferLength(outVolatility.length, count, "outVolatility");
        requireBufferLength(outTimeToMaturityYears.length, count, "outTimeToMaturityYears");

        if (!isOpen()) {
            throw new IllegalStateException("Off-heap tick store arena has already been closed.");
        }

        for (int i = 0; i < count; i++) {
            long baseOffset = (startSlot + i) * OffHeapTickLayout.TICK_BYTE_SIZE;
            outSequenceIds[i] = segment.get(
                    ValueLayout.JAVA_LONG, baseOffset + OffHeapTickLayout.SEQUENCE_ID_OFFSET);
            outSpot[i] = segment.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.SPOT_OFFSET);
            outStrike[i] = segment.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.STRIKE_OFFSET);
            outRate[i] = segment.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.RATE_OFFSET);
            outVolatility[i] = segment.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.VOLATILITY_OFFSET);
            outTimeToMaturityYears[i] = segment.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.MATURITY_OFFSET);
        }
        return count;
    }

    /**
     * Returns the underlying {@link MemorySegment}.
     *
     * @throws IllegalStateException if the backing arena has been closed
     */
    public MemorySegment segment() {
        if (!isOpen()) {
            throw new IllegalStateException("Off-heap tick store arena has already been closed.");
        }
        return segment;
    }

    public long capacity() {
        return capacity;
    }

    public long byteSize() {
        return capacity * OffHeapTickLayout.TICK_BYTE_SIZE;
    }

    public boolean isOpen() {
        return segment.scope().isAlive();
    }

    @Override
    public void close() {
        if (ownedArena != null && ownedArena.scope().isAlive()) {
            ownedArena.close();
        }
    }

    private static void requireBufferLength(int actualLength, int requiredCount, String name) {
        if (actualLength < requiredCount) {
            throw new IllegalArgumentException(
                    name + " length " + actualLength + " is smaller than required count " + requiredCount);
        }
    }
}
