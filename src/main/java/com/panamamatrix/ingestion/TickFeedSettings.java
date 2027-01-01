package com.panamamatrix.ingestion;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Validated CLI feed settings for off-heap tick ingestion, enforcing safe defaults and explicit
 * operational limits for tick count, PRNG seed, ring capacity, batch size, and backpressure.
 */
public record TickFeedSettings(
        int tickCount,
        long seed,
        int capacity,
        int batchSize,
        BackpressurePolicy backpressurePolicy,
        Duration backpressureTimeout) {

    /** Minimum allowed CLI tick count. */
    public static final int MIN_TICK_COUNT = 1;

    /** Safe upper bound on CLI tick count per run to prevent accidental runaway execution. */
    public static final int MAX_TICK_COUNT = 10_000_000;

    /** Safe default tick count for CLI runs. */
    public static final int DEFAULT_TICK_COUNT = 1_000;

    /** Safe default PRNG seed matching Week 1–3 deterministic runs. */
    public static final long DEFAULT_SEED = 42L;

    /** Minimum allowed off-heap ring slot capacity. */
    public static final int MIN_CAPACITY = 1;

    /** Maximum allowed off-heap ring slot capacity (1,048,576 slots = 48 MiB off-heap). */
    public static final int MAX_CAPACITY = OffHeapTickRing.MAX_CAPACITY;

    /** Safe default off-heap ring slot capacity (4,096 slots = 192 KiB off-heap). */
    public static final int DEFAULT_CAPACITY = OffHeapTickRing.DEFAULT_CAPACITY;

    /** Minimum allowed batch size per consumer drain callback. */
    public static final int MIN_BATCH_SIZE = 1;

    /** Safe upper bound on consumer batch size. */
    public static final int MAX_BATCH_SIZE = 65_536;

    /** Safe default consumer batch size. */
    public static final int DEFAULT_BATCH_SIZE = 64;

    /** Safe default backpressure policy. */
    public static final BackpressurePolicy DEFAULT_BACKPRESSURE_POLICY = BackpressurePolicy.REJECT_NEW;

    /** Minimum allowed backpressure wait duration. */
    public static final Duration MIN_BACKPRESSURE_TIMEOUT = Duration.ZERO;

    /** Safe upper bound on blocking backpressure timeout per offer. */
    public static final Duration MAX_BACKPRESSURE_TIMEOUT = Duration.ofSeconds(60);

    /** Safe default wait timeout when {@link BackpressurePolicy#BLOCK_WITH_TIMEOUT} is active. */
    public static final Duration DEFAULT_BACKPRESSURE_TIMEOUT = Duration.ofMillis(500);

    private static final String CANONICAL_TICKS = "--ticks";
    private static final String CANONICAL_SEED = "--seed";
    private static final String CANONICAL_CAPACITY = "--capacity";
    private static final String CANONICAL_BATCH = "--batch";
    private static final String CANONICAL_POLICY = "--policy";
    private static final String CANONICAL_TIMEOUT_MS = "--backpressure-timeout-ms";

    private static final Map<String, String> FLAG_ALIASES = Map.ofEntries(
            Map.entry("--ticks", CANONICAL_TICKS),
            Map.entry("--tick-count", CANONICAL_TICKS),
            Map.entry("--seed", CANONICAL_SEED),
            Map.entry("--capacity", CANONICAL_CAPACITY),
            Map.entry("--ring-capacity", CANONICAL_CAPACITY),
            Map.entry("--batch", CANONICAL_BATCH),
            Map.entry("--batch-size", CANONICAL_BATCH),
            Map.entry("--policy", CANONICAL_POLICY),
            Map.entry("--backpressure-timeout-ms", CANONICAL_TIMEOUT_MS));

    public TickFeedSettings {
        validateTickCount(tickCount);
        validateCapacity(capacity);
        validateBatchSize(batchSize);
        Objects.requireNonNull(backpressurePolicy, "backpressurePolicy must not be null");
        validateBackpressureTimeout(backpressureTimeout);
    }

    /** Result of parsing feed flags while preserving any higher-level CLI flags. */
    public record ParseResult(
            TickFeedSettings settings,
            List<String> unrecognizedArgs,
            boolean helpRequested) {
        public ParseResult {
            Objects.requireNonNull(settings, "settings must not be null");
            unrecognizedArgs = List.copyOf(unrecognizedArgs);
        }
    }

    /** Returns validated settings populated with safe defaults. */
    public static TickFeedSettings defaults() {
        return new TickFeedSettings(
                DEFAULT_TICK_COUNT,
                DEFAULT_SEED,
                DEFAULT_CAPACITY,
                DEFAULT_BATCH_SIZE,
                DEFAULT_BACKPRESSURE_POLICY,
                DEFAULT_BACKPRESSURE_TIMEOUT);
    }

    /**
     * Returns validated settings for explicit tick count, seed, and capacity, keeping safe defaults
     * for batch size (capped to {@code capacity}) and backpressure policy.
     */
    public static TickFeedSettings of(int tickCount, long seed, int capacity) {
        validateCapacity(capacity);
        int safeBatch = Math.min(DEFAULT_BATCH_SIZE, capacity);
        return new TickFeedSettings(
                tickCount,
                seed,
                capacity,
                safeBatch,
                DEFAULT_BACKPRESSURE_POLICY,
                DEFAULT_BACKPRESSURE_TIMEOUT);
    }

    /** Strictly parses CLI feed flags, rejecting unrecognized options. */
    public static TickFeedSettings parse(String[] args) {
        return parse(args, defaults());
    }

    /** Strictly parses CLI feed flags starting from caller-supplied defaults. */
    public static TickFeedSettings parse(String[] args, TickFeedSettings baselineDefaults) {
        ParseResult result = parseKnown(args, baselineDefaults);
        if (result.helpRequested()) {
            throw new IllegalArgumentException(
                    "--help should be handled before strict TickFeedSettings.parse");
        }
        if (!result.unrecognizedArgs().isEmpty()) {
            throw new IllegalArgumentException(
                    "Unknown feed option(s): " + String.join(", ", result.unrecognizedArgs()));
        }
        return result.settings();
    }

    /**
     * Parses recognized feed flags from {@code args} using {@link #defaults()}, returning any
     * remaining flags in {@link ParseResult#unrecognizedArgs()} for unified CLI entry points.
     */
    public static ParseResult parseKnown(String[] args) {
        return parseKnown(args, defaults());
    }

    /**
     * Parses recognized feed flags from {@code args} starting from {@code baselineDefaults},
     * supporting both {@code --flag=value} and {@code --flag value} forms.
     */
    public static ParseResult parseKnown(String[] args, TickFeedSettings baselineDefaults) {
        Objects.requireNonNull(args, "args must not be null");
        Objects.requireNonNull(baselineDefaults, "baselineDefaults must not be null");

        int tickCount = baselineDefaults.tickCount();
        long seed = baselineDefaults.seed();
        int capacity = baselineDefaults.capacity();
        int batchSize = baselineDefaults.batchSize();
        BackpressurePolicy policy = baselineDefaults.backpressurePolicy();
        Duration timeout = baselineDefaults.backpressureTimeout();

        Map<String, String> seenCanonicalFlags = new HashMap<>();
        List<String> unrecognized = new ArrayList<>();
        boolean helpRequested = false;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg == null) {
                throw new IllegalArgumentException("CLI argument must not be null");
            }
            if ("--help".equals(arg) || "-h".equals(arg)) {
                helpRequested = true;
                continue;
            }

            String rawKey;
            String inlineValue = null;
            int equalsIdx = arg.indexOf('=');
            if (equalsIdx >= 0) {
                rawKey = arg.substring(0, equalsIdx);
                inlineValue = arg.substring(equalsIdx + 1);
            } else {
                rawKey = arg;
            }

            String canonical = FLAG_ALIASES.get(rawKey);
            if (canonical == null) {
                unrecognized.add(arg);
                continue;
            }

            String previousRaw = seenCanonicalFlags.putIfAbsent(canonical, rawKey);
            if (previousRaw != null) {
                throw new IllegalArgumentException(
                        "Duplicate option " + rawKey + " (already set via " + previousRaw + ")");
            }

            String rawValue;
            if (inlineValue != null) {
                rawValue = inlineValue;
            } else {
                if (i + 1 >= args.length || args[i + 1] == null) {
                    throw new IllegalArgumentException("Missing value for option " + rawKey);
                }
                String next = args[i + 1];
                if (next.startsWith("--") && !isNegativeNumber(next)) {
                    throw new IllegalArgumentException("Missing value for option " + rawKey);
                }
                rawValue = next;
                i++;
            }

            String trimmed = rawValue.trim();
            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException("Option value must not be blank for " + rawKey);
            }

            switch (canonical) {
                case CANONICAL_TICKS -> tickCount = parseIntOption(rawKey, trimmed);
                case CANONICAL_SEED -> seed = parseLongOption(rawKey, trimmed);
                case CANONICAL_CAPACITY -> capacity = parseIntOption(rawKey, trimmed);
                case CANONICAL_BATCH -> batchSize = parseIntOption(rawKey, trimmed);
                case CANONICAL_POLICY -> policy = parsePolicy(trimmed);
                case CANONICAL_TIMEOUT_MS ->
                        timeout = Duration.ofMillis(parseLongOption(rawKey, trimmed));
                default -> throw new AssertionError("Unhandled canonical option: " + canonical);
            }
        }

        TickFeedSettings settings = new TickFeedSettings(
                tickCount, seed, capacity, batchSize, policy, timeout);
        return new ParseResult(settings, unrecognized, helpRequested);
    }

    /** Returns formatted CLI help text describing feed flags, limits, and {@link #defaults()}. */
    public static String helpText() {
        return helpText(defaults());
    }

    /** Returns formatted CLI help text describing feed flags, limits, and {@code activeDefaults}. */
    public static String helpText(TickFeedSettings activeDefaults) {
        Objects.requireNonNull(activeDefaults, "activeDefaults must not be null");
        String defaultPolicy = activeDefaults.backpressurePolicy() == BackpressurePolicy.BLOCK_WITH_TIMEOUT
                ? "block"
                : "reject";
        return """
                Feed Settings:
                  --ticks, --tick-count <n>          Number of ticks to ingest [%d..%d] (default: %d)
                  --seed <long>                      Deterministic PRNG seed (default: %d)
                  --capacity, --ring-capacity <n>    Power-of-two off-heap ring slots [%d..%d] (default: %d)
                  --batch, --batch-size <n>          Max ticks drained per consumer batch [%d..%d] (default: %d)
                  --policy <reject|block>            Ring full backpressure policy (default: %s)
                  --backpressure-timeout-ms <ms>     Wait timeout for block policy [0..%d] (default: %d)
                """.formatted(
                MIN_TICK_COUNT,
                MAX_TICK_COUNT,
                activeDefaults.tickCount(),
                activeDefaults.seed(),
                MIN_CAPACITY,
                MAX_CAPACITY,
                activeDefaults.capacity(),
                MIN_BATCH_SIZE,
                MAX_BATCH_SIZE,
                activeDefaults.batchSize(),
                defaultPolicy,
                MAX_BACKPRESSURE_TIMEOUT.toMillis(),
                activeDefaults.backpressureTimeout().toMillis());
    }

    /** Allocates a bounded {@link OffHeapTickRing} configured with these validated settings. */
    public OffHeapTickRing allocateRing() {
        Duration effectiveTimeout = backpressurePolicy == BackpressurePolicy.BLOCK_WITH_TIMEOUT
                ? backpressureTimeout
                : Duration.ZERO;
        return OffHeapTickRing.allocate(capacity, backpressurePolicy, effectiveTimeout);
    }

    /** Creates a deterministic {@link SeededTickSource} initialized with {@link #seed()}. */
    public SeededTickSource newSeededSource() {
        return SeededTickSource.withDefaults(seed);
    }

    /** Returns the off-heap segment byte footprint required by {@link #capacity()} slots. */
    public long offHeapBytes() {
        return (long) capacity * OffHeapTickLayout.TICK_BYTE_SIZE;
    }

    /** Validates {@code tickCount} against CLI limits {@code [MIN_TICK_COUNT, MAX_TICK_COUNT]}. */
    public static void validateTickCount(int tickCount) {
        if (tickCount < MIN_TICK_COUNT || tickCount > MAX_TICK_COUNT) {
            throw new IllegalArgumentException(
                    "ticks must be in [" + MIN_TICK_COUNT + ", " + MAX_TICK_COUNT + "]: " + tickCount);
        }
    }

    /** Validates {@code capacity} as a power of two within {@code [MIN_CAPACITY, MAX_CAPACITY]}. */
    public static void validateCapacity(int capacity) {
        if (capacity < MIN_CAPACITY || capacity > MAX_CAPACITY || (capacity & (capacity - 1)) != 0) {
            throw new IllegalArgumentException(
                    "capacity must be a power of two in ["
                            + MIN_CAPACITY + ", " + MAX_CAPACITY + "]: " + capacity);
        }
    }

    /** Validates {@code batchSize} against CLI limits {@code [MIN_BATCH_SIZE, MAX_BATCH_SIZE]}. */
    public static void validateBatchSize(int batchSize) {
        if (batchSize < MIN_BATCH_SIZE || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "batchSize must be in [" + MIN_BATCH_SIZE + ", " + MAX_BATCH_SIZE + "]: "
                            + batchSize);
        }
    }

    /** Validates {@code timeout} against {@code [MIN_BACKPRESSURE_TIMEOUT, MAX_BACKPRESSURE_TIMEOUT]}. */
    public static void validateBackpressureTimeout(Duration timeout) {
        Objects.requireNonNull(timeout, "backpressureTimeout must not be null");
        if (timeout.compareTo(MIN_BACKPRESSURE_TIMEOUT) < 0
                || timeout.compareTo(MAX_BACKPRESSURE_TIMEOUT) > 0) {
            throw new IllegalArgumentException(
                    "backpressureTimeout must be in [0 ms, "
                            + MAX_BACKPRESSURE_TIMEOUT.toMillis() + " ms]: " + timeout);
        }
    }

    private static int parseIntOption(String flag, String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("Invalid integer for " + flag + ": " + value, failure);
        }
    }

    private static long parseLongOption(String flag, String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("Invalid integer for " + flag + ": " + value, failure);
        }
    }

    private static BackpressurePolicy parsePolicy(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "reject", "reject_new" -> BackpressurePolicy.REJECT_NEW;
            case "block", "block_with_timeout" -> BackpressurePolicy.BLOCK_WITH_TIMEOUT;
            default -> throw new IllegalArgumentException(
                    "Unsupported policy: " + value + " (expected reject or block)");
        };
    }

    private static boolean isNegativeNumber(String token) {
        if (token.length() < 2 || token.charAt(0) != '-') {
            return false;
        }
        return Character.isDigit(token.charAt(1));
    }
}
