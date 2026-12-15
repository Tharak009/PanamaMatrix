package com.panamamatrix.vector;

import java.util.Objects;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/** Basic SIMD arithmetic kernels for the vector pricing implementation. */
public final class VectorMathEngine {

    private static final VectorSpecies<Float> SPECIES = FloatVector.SPECIES_256;

    private VectorMathEngine() {
    }

    /**
     * Multiplies corresponding elements from two equally sized arrays.
     *
     * @param left first input array
     * @param right second input array
     * @return a new array containing the element-wise products
     * @throws NullPointerException if either input array is null
     * @throws IllegalArgumentException if the input arrays have different lengths
     */
    public static float[] multiply(float[] left, float[] right) {
        Objects.requireNonNull(left, "left must not be null");
        Objects.requireNonNull(right, "right must not be null");
        if (left.length != right.length) {
            throw new IllegalArgumentException("input arrays must have the same length");
        }

        float[] result = new float[left.length];
        int upperBound = SPECIES.loopBound(left.length);
        int i = 0;
        for (; i < upperBound; i += SPECIES.length()) {
            FloatVector leftVector = FloatVector.fromArray(SPECIES, left, i);
            FloatVector rightVector = FloatVector.fromArray(SPECIES, right, i);
            leftVector.mul(rightVector).intoArray(result, i);
        }
        for (; i < left.length; i++) {
            result[i] = left[i] * right[i];
        }
        return result;
    }

    /** Element-wise natural exponential, with IEEE overflow, underflow and NaN propagation. */
    public static float[] exp(float[] values) {
        Objects.requireNonNull(values, "values");
        float[] out = new float[values.length];
        int end = SPECIES.loopBound(values.length);
        int i = 0;
        for (; i < end; i += SPECIES.length()) {
            FloatVector.fromArray(SPECIES, values, i).lanewise(VectorOperators.EXP).intoArray(out, i);
        }
        for (; i < values.length; i++) {
            out[i] = (float) Math.exp(values[i]);
        }
        return out;
    }

    /** Clamp each value to positive zero from below, preserving NaNs. */
    public static float[] maxZero(float[] values) {
        Objects.requireNonNull(values, "values");
        float[] out = new float[values.length];
        int end = SPECIES.loopBound(values.length);
        int i = 0;
        for (; i < end; i += SPECIES.length()) {
            FloatVector.fromArray(SPECIES, values, i).max(0f).intoArray(out, i);
        }
        for (; i < values.length; i++) {
            out[i] = Math.max(values[i], 0f);
        }
        return out;
    }

    /** Widen before addition. Lane accumulation can round differently from a sequential sum. */
    public static double sumToDouble(float[] values) {
        Objects.requireNonNull(values, "values");
        var doubles = DoubleVector.SPECIES_256;
        DoubleVector low = DoubleVector.zero(doubles);
        DoubleVector high = DoubleVector.zero(doubles);
        int end = SPECIES.loopBound(values.length);
        int i = 0;
        for (; i < end; i += SPECIES.length()) {
            FloatVector block = FloatVector.fromArray(SPECIES, values, i);
            low = low.add((DoubleVector) block.convertShape(VectorOperators.F2D, doubles, 0));
            high = high.add((DoubleVector) block.convertShape(VectorOperators.F2D, doubles, 1));
        }
        double sum = low.add(high).reduceLanes(VectorOperators.ADD);
        for (; i < values.length; i++) {
            sum += values[i];
        }
        return sum;
    }

    /**
     * Adds corresponding elements from two equally sized arrays.
     *
     * @param left first input array
     * @param right second input array
     * @return a new array containing the element-wise sums
     * @throws NullPointerException if either input array is null
     * @throws IllegalArgumentException if the input arrays have different lengths
     */
    public static float[] add(float[] left, float[] right) {
        Objects.requireNonNull(left, "left must not be null");
        Objects.requireNonNull(right, "right must not be null");
        if (left.length != right.length) {
            throw new IllegalArgumentException("input arrays must have the same length");
        }

        float[] result = new float[left.length];
        int upperBound = SPECIES.loopBound(left.length);
        int i = 0;
        for (; i < upperBound; i += SPECIES.length()) {
            FloatVector leftVector = FloatVector.fromArray(SPECIES, left, i);
            FloatVector rightVector = FloatVector.fromArray(SPECIES, right, i);
            leftVector.add(rightVector).intoArray(result, i);
        }
        for (; i < left.length; i++) {
            result[i] = left[i] + right[i];
        }
        return result;
    }

    /**
     * Applies {@code value * scale + addend} to every input using fused multiply-add.
     * This supports the GBM exponent term {@code diffusionScale * Z + drift}.
     *
     * @param values values to scale
     * @param scale finite scale factor
     * @param addend finite value added after scaling
     * @return a new array containing the fused scale-and-add results
     * @throws NullPointerException if values is null
     * @throws IllegalArgumentException if scale or addend is not finite
     */
    public static float[] scaleAndAdd(float[] values, float scale, float addend) {
        Objects.requireNonNull(values, "values must not be null");
        if (!Float.isFinite(scale)) {
            throw new IllegalArgumentException("scale must be finite");
        }
        if (!Float.isFinite(addend)) {
            throw new IllegalArgumentException("addend must be finite");
        }

        float[] result = new float[values.length];
        FloatVector scaleVector = FloatVector.broadcast(SPECIES, scale);
        FloatVector addendVector = FloatVector.broadcast(SPECIES, addend);
        int upperBound = SPECIES.loopBound(values.length);
        int i = 0;
        for (; i < upperBound; i += SPECIES.length()) {
            FloatVector valueVector = FloatVector.fromArray(SPECIES, values, i);
            valueVector.fma(scaleVector, addendVector).intoArray(result, i);
        }
        for (; i < values.length; i++) {
            result[i] = Math.fma(values[i], scale, addend);
        }
        return result;
    }
}
