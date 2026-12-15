package com.panamamatrix.vector;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VectorMathEngineTest {

    @Test
    void sharedInputsAndFusedRounding() {
        float[] a = new float[9];
        java.util.Arrays.fill(a, 1f + 0x1p-23f);
        float[] original = a.clone();
        float[] expected = new float[9];
        java.util.Arrays.fill(expected, -0x1p-46f);
        assertArrayEquals(expected, VectorMathEngine.scaleAndAdd(a, 1f - 0x1p-23f, -1f));
        java.util.Arrays.fill(expected, original[0] * original[0]);
        assertArrayEquals(expected, VectorMathEngine.multiply(a, a));
        java.util.Arrays.fill(expected, original[0] * 2);
        assertArrayEquals(expected, VectorMathEngine.add(a, a));
        assertArrayEquals(original, a);
    }

    @Test
    void exponentialMatchesScalarReferenceAcrossTails() {
        float[] cases = {2, -3, 0, -0.0f, 1.25f, 100, -200, -90, Float.NaN,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        for (int n = 0; n <= 17; n++) {
            for (int offset = 0; offset < cases.length; offset++) {
                float[] input = new float[n];
                for (int i = 0; i < n; i++) input[i] = cases[(offset + i) % cases.length];
                float[] actual = VectorMathEngine.exp(input);
                assertEquals(n, actual.length);
                for (int i = 0; i < n; i++) {
                    float expected = (float) Math.exp(input[i]);
                    // Allow vector EXP approximation plus rounding to float.
                    if (input[i] == 0f) {
                        assertEquals(1f, actual[i]);
                    } else if (Float.isFinite(expected) && expected != 0f) {
                        assertEquals(expected, actual[i], 2 * Math.ulp(expected));
                    } else {
                        assertEquals(expected, actual[i]);
                    }
                }
            }
        }
        assertThrows(NullPointerException.class, () -> VectorMathEngine.exp(null));
    }

    @Test
    void clampsAcrossBlocksAndTails() {
        float[] cases = {-1, -0f, 0, 2, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, Float.NaN};
        for (int n = 0; n <= 17; n++) {
            for (int shift = 0; shift < cases.length; shift++) {
                float[] input = new float[n];
                for (int i = 0; i < n; i++) input[i] = cases[(i + shift) % cases.length];
                float[] actual = VectorMathEngine.maxZero(input);
                assertEquals(n, actual.length);
                for (int i = 0; i < n; i++) {
                    assertEquals(Float.floatToIntBits(Math.max(input[i], 0f)), Float.floatToIntBits(actual[i]));
                }
            }
        }
        assertThrows(NullPointerException.class, () -> VectorMathEngine.maxZero(null));
    }

    @Test
    void widensEveryLaneBeforeAccumulating() {
        for (int n = 0; n <= 17; n++) {
            float[] input = new float[n];
            double expected = 0;
            for (int i = 0; i < n; i++) {
                input[i] = i % 3 == 0 ? 0x1p25f : i % 3 == 1 ? 0.25f : -0x1p25f;
                expected += input[i];
            }
            assertEquals(expected, VectorMathEngine.sumToDouble(input));
        }
        float[] large = new float[1_000_003];
        java.util.Arrays.fill(large, Float.MAX_VALUE);
        assertEquals((double) Float.MAX_VALUE * large.length, VectorMathEngine.sumToDouble(large));
        assertThrows(NullPointerException.class, () -> VectorMathEngine.sumToDouble(null));
    }

    @Test
    void boundsRoundingErrorWhenReducingMixedMagnitudes() {
        float large = 0x1p40f;
        float small = 0x1p-14f;
        float[] input = new float[17];
        input[0] = large;
        input[1] = 1f;
        input[8] = small;
        input[16] = -large;

        // The large terms cancel exactly in real arithmetic. Adding small to large
        // can lose the small term, so allow one double ULP at the large magnitude.
        assertEquals(1.0 + small, VectorMathEngine.sumToDouble(input), Math.ulp((double) large));
    }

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

    @Test
    void multipliesTailElementsAfterCompleteSpeciesBlocks() {
        int[] lengths = {1, 2, 3, 4, 5, 6, 7,
                9, 10, 11, 12, 13, 14, 15,
                17};
        for (int length : lengths) {
            float[] left = new float[length];
            float[] right = new float[length];
            float[] expected = new float[length];
            for (int i = 0; i < length; i++) {
                left[i] = i - 2.5f;
                right[i] = 1.25f + i;
                expected[i] = left[i] * right[i];
            }

            assertArrayEquals(expected, VectorMathEngine.multiply(left, right), 0.0f,
                    "length " + length);
        }
    }

    @Test
    void acceptsEmptyArrays() {
        assertArrayEquals(new float[0], VectorMathEngine.multiply(new float[0], new float[0]), 0.0f);
    }

    @Test
    void rejectsNullAndMismatchedInputs() {
        assertThrows(NullPointerException.class,
                () -> VectorMathEngine.multiply(null, new float[0]));
        assertThrows(NullPointerException.class,
                () -> VectorMathEngine.multiply(new float[0], null));
        assertThrows(IllegalArgumentException.class,
                () -> VectorMathEngine.multiply(new float[1], new float[2]));
    }

    @Test
    void addsCompleteSpeciesBlocks() {
        float[] left = {-8.0f, -7.0f, -6.0f, -5.0f, -4.0f, -3.0f, -2.0f, -1.0f,
                0.0f, 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f};
        float[] right = {-8.5f, -7.5f, -6.5f, -5.5f, -4.5f, -3.5f, -2.5f, -1.5f,
                0.5f, 1.5f, 2.5f, 3.5f, 4.5f, 5.5f, 6.5f, 7.5f};
        float[] expected = new float[left.length];
        for (int i = 0; i < left.length; i++) {
            expected[i] = left[i] + right[i];
        }

        assertArrayEquals(expected, VectorMathEngine.add(left, right), 0.0f);
    }

    @Test
    void addsTailElementsAfterCompleteSpeciesBlocks() {
        int[] lengths = {1, 2, 3, 4, 5, 6, 7,
                9, 10, 11, 12, 13, 14, 15,
                17};
        for (int length : lengths) {
            float[] left = new float[length];
            float[] right = new float[length];
            float[] expected = new float[length];
            for (int i = 0; i < length; i++) {
                left[i] = i - 4.25f;
                right[i] = 3.5f + i;
                expected[i] = left[i] + right[i];
            }

            assertArrayEquals(expected, VectorMathEngine.add(left, right), 0.0f,
                    "length " + length);
        }
    }

    @Test
    void acceptsEmptyArraysForAddition() {
        assertArrayEquals(new float[0], VectorMathEngine.add(new float[0], new float[0]), 0.0f);
    }

    @Test
    void rejectsNullAndMismatchedAdditionInputs() {
        assertThrows(NullPointerException.class,
                () -> VectorMathEngine.add(null, new float[0]));
        assertThrows(NullPointerException.class,
                () -> VectorMathEngine.add(new float[0], null));
        assertThrows(IllegalArgumentException.class,
                () -> VectorMathEngine.add(new float[1], new float[2]));
    }

    @Test
    void appliesFusedScaleAndAddToCompleteSpeciesBlocks() {
        float[] values = {-8.0f, -7.0f, -6.0f, -5.0f, -4.0f, -3.0f, -2.0f, -1.0f,
                0.0f, 1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f};
        float scale = 0.125f;
        float addend = -0.75f;
        float[] expected = new float[values.length];
        for (int i = 0; i < values.length; i++) {
            expected[i] = Math.fma(values[i], scale, addend);
        }

        assertArrayEquals(expected, VectorMathEngine.scaleAndAdd(values, scale, addend), 0.0f);
    }

    @Test
    void appliesFusedScaleAndAddToTailElements() {
        int[] lengths = {1, 2, 3, 4, 5, 6, 7,
                9, 10, 11, 12, 13, 14, 15,
                17};
        for (int length : lengths) {
            float[] values = new float[length];
            float[] expected = new float[length];
            for (int i = 0; i < length; i++) {
                values[i] = i * 0.375f - 2.0f;
                expected[i] = Math.fma(values[i], 0.625f, -1.25f);
            }

            assertArrayEquals(expected, VectorMathEngine.scaleAndAdd(values, 0.625f, -1.25f),
                    0.0f, "length " + length);
        }
    }

    @Test
    void acceptsEmptyInputForScaleAndAdd() {
        assertArrayEquals(new float[0],
                VectorMathEngine.scaleAndAdd(new float[0], 2.0f, 1.0f), 0.0f);
    }

    @Test
    void rejectsNullInputAndNonFiniteScaleAndAddend() {
        assertThrows(NullPointerException.class,
                () -> VectorMathEngine.scaleAndAdd(null, 1.0f, 0.0f));
        assertThrows(IllegalArgumentException.class,
                () -> VectorMathEngine.scaleAndAdd(new float[0], Float.NaN, 0.0f));
        assertThrows(IllegalArgumentException.class,
                () -> VectorMathEngine.scaleAndAdd(new float[0], Float.POSITIVE_INFINITY, 0.0f));
        assertThrows(IllegalArgumentException.class,
                () -> VectorMathEngine.scaleAndAdd(new float[0], 1.0f, Float.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> VectorMathEngine.scaleAndAdd(new float[0], 1.0f, Float.NEGATIVE_INFINITY));
    }
}
