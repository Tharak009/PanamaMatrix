package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import java.util.Objects;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorOperators;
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
            if (!z.test(VectorOperators.IS_FINITE).allTrue()) {
                throw new IllegalArgumentException("Gaussian draws must be finite");
            }
            FloatVector exponential = z.fma(scale, drift).lanewise(VectorOperators.EXP);
            if (!exponential.compare(VectorOperators.GE, Float.MIN_NORMAL)
                    .and(exponential.test(VectorOperators.IS_FINITE)).allTrue()) {
                throw new UnsupportedFloatPath("GBM exponential outside the normal float range at block " + i);
            }
            FloatVector stock = exponential.mul(spot);
            if (!stock.compare(VectorOperators.GE, Float.MIN_NORMAL)
                    .and(stock.test(VectorOperators.IS_FINITE)).allTrue()) {
                throw new UnsupportedFloatPath("Terminal price outside the normal float range at block " + i);
            }
            FloatVector payoff = stock.sub(strike).max(0f);
            low = low.add((DoubleVector) payoff.convertShape(VectorOperators.F2D, doubles, 0));
            high = high.add((DoubleVector) payoff.convertShape(VectorOperators.F2D, doubles, 1));
        }
        double sum = low.add(high).reduceLanes(VectorOperators.ADD);
        for (; i < length; i++) {
            float z = draws[i];
            if (!Float.isFinite(z)) {
                throw new IllegalArgumentException("Gaussian draws must be finite");
            }
            float exponential = (float) Math.exp(Math.fma(z, scale, drift));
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
