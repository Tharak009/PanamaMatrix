package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import com.panamamatrix.benchmark.Week2Benchmark;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class Week2PricingAcceptanceTest {
    @Test
    void measuredStochasticCountsUseSimdWithinDeclaredBudget() {
        var p = new OptionParameters(100, 100, .05, .2, 1);
        for (int count : new int[]{7, 8, 9, 4095, 4096, 4097, 1000, 10000, 100000, 1000000}) {
            double direct = VectorMonteCarloPricer.tryVectorPrice(p, count, 42);
            assertTrue(Double.isFinite(direct), "SIMD path rejected count " + count);
            // Vector EXP may round differently after JIT compilation. Both calls must
            // satisfy the same predeclared financial error budget.
            assertEquals(direct, VectorMonteCarloPricer.priceEuropeanCall(p, count, 42),
                    Week2Benchmark.PREMIUM_TOLERANCE);
            assertEquals(ScalarMonteCarloPricer.priceEuropeanCall(p, count, 42), direct,
                    Week2Benchmark.PREMIUM_TOLERANCE);
        }
    }
}
