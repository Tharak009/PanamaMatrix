package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;

public final class RepeatabilityProbe {
    private static final OptionParameters PARAMETERS = new OptionParameters(100, 100, .05, .20, 1);
    private static final int[] COUNTS = {100_003, 1_000_000};
    private static final int WARMUP_CALLS = 20;
    private static final int REPEATS = 10;

    public static void main(String[] args) {
        String mode = args[0];
        int process = Integer.parseInt(args[1]);
        for (int paths : COUNTS) {
            double scalarFirst = ScalarMonteCarloPricer.priceEuropeanCall(PARAMETERS, paths, 42L);
            double vectorFirst = VectorMonteCarloPricer.priceEuropeanCall(PARAMETERS, paths, 42L);
            long scalarFirstBits = Double.doubleToLongBits(scalarFirst);
            long vectorFirstBits = Double.doubleToLongBits(vectorFirst);
            print(process, mode, paths, "first", 0, scalarFirst, vectorFirst, true, true);
            for (int i = 1; i <= WARMUP_CALLS; i++) {
                ScalarMonteCarloPricer.priceEuropeanCall(PARAMETERS, paths, 42L);
                VectorMonteCarloPricer.priceEuropeanCall(PARAMETERS, paths, 42L);
            }
            if (!Double.isFinite(VectorMonteCarloPricer.tryVectorPrice(PARAMETERS, paths, 42L))) throw new AssertionError("SIMD fallback");
            for (int i = 1; i <= REPEATS; i++) {
                double scalar = ScalarMonteCarloPricer.priceEuropeanCall(PARAMETERS, paths, 42L);
                double vector = VectorMonteCarloPricer.priceEuropeanCall(PARAMETERS, paths, 42L);
                print(process, mode, paths, "warmed", i, scalar, vector,
                        Double.doubleToLongBits(scalar) == scalarFirstBits,
                        Double.doubleToLongBits(vector) == vectorFirstBits);
            }
        }
    }

    private static void print(int process, String mode, int paths, String phase, int trial,
            double scalar, double vector, boolean scalarMatchesFirst, boolean vectorMatchesFirst) {
        long scalarBits = Double.doubleToLongBits(scalar);
        long vectorBits = Double.doubleToLongBits(vector);
        System.out.printf(java.util.Locale.ROOT,
                "%d,%s,%d,%s,%d,%.17g,%016x,%.17g,%016x,%.17g,%s,%s%n",
                process, mode, paths, phase, trial, scalar, scalarBits, vector, vectorBits,
                Math.abs(scalar - vector), scalarMatchesFirst, vectorMatchesFirst);
    }
}


