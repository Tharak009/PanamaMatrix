package com.panamamatrix.week3;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.panamamatrix.greeks.VectorGreeks;
import com.panamamatrix.ingestion.BackpressurePolicy;
import com.panamamatrix.ingestion.IngestionMetrics;
import com.panamamatrix.ingestion.OffHeapTickStore;
import com.panamamatrix.ingestion.SeededTickSource;
import com.panamamatrix.week3.OffHeapGreeksBridge.BatchGreeksEvaluator;
import com.sun.management.ThreadMXBean;

/**
 * Deterministic Week 3 Day 4 baseline benchmark measuring end-to-end ingest-to-result latency,
 * throughput, thread allocation, and GC behavior across {@link OffHeapGreeksPipeline}.
 */
public final class Week3BaselineBenchmarkRunner {

    public static final int DEFAULT_WARMUP_TICKS = 20_000;
    public static final int DEFAULT_MEASURED_TICKS = 100_000;
    public static final int DEFAULT_RING_CAPACITY = 1024;
    public static final int DEFAULT_BATCH_SIZE = 64;
    public static final long DEFAULT_SEED = 42L;
    public static final int DEFAULT_TRIALS = 3;
    public static final int DEFAULT_FEED_POOL_SIZE = 4096;
    public static final Path DEFAULT_OUTPUT_CSV =
            Path.of("reports", "week3", "week3-day4-baseline-metrics.csv");

    private static final Duration BACKPRESSURE_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(60);
    private static final String CSV_HEADER =
            "run_id,trial,mode,seed,warmup_ticks,measured_ticks,ring_capacity,batch_size,"
                    + "backpressure_policy,elapsed_ms,ticks_per_second,batches_per_second,"
                    + "latency_p50_ns,latency_p95_ns,latency_p99_ns,latency_max_ns,"
                    + "latency_p50_us,latency_p95_us,latency_p99_us,latency_max_us,"
                    + "producer_allocated_bytes,consumer_allocated_bytes,total_allocated_bytes,"
                    + "allocated_bytes_per_tick,gc_count,gc_pause_ms,simd_rows,measured_batches,"
                    + "submitted_ticks,accepted_ticks,processed_ticks,dropped_ticks,failed_ticks,"
                    + "accounting_ok,arena_closed";

    private Week3BaselineBenchmarkRunner() {
    }

    /** Execution mode for the Day 4 pipeline benchmark. */
    public enum Mode {
        VECTOR,
        SCALAR,
        BOTH
    }

    /** Immutable benchmark configuration validated at construction. */
    public record Config(
            int warmupTicks,
            int measuredTicks,
            int ringCapacity,
            int batchSize,
            long seed,
            int trials,
            Mode mode,
            Path outputCsv) {

        public Config {
            if (warmupTicks < 0) {
                throw new IllegalArgumentException("warmupTicks must be nonnegative: " + warmupTicks);
            }
            if (measuredTicks <= 0) {
                throw new IllegalArgumentException("measuredTicks must be positive: " + measuredTicks);
            }
            if (ringCapacity <= 0 || (ringCapacity & (ringCapacity - 1)) != 0) {
                throw new IllegalArgumentException("ringCapacity must be a positive power of 2: " + ringCapacity);
            }
            if (batchSize <= 0) {
                throw new IllegalArgumentException("batchSize must be positive: " + batchSize);
            }
            if (trials <= 0) {
                throw new IllegalArgumentException("trials must be positive: " + trials);
            }
            Objects.requireNonNull(mode, "mode must not be null");
            Objects.requireNonNull(outputCsv, "outputCsv must not be null");
        }

        public static Config defaults() {
            return new Config(
                    DEFAULT_WARMUP_TICKS,
                    DEFAULT_MEASURED_TICKS,
                    DEFAULT_RING_CAPACITY,
                    DEFAULT_BATCH_SIZE,
                    DEFAULT_SEED,
                    DEFAULT_TRIALS,
                    Mode.BOTH,
                    DEFAULT_OUTPUT_CSV);
        }
    }

    /** Recorded metrics for a single completed benchmark trial. */
    public record TrialMetrics(
            String runId,
            int trial,
            String mode,
            long seed,
            int warmupTicks,
            int measuredTicks,
            int ringCapacity,
            int batchSize,
            String backpressurePolicy,
            double elapsedMs,
            double ticksPerSecond,
            double batchesPerSecond,
            long latencyP50Ns,
            long latencyP95Ns,
            long latencyP99Ns,
            long latencyMaxNs,
            long producerAllocatedBytes,
            long consumerAllocatedBytes,
            long totalAllocatedBytes,
            double allocatedBytesPerTick,
            long gcCount,
            long gcPauseMs,
            int simdRows,
            int measuredBatches,
            long submittedTicks,
            long acceptedTicks,
            long processedTicks,
            long droppedTicks,
            long failedTicks,
            boolean accountingOk,
            boolean arenaClosed) {
    }

    private record GcSnapshot(long count, long timeMs) {
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        Config config = parseArgs(args);
        List<TrialMetrics> results = runBenchmark(config);
        writeCsv(config.outputCsv(), results);
        printSummary(config, results);
    }

    /** Runs all configured modes and trials and returns their measured metrics. */
    public static List<TrialMetrics> runBenchmark(Config config) throws InterruptedException {
        Objects.requireNonNull(config, "config must not be null");
        String runId = UUID.randomUUID().toString();
        List<String> modes = switch (config.mode()) {
            case VECTOR -> List.of("vector");
            case SCALAR -> List.of("scalar");
            case BOTH -> List.of("vector", "scalar");
        };

        // Pre-populate a bounded fixed-seed off-heap tick pool so RNG cost does not distort latency.
        int feedSize = Math.min(Math.max(config.batchSize(), DEFAULT_FEED_POOL_SIZE),
                Math.max(config.warmupTicks() + config.measuredTicks(), config.batchSize()));
        List<TrialMetrics> allResults = new ArrayList<>(modes.size() * config.trials());

        try (OffHeapTickStore feedPool = OffHeapTickStore.allocate(feedSize)) {
            SeededTickSource.withDefaults(config.seed()).writeBatch(feedPool, 0L, feedSize);
            double[] spots = new double[feedSize];
            double[] strikes = new double[feedSize];
            double[] rates = new double[feedSize];
            double[] vols = new double[feedSize];
            double[] maturities = new double[feedSize];
            for (int i = 0; i < feedSize; i++) {
                spots[i] = feedPool.readSpot(i);
                strikes[i] = feedPool.readStrike(i);
                rates[i] = feedPool.readRate(i);
                vols[i] = feedPool.readVolatility(i);
                maturities[i] = feedPool.readTimeToMaturityYears(i);
            }

            for (String modeName : modes) {
                BatchGreeksEvaluator delegate = "vector".equals(modeName)
                        ? VectorGreeks::calculateBatch
                        : OffHeapGreeksBridge::evaluateScalarBatch;
                for (int trial = 1; trial <= config.trials(); trial++) {
                    allResults.add(runSingleTrial(
                            runId, trial, modeName, config, delegate,
                            spots, strikes, rates, vols, maturities));
                }
            }
        }
        return List.copyOf(allResults);
    }

    /** Writes measured trial metrics to UTF-8 CSV, creating parent directories if needed. */
    public static void writeCsv(Path outputCsv, List<TrialMetrics> results) throws IOException {
        Objects.requireNonNull(outputCsv, "outputCsv must not be null");
        Objects.requireNonNull(results, "results must not be null");
        Path parent = outputCsv.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (BufferedWriter writer = Files.newBufferedWriter(outputCsv, StandardCharsets.UTF_8)) {
            writer.write(CSV_HEADER);
            writer.newLine();
            for (TrialMetrics m : results) {
                writer.write(formatCsvRow(m));
                writer.newLine();
            }
        }
    }

    static Config parseArgs(String[] args) {
        int warmup = DEFAULT_WARMUP_TICKS;
        int measured = DEFAULT_MEASURED_TICKS;
        int ringCapacity = DEFAULT_RING_CAPACITY;
        int batchSize = DEFAULT_BATCH_SIZE;
        long seed = DEFAULT_SEED;
        int trials = DEFAULT_TRIALS;
        Mode mode = Mode.BOTH;
        Path outputCsv = DEFAULT_OUTPUT_CSV;

        for (String arg : args) {
            if (arg.startsWith("--warmup=")) {
                warmup = Integer.parseInt(arg.substring("--warmup=".length()));
            } else if (arg.startsWith("--measured=")) {
                measured = Integer.parseInt(arg.substring("--measured=".length()));
            } else if (arg.startsWith("--ring-capacity=")) {
                ringCapacity = Integer.parseInt(arg.substring("--ring-capacity=".length()));
            } else if (arg.startsWith("--batch-size=")) {
                batchSize = Integer.parseInt(arg.substring("--batch-size=".length()));
            } else if (arg.startsWith("--seed=")) {
                seed = Long.parseLong(arg.substring("--seed=".length()));
            } else if (arg.startsWith("--trials=")) {
                trials = Integer.parseInt(arg.substring("--trials=".length()));
            } else if (arg.startsWith("--mode=")) {
                mode = Mode.valueOf(arg.substring("--mode=".length()).toUpperCase(Locale.ROOT));
            } else if (arg.startsWith("--output-csv=")) {
                outputCsv = Path.of(arg.substring("--output-csv=".length()));
            } else {
                throw new IllegalArgumentException("Unknown argument: " + arg);
            }
        }
        return new Config(warmup, measured, ringCapacity, batchSize, seed, trials, mode, outputCsv);
    }

    private static TrialMetrics runSingleTrial(
            String runId,
            int trial,
            String modeName,
            Config config,
            BatchGreeksEvaluator delegate,
            double[] spots,
            double[] strikes,
            double[] rates,
            double[] vols,
            double[] maturities) throws InterruptedException {
        ThreadMXBean threadBean = allocationBean();
        int feedSize = spots.length;
        int measuredTicks = config.measuredTicks();

        long[] tickStartNanos = new long[measuredTicks];
        long[] latenciesNanos = new long[measuredTicks];
        AtomicBoolean measuring = new AtomicBoolean(false);
        AtomicLong consumerThreadId = new AtomicLong(-1L);
        AtomicInteger measuredConsumed = new AtomicInteger(0);
        AtomicInteger measuredBatches = new AtomicInteger(0);

        BatchGreeksEvaluator timedEvaluator = (s, k, r, v, t, len, d, g, vp, td) -> {
            if (consumerThreadId.get() == -1L) {
                consumerThreadId.compareAndSet(-1L, Thread.currentThread().threadId());
            }
            int simdRows = delegate.calculateBatch(s, k, r, v, t, len, d, g, vp, td);
            if (measuring.get()) {
                long endNanos = System.nanoTime();
                int base = measuredConsumed.getAndAdd(len);
                for (int i = 0; i < len; i++) {
                    latenciesNanos[base + i] = Math.max(0L, endNanos - tickStartNanos[base + i]);
                }
                measuredBatches.incrementAndGet();
            }
            return simdRows;
        };

        long producerThreadId = Thread.currentThread().threadId();
        long prodAllocBefore = 0L;
        long consAllocBefore = 0L;
        long prodAllocAfter = 0L;
        long consAllocAfter = 0L;
        GcSnapshot gcBefore;
        GcSnapshot gcAfter;
        long wallStartNanos;
        long wallEndNanos;
        int simdRowsBefore;
        int simdRowsAfter;
        IngestionMetrics metrics;
        boolean drainedWarmup;
        boolean drainedMeasured;

        final OffHeapGreeksPipeline pipeline = OffHeapGreeksPipeline.create(
                config.ringCapacity(),
                config.batchSize(),
                BackpressurePolicy.BLOCK_WITH_TIMEOUT,
                BACKPRESSURE_TIMEOUT,
                timedEvaluator);
        try (pipeline) {
            pipeline.startConsumer();

            // Warmup phase (always emits at least 1 tick if warmupTicks==0? Only when >0).
            long seq = 1L;
            for (int i = 0; i < config.warmupTicks(); i++) {
                int idx = i % feedSize;
                if (!pipeline.submit(seq++, spots[idx], strikes[idx], rates[idx], vols[idx], maturities[idx])) {
                    throw new IllegalStateException("Warmup tick dropped at sequence " + (seq - 1));
                }
            }
            drainedWarmup = pipeline.awaitDrain(DRAIN_TIMEOUT);
            if (!drainedWarmup) {
                throw new IllegalStateException("Timed out draining warmup ticks");
            }
            simdRowsBefore = pipeline.totalSimdRows();

            long consId = consumerThreadId.get();
            if (threadBean != null) {
                prodAllocBefore = threadBean.getThreadAllocatedBytes(producerThreadId);
                consAllocBefore = consId >= 0L ? threadBean.getThreadAllocatedBytes(consId) : 0L;
            }
            gcBefore = captureGc();
            measuring.set(true);

            wallStartNanos = System.nanoTime();
            for (int i = 0; i < measuredTicks; i++) {
                int idx = (config.warmupTicks() + i) % feedSize;
                tickStartNanos[i] = System.nanoTime();
                if (!pipeline.submit(seq++, spots[idx], strikes[idx], rates[idx], vols[idx], maturities[idx])) {
                    throw new IllegalStateException("Measured tick dropped at sequence " + (seq - 1));
                }
            }
            drainedMeasured = pipeline.awaitDrain(DRAIN_TIMEOUT);
            wallEndNanos = System.nanoTime();

            measuring.set(false);
            if (!drainedMeasured) {
                throw new IllegalStateException("Timed out draining measured ticks");
            }

            if (consId == -1L) {
                consId = consumerThreadId.get();
            }
            if (threadBean != null) {
                prodAllocAfter = threadBean.getThreadAllocatedBytes(producerThreadId);
                consAllocAfter = consId >= 0L ? threadBean.getThreadAllocatedBytes(consId) : 0L;
            }
            gcAfter = captureGc();
            simdRowsAfter = pipeline.totalSimdRows();
            metrics = pipeline.metrics();
        }

        boolean arenaClosed = !pipeline.isOpen();
        long expectedTotal = (long) config.warmupTicks() + measuredTicks;
        boolean accountingOk = metrics.submittedTicks() == expectedTotal
                && metrics.submittedTicks() == metrics.acceptedTicks() + metrics.droppedTicks()
                && metrics.acceptedTicks() == metrics.processedTicks() + metrics.failedTicks()
                && metrics.droppedTicks() == 0L
                && metrics.failedTicks() == 0L
                && metrics.inFlightTicks() == 0L
                && measuredConsumed.get() == measuredTicks;
        if (!accountingOk || !arenaClosed) {
            throw new IllegalStateException("Baseline integrity check failed: metrics=" + metrics
                    + ", measuredConsumed=" + measuredConsumed.get() + ", arenaClosed=" + arenaClosed);
        }

        Arrays.sort(latenciesNanos);
        long p50 = percentile(latenciesNanos, 0.50);
        long p95 = percentile(latenciesNanos, 0.95);
        long p99 = percentile(latenciesNanos, 0.99);
        long max = latenciesNanos[latenciesNanos.length - 1];

        long elapsedNanos = Math.max(1L, wallEndNanos - wallStartNanos);
        double elapsedMs = elapsedNanos / 1_000_000.0;
        double elapsedSec = elapsedNanos / 1_000_000_000.0;
        double ticksPerSec = measuredTicks / elapsedSec;
        double batchesPerSec = measuredBatches.get() / elapsedSec;

        long prodBytes = threadBean != null && prodAllocAfter >= prodAllocBefore
                ? prodAllocAfter - prodAllocBefore : 0L;
        long consBytes = threadBean != null && consAllocAfter >= consAllocBefore
                ? consAllocAfter - consAllocBefore : 0L;
        long totalBytes = prodBytes + consBytes;
        double bytesPerTick = totalBytes / (double) measuredTicks;

        return new TrialMetrics(
                runId,
                trial,
                modeName,
                config.seed(),
                config.warmupTicks(),
                measuredTicks,
                config.ringCapacity(),
                config.batchSize(),
                BackpressurePolicy.BLOCK_WITH_TIMEOUT.name(),
                elapsedMs,
                ticksPerSec,
                batchesPerSec,
                p50,
                p95,
                p99,
                max,
                prodBytes,
                consBytes,
                totalBytes,
                bytesPerTick,
                Math.max(0L, gcAfter.count() - gcBefore.count()),
                Math.max(0L, gcAfter.timeMs() - gcBefore.timeMs()),
                simdRowsAfter - simdRowsBefore,
                measuredBatches.get(),
                metrics.submittedTicks(),
                metrics.acceptedTicks(),
                metrics.processedTicks(),
                metrics.droppedTicks(),
                metrics.failedTicks(),
                accountingOk,
                arenaClosed);
    }

    private static ThreadMXBean allocationBean() {
        var mxBean = ManagementFactory.getThreadMXBean();
        if (mxBean instanceof ThreadMXBean sunBean && sunBean.isThreadAllocatedMemorySupported()) {
            if (!sunBean.isThreadAllocatedMemoryEnabled()) {
                sunBean.setThreadAllocatedMemoryEnabled(true);
            }
            return sunBean;
        }
        return null;
    }

    private static GcSnapshot captureGc() {
        long count = 0L;
        long timeMs = 0L;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            long c = gc.getCollectionCount();
            long t = gc.getCollectionTime();
            if (c > 0L) {
                count += c;
            }
            if (t > 0L) {
                timeMs += t;
            }
        }
        return new GcSnapshot(count, timeMs);
    }

    private static long percentile(long[] sorted, double p) {
        int index = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.clamp(index, 0, sorted.length - 1)];
    }

    private static String formatCsvRow(TrialMetrics m) {
        return String.format(
                Locale.ROOT,
                "%s,%d,%s,%d,%d,%d,%d,%d,%s,%.3f,%.2f,%.2f,%d,%d,%d,%d,%.3f,%.3f,%.3f,%.3f,%d,%d,%d,%.2f,%d,%d,%d,%d,%d,%d,%d,%d,%d,%s,%s",
                m.runId(),
                m.trial(),
                m.mode(),
                m.seed(),
                m.warmupTicks(),
                m.measuredTicks(),
                m.ringCapacity(),
                m.batchSize(),
                m.backpressurePolicy(),
                m.elapsedMs(),
                m.ticksPerSecond(),
                m.batchesPerSecond(),
                m.latencyP50Ns(),
                m.latencyP95Ns(),
                m.latencyP99Ns(),
                m.latencyMaxNs(),
                m.latencyP50Ns() / 1_000.0,
                m.latencyP95Ns() / 1_000.0,
                m.latencyP99Ns() / 1_000.0,
                m.latencyMaxNs() / 1_000.0,
                m.producerAllocatedBytes(),
                m.consumerAllocatedBytes(),
                m.totalAllocatedBytes(),
                m.allocatedBytesPerTick(),
                m.gcCount(),
                m.gcPauseMs(),
                m.simdRows(),
                m.measuredBatches(),
                m.submittedTicks(),
                m.acceptedTicks(),
                m.processedTicks(),
                m.droppedTicks(),
                m.failedTicks(),
                m.accountingOk(),
                m.arenaClosed());
    }

    private static void printSummary(Config config, List<TrialMetrics> results) {
        System.out.printf(
                Locale.ROOT,
                "Week 3 Day 4 Baseline (%d warmup, %d measured, ring=%d, batch=%d, seed=%d) -> %s%n",
                config.warmupTicks(),
                config.measuredTicks(),
                config.ringCapacity(),
                config.batchSize(),
                config.seed(),
                config.outputCsv());
        for (TrialMetrics m : results) {
            System.out.printf(
                    Locale.ROOT,
                    "  [%s #%d] %.1f ticks/s | %.1f batches/s | p50=%.2f us p95=%.2f us p99=%.2f us max=%.2f us | alloc=%.2f B/tick (prod=%d, cons=%d) | GC=%d (%d ms) | simd=%d%n",
                    m.mode(),
                    m.trial(),
                    m.ticksPerSecond(),
                    m.batchesPerSecond(),
                    m.latencyP50Ns() / 1_000.0,
                    m.latencyP95Ns() / 1_000.0,
                    m.latencyP99Ns() / 1_000.0,
                    m.latencyMaxNs() / 1_000.0,
                    m.allocatedBytesPerTick(),
                    m.producerAllocatedBytes(),
                    m.consumerAllocatedBytes(),
                    m.gcCount(),
                    m.gcPauseMs(),
                    m.simdRows());
        }
    }
}
