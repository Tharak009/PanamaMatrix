package com.panamamatrix.memory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Manages contiguous native (off-heap) memory allocation and deterministic lifecycle
 * using a confined Project Panama {@link Arena}.
 *
 * <p>Instances are thread-confined to the creating thread: accessing the managed
 * {@link MemorySegment} or closing this manager from another thread throws
 * {@link WrongThreadException}.
 */
public final class OffHeapMemoryManager implements AutoCloseable {

    private static final long FLOAT_BYTE_SIZE = Float.BYTES;
    private static final long FLOAT_BYTE_ALIGNMENT = ValueLayout.JAVA_FLOAT.byteAlignment();

    private final Arena arena;
    private final MemorySegment segment;
    private final long byteSize;

    private OffHeapMemoryManager(Arena arena, MemorySegment segment, long byteSize) {
        this.arena = arena;
        this.segment = segment;
        this.byteSize = byteSize;
    }

    /**
     * Allocates a contiguous off-heap native memory block sized for {@code floatCount}
     * {@code float} elements, aligned to {@link ValueLayout#JAVA_FLOAT}.
     *
     * @param floatCount number of {@code float} elements to allocate; must be positive and not overflow byte length
     * @return a new manager owning the allocated confined {@link Arena} and {@link MemorySegment}
     * @throws IllegalArgumentException if {@code floatCount <= 0} or {@code floatCount * Float.BYTES} overflows {@code long}
     */
    public static OffHeapMemoryManager allocateFloats(long floatCount) {
        if (floatCount <= 0) {
            throw new IllegalArgumentException("floatCount must be positive: " + floatCount);
        }
        final long byteSize;
        try {
            byteSize = Math.multiplyExact(floatCount, FLOAT_BYTE_SIZE);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("floatCount overflows byte size: " + floatCount, ex);
        }
        return allocateBytes(byteSize);
    }

    /**
     * Allocates a contiguous off-heap native memory block of {@code byteSize} bytes,
     * aligned to {@link ValueLayout#JAVA_FLOAT}.
     *
     * @param byteSize total number of bytes to allocate; must be positive and a multiple of {@link Float#BYTES}
     * @return a new manager owning the allocated confined {@link Arena} and {@link MemorySegment}
     * @throws IllegalArgumentException if {@code byteSize <= 0} or is not a multiple of {@link Float#BYTES}
     */
    public static OffHeapMemoryManager allocateBytes(long byteSize) {
        if (byteSize <= 0) {
            throw new IllegalArgumentException("byteSize must be positive: " + byteSize);
        }
        if (byteSize % FLOAT_BYTE_SIZE != 0) {
            throw new IllegalArgumentException(
                    "byteSize must be a multiple of " + FLOAT_BYTE_SIZE + " bytes: " + byteSize);
        }

        Arena arena = Arena.ofConfined();
        try {
            MemorySegment segment = arena.allocate(byteSize, FLOAT_BYTE_ALIGNMENT);
            return new OffHeapMemoryManager(arena, segment, byteSize);
        } catch (Throwable failure) {
            // Release the confined arena immediately if native allocation fails.
            arena.close();
            throw failure;
        }
    }

    /**
     * Returns the managed off-heap {@link MemorySegment}.
     *
     * <p>This method checks scope liveness when returning the segment reference; any subsequent
     * memory access on the returned {@link MemorySegment} enforces {@link Arena#ofConfined()}
     * thread confinement and liveness through the FFM API.
     *
     * @return the active native {@link MemorySegment}
     * @throws IllegalStateException if this manager has already been closed
     */
    public MemorySegment segment() {
        if (!isOpen()) {
            throw new IllegalStateException("Off-heap memory arena has already been closed.");
        }
        return segment;
    }

    /**
     * Returns the total allocated size in bytes.
     *
     * @return allocated byte size
     */
    public long byteSize() {
        return byteSize;
    }

    /**
     * Returns the number of {@code float} elements that fit in the allocated segment.
     *
     * @return capacity in {@code float} elements
     */
    public long floatCapacity() {
        return byteSize / FLOAT_BYTE_SIZE;
    }

    /**
     * Returns whether the underlying {@link Arena} scope is currently open.
     *
     * @return {@code true} if memory is still allocated and accessible, {@code false} after closure
     */
    public boolean isOpen() {
        return arena.scope().isAlive();
    }

    /**
     * Closes the underlying confined {@link Arena}, releasing native memory deterministically.
     * Calling {@code close()} when the arena is already closed is a no-op; calling {@code close()}
     * on a live arena from a non-owning thread throws {@link WrongThreadException}.
     *
     * @throws WrongThreadException if invoked on a live arena from a thread other than the owning thread
     */
    @Override
    public void close() {
        if (arena.scope().isAlive()) {
            arena.close();
        }
    }
}
