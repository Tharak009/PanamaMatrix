package com.panamamatrix.greeks;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.FloatVector;
import org.junit.jupiter.api.Test;

import static com.panamamatrix.greeks.VectorNormal.DOUBLES;
import static com.panamamatrix.greeks.VectorNormal.FLOATS;
import static org.junit.jupiter.api.Assertions.*;

class VectorNormalTest {
    // Decimal references from the independent alternating erf series.
    @Test
    void evaluatesCentralAndTailProbabilitiesTogether() {
        double[] x = {-6, -2, -1, 0, 1, 2, 4, 6};
        double[] probabilities = {9.865876450376981e-10, .02275013194817921,
                .15865525393145705, .5, .8413447460685429, .9772498680518208,
                .9999683287581669, .9999999990134123};
        double[] densities = {6.075882849823285e-9, .05399096651318805,
                .24197072451914335, .3989422804014327, .24197072451914335,
                .05399096651318805, .00013383022576488537, 6.075882849823285e-9};
        for (int i = 0; i < x.length; i += DOUBLES.length()) {
            DoubleVector input = DoubleVector.fromArray(DOUBLES, x, i);
            DoubleVector pdf = VectorNormal.density(input);
            DoubleVector cdf = VectorNormal.cdf(input, pdf);
            for (int j = 0; j < DOUBLES.length(); j++) {
                assertEquals(densities[i+j], pdf.lane(j), 1e-13 * densities[i+j]);
                assertEquals(probabilities[i+j], cdf.lane(j), 1e-12 * probabilities[i+j]);
            }
        }
    }

    @Test
    void preservesBothHalvesAndRejectsUnsupportedLanes() {
        assertEquals(8, FLOATS.length());
        assertEquals(4, DOUBLES.length());
        float[] values = {-6, -0f, Float.MIN_VALUE, 6, Math.nextUp(6f),
                Float.NEGATIVE_INFINITY, Float.NaN, -7};
        FloatVector x = FloatVector.fromArray(FLOATS, values, 0);
        assertEquals(0x0fL, VectorNormal.supported(x).toLong());
        for (int part = 0; part < 2; part++) {
            DoubleVector widened = VectorNormal.widen(x, part);
            for (int j = 0; j < 4; j++) {
                assertEquals((double) values[4 * part + j], widened.lane(j));
            }
        }
        assertEquals(0b0011, VectorNormal.supported(DoubleVector.fromArray(DOUBLES,
                new double[]{-6, 6, Math.nextUp(6.0), Double.NaN}, 0)).toLong());
    }

    @Test
    void handlesSignedZeroAndSmallestPositiveArguments() {
        DoubleVector x = DoubleVector.fromArray(DOUBLES,
                new double[]{-0.0, 0.0, -Double.MIN_VALUE, Double.MIN_VALUE}, 0);
        DoubleVector pdf = VectorNormal.density(x);
        assertArrayEquals(new double[]{.5, .5, .5, .5}, VectorNormal.cdf(x, pdf).toArray());
        assertEquals(pdf.lane(0), pdf.lane(3));
    }

    @Test
    void preservesMonotonicityAtAdjacentFloatInputsAndSymmetry() {
        for (int i = 0; i <= 4096; i++) {
            float x = i * (6f / 4096);
            float next = Math.min(6f, Math.nextUp(x));
            DoubleVector arg = DoubleVector.fromArray(DOUBLES, new double[]{-next, -x, x, next}, 0);
            DoubleVector pdf = VectorNormal.density(arg);
            DoubleVector cdf = VectorNormal.cdf(arg, pdf);
            assertTrue(cdf.lane(0) <= cdf.lane(1) && cdf.lane(1) <= cdf.lane(2)
                    && cdf.lane(2) <= cdf.lane(3));
            assertTrue(pdf.lane(0) <= pdf.lane(1));
            assertEquals(pdf.lane(0), pdf.lane(3));
            assertEquals(pdf.lane(1), pdf.lane(2));
            assertEquals(1, cdf.lane(0) + cdf.lane(3), 2e-16);
            assertTrue(cdf.lane(0) > 0 && cdf.lane(3) <= 1);
        }
    }

    @Test
    void checksExponentialReductionAndDomain() {
        FloatVector edge = FloatVector.fromArray(FLOATS, new float[]{-32, 32, -0f, 0,
                Math.nextUp(32f), -33, Float.NaN, Float.POSITIVE_INFINITY}, 0);
        assertEquals(0x0f, VectorNormal.expSupported(edge).toLong());
        for (int n = -46; n < 46; n++) {
            float x = (float) ((n + .5) * StrictMath.log(2));
            FloatVector values = FloatVector.fromArray(FLOATS,
                    new float[]{Math.nextDown(x), x, Math.nextUp(x), 0, 1, -1, -32, 32}, 0);
            FloatVector result = VectorNormal.exp(values);
            for (int i = 0; i < 8; i++) {
                double expected = StrictMath.exp(values.lane(i));
                assertEquals(expected, result.lane(i), 1.1e-6 * expected);
            }
            assertTrue(result.lane(0) <= result.lane(1) && result.lane(1) <= result.lane(2));
        }
    }

    @Test
    void screensLogRatioBeforeDivisionAndPreservesNearStrikeDifferences() {
        DoubleVector spot = DoubleVector.fromArray(DOUBLES,
                new double[]{Math.nextDown(1.0), Math.nextUp(1.0), 1, 1.25}, 0);
        DoubleVector strike = DoubleVector.broadcast(DOUBLES, 1);
        assertTrue(VectorNormal.logSupported(spot, strike).allTrue());
        DoubleVector result = VectorNormal.logRatio(spot, strike);
        for (int i = 0; i < 4; i++) {
            double expected = StrictMath.log1p(spot.lane(i) - 1);
            assertEquals(expected, result.lane(i), Math.abs(expected) * 2e-14);
        }
        assertTrue(result.lane(0) < 0 && result.lane(1) > 0);
        DoubleVector invalid = DoubleVector.fromArray(DOUBLES,
                new double[]{0, 1.5, Double.NaN, Double.MAX_VALUE}, 0);
        assertFalse(VectorNormal.logSupported(invalid, strike).anyTrue());
        assertFalse(VectorNormal.logSupported(invalid, invalid).laneIsSet(3));
        DoubleVector tiny = DoubleVector.broadcast(DOUBLES, Double.MIN_VALUE);
        assertFalse(VectorNormal.logSupported(tiny, tiny).anyTrue());
    }

    @Test
    void repeatsRawBitsAcrossWarmup() {
        DoubleVector x = DoubleVector.fromArray(DOUBLES, new double[]{-6, -1.25, .125, 5}, 0);
        DoubleVector first = VectorNormal.cdf(x, VectorNormal.density(x));
        for (int i = 0; i < 20000; i++) {
            DoubleVector next = VectorNormal.cdf(x, VectorNormal.density(x));
            assertTrue(first.reinterpretAsLongs().eq(next.reinterpretAsLongs()).allTrue());
        }
    }
}
