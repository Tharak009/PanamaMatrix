package com.panamamatrix.vector;

import java.util.Objects;

import jdk.incubator.vector.FloatVector;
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
}
