package com.panamamatrix.vector;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class VectorMathEngineTest {

    @Test
    void multipliesCompleteSpeciesBlocks() {
        float[] left = {1.0f, -2.0f, 3.0f, -4.0f, 5.0f, -6.0f, 7.0f, -8.0f,
                0.5f, 1.5f, 2.5f, 3.5f, 4.5f, 5.5f, 6.5f, 7.5f};
        float[] right = {2.0f, 3.0f, -4.0f, -5.0f, 6.0f, 7.0f, -8.0f, -9.0f,
                2.0f, -2.0f, 2.0f, -2.0f, 2.0f, -2.0f, 2.0f, -2.0f};
        float[] expected = new float[left.length];
        for (int i = 0; i < left.length; i++) {
            expected[i] = left[i] * right[i];
        }

        assertArrayEquals(expected, VectorMathEngine.multiply(left, right), 0.0f);
    }
}
