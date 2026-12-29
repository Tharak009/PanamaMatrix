package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class VectorGreeksKernelTest {
    private static final double[] ABS = {2e-7, 1e-10, 1e-8, 1e-9};
    private static final double[] REL = {2e-6, 1e-5, 5e-6, 1e-5};
    private static final double UNWRITTEN = -999;

    private final double[][] inputs = new double[5][8];
    private final double[][] outputs = new double[4][8];

    VectorGreeksKernelTest() {
        for (double[] column : outputs) {
            Arrays.fill(column, UNWRITTEN);
        }
    }

    private void row(int i, double s, double k, double r, double sigma, double t) {
        inputs[0][i] = s;
        inputs[1][i] = k;
        inputs[2][i] = r;
        inputs[3][i] = sigma;
        inputs[4][i] = t;
    }

    private int calculate(int offset) {
        return VectorGreeksKernel.calculate(inputs[0], inputs[1], inputs[2], inputs[3], inputs[4],
                offset, outputs[0], outputs[1], outputs[2], outputs[3]);
    }

    private void compare(int i, double... values) {
        for (int j = 0; j < 4; j++) {
            double value = outputs[j][i];
            assertTrue(Double.isFinite(value));
            assertEquals(Math.signum(values[j]), Math.signum(value));
            assertEquals(values[j], value, ABS[j] + REL[j] * Math.abs(values[j]));
        }
        assertTrue(outputs[0][i] > 0 && outputs[0][i] <= 1);
        assertTrue(outputs[1][i] > 0 && outputs[2][i] > 0);
    }

    private void compareScalar(int i) {
        var g = ScalarGreeks.calculate(new OptionParameters(inputs[0][i], inputs[1][i],
                inputs[2][i], inputs[3][i], inputs[4][i]));
        compare(i, g.delta(), g.gamma(), g.vegaPerPoint(), g.thetaPerDay());
    }

    private void unwritten(int... indices) {
        for (int i : indices) {
            for (double[] column : outputs) {
                assertEquals(UNWRITTEN, column[i]);
            }
        }
    }

    @Test
    void matchesIndependentDecimalReferencesAndScalarAcrossMoneynessAndRates() {
        row(0, 100, 100, .05, .2, 1);
        row(1, 100, 100, 0, .2, .5);
        row(2, 150, 100, -.04, .2, 1);
        row(3, 40, 100, .05, .15, 1);
        assertEquals(15, calculate(0));
        compare(0, .6368306511756191, .018762017345846893, .37524034691693788, -.017572678209419715);
        compare(1, .5281859888985083, .028139043560650478, .2813904356065048, -.01541865400583588);
        compare(3, 5.980836783531007e-9, 5.847533722343353e-9, 1.403408093362405e-8, -3.203465896434721e-10);
        assertTrue(outputs[3][2] > 0);
        for (int i = 0; i < 4; i++) {
            compareScalar(i);
        }
    }

    @Test
    void preservesAdjacentSpotOrderingAndNearExpiryCurvature() {
        row(0, Math.nextDown(100.0), 100, 0, .2, 1e-10);
        row(1, 100, 100, 0, .2, 1e-10);
        row(2, Math.nextUp(100.0), 100, 0, .2, 1e-10);
        row(3, 1, 1, 0, .2, 1e-10);
        assertEquals(15, calculate(0));
        assertTrue(outputs[0][0] < outputs[0][1] && outputs[0][1] < outputs[0][2]);
        compare(3, .5000003989422804, 199471.1402006166, 3.989422804012332e-8, -10.929925490444746);
        for (int i = 0; i < 4; i++) {
            compareScalar(i);
        }
    }

    @Test
    void leavesBoundaryAndCancellationLanesUntouched() {
        row(0, 100, 100, .05, .2, -0.0);
        row(1, 100, 100, 0, -0.0, 1);
        row(2, 100, 100, -.13468192241689525, .2, 1);
        row(3, 100, 100, -.05, .2, 1);
        assertEquals(8, calculate(0));
        unwritten(0, 1, 2);
        compareScalar(3);
    }

    @Test
    void rejectsUnsafeRangesAndUnrepresentableLanesWithoutWrites() {
        row(0, 1, 1, 0, Double.MIN_VALUE, 1);
        row(1, 1e308, 1e308, 0, .2, 1);
        row(2, 1e-308, 1e-308, 0, 1, 1);
        row(3, 1, 1, 0, 1, Double.MIN_VALUE);
        row(4, 100, 100, 0, .2, 1e-12);
        row(5, 250, 100, .05, .15, 1);
        row(6, 100, 100, Double.NaN, .2, 1);
        row(7, Double.POSITIVE_INFINITY, 100, 0, .2, 1);
        assertEquals(0, calculate(0));
        assertEquals(0, calculate(4));
        unwritten(0, 1, 2, 3, 4, 5, 6, 7);
    }

    @Test
    void isolatesRejectedLanesAtNonzeroOffsetWithoutChangingInputs() {
        row(2, 100, 100, .05, .2, 1);
        row(3, 100, 0, 0, .2, 1);
        row(4, 100, 100, .05, .2, 1e-4);
        row(5, 102, 100, .05, .01, .5);
        double[][] original = Arrays.stream(inputs).map(double[]::clone).toArray(double[][]::new);
        assertEquals(5, calculate(2));
        unwritten(0, 1, 3, 5, 6, 7);
        compareScalar(2);
        compareScalar(4);
        for (int i = 0; i < inputs.length; i++) {
            assertArrayEquals(original[i], inputs[i]);
        }
    }

    @Test
    void keepsRawOutputBitsAcrossRepeatedFullAndPartialBlocks() {
        row(0, 90, 100, -.01, .35, 1);
        row(1, 120, 100, .02, .3, 1);
        row(2, 100, 100, 0, .2, 1);
        row(3, 55, 100, .03, .22, .5);
        assertEquals(15, calculate(0));
        double[][] expected = Arrays.stream(outputs).map(double[]::clone).toArray(double[][]::new);
        row(3, 55, 100, .03, 0, .5);
        assertEquals(7, calculate(0));
        for (int j = 0; j < 4; j++) {
            for (int i = 0; i < 4; i++) {
                assertEquals(Double.doubleToRawLongBits(expected[j][i]),
                        Double.doubleToRawLongBits(outputs[j][i]));
            }
        }
    }
}
