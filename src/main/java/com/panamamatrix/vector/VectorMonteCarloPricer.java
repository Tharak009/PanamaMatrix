package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import java.util.Objects;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveAction;
import java.util.concurrent.atomic.AtomicInteger;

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
     * chunk produces, but each attempt consumes exactly two nextDouble calls.
     * Workers steal independent chunks from a shared atomic index to minimize
     * hybrid P/E-core barrier straggling while draining chunks in exact stream order
     * so the pricing kernel sees its original batch boundaries and bit-exact outputs.
     */
    static final class GaussianBatches {
        private static final int PARALLEL_THRESHOLD = 32_768;
        private static final int MAX_WORKERS = 16;
        private static final int MAX_CHUNKS = 64;
        private static final int MIN_ATTEMPTS = 512;
        private static final int MAX_ATTEMPTS = 2_048;

        private final GaussianSequence stream;
        private final int workerCount;
        private final float[][] chunkBuffers;
        private final int[] chunkSizes;
        private final long[] chunkSeeds;
        private final double[] chunkMaxAbs;
        private final AtomicInteger nextChunk = new AtomicInteger();
        private int activeChunks;
        private int ungenerated;
        private int chunkIndex;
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
                workerCount = 0;
                chunkBuffers = null;
                chunkSizes = null;
                chunkSeeds = null;
                chunkMaxAbs = null;
                return;
            }
            // The caller participates alongside common-pool workers.
            workerCount = Math.min(MAX_WORKERS, parallelism + 1);
            int maxChunks = chooseChunkCount(paths);
            if (maxChunks <= 0) {
                chunkBuffers = null;
                chunkSizes = null;
                chunkSeeds = null;
                chunkMaxAbs = null;
                return;
            }
            int attempts = attemptsForChunks(paths, maxChunks);
            if (attempts < MIN_ATTEMPTS) {
                chunkBuffers = null;
                chunkSizes = null;
                chunkSeeds = null;
                chunkMaxAbs = null;
                return;
            }
            // Bounded total float buffer: at most 64 * 4096 * 4 B = 1 MiB per request.
            int capacity = 2 * attempts;
            chunkBuffers = new float[maxChunks][capacity];
            chunkSizes = new int[maxChunks];
            chunkSeeds = new long[maxChunks];
            chunkMaxAbs = new double[maxChunks];
            activeChunks = 0;
            chunkIndex = 0;
        }

        private int chooseChunkCount(int remainingPaths) {
            int maxTotalAttempts = remainingPaths / 2;
            int byMin = maxTotalAttempts / MIN_ATTEMPTS;
            if (byMin < workerCount) {
                return byMin >= 2 ? Integer.highestOneBit(byMin) : 0;
            }
            int target = Math.min(MAX_CHUNKS, Math.max(workerCount * 4, workerCount));
            return Math.min(target, byMin);
        }

        private static int attemptsForChunks(int remainingPaths, int chunks) {
            // Leave enough paths for every candidate to succeed, even in the last wave.
            int perChunk = (remainingPaths / 2) / chunks;
            int pow2 = Integer.highestOneBit(perChunk);
            return Math.min(MAX_ATTEMPTS, pow2);
        }

        void fill(float[] draws, int length) {
            int i = 0;
            while (i < length && chunkBuffers != null) {
                if (chunkIndex == activeChunks && !generateBlocks()) {
                    break;
                }
                float[] values = chunkBuffers[chunkIndex];
                int size = chunkSizes[chunkIndex];
                int count = Math.min(length - i, size - offset);
                if (count > 0) {
                    System.arraycopy(values, offset, draws, i, count);
                    offset += count;
                    i += count;
                }
                if (offset == size) {
                    offset = 0;
                    chunkIndex++;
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
            int chunks = Math.min(chunkBuffers.length, chooseChunkCount(ungenerated));
            if (chunks < 2) {
                return false;
            }
            int attempts = Math.min(chunkBuffers[0].length / 2, attemptsForChunks(ungenerated, chunks));
            if (attempts < MIN_ATTEMPTS) {
                return false;
            }
            // Square the affine LCG transition modulo 2^48 until it spans one
            // power-of-two chunk. Each polar attempt takes four state transitions.
            long multiplier = GaussianSequence.MULTIPLIER;
            long addend = GaussianSequence.ADDEND;
            for (int steps = 1; steps < 4 * attempts; steps *= 2) {
                addend = ((multiplier + 1) * addend) & GaussianSequence.MASK;
                multiplier = (multiplier * multiplier) & GaussianSequence.MASK;
            }
            for (int i = 0; i < chunks; i++) {
                chunkSeeds[i] = stream.seed;
                stream.seed = (stream.seed * multiplier + addend) & GaussianSequence.MASK;
            }
            nextChunk.set(0);
            int workers = Math.min(workerCount, chunks);
            PolarBlock[] tasks = new PolarBlock[workers];
            for (int w = 0; w < workers; w++) {
                // Reuse preallocated float[] buffers, never ForkJoinTask identity.
                tasks[w] = new PolarBlock(nextChunk, chunks, attempts, chunkSeeds, chunkBuffers, chunkSizes, chunkMaxAbs);
            }
            RecursiveAction.invokeAll(tasks);
            for (int i = 0; i < chunks; i++) {
                ungenerated -= chunkSizes[i];
                maxAbsDraw = Math.max(maxAbsDraw, chunkMaxAbs[i]);
            }
            activeChunks = chunks;
            chunkIndex = 0;
            offset = 0;
            return true;
        }
    }

    private static final class PolarBlock extends RecursiveAction {
        private final GaussianSequence source = new GaussianSequence(0);
        private final AtomicInteger nextChunk;
        private final int chunkCount;
        private final int attempts;
        private final long[] seeds;
        private final float[][] buffers;
        private final int[] sizes;
        private final double[] maxAbs;

        PolarBlock(AtomicInteger nextChunk, int chunkCount, int attempts,
                   long[] seeds, float[][] buffers, int[] sizes, double[] maxAbs) {
            this.nextChunk = nextChunk;
            this.chunkCount = chunkCount;
            this.attempts = attempts;
            this.seeds = seeds;
            this.buffers = buffers;
            this.sizes = sizes;
            this.maxAbs = maxAbs;
        }

        @Override
        protected void compute() {
            int idx;
            while ((idx = nextChunk.getAndIncrement()) < chunkCount) {
                source.seed = seeds[idx];
                float[] values = buffers[idx];
                int n = 0;
                double peak = 0.0;
                for (int i = 0; i < attempts; i++) {
                    if (source.tryPair()) {
                        values[n++] = (float) source.first;
                        values[n++] = (float) source.second;
                        peak = Math.max(peak, Math.max(Math.abs(source.first), Math.abs(source.second)));
                    }
                }
                sizes[idx] = n;
                maxAbs[idx] = peak;
            }
        }
    }
}
