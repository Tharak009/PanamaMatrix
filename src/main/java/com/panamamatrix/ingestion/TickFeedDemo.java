package com.panamamatrix.ingestion;

import java.io.PrintStream;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runnable Week 3 Day 5 demonstration of the off-heap Disruptor tick ingestion pipeline,
 * backpressure policies, tick accounting invariants, and ordered Arena shutdown.
 */
public final class TickFeedDemo {

    private static final int DEFAULT_TICKS = TickFeedSettings.DEFAULT_TICK_COUNT;
    private static final long DEFAULT_SEED = TickFeedSettings.DEFAULT_SEED;
    private static final int DEFAULT_CAPACITY = 256;
    private static final int DEFAULT_BATCH_SIZE = 32;
    private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration BLOCK_TIMEOUT = TickFeedSettings.DEFAULT_BACKPRESSURE_TIMEOUT;
    private static final TickFeedSettings DEMO_DEFAULTS = new TickFeedSettings(
            DEFAULT_TICKS,
            DEFAULT_SEED,
            DEFAULT_CAPACITY,
            DEFAULT_BATCH_SIZE,
            TickFeedSettings.DEFAULT_BACKPRESSURE_POLICY,
            BLOCK_TIMEOUT);

    private static final String USAGE = """
            Usage: TickFeedDemo [--ticks=1000] [--seed=42] [--capacity=256] [--batch=32]
                                [--policy=reject|block] [--mode=paced|saturate]

            """ + TickFeedSettings.helpText(DEMO_DEFAULTS);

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
            TickFeedSettings.validateTickCount(ticks);
            TickFeedSettings.validateCapacity(capacity);
            TickFeedSettings.validateBatchSize(batchSize);
            Objects.requireNonNull(policy, "policy must not be null");
            Objects.requireNonNull(mode, "mode must not be null");
        }

        /** Converts this demo configuration to reusable {@link TickFeedSettings}. */
        public TickFeedSettings toFeedSettings() {
            return new TickFeedSettings(ticks, seed, capacity, batchSize, policy, BLOCK_TIMEOUT);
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
     * Parses CLI flags, delegating feed options and bounds validation to {@link TickFeedSettings}.
     */
    static Config parseArguments(String[] args) {
        TickFeedSettings.ParseResult parsed = TickFeedSettings.parseKnown(args, DEMO_DEFAULTS);
        if (parsed.helpRequested()) {
            throw new IllegalArgumentException("--help cannot be combined with execution options");
        }
        Mode mode = Mode.PACED;
        boolean seenMode = false;

        var extra = parsed.unrecognizedArgs();
        for (int i = 0; i < extra.size(); i++) {
            String arg = extra.get(i);
            String key;
            String value;
            int eq = arg.indexOf('=');
            if (eq >= 0) {
                key = arg.substring(0, eq);
                value = arg.substring(eq + 1);
            } else {
                key = arg;
                if (!"--mode".equals(key)) {
                    throw new IllegalArgumentException("Unknown option: " + arg);
                }
                if (i + 1 >= extra.size()) {
                    throw new IllegalArgumentException("Missing value for option --mode");
                }
                value = extra.get(++i);
            }
            if (!"--mode".equals(key)) {
                throw new IllegalArgumentException("Unknown option: " + key);
            }
            if (seenMode) {
                throw new IllegalArgumentException("Duplicate option: --mode");
            }
            if (value.isBlank()) {
                throw new IllegalArgumentException("Option value must not be blank for --mode");
            }
            mode = parseMode(value.trim());
            seenMode = true;
        }

        TickFeedSettings settings = parsed.settings();
        return new Config(
                settings.tickCount(),
                settings.seed(),
                settings.capacity(),
                settings.batchSize(),
                settings.backpressurePolicy(),
                mode);
    }

    /**
     * Runs the off-heap ingestion feed demonstration and prints verified accounting counters.
     */
    public static DemoResult runDemo(Config config, PrintStream out) throws InterruptedException {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(out, "out must not be null");

        TickFeedSettings settings = config.toFeedSettings();
        var source = settings.newSeededSource();
        var firstTick = new AtomicReference<MarketTick>();
        var lastTick = new AtomicReference<MarketTick>();

        OffHeapTickRing ring = settings.allocateRing();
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

    private static Mode parseMode(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "paced" -> Mode.PACED;
            case "saturate" -> Mode.SATURATE;
            default -> throw new IllegalArgumentException(
                    "Unsupported mode: " + value + " (expected paced or saturate)");
        };
    }
}
