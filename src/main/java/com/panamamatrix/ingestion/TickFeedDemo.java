package com.panamamatrix.ingestion;

import java.io.PrintStream;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runnable Week 3 Day 5 demonstration of the off-heap Disruptor tick ingestion pipeline,
 * backpressure policies, tick accounting invariants, and ordered Arena shutdown.
 */
public final class TickFeedDemo {

    private static final int DEFAULT_TICKS = 1_000;
    private static final long DEFAULT_SEED = 42L;
    private static final int DEFAULT_CAPACITY = 256;
    private static final int DEFAULT_BATCH_SIZE = 32;
    private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration BLOCK_TIMEOUT = Duration.ofMillis(500);

    private static final String USAGE = """
            Usage: TickFeedDemo [--ticks=1000] [--seed=42] [--capacity=256] [--batch=32]
                                [--policy=reject|block] [--mode=paced|saturate]
            """;

    private TickFeedDemo() {
    }

    /** Execution mode for {@link TickFeedDemo}. */
    public enum Mode {
        /** Streams ticks with a live background consumer draining concurrently. */
        PACED,
        /** Bursts all ticks before draining so full-ring backpressure is directly observed. */
        SATURATE
    }

    /** Validated configuration for {@link TickFeedDemo}. */
    public record Config(
            int ticks,
            long seed,
            int capacity,
            int batchSize,
            BackpressurePolicy policy,
            Mode mode) {

        public Config {
            if (ticks <= 0) {
                throw new IllegalArgumentException("ticks must be positive: " + ticks);
            }
            if (capacity <= 0 || capacity > OffHeapTickRing.MAX_CAPACITY || (capacity & (capacity - 1)) != 0) {
                throw new IllegalArgumentException(
                        "capacity must be a power of two in [1, " + OffHeapTickRing.MAX_CAPACITY + "]: "
                                + capacity);
            }
            if (batchSize <= 0) {
                throw new IllegalArgumentException("batchSize must be positive: " + batchSize);
            }
            Objects.requireNonNull(policy, "policy must not be null");
            Objects.requireNonNull(mode, "mode must not be null");
        }
    }

    /** Summary returned by {@link #runDemo(Config, PrintStream)}. */
    public record DemoResult(
            Config config,
            IngestionMetrics metrics,
            MarketTick firstProcessed,
            MarketTick lastProcessed,
            boolean invariantsSatisfied,
            boolean arenaClosed) {
    }

    public static void main(String[] args) throws InterruptedException {
        if (args != null && args.length == 1 && "--help".equals(args[0])) {
            System.out.print(USAGE);
            return;
        }
        Config config = parseArguments(args == null ? new String[0] : args);
        DemoResult result = runDemo(config, System.out);
        if (!result.invariantsSatisfied() || !result.arenaClosed()) {
            throw new IllegalStateException("Feed demo invariant or shutdown check failed.");
        }
    }

    /**
     * Parses CLI flags in {@code --key=value} form.
     */
    static Config parseArguments(String[] args) {
        Objects.requireNonNull(args, "args must not be null");
        int ticks = DEFAULT_TICKS;
        long seed = DEFAULT_SEED;
        int capacity = DEFAULT_CAPACITY;
        int batchSize = DEFAULT_BATCH_SIZE;
        BackpressurePolicy policy = BackpressurePolicy.REJECT_NEW;
        Mode mode = Mode.PACED;

        Set<String> seen = new HashSet<>();
        for (String arg : args) {
            if (arg == null) {
                throw new IllegalArgumentException("Argument must not be null");
            }
            String[] pair = arg.split("=", 2);
            if (pair.length != 2 || pair[1].isBlank() || !seen.add(pair[0])) {
                throw new IllegalArgumentException("Expected unique --option=value argument: " + arg);
            }
            String value = pair[1].trim();
            switch (pair[0]) {
                case "--ticks" -> ticks = Integer.parseInt(value);
                case "--seed" -> seed = Long.parseLong(value);
                case "--capacity" -> capacity = Integer.parseInt(value);
                case "--batch" -> batchSize = Integer.parseInt(value);
                case "--policy" -> policy = parsePolicy(value);
                case "--mode" -> mode = parseMode(value);
                default -> throw new IllegalArgumentException("Unknown option: " + pair[0]);
            }
        }
        return new Config(ticks, seed, capacity, batchSize, policy, mode);
    }

    /**
     * Runs the off-heap ingestion feed demonstration and prints verified accounting counters.
     */
    public static DemoResult runDemo(Config config, PrintStream out) throws InterruptedException {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(out, "out must not be null");

        var source = SeededTickSource.withDefaults(config.seed());
        var firstTick = new AtomicReference<MarketTick>();
        var lastTick = new AtomicReference<MarketTick>();

        Duration waitTimeout = config.policy() == BackpressurePolicy.BLOCK_WITH_TIMEOUT
                ? BLOCK_TIMEOUT
                : Duration.ZERO;

        OffHeapTickRing ring = OffHeapTickRing.allocate(config.capacity(), config.policy(), waitTimeout);
        try (ring) {
            TickBatchHandler collector = (store, startSlot, count) -> {
                for (int i = 0; i < count; i++) {
                    MarketTick tick = store.read(startSlot + i);
                    firstTick.compareAndSet(null, tick);
                    lastTick.set(tick);
                }
            };

            if (config.mode() == Mode.PACED) {
                ring.startConsumer(config.batchSize(), collector);
                int paceInterval = Math.max(1, config.capacity() / 2);
                for (int i = 0; i < config.ticks(); i++) {
                    if (!ring.offer(source.nextTick())) {
                        throw new IllegalStateException("Unexpected drop during paced mode at tick " + (i + 1));
                    }
                    if (config.policy() == BackpressurePolicy.REJECT_NEW && (i + 1) % paceInterval == 0) {
                        if (!ring.awaitDrain(DRAIN_TIMEOUT)) {
                            throw new IllegalStateException("Timed out pacing ring drain.");
                        }
                    }
                }
                if (!ring.awaitDrain(DRAIN_TIMEOUT)) {
                    throw new IllegalStateException("Timed out waiting for ring drain.");
                }
            } else {
                for (int i = 0; i < config.ticks(); i++) {
                    ring.offer(source.nextTick());
                }
                ring.drainAvailable(config.batchSize(), collector);
            }
        }

        IngestionMetrics metrics = ring.metrics();
        boolean invariantsSatisfied = metrics.submittedTicks() == config.ticks()
                && metrics.submittedTicks() == metrics.acceptedTicks() + metrics.droppedTicks()
                && metrics.acceptedTicks() == metrics.processedTicks() + metrics.failedTicks()
                && metrics.inFlightTicks() == 0L;
        boolean arenaClosed = !ring.isOpen();

        printSummary(config, metrics, firstTick.get(), lastTick.get(), invariantsSatisfied, arenaClosed, out);
        return new DemoResult(config, metrics, firstTick.get(), lastTick.get(), invariantsSatisfied, arenaClosed);
    }

    private static void printSummary(
            Config config,
            IngestionMetrics metrics,
            MarketTick firstProcessed,
            MarketTick lastProcessed,
            boolean invariantsSatisfied,
            boolean arenaClosed,
            PrintStream out) {
        out.printf(Locale.ROOT,
                "PanamaMatrix Week 3 Off-Heap Tick Feed Demo (%s, policy=%s, seed=%d, capacity=%d, batch=%d)%n",
                config.mode().name().toLowerCase(Locale.ROOT),
                config.policy(),
                config.seed(),
                config.capacity(),
                config.batchSize());
        out.printf(Locale.ROOT,
                "Submitted: %d | Accepted: %d | Dropped: %d | Processed: %d | Failed: %d (%d batches) | InFlight: %d%n",
                metrics.submittedTicks(),
                metrics.acceptedTicks(),
                metrics.droppedTicks(),
                metrics.processedTicks(),
                metrics.failedTicks(),
                metrics.failedBatches(),
                metrics.inFlightTicks());
        if (firstProcessed != null) {
            out.printf(Locale.ROOT, "First tick: seq=%d spot=%.4f strike=%.4f rate=%.4f vol=%.4f T=%.4f%n",
                    firstProcessed.sequenceId(), firstProcessed.spot(), firstProcessed.strike(),
                    firstProcessed.rate(), firstProcessed.volatility(), firstProcessed.timeToMaturityYears());
        }
        if (lastProcessed != null) {
            out.printf(Locale.ROOT, "Last tick:  seq=%d spot=%.4f strike=%.4f rate=%.4f vol=%.4f T=%.4f%n",
                    lastProcessed.sequenceId(), lastProcessed.spot(), lastProcessed.strike(),
                    lastProcessed.rate(), lastProcessed.volatility(), lastProcessed.timeToMaturityYears());
        }
        out.printf(Locale.ROOT, "Accounting invariants: %s%n", invariantsSatisfied ? "PASSED" : "FAILED");
        out.printf(Locale.ROOT, "Arena closed: %s%n", arenaClosed ? "SUCCESS" : "FAILED");
    }

    private static BackpressurePolicy parsePolicy(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "reject", "reject_new" -> BackpressurePolicy.REJECT_NEW;
            case "block", "block_with_timeout" -> BackpressurePolicy.BLOCK_WITH_TIMEOUT;
            default -> throw new IllegalArgumentException(
                    "Unsupported policy: " + value + " (expected reject or block)");
        };
    }

    private static Mode parseMode(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "paced" -> Mode.PACED;
            case "saturate" -> Mode.SATURATE;
            default -> throw new IllegalArgumentException(
                    "Unsupported mode: " + value + " (expected paced or saturate)");
        };
    }
}
