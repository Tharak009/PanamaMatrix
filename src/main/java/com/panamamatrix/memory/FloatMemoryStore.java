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

    /**
     * Copies all elements from {@code values} into this store starting at {@code startIndex}.
     *
     * @param startIndex zero-based destination element index in {@code [0, capacity()]}
     * @param values     non-null source {@code float} array
     * @throws NullPointerException      if {@code values} is {@code null}
     * @throws IndexOutOfBoundsException if {@code startIndex < 0} or {@code startIndex + values.length > capacity()}
     * @throws IllegalStateException     if the underlying arena has been closed
     * @throws WrongThreadException      if accessed from a thread not permitted by the underlying arena
     * @throws IllegalArgumentException  if the underlying segment is read-only or misaligned
     */
    public void writeBulk(long startIndex, float[] values) {
        Objects.requireNonNull(values, "values must not be null");
        writeBulk(startIndex, values, 0, values.length);
    }

    /**
     * Copies {@code length} elements from {@code values}, starting at array index {@code offset},
     * into this store starting at {@code startIndex}.
     *
     * <p>All arguments are validated before any native memory is modified, so failed calls leave
     * the destination segment unchanged. An empty copy ({@code length == 0}) with valid one-past-end
     * bounds ({@code offset == values.length} and {@code startIndex == capacity()}) writes nothing
     * while still validating nullness, bounds, segment liveness, thread ownership, mutability,
     * and destination alignment.
     *
     * @param startIndex zero-based destination element index in {@code [0, capacity()]}
     * @param values     non-null source {@code float} array
     * @param offset     zero-based starting index in {@code values}
     * @param length     number of {@code float} elements to copy
     * @throws NullPointerException      if {@code values} is {@code null}
     * @throws IndexOutOfBoundsException if {@code offset}/{@code length} exceed {@code values}, or
     *                                   {@code startIndex}/{@code length} exceed {@code capacity()}
     * @throws IllegalStateException     if the underlying arena has been closed
     * @throws WrongThreadException      if accessed from a thread not permitted by the underlying arena
     * @throws IllegalArgumentException  if the underlying segment is read-only or misaligned
     */
    public void writeBulk(long startIndex, float[] values, int offset, int length) {
        Objects.requireNonNull(values, "values must not be null");
        Objects.checkFromIndexSize(offset, length, values.length);
        Objects.checkFromIndexSize(startIndex, (long) length, capacity);

        long dstByteOffset = startIndex * FLOAT_BYTE_SIZE;
        MemorySegment.copy(values, offset, segment, ValueLayout.JAVA_FLOAT, dstByteOffset, length);
    }

    private long byteOffset(long index) {
        if (index < 0 || index >= capacity) {
            throw new IndexOutOfBoundsException(
                    "Float index out of bounds: " + index + " (capacity: " + capacity + ")");
        }
        return index * FLOAT_BYTE_SIZE;
    }
}
