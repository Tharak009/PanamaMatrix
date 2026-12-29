package com.panamamatrix.week3;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.greeks.GreeksResult;
import com.panamamatrix.greeks.ScalarGreeks;
import com.panamamatrix.greeks.VectorGreeks;
import com.panamamatrix.ingestion.OffHeapTickLayout;

/**
 * Integration bridge that unpacks fixed 48-byte off-heap {@link MemorySegment} tick slices
 * into full-{@code double} SoA columns and dispatches them to {@link VectorGreeks} (or a
 * pluggable batch evaluator) while preserving 1:1 {@code sequenceId} mapping and transactional
 * output arrays on arithmetic failure.
 */
public final class OffHeapGreeksBridge {

    /** Functional contract matching {@link VectorGreeks#calculateBatch}. */
    @FunctionalInterface
    public interface BatchGreeksEvaluator {
        int calculateBatch(
                double[] spot,
                double[] strike,
                double[] rate,
                double[] volatility,
                double[] maturityYears,
                int length,
                double[] delta,
                double[] gamma,
                double[] vegaPerPoint,
                double[] thetaPerDay);
    }

    /** Paired tick correlation ID and evaluated European call Greeks. */
    public record IndexedGreeks(long sequenceId, GreeksResult greeks) {
        public IndexedGreeks {
            if (sequenceId < 0L) {
                throw new IllegalArgumentException("sequenceId must be nonnegative: " + sequenceId);
            }
            Objects.requireNonNull(greeks, "greeks must not be null");
        }
    }

    private OffHeapGreeksBridge() {
    }

    /**
     * Evaluates {@code length} contiguous 48-byte off-heap ticks starting at byte offset 0 of
     * {@code tickSlice} using {@link VectorGreeks#calculateBatch}. Caller output arrays are updated
     * only after the batch completes without throwing.
     *
     * @return number of rows evaluated by SIMD (excluding scalar recovery and tails)
     */
    public static int evaluateSlice(
            MemorySegment tickSlice,
            int length,
            long[] outSequenceIds,
            double[] outDelta,
            double[] outGamma,
            double[] outVegaPerPoint,
            double[] outThetaPerDay) {
        return evaluateSlice(
                tickSlice, length, 0,
                outSequenceIds, outDelta, outGamma, outVegaPerPoint, outThetaPerDay,
                VectorGreeks::calculateBatch);
    }

    /**
     * Evaluates {@code length} contiguous ticks from {@code tickSlice} and commits outputs into
     * caller arrays starting at {@code outOffset} (supporting ring-wraparound two-slice stitching).
     *
     * @return number of rows evaluated by SIMD (excluding scalar recovery and tails)
     */
    public static int evaluateSlice(
            MemorySegment tickSlice,
            int length,
            int outOffset,
            long[] outSequenceIds,
            double[] outDelta,
            double[] outGamma,
            double[] outVegaPerPoint,
            double[] outThetaPerDay) {
        return evaluateSlice(
                tickSlice, length, outOffset,
                outSequenceIds, outDelta, outGamma, outVegaPerPoint, outThetaPerDay,
                VectorGreeks::calculateBatch);
    }

    /**
     * Evaluates {@code length} contiguous ticks from {@code tickSlice} through the supplied
     * {@link BatchGreeksEvaluator} with transactional commit-on-success semantics.
     */
    public static int evaluateSlice(
            MemorySegment tickSlice,
            int length,
            int outOffset,
            long[] outSequenceIds,
            double[] outDelta,
            double[] outGamma,
            double[] outVegaPerPoint,
            double[] outThetaPerDay,
            BatchGreeksEvaluator evaluator) {
        ScratchBuffers scratch = new ScratchBuffers(Math.max(0, length));
        return evaluateSliceWithScratch(
                tickSlice, length, outOffset,
                outSequenceIds, outDelta, outGamma, outVegaPerPoint, outThetaPerDay,
                evaluator, scratch);
    }

    /** Evaluates a batch sequentially via {@link ScalarGreeks#calculate} as a parity reference. */
    public static int evaluateScalarBatch(
            double[] spot,
            double[] strike,
            double[] rate,
            double[] volatility,
            double[] maturityYears,
            int length,
            double[] delta,
            double[] gamma,
            double[] vegaPerPoint,
            double[] thetaPerDay) {
        if (length < 0) {
            throw new IllegalArgumentException("length must be nonnegative: " + length);
        }
        for (int i = 0; i < length; i++) {
            GreeksResult result = ScalarGreeks.calculate(new OptionParameters(
                    spot[i], strike[i], rate[i], volatility[i], maturityYears[i]));
            delta[i] = result.delta();
            gamma[i] = result.gamma();
            vegaPerPoint[i] = result.vegaPerPoint();
            thetaPerDay[i] = result.thetaPerDay();
        }
        return 0;
    }

    static int evaluateSliceWithScratch(
            MemorySegment tickSlice,
            int length,
            int outOffset,
            long[] outSequenceIds,
            double[] outDelta,
            double[] outGamma,
            double[] outVegaPerPoint,
            double[] outThetaPerDay,
            BatchGreeksEvaluator evaluator,
            ScratchBuffers scratch) {
        Objects.requireNonNull(tickSlice, "tickSlice must not be null");
        Objects.requireNonNull(outSequenceIds, "outSequenceIds must not be null");
        Objects.requireNonNull(outDelta, "outDelta must not be null");
        Objects.requireNonNull(outGamma, "outGamma must not be null");
        Objects.requireNonNull(outVegaPerPoint, "outVegaPerPoint must not be null");
        Objects.requireNonNull(outThetaPerDay, "outThetaPerDay must not be null");
        Objects.requireNonNull(evaluator, "evaluator must not be null");
        Objects.requireNonNull(scratch, "scratch must not be null");

        if (length < 0) {
            throw new IllegalArgumentException("length must be nonnegative: " + length);
        }
        if (outOffset < 0) {
            throw new IllegalArgumentException("outOffset must be nonnegative: " + outOffset);
        }
        if (outDelta == outGamma || outDelta == outVegaPerPoint || outDelta == outThetaPerDay
                || outGamma == outVegaPerPoint || outGamma == outThetaPerDay
                || outVegaPerPoint == outThetaPerDay) {
            throw new IllegalArgumentException("Greek output arrays must have distinct storage");
        }

        long requiredOutputEnd = Math.addExact((long) outOffset, (long) length);
        requireCapacity(outSequenceIds.length, requiredOutputEnd, "outSequenceIds");
        requireCapacity(outDelta.length, requiredOutputEnd, "outDelta");
        requireCapacity(outGamma.length, requiredOutputEnd, "outGamma");
        requireCapacity(outVegaPerPoint.length, requiredOutputEnd, "outVegaPerPoint");
        requireCapacity(outThetaPerDay.length, requiredOutputEnd, "outThetaPerDay");

        if (!tickSlice.scope().isAlive()) {
            throw new IllegalStateException("Memory segment arena has already been closed.");
        }
        if (tickSlice.isNative() && tickSlice.address() % OffHeapTickLayout.TICK_ALIGNMENT != 0L) {
            throw new IllegalArgumentException(
                    "Native tickSlice address must be " + OffHeapTickLayout.TICK_ALIGNMENT
                            + "-byte aligned: " + tickSlice.address());
        }
        long requiredBytes = Math.multiplyExact((long) length, OffHeapTickLayout.TICK_BYTE_SIZE);
        if (tickSlice.byteSize() < requiredBytes) {
            throw new IllegalArgumentException(
                    "tickSlice byteSize " + tickSlice.byteSize()
                            + " is smaller than required " + requiredBytes + " bytes for length " + length);
        }

        if (length == 0) {
            return 0;
        }

        scratch.ensureCapacity(length);
        for (int i = 0; i < length; i++) {
            long baseOffset = (long) i * OffHeapTickLayout.TICK_BYTE_SIZE;
            long sequenceId = tickSlice.get(
                    ValueLayout.JAVA_LONG, baseOffset + OffHeapTickLayout.SEQUENCE_ID_OFFSET);
            double spot = tickSlice.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.SPOT_OFFSET);
            double strike = tickSlice.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.STRIKE_OFFSET);
            double rate = tickSlice.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.RATE_OFFSET);
            double volatility = tickSlice.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.VOLATILITY_OFFSET);
            double maturity = tickSlice.get(
                    ValueLayout.JAVA_DOUBLE, baseOffset + OffHeapTickLayout.MATURITY_OFFSET);
            OffHeapTickLayout.validateTickInputs(sequenceId, spot, strike, rate, volatility, maturity);

            scratch.sequenceIds[i] = sequenceId;
            scratch.spot[i] = spot;
            scratch.strike[i] = strike;
            scratch.rate[i] = rate;
            scratch.volatility[i] = volatility;
            scratch.maturity[i] = maturity;
        }

        int simdRows = evaluator.calculateBatch(
                scratch.spot, scratch.strike, scratch.rate, scratch.volatility, scratch.maturity,
                length,
                scratch.delta, scratch.gamma, scratch.vegaPerPoint, scratch.thetaPerDay);

        // Commit outputs only after the entire batch succeeds.
        System.arraycopy(scratch.sequenceIds, 0, outSequenceIds, outOffset, length);
        System.arraycopy(scratch.delta, 0, outDelta, outOffset, length);
        System.arraycopy(scratch.gamma, 0, outGamma, outOffset, length);
        System.arraycopy(scratch.vegaPerPoint, 0, outVegaPerPoint, outOffset, length);
        System.arraycopy(scratch.thetaPerDay, 0, outThetaPerDay, outOffset, length);
        return simdRows;
    }

    private static void requireCapacity(int actual, long required, String name) {
        if (actual < required) {
            throw new IllegalArgumentException(
                    name + " length " + actual + " is smaller than required end index " + required);
        }
    }

    static final class ScratchBuffers {
        long[] sequenceIds;
        double[] spot;
        double[] strike;
        double[] rate;
        double[] volatility;
        double[] maturity;
        double[] delta;
        double[] gamma;
        double[] vegaPerPoint;
        double[] thetaPerDay;

        ScratchBuffers(int initialCapacity) {
            allocate(initialCapacity);
        }

        void ensureCapacity(int required) {
            if (sequenceIds.length < required) {
                allocate(required);
            }
        }

        private void allocate(int size) {
            this.sequenceIds = new long[size];
            this.spot = new double[size];
            this.strike = new double[size];
            this.rate = new double[size];
            this.volatility = new double[size];
            this.maturity = new double[size];
            this.delta = new double[size];
            this.gamma = new double[size];
            this.vegaPerPoint = new double[size];
            this.thetaPerDay = new double[size];
        }
    }
}
