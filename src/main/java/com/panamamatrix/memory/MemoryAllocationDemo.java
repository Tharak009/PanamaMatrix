package com.panamamatrix.memory;

import java.io.PrintStream;
import java.util.Objects;

/**
 * Demonstrates progressive native off-heap allocation up to 2 GiB
 * ({@value #TWO_GIB_BYTES} bytes / {@value #TWO_GIB_FLOAT_COUNT} floats),
 * chunked raw {@code float} writes without a large heap array, boundary read
 * verification, and deterministic {@link java.lang.foreign.Arena} closure.
 */
public final class MemoryAllocationDemo {

    /**
     * Exact 2 GiB byte size ({@code 2,147,483,648} bytes), which exceeds {@link Integer#MAX_VALUE}.
     */
    public static final long TWO_GIB_BYTES = 2L * 1024L * 1024L * 1024L;

    /**
     * Exact number of 4-byte {@code float} values in a 2 GiB allocation ({@code 536,870,912}).
     */
    public static final long TWO_GIB_FLOAT_COUNT = TWO_GIB_BYTES / Float.BYTES;

    static final float FIRST_VALUE = 100.5f;
    static final float SECOND_VALUE = 120.3f;
    static final float MIDDLE_VALUE = 256.75f;
    static final float LAST_VALUE = 999.25f;

    private static final int CHUNK_FLOATS = 65_536; // 256 KiB reusable heap buffer

    private static final long SMALL_DEMO_BYTES = 1L * 1024L * 1024L;

    private static final long[] PROGRESSIVE_STAGES = {
            1L * 1024L * 1024L,      // 1 MiB
            64L * 1024L * 1024L,     // 64 MiB
            256L * 1024L * 1024L,    // 256 MiB
            1024L * 1024L * 1024L,   // 1 GiB
            TWO_GIB_BYTES            // 2 GiB
    };

    private MemoryAllocationDemo() {
    }

    /**
     * Summary of an off-heap allocation verification run.
     *
     * @param allocatedBytes   total native bytes allocated
     * @param floatCapacity    total number of {@code float} elements
     * @param firstValue       read-back value at index {@code 0}
     * @param secondValue      read-back value at index {@code 1} (or index {@code 0} if capacity is {@code 1})
     * @param middleValue      read-back value at index {@code floatCapacity / 2}
     * @param lastValue        read-back value at index {@code floatCapacity - 1}
     * @param verificationPass {@code true} if all boundary and chunk checks matched
     * @param arenaClosed      {@code true} if the {@link OffHeapMemoryManager} closed cleanly
     */
    public record VerificationSummary(
            long allocatedBytes,
            long floatCapacity,
            float firstValue,
            float secondValue,
            float middleValue,
            float lastValue,
            boolean verificationPass,
            boolean arenaClosed) {
    }

    /**
     * Command-line entry point.
     *
     * <ul>
     *   <li>No arguments or {@code --small}: runs a safe 1 MiB demonstration.</li>
     *   <li>{@code --2gib}: explicitly requests the full 2 GiB demonstration.</li>
     *   <li>{@code --progressive}: explicitly requests {@code 1 MiB -> 64 MiB -> 256 MiB -> 1 GiB -> 2 GiB}.</li>
     *   <li>{@code --bytes=<n>}: explicitly requests exactly {@code <n>} bytes.</li>
     * </ul>
     *
     * @param args optional mode or byte-size flags
     */
    public static void main(String[] args) {
        run(args, System.out);
    }

    /**
     * Executes parsed command-line options. Package-private so CLI behavior can be tested
     * without replacing the process-wide output stream.
     */
    static void run(String[] args, PrintStream out) {
        Objects.requireNonNull(out, "out must not be null");
        DemoOptions options = parseArguments(args);
        if (options.progressive()) {
            runProgressive(out);
        } else {
            verifyAndPrint(options.byteSize(), out);
        }
    }

    /** Parses allocation modes without allocating native memory. */
    static DemoOptions parseArguments(String[] args) {
        if (args != null && args.length > 1) {
            throw new IllegalArgumentException(
                    "Expected at most one argument (--small, --2gib, --progressive, or --bytes=<n>), got: "
                            + args.length);
        }
        if (args == null || args.length == 0) {
            return new DemoOptions(false, SMALL_DEMO_BYTES);
        }

        String mode = args[0];
        if (mode == null) {
            throw new IllegalArgumentException("Argument must not be null");
        }
        return switch (mode) {
            case "--small" -> new DemoOptions(false, SMALL_DEMO_BYTES);
            case "--2gib" -> new DemoOptions(false, TWO_GIB_BYTES);
            case "--progressive" -> new DemoOptions(true, 0L);
            default -> parseByteSizeArgument(mode);
        };
    }

    private static DemoOptions parseByteSizeArgument(String argument) {
        if (!argument.startsWith("--bytes=")) {
            throw new IllegalArgumentException("Unsupported argument: " + argument
                    + " (expected --small, --2gib, --progressive, or --bytes=<n>)");
        }

        String value = argument.substring("--bytes=".length());
        final long requestedBytes;
        try {
            requestedBytes = Long.parseLong(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid byte size in --bytes argument: " + value,
                    exception);
        }
        if (requestedBytes <= 0L || requestedBytes % Float.BYTES != 0L) {
            throw new IllegalArgumentException(
                    "Byte size must be a positive multiple of " + Float.BYTES + ": " + requestedBytes);
        }
        return new DemoOptions(false, requestedBytes);
    }

    record DemoOptions(boolean progressive, long byteSize) {
    }

    /**
     * Runs the progressive scale sequence from 1 MiB up to 2 GiB, closing each stage before
     * allocating the next.
     *
     * @param out output stream for stage summaries
     */
    public static void runProgressive(PrintStream out) {
        Objects.requireNonNull(out, "out must not be null");
        for (long stageBytes : PROGRESSIVE_STAGES) {
            verifyAndPrint(stageBytes, out);
            out.println();
        }
    }

    /**
     * Allocates {@code byteSize} bytes off-heap, streams raw floats in small chunks, verifies
     * first/middle/last positions, closes the arena, and writes formatted status to {@code out}.
     *
     * @param byteSize allocation size in bytes (positive multiple of {@link Float#BYTES})
     * @param out      output stream for human-readable verification output
     * @return verification summary for the allocation
     */
    public static VerificationSummary verifyAndPrint(long byteSize, PrintStream out) {
        Objects.requireNonNull(out, "out must not be null");
        VerificationSummary summary = verifyAllocation(byteSize);

        out.printf("Allocated memory: %d bytes (%d floats)%n",
                summary.allocatedBytes(), summary.floatCapacity());
        out.printf("Index 0 (byte offset 0): %s%n", summary.firstValue());
        if (summary.floatCapacity() >= 2L) {
            out.printf("Index 1 (byte offset %d): %s%n", Float.BYTES, summary.secondValue());
        }
        long middleIndex = summary.floatCapacity() / 2L;
        long lastIndex = summary.floatCapacity() - 1L;
        out.printf("Middle index %d (byte offset %d): %s%n",
                middleIndex, middleIndex * (long) Float.BYTES, summary.middleValue());
        out.printf("Last index %d (byte offset %d): %s%n",
                lastIndex, lastIndex * (long) Float.BYTES, summary.lastValue());
        out.printf("Read verification: %s%n", summary.verificationPass() ? "PASSED" : "FAILED");
        out.printf("Arena closed: %s%n", summary.arenaClosed() ? "SUCCESS" : "FAILED");

        requireSuccessful(summary);
        return summary;
    }

    static void requireSuccessful(VerificationSummary summary) {
        Objects.requireNonNull(summary, "summary must not be null");
        if (!summary.verificationPass() || !summary.arenaClosed()) {
            throw new IllegalStateException("Memory demonstration failed: verificationPass="
                    + summary.verificationPass() + ", arenaClosed=" + summary.arenaClosed());
        }
    }

    /**
     * Allocates {@code byteSize} bytes off-heap, populates the segment via chunked bulk writes,
     * writes and checks boundary sentinels, and releases the arena deterministically.
     *
     * @param byteSize allocation size in bytes (positive multiple of {@link Float#BYTES})
     * @return verification summary containing measured capacities, boundary values, and closure state
     */
    public static VerificationSummary verifyAllocation(long byteSize) {
        OffHeapMemoryManager manager = OffHeapMemoryManager.allocateBytes(byteSize);
        long capacity;
        float firstRead;
        float secondRead;
        float middleRead;
        float lastRead;
        boolean verified = true;

        try (manager) {
            FloatMemoryStore store = new FloatMemoryStore(manager.segment());
            capacity = store.capacity();

            streamPattern(store, capacity);

            long middleIndex = capacity / 2L;
            long lastIndex = capacity - 1L;

            if (capacity >= 4L) {
                store.set(0L, FIRST_VALUE);
                store.set(1L, SECOND_VALUE);
                store.set(middleIndex, MIDDLE_VALUE);
                store.set(lastIndex, LAST_VALUE);

                firstRead = store.get(0L);
                secondRead = store.get(1L);
                middleRead = store.get(middleIndex);
                lastRead = store.get(lastIndex);

                verified = Float.compare(firstRead, FIRST_VALUE) == 0
                        && Float.compare(secondRead, SECOND_VALUE) == 0
                        && Float.compare(middleRead, MIDDLE_VALUE) == 0
                        && Float.compare(lastRead, LAST_VALUE) == 0;
            } else {
                store.set(lastIndex, LAST_VALUE);
                if (middleIndex != lastIndex) {
                    store.set(middleIndex, MIDDLE_VALUE);
                }
                store.set(0L, FIRST_VALUE);

                firstRead = store.get(0L);
                secondRead = capacity >= 2L ? store.get(1L) : firstRead;
                middleRead = store.get(middleIndex);
                lastRead = store.get(lastIndex);

                verified = Float.compare(firstRead, FIRST_VALUE) == 0;
                if (capacity >= 2L) {
                    verified &= Float.compare(lastRead, LAST_VALUE) == 0;
                }
                if (capacity == 3L) {
                    verified &= Float.compare(middleRead, MIDDLE_VALUE) == 0;
                }
            }

            // Spot-check interior chunk-filled values to confirm bulk writes beyond boundaries
            if (capacity > 8L) {
                long sampleA = Math.min(2L, capacity - 2L);
                long sampleB = Math.max(2L, capacity - 2L);
                verified &= Float.compare(store.get(sampleA), patternValue(sampleA)) == 0;
                if (sampleB != middleIndex) {
                    verified &= Float.compare(store.get(sampleB), patternValue(sampleB)) == 0;
                }
            }
        }

        boolean closed = !manager.isOpen();
        return new VerificationSummary(
                byteSize,
                capacity,
                firstRead,
                secondRead,
                middleRead,
                lastRead,
                verified,
                closed);
    }

    private static void streamPattern(FloatMemoryStore store, long capacity) {
        int bufferLen = (int) Math.min(CHUNK_FLOATS, capacity);
        float[] buffer = new float[bufferLen];
        long written = 0L;
        while (written < capacity) {
            int batch = (int) Math.min(bufferLen, capacity - written);
            for (int i = 0; i < batch; i++) {
                buffer[i] = patternValue(written + i);
            }
            store.writeBulk(written, buffer, 0, batch);
            written += batch;
        }
    }

    private static float patternValue(long index) {
        // Bounded exact floats so precision never degrades even near index 536,870,911
        return (index % 1024L) * 0.25f + 1.0f;
    }
}
