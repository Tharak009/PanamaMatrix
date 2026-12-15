package com.panamamatrix.benchmark;

import com.panamamatrix.OptionParameters;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class Week2BenchmarkTest {
    @Test
    void preparedMathAgreesAtLaneAndBatchBoundaries() {
        var p = new OptionParameters(100, 100, .05, .2, 1);
        for (int n : new int[]{1, 7, 8, 9, 4095, 4096, 4097}) {
            var random = new Random(42);
            double[] draws = new double[n];
            float[] floats = new float[n];
            for (int i = 0; i < n; i++) {
                draws[i] = random.nextGaussian();
                floats[i] = (float) draws[i];
            }
            double expected = Week2Benchmark.doubleMath(p, draws);
            assertEquals(expected, Week2Benchmark.vectorMath(p, floats), Week2Benchmark.PREMIUM_TOLERANCE);
            assertEquals(expected, Week2Benchmark.floatMath(p, floats), Week2Benchmark.PREMIUM_TOLERANCE);
        }
        assertThrows(IllegalStateException.class, () -> Week2Benchmark.requireAgreement(10, Double.NaN));
        assertThrows(IllegalStateException.class, () -> Week2Benchmark.requireAgreement(10, 11));
    }
}
