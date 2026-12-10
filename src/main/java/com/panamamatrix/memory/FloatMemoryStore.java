package com.panamamatrix.memory;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

/**
 * Provides index-validated {@code float} read and write access over an off-heap
 * {@link MemorySegment} using {@link ValueLayout#JAVA_FLOAT} and {@code long}
 * byte-offset arithmetic.
 *
 * <p>Thread-safety and lifetime follow the underlying {@link MemorySegment}'s
 * {@link java.lang.foreign.Arena}.
 */
public final class FloatMemoryStore {

    private static final long FLOAT_BYTE_SIZE = Float.BYTES;

    private final MemorySegment segment;
    private final long capacity;

    /**
     * Wraps a {@link MemorySegment} for indexed {@code float} storage.
     *
     * @param segment non-null, open memory segment whose byte size is positive and a multiple of {@link Float#BYTES}
     * @throws NullPointerException     if {@code segment} is {@code null}
     * @throws IllegalArgumentException if {@code segment.byteSize() <= 0} or is not divisible by {@link Float#BYTES}
     * @throws IllegalStateException    if {@code segment}'s arena scope is already closed
     */
    public FloatMemoryStore(MemorySegment segment) {
        Objects.requireNonNull(segment, "segment must not be null");
        long byteSize = segment.byteSize();
        if (byteSize <= 0) {
            throw new IllegalArgumentException("segment byteSize must be positive: " + byteSize);
        }
        if (byteSize % FLOAT_BYTE_SIZE != 0) {
            throw new IllegalArgumentException(
                    "segment byteSize must be a multiple of " + FLOAT_BYTE_SIZE + " bytes: " + byteSize);
        }
        if (!segment.scope().isAlive()) {
            throw new IllegalStateException("Memory segment arena has already been closed.");
        }
        this.segment = segment;
        this.capacity = byteSize / FLOAT_BYTE_SIZE;
    }

    /**
     * Returns the total number of {@code float} elements that fit in the wrapped segment.
     *
     * @return element capacity
     */
    public long capacity() {
        return capacity;
    }

    /**
     * Reads the {@code float} value at the given element {@code index}.
     *
     * @param index zero-based element index in {@code [0, capacity())}
     * @return the {@code float} stored at {@code index}
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= capacity()}
     * @throws IllegalStateException     if the underlying arena has been closed
     * @throws WrongThreadException      if accessed from a thread not permitted by the underlying arena
     */
    public float get(long index) {
        return segment.get(ValueLayout.JAVA_FLOAT, byteOffset(index));
    }

    /**
     * Writes a {@code float} {@code value} at the given element {@code index}.
     *
     * @param index zero-based element index in {@code [0, capacity())}
     * @param value the {@code float} value to store
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= capacity()}
     * @throws IllegalStateException     if the underlying arena has been closed
     * @throws WrongThreadException      if accessed from a thread not permitted by the underlying arena
     */
    public void set(long index, float value) {
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset(index), value);
    }

    private long byteOffset(long index) {
        if (index < 0 || index >= capacity) {
            throw new IndexOutOfBoundsException(
                    "Float index out of bounds: " + index + " (capacity: " + capacity + ")");
        }
        return index * FLOAT_BYTE_SIZE;
    }
}
