package com.panamamatrix.ingestion;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.StructLayout;
import java.lang.foreign.ValueLayout;

/**
 * Defines the fixed 48-byte, 8-byte-aligned off-heap binary layout for market option ticks.
 *
 * <p>Layout:
 * <ul>
 *   <li>{@code +0}: {@code sequenceId} ({@code JAVA_LONG}, 8 bytes)</li>
 *   <li>{@code +8}: {@code spot} ({@code JAVA_DOUBLE}, 8 bytes)</li>
 *   <li>{@code +16}: {@code strike} ({@code JAVA_DOUBLE}, 8 bytes)</li>
 *   <li>{@code +24}: {@code rate} ({@code JAVA_DOUBLE}, 8 bytes)</li>
 *   <li>{@code +32}: {@code volatility} ({@code JAVA_DOUBLE}, 8 bytes)</li>
 *   <li>{@code +40}: {@code timeToMaturityYears} ({@code JAVA_DOUBLE}, 8 bytes)</li>
 * </ul>
 */
public final class OffHeapTickLayout {

    /**
     * Canonical Project Panama struct layout for a single off-heap tick record.
     */
    public static final StructLayout TICK_LAYOUT = MemoryLayout.structLayout(
            ValueLayout.JAVA_LONG.withName("sequenceId"),
            ValueLayout.JAVA_DOUBLE.withName("spot"),
            ValueLayout.JAVA_DOUBLE.withName("strike"),
            ValueLayout.JAVA_DOUBLE.withName("rate"),
            ValueLayout.JAVA_DOUBLE.withName("volatility"),
            ValueLayout.JAVA_DOUBLE.withName("timeToMaturityYears")
    );

    /**
     * Total size of one tick slot in bytes ({@code 48}).
     */
    public static final long TICK_BYTE_SIZE = TICK_LAYOUT.byteSize();

    /**
     * Required base alignment in bytes ({@code 8}).
     */
    public static final long TICK_ALIGNMENT = ValueLayout.JAVA_DOUBLE.byteAlignment();

    public static final long SEQUENCE_ID_OFFSET = 0L;
    public static final long SPOT_OFFSET = 8L;
    public static final long STRIKE_OFFSET = 16L;
    public static final long RATE_OFFSET = 24L;
    public static final long VOLATILITY_OFFSET = 32L;
    public static final long MATURITY_OFFSET = 40L;

    public static final double CALENDAR_DAYS_PER_YEAR = 365.0;

    private OffHeapTickLayout() {
    }

    /**
     * Validates tick fields against {@code OptionParameters} and sequence invariants without
     * allocating heap objects.
     *
     * @throws IllegalArgumentException if any field is negative/non-positive/non-finite outside its domain
     */
    public static void validateTickInputs(
            long sequenceId,
            double spot,
            double strike,
            double rate,
            double volatility,
            double timeToMaturityYears) {
        if (sequenceId < 0L) {
            throw new IllegalArgumentException("sequenceId must be nonnegative: " + sequenceId);
        }
        requireFinite("spot", spot);
        requireFinite("strike", strike);
        requireFinite("rate", rate);
        requireFinite("volatility", volatility);
        requireFinite("timeToMaturityYears", timeToMaturityYears);

        if (spot <= 0.0) {
            throw new IllegalArgumentException("spot must be positive: " + spot);
        }
        if (strike <= 0.0) {
            throw new IllegalArgumentException("strike must be positive: " + strike);
        }
        if (volatility < 0.0) {
            throw new IllegalArgumentException("volatility must be nonnegative: " + volatility);
        }
        if (timeToMaturityYears < 0.0) {
            throw new IllegalArgumentException("timeToMaturityYears must be nonnegative: " + timeToMaturityYears);
        }
    }

    /**
     * Converts snapshot calendar timestamps into remaining maturity in years on a 365-day basis.
     *
     * @param timestampDays current snapshot day offset
     * @param expiryDays    option expiry day offset; must be {@code >= timestampDays}
     * @return {@code (expiryDays - timestampDays) / 365.0}
     * @throws IllegalArgumentException if dates are non-finite or {@code expiryDays < timestampDays}
     */
    public static double maturityYearsFromDays(double timestampDays, double expiryDays) {
        requireFinite("timestampDays", timestampDays);
        requireFinite("expiryDays", expiryDays);
        double remainingDays = expiryDays - timestampDays;
        if (remainingDays < 0.0) {
            throw new IllegalArgumentException(
                    "expiryDays must be >= timestampDays (remainingDays=" + remainingDays + ")");
        }
        return remainingDays == 0.0 ? 0.0 : remainingDays / CALENDAR_DAYS_PER_YEAR;
    }

    /**
     * Computes the byte offset for {@code slotIndex} using overflow-checked 64-bit arithmetic.
     *
     * @param slotIndex zero-based slot index in {@code [0, capacity)}
     * @param capacity  total number of slots in the backing segment
     * @return byte offset {@code slotIndex * TICK_BYTE_SIZE}
     * @throws IndexOutOfBoundsException if {@code slotIndex < 0 || slotIndex >= capacity}
     */
    public static long slotByteOffset(long slotIndex, long capacity) {
        if (slotIndex < 0L || slotIndex >= capacity) {
            throw new IndexOutOfBoundsException(
                    "Tick slot index out of bounds: " + slotIndex + " (capacity: " + capacity + ")");
        }
        return Math.multiplyExact(slotIndex, TICK_BYTE_SIZE);
    }

    private static void requireFinite(String name, double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite: " + value);
        }
    }
}
