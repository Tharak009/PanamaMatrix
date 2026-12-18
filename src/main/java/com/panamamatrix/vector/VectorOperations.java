package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import java.util.Objects;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorShuffle;
import jdk.incubator.vector.VectorSpecies;

/**
 * Batch operations on finite float inputs. Input and output may be the same array.
 * Invalid data may leave an already processed prefix in the destination.
 * Used prices and GBM coefficients must narrow to finite floats without a nonzero
 * value rounding to zero. Float spot and strike rounding can change near-strike payoffs.
 * A pricing caller supporting the full double domain needs a separate fallback.
 */
public final class VectorOperations {
    private static final VectorSpecies<Float> SPECIES = FloatVector.SPECIES_256;
    private static final VectorShuffle<Float> HIGH_TO_LOW = SPECIES.iotaShuffle(4, 1, true);
    // Build immutable vector splats once instead of recreating them for each block.
    private static final FloatVector LOG2_E = FloatVector.broadcast(SPECIES, 1.4426950408889634f);
    private static final FloatVector LN2_HIGH = FloatVector.broadcast(SPECIES, 0x1.62e4p-1f);
    private static final FloatVector LN2_LOW = FloatVector.broadcast(SPECIES, 1.428606765330187e-6f);
    private static final FloatVector C8 = FloatVector.broadcast(SPECIES, 1f / 40320f);
    private static final FloatVector C7 = FloatVector.broadcast(SPECIES, 1f / 5040f);
    private static final FloatVector C6 = FloatVector.broadcast(SPECIES, 1f / 720f);
    private static final FloatVector C5 = FloatVector.broadcast(SPECIES, 1f / 120f);
    private static final FloatVector C4 = FloatVector.broadcast(SPECIES, 1f / 24f);
    private static final FloatVector C3 = FloatVector.broadcast(SPECIES, 1f / 6f);
    private static final FloatVector C2 = FloatVector.broadcast(SPECIES, 0.5f);
    private static final FloatVector C1 = FloatVector.broadcast(SPECIES, 1f);

    private VectorOperations() {}

    /** Write risk-neutral drift plus diffusion times each supplied Gaussian draw. */
    public static void gbmExponents(OptionParameters p, float[] gaussianDraws, float[] out) {
        evaluateGbm(p, gaussianDraws, out, false);
    }

    /**
     * Write positive finite terminal prices.
     *
     * @throws ArithmeticException if an intermediate exponential is subnormal
     *         (reported as "Subnormal GBM exponential" with the block or index),
     *         or if the inputs or results exceed the supported float range
     */
    public static void terminalPrices(OptionParameters p, float[] gaussianDraws, float[] out) {
        evaluateGbm(p, gaussianDraws, out, true);
    }

    private static void evaluateGbm(OptionParameters p, float[] draws, float[] out, boolean prices) {
        checkBuffers(p, draws, out);
        double t = p.timeToMaturityYears();
        double sigma = p.annualVolatility();
        float drift = t == 0 ? 0f : narrow((p.annualRiskFreeRate() - sigma * sigma / 2) * t, "drift");
        float scale = t == 0 ? 0f : narrow(sigma * Math.sqrt(t), "diffusion scale");
        float spot = prices ? narrow(p.currentStockPrice(), "spot") : 1f;
        int end = SPECIES.loopBound(draws.length);
        int i = 0;
        for (; i < end; i += SPECIES.length()) {
            FloatVector z = FloatVector.fromArray(SPECIES, draws, i);
            if (!z.test(VectorOperators.IS_FINITE).allTrue()) {
                throw new IllegalArgumentException("Gaussian draws must be finite");
            }
            FloatVector result = z.fma(scale, drift);
            if (prices) {
                FloatVector exponential = result.lanewise(VectorOperators.EXP);
                if (exponential.lt(Float.MIN_NORMAL).and(exponential.compare(VectorOperators.GT, 0f)).anyTrue()) {
                    throw new ArithmeticException("Subnormal GBM exponential at block " + i);
                }
                result = exponential.mul(spot);
            }
            if (!result.test(VectorOperators.IS_FINITE).allTrue()
                    || (prices && !result.compare(VectorOperators.GT, 0f).allTrue())) {
                throw new ArithmeticException("GBM result outside float domain at block " + i);
            }
            result.intoArray(out, i);
        }
        for (; i < draws.length; i++) {
            if (!Float.isFinite(draws[i])) {
                throw new IllegalArgumentException("Gaussian draws must be finite");
            }
            float result = Math.fma(draws[i], scale, drift);
            if (prices) {
                float exponential = (float) Math.exp(result);
                if (exponential > 0f && exponential < Float.MIN_NORMAL) {
                    throw new ArithmeticException("Subnormal GBM exponential at index " + i);
                }
                result = exponential * spot;
            }
            if (!Float.isFinite(result) || (prices && result <= 0f)) {
                throw new ArithmeticException("GBM result outside float domain at index " + i);
            }
            out[i] = result;
        }
    }

    /** Write the undiscounted intrinsic value of each positive finite terminal price. */
    public static void callPayoffs(OptionParameters p, float[] terminalPrices, float[] out) {
        checkBuffers(p, terminalPrices, out);
        float strike = narrow(p.strikePrice(), "strike");
        int end = SPECIES.loopBound(out.length);
        int i = 0;
        for (; i < end; i += SPECIES.length()) {
            FloatVector stock = FloatVector.fromArray(SPECIES, terminalPrices, i);
            if (!stock.test(VectorOperators.IS_FINITE).and(stock.compare(VectorOperators.GT, 0f)).allTrue()) {
                throw new IllegalArgumentException("Terminal prices must be positive and finite");
            }
            stock.sub(strike).max(0f).intoArray(out, i);
        }
        for (; i < out.length; i++) {
            float stock = terminalPrices[i];
            if (!Float.isFinite(stock) || stock <= 0f) {
                throw new IllegalArgumentException("Terminal prices must be positive and finite");
            }
            out[i] = Math.max(stock - strike, 0f);
        }
    }

    /** Request-level coefficients shared by the fused kernel and its error estimate. */
    record GbmCoefficients(double spot, double strike, double drift, double scale) {
        GbmCoefficients {
            if (!Double.isFinite(spot) || spot <= 0.0) {
                throw new IllegalArgumentException("Spot must be positive and finite");
            }
            if (!Double.isFinite(strike) || strike <= 0.0) {
                throw new IllegalArgumentException("Strike must be positive and finite");
            }
            if (scale < 0.0) {
                throw new IllegalArgumentException("Diffusion scale must be nonnegative");
            }
            if (!fitsFloat(spot) || !fitsFloat(strike) || !fitsFloat(drift) || !fitsFloat(scale)) {
                throw new UnsupportedFloatPath("GBM coefficients outside the normal float range");
            }
        }

        static GbmCoefficients from(OptionParameters p) {
            double t = p.timeToMaturityYears();
            double sigma = p.annualVolatility();
            double drift = t == 0.0 ? 0.0 : (p.annualRiskFreeRate() - sigma * sigma / 2.0) * t;
            double scale = t == 0.0 ? 0.0 : sigma * Math.sqrt(t);
            return new GbmCoefficients(p.currentStockPrice(), p.strikePrice(), drift, scale);
        }

        private static boolean fitsFloat(double value) {
            float narrowed = (float) value;
            return value == 0.0 || (Float.isFinite(narrowed) && Math.abs(narrowed) >= Float.MIN_NORMAL);
        }
    }

    static final class UnsupportedFloatPath extends ArithmeticException {
        UnsupportedFloatPath(String message) {
            super(message);
        }
    }

    /** Sum undiscounted call payoffs for the active prefix of prepared Gaussian draws. */
    static double sumCallPayoffs(float[] draws, int length, GbmCoefficients coefficients) {
        Objects.requireNonNull(draws, "draws");
        Objects.requireNonNull(coefficients, "coefficients");
        Objects.checkFromIndexSize(0, length, draws.length);
        float spot = (float) coefficients.spot();
        float strike = (float) coefficients.strike();
        float drift = (float) coefficients.drift();
        float scale = (float) coefficients.scale();
        var doubles = DoubleVector.SPECIES_256;
        DoubleVector low = DoubleVector.zero(doubles);
        DoubleVector high = DoubleVector.zero(doubles);
        int bound = SPECIES.loopBound(length);
        int i = 0;
        for (; i < bound; i += SPECIES.length()) {
            FloatVector z = FloatVector.fromArray(SPECIES, draws, i);
            FloatVector exponents = z.fma(scale, drift);
            // A non-finite draw cannot yield a finite FMA, even at zero scale.
            // The fast interval also guarantees a normal, finite exponential.
            FloatVector exponential = isFastExpRange(exponents)
                    ? deterministicExpFast(exponents)
                    : checkedReferenceExp(z, exponents, i);
            FloatVector stock = exponential.mul(spot);
            if (!stock.compare(VectorOperators.GE, Float.MIN_NORMAL)
                    .and(stock.test(VectorOperators.IS_FINITE)).allTrue()) {
                throw new UnsupportedFloatPath("Terminal price outside the normal float range at block " + i);
            }
            // Both prices are positive finite floats, so the difference is finite.
            // Negative floats (including -0) have negative signed bits. Integer max
            // clears those lanes to +0 and preserves every positive float exactly.
            FloatVector payoff = stock.sub(strike).reinterpretAsInts().max(0).reinterpretAsFloats();
            low = low.add((DoubleVector) payoff.convertShape(VectorOperators.F2D, doubles, 0));
            // Move lanes 4..7 to the bottom before widening; keep the original sum order.
            high = high.add((DoubleVector) payoff.rearrange(HIGH_TO_LOW)
                    .convertShape(VectorOperators.F2D, doubles, 0));
        }
        DoubleVector lanes = low.add(high);
        double sum = ((lanes.lane(0) + lanes.lane(1)) + lanes.lane(2)) + lanes.lane(3);
        for (; i < length; i++) {
            float z = draws[i];
            if (!Float.isFinite(z)) {
                throw new IllegalArgumentException("Gaussian draws must be finite");
            }
            float exponential = referenceExp(Math.fma(z, scale, drift));
            if (!Float.isFinite(exponential) || exponential < Float.MIN_NORMAL) {
                throw new UnsupportedFloatPath("GBM exponential outside the normal float range at index " + i);
            }
            float stock = exponential * spot;
            if (!Float.isFinite(stock) || stock < Float.MIN_NORMAL) {
                throw new UnsupportedFloatPath("Terminal price outside the normal float range at index " + i);
            }
            sum += Math.max(stock - strike, 0f);
        }
        return sum;
    }

    /** The deterministic control, also used for tails and exceptional vector blocks. */
    static float referenceExp(float exponent) {
        return (float) StrictMath.exp(exponent);
    }

    private static FloatVector checkedReferenceExp(FloatVector draws, FloatVector exponents, int index) {
        if (!draws.test(VectorOperators.IS_FINITE).allTrue()) {
            throw new IllegalArgumentException("Gaussian draws must be finite");
        }
        FloatVector result = referenceExpVector(exponents);
        if (!result.compare(VectorOperators.GE, Float.MIN_NORMAL)
                .and(result.test(VectorOperators.IS_FINITE)).allTrue()) {
            throw new UnsupportedFloatPath("GBM exponential outside the normal float range at block " + index);
        }
        return result;
    }

    private static FloatVector referenceExpVector(FloatVector exponents) {
        FloatVector result = FloatVector.zero(SPECIES);
        for (int lane = 0; lane < SPECIES.length(); lane++) {
            result = result.withLane(lane, referenceExp(exponents.lane(lane)));
        }
        return result;
    }

    private static boolean isFastExpRange(FloatVector exponents) {
        return exponents.compare(VectorOperators.GE, -87f)
                .and(exponents.compare(VectorOperators.LE, 88f)).allTrue();
    }

    /**
     * Evaluate exp(x) as 2^n * exp(r) using explicit float FMA rounding.
     * The fast interval keeps powers of two and the final results normal.
     * Rounding x/log(2) to a nearby integer gives |r| < 0.347, including conversion error.
     * The degree-eight Taylor remainder is below 2.85e-10 on this interval.
     * Each split-ln(2) FMA rounds by at most 2^-26, and the split constant
     * differs from ln(2) by less than 6e-14. With u = 2^-24, each inner
     * Horner step contributes at most 2.2u from its coefficient and FMA.
     * Propagating those errors with ratio 0.347, including the last FMA and
     * the error in r, gives less than 6u relative error. Scaling by 2^n
     * is exact here. This bounds the exponential step of the pricing screen.
     */
    static FloatVector deterministicExp(FloatVector exponents) {
        if (!isFastExpRange(exponents)) {
            return referenceExpVector(exponents);
        }
        return deterministicExpFast(exponents);
    }

    private static FloatVector deterministicExpFast(FloatVector exponents) {
        FloatVector signedHalf = exponents.reinterpretAsInts()
                .and(Integer.MIN_VALUE).or(0x3f000000).reinterpretAsFloats();
        IntVector power = (IntVector) exponents.fma(LOG2_E, signedHalf)
                .convert(VectorOperators.F2I, 0);
        FloatVector negativePower = ((FloatVector) power.convert(VectorOperators.I2F, 0)).neg();
        // Form x - n*ln(2) with two fused operations, retaining the low part.
        FloatVector remainder = negativePower.fma(LN2_HIGH, exponents);
        remainder = negativePower.fma(LN2_LOW, remainder);
        FloatVector polynomial = C8.fma(remainder, C7)
                .fma(remainder, C6)
                .fma(remainder, C5)
                .fma(remainder, C4)
                .fma(remainder, C3)
                .fma(remainder, C2)
                .fma(remainder, C1)
                .fma(remainder, C1);
        FloatVector scale = power.add(127).lanewise(VectorOperators.LSHL, 23).reinterpretAsFloats();
        return polynomial.mul(scale);
    }

    private static void checkBuffers(OptionParameters p, float[] input, float[] out) {
        Objects.requireNonNull(p, "parameters");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(out, "out");
        if (input.length != out.length) {
            throw new IllegalArgumentException("Input and output lengths must match");
        }
    }

    private static float narrow(double value, String name) {
        float result = (float) value;
        if (!Float.isFinite(result) || (result == 0f && value != 0.0)) {
            throw new ArithmeticException(name + " outside float domain");
        }
        return result;
    }
}
