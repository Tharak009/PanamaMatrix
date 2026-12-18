package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import java.util.Objects;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveAction;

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
            var random = new GaussianBatches(seed, simulationCount);
            float[] draws = new float[Math.min(BATCH_CAPACITY, simulationCount)];
            double sum = 0.0;
            for (int remaining = simulationCount; remaining > 0; ) {
                int active = Math.min(remaining, draws.length);
                random.fill(draws, active);
                sum += VectorOperations.sumCallPayoffs(draws, active, coefficients);
                remaining -= active;
            }
            return guardedDiscount(coefficients, random.maxAbsDraw(), sum / simulationCount, simulationCount, discount);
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

    /**
     * Reproduces Java 25 Random's 48-bit LCG, nextDouble bit construction,
     * nextGaussian polar sequence, and spare cache. Request-local state avoids
     * atomic seed updates and the synchronized Gaussian method on every path.
     */
    static final class GaussianSequence {
        private static final long MULTIPLIER = 0x5DEECE66DL;
        private static final long ADDEND = 0xBL;
        private static final long MASK = (1L << 48) - 1;
        private long seed;
        private double first;
        private double second;
        private boolean spare;

        GaussianSequence(long seed) {
            this.seed = (seed ^ MULTIPLIER) & MASK;
        }

        double nextGaussian() {
            if (spare) {
                spare = false;
                return second;
            }
            while (!tryPair()) {
                // Retry rejected polar candidates in stream order.
            }
            spare = true;
            return first;
        }

        private boolean tryPair() {
            double x = 2.0 * nextDouble() - 1.0;
            double y = 2.0 * nextDouble() - 1.0;
            double radiusSquared = x * x + y * y;
            if (radiusSquared >= 1.0 || radiusSquared == 0.0) {
                return false;
            }
            double multiplier = StrictMath.sqrt(-2.0 * StrictMath.log(radiusSquared) / radiusSquared);
            first = x * multiplier;
            second = y * multiplier;
            return true;
        }

        private int next(int bits) {
            seed = (seed * MULTIPLIER + ADDEND) & MASK;
            return (int) (seed >>> (48 - bits));
        }

        private double nextDouble() {
            return (((long) next(26) << 27) + next(27)) * 0x1.0p-53;
        }
    }

    /**
     * Split polar attempts, not Gaussian outputs. Rejection changes how many pairs a
     * block produces, but each attempt consumes exactly two nextDouble calls. Drain
     * blocks in stream order so the pricing kernel sees its original batch boundaries.
     */
    static final class GaussianBatches {
        private static final int PARALLEL_THRESHOLD = 32_768;
        private static final int MAX_BLOCKS = 4;
        private static final int MIN_ATTEMPTS = 2_048;
        private static final int MAX_ATTEMPTS = 8_192;

        private final GaussianSequence stream;
        private final PolarBlock[] blocks;
        private int ungenerated;
        private int blockIndex;
        private int offset;
        // Includes any buffered pairs. Only used for screening after the last draw.
        private double maxAbsDraw;

        double maxAbsDraw() {
            return maxAbsDraw;
        }

        GaussianBatches(long seed, int paths) {
            stream = new GaussianSequence(seed);
            ungenerated = paths;
            int parallelism = paths < PARALLEL_THRESHOLD ? 1 : ForkJoinPool.getCommonPoolParallelism();
            if (parallelism <= 1) {
                blocks = null;
                return;
            }
            // The caller participates. Reuse at most 256 KiB of float storage per request.
            blocks = new PolarBlock[Math.min(MAX_BLOCKS, parallelism + 1)];
            int capacity = 2 * attemptsPerBlock();
            for (int i = 0; i < blocks.length; i++) {
                blocks[i] = new PolarBlock(capacity);
            }
            blockIndex = blocks.length;
        }

        private int attemptsPerBlock() {
            // Leave enough paths for every candidate to succeed, even in the last group.
            return Math.min(MAX_ATTEMPTS, Integer.highestOneBit(ungenerated / (2 * blocks.length)));
        }

        void fill(float[] draws, int length) {
            int i = 0;
            while (i < length && blocks != null) {
                if (blockIndex == blocks.length && !generateBlocks()) {
                    break;
                }
                PolarBlock block = blocks[blockIndex];
                int count = Math.min(length - i, block.size - offset);
                System.arraycopy(block.values, offset, draws, i, count);
                offset += count;
                i += count;
                if (offset == block.size) {
                    offset = 0;
                    blockIndex++;
                }
            }
            // Small requests and the final partial group retain the serial spare cache.
            for (; i < length; i++) {
                double draw = stream.nextGaussian();
                draws[i] = (float) draw;
                maxAbsDraw = Math.max(maxAbsDraw, Math.abs(draw));
            }
        }

        private boolean generateBlocks() {
            int attempts = attemptsPerBlock();
            if (attempts < MIN_ATTEMPTS) {
                return false;
            }
            // Square the affine LCG transition modulo 2^48 until it spans one
            // power-of-two block. Each polar attempt takes four state transitions.
            long multiplier = GaussianSequence.MULTIPLIER;
            long addend = GaussianSequence.ADDEND;
            for (int steps = 1; steps < 4 * attempts; steps *= 2) {
                addend = ((multiplier + 1) * addend) & GaussianSequence.MASK;
                multiplier = (multiplier * multiplier) & GaussianSequence.MASK;
            }
            for (PolarBlock block : blocks) {
                block.reinitialize();
                block.attempts = attempts;
                block.source.seed = stream.seed;
                stream.seed = (stream.seed * multiplier + addend) & GaussianSequence.MASK;
            }
            RecursiveAction.invokeAll(blocks);
            for (PolarBlock block : blocks) {
                ungenerated -= block.size;
                maxAbsDraw = Math.max(maxAbsDraw, block.maxAbs);
            }
            blockIndex = 0;
            return true;
        }
    }

    private static final class PolarBlock extends RecursiveAction {
        private final GaussianSequence source = new GaussianSequence(0);
        private final float[] values;
        private int attempts;
        private int size;
        private double maxAbs;

        PolarBlock(int capacity) {
            values = new float[capacity];
        }

        @Override
        protected void compute() {
            int n = 0;
            double peak = 0.0;
            for (int i = 0; i < attempts; i++) {
                if (source.tryPair()) {
                    values[n++] = (float) source.first;
                    values[n++] = (float) source.second;
                    peak = Math.max(peak, Math.max(Math.abs(source.first), Math.abs(source.second)));
                }
            }
            size = n;
            maxAbs = peak;
        }
    }
}
