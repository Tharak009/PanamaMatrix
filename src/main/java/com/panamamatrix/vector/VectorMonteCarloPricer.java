package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import java.util.Objects;
import java.util.Random;

/** Seeded European call pricing with a guarded float SIMD path and a double scalar fallback. */
public final class VectorMonteCarloPricer {
    static final int BATCH_CAPACITY = 4_096;
    // Screening policy for the sampled price, not a bound on Monte Carlo sampling error.
    private static final double RELATIVE_ERROR_LIMIT = 1e-4;
    private static final double FLOAT_UNIT_ROUNDOFF = 0x1p-24;
    private static final double DOUBLE_UNIT_ROUNDOFF = 0x1p-53;

    private VectorMonteCarloPricer() {}

    /** Estimate the discounted call payoff using the Week 1 seeded Gaussian sequence. */
    public static double priceEuropeanCall(OptionParameters parameters, int simulationCount, long seed) {
        Objects.requireNonNull(parameters, "parameters must not be null");
        if (simulationCount <= 0) {
            throw new IllegalArgumentException("simulationCount must be positive");
        }
        if (parameters.timeToMaturityYears() == 0.0 || parameters.annualVolatility() == 0.0) {
            return ScalarMonteCarloPricer.priceEuropeanCall(parameters, 1, seed);
        }
        double vectorPrice = tryVectorPrice(parameters, simulationCount, seed);
        return Double.isNaN(vectorPrice)
                ? ScalarMonteCarloPricer.priceEuropeanCall(parameters, simulationCount, seed)
                : vectorPrice;
    }

    /** Internal stochastic path. NaN signals that the entire request needs scalar replay. */
    static double tryVectorPrice(OptionParameters parameters, int simulationCount, long seed) {
        try {
            var coefficients = VectorOperations.GbmCoefficients.from(parameters);
            double discount = StrictMath.exp(-parameters.annualRiskFreeRate() * parameters.timeToMaturityYears());
            if (!Double.isFinite(discount) || discount < Double.MIN_NORMAL) {
                return Double.NaN;
            }
            var random = new Random(seed);
            float[] draws = new float[Math.min(BATCH_CAPACITY, simulationCount)];
            double sum = 0.0;
            double maxAbsDraw = 0.0;
            for (int remaining = simulationCount; remaining > 0; ) {
                int active = Math.min(remaining, draws.length);
                for (int i = 0; i < active; i++) {
                    double draw = random.nextGaussian();
                    draws[i] = (float) draw;
                    maxAbsDraw = Math.max(maxAbsDraw, Math.abs(draw));
                }
                sum += VectorOperations.sumCallPayoffs(draws, active, coefficients);
                remaining -= active;
            }
            return guardedDiscount(coefficients, maxAbsDraw, sum / simulationCount, simulationCount, discount);
        } catch (VectorOperations.UnsupportedFloatPath unsupported) {
            return Double.NaN;
        }
    }

    private static double guardedDiscount(VectorOperations.GbmCoefficients coefficients,
            double maxAbsDraw, double mean, int paths, double discount) {
        double spot = coefficients.spot();
        double strike = coefficients.strike();
        double drift = coefficients.drift();
        double scale = coefficients.scale();
        double position = maxAbsDraw * scale;
        double magnitude = Math.abs(drift) + position;
        double driftError = Math.abs(drift - (float) drift);
        double scaleError = maxAbsDraw * Math.abs(scale - (float) scale);

        // Budget for draw narrowing, float FMA and the reference's separate double
        // operations. Use absolute coefficient terms so cancellation cannot hide error.
        double exponentError = driftError + scaleError
                + 4 * FLOAT_UNIT_ROUNDOFF * magnitude + Float.MIN_VALUE;
        double terminalCap = spot * StrictMath.exp(drift + position + exponentError);
        // The fused exponential uses a bounded FMA sequence or narrowed StrictMath.exp.
        // Reserve extra float roundoff for EXP, spot narrowing, scaling and subtraction.
        double terminalError = terminalCap * (StrictMath.expm1(exponentError) + 16 * FLOAT_UNIT_ROUNDOFF);
        double payoffError = terminalError + Math.abs(strike - (float) strike)
                + 4 * FLOAT_UNIT_ROUNDOFF * (terminalCap + strike) + Float.MIN_VALUE;
        // max(x, 0) is 1-Lipschitz. A per-path absolute allowance also bounds
        // the mean; add a conservative allowance for both double accumulation orders.
        double meanError = payoffError + 8 * paths * DOUBLE_UNIT_ROUNDOFF * terminalCap;
        if (!Double.isFinite(meanError) || !(terminalCap >= Double.MIN_NORMAL)) {
            return Double.NaN;
        }
        if (mean == 0.0) {
            return terminalCap + terminalError < strike ? 0.0 : Double.NaN;
        }
        // Compare to a lower estimate of the reference payoff, with no absolute floor.
        if (meanError > RELATIVE_ERROR_LIMIT * (mean - meanError)) {
            return Double.NaN;
        }
        double premium = mean * discount;
        return Double.isFinite(premium) && premium >= Double.MIN_NORMAL ? premium : Double.NaN;
    }
}
