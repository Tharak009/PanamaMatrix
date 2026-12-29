package com.panamamatrix.ingestion;

import java.util.Objects;
import java.util.Random;

/**
 * Deterministic seeded mock market-data tick generator producing reproducible option
 * ticks directly into {@link OffHeapTickStore} without intermediate heap allocation.
 */
public final class SeededTickSource {

    private static final double MIN_PRICE = 1.0;
    private static final double MIN_VOLATILITY = 0.01;
    private static final double MIN_MATURITY_YEARS = 1.0 / OffHeapTickLayout.CALENDAR_DAYS_PER_YEAR;

    private final Random random;
    private final double baseSpot;
    private final double baseStrike;
    private final double baseRate;
    private final double baseVolatility;
    private final double baseMaturityYears;
    private long nextSequenceId;
    private double currentSpot;

    /**
     * Creates a seeded tick source with validated baseline market parameters.
     *
     * @param seed               PRNG seed for reproducible spot/strike/volatility/maturity variations
     * @param startingSequenceId first nonnegative sequence ID emitted
     * @param baseSpot           positive initial spot price
     * @param baseStrike         positive reference strike price
     * @param baseRate           finite annual continuously compounded risk-free rate
     * @param baseVolatility     nonnegative baseline annualized volatility
     * @param baseMaturityYears  nonnegative baseline time to maturity in years
     */
    public SeededTickSource(
            long seed,
            long startingSequenceId,
            double baseSpot,
            double baseStrike,
            double baseRate,
            double baseVolatility,
            double baseMaturityYears) {
        OffHeapTickLayout.validateTickInputs(
                startingSequenceId, baseSpot, baseStrike, baseRate, baseVolatility, baseMaturityYears);
        this.random = new Random(seed);
        this.nextSequenceId = startingSequenceId;
        this.baseSpot = baseSpot;
        this.baseStrike = baseStrike;
        this.baseRate = baseRate;
        this.baseVolatility = baseVolatility;
        this.baseMaturityYears = baseMaturityYears;
        this.currentSpot = baseSpot;
    }

    /**
     * Creates a seeded tick source with standard Week 1/2/3 baseline inputs
     * ({@code S0=100, K=100, r=0.05, sigma=0.20, T=1.0}, starting sequence {@code 1}).
     */
    public static SeededTickSource withDefaults(long seed) {
        return new SeededTickSource(seed, 1L, 100.0, 100.0, 0.05, 0.20, 1.0);
    }

    /**
     * Generates the next deterministic tick and writes it directly into {@code store} at
     * {@code slotIndex} without creating heap objects.
     *
     * @return the assigned {@code sequenceId} written to {@code slotIndex}
     */
    public long writeNext(OffHeapTickStore store, long slotIndex) {
        Objects.requireNonNull(store, "store must not be null");
        long seq = nextSequenceId;
        double nextSpot = nextSpotPrice();
        double strike = nextStrikePrice();
        double rate = baseRate;
        double volatility = nextVolatility();
        double maturity = nextMaturity();

        store.write(slotIndex, seq, nextSpot, strike, rate, volatility, maturity);
        currentSpot = nextSpot;
        nextSequenceId = seq + 1L;
        return seq;
    }

    /**
     * Writes {@code count} sequential deterministic ticks into {@code store} starting at {@code startSlot}.
     */
    public void writeBatch(OffHeapTickStore store, long startSlot, int count) {
        Objects.requireNonNull(store, "store must not be null");
        if (count < 0) {
            throw new IllegalArgumentException("count must be nonnegative: " + count);
        }
        Objects.checkFromIndexSize(startSlot, (long) count, store.capacity());
        for (int i = 0; i < count; i++) {
            writeNext(store, startSlot + i);
        }
    }

    /**
     * Generates and returns the next deterministic {@link MarketTick}.
     */
    public MarketTick nextTick() {
        long seq = nextSequenceId;
        double nextSpot = nextSpotPrice();
        double strike = nextStrikePrice();
        double rate = baseRate;
        double volatility = nextVolatility();
        double maturity = nextMaturity();

        MarketTick tick = new MarketTick(seq, nextSpot, strike, rate, volatility, maturity);
        currentSpot = nextSpot;
        nextSequenceId = seq + 1L;
        return tick;
    }

    public long nextSequenceId() {
        return nextSequenceId;
    }

    private double nextSpotPrice() {
        double shock = 1.0 + 0.005 * random.nextGaussian();
        double candidate = currentSpot * Math.max(0.5, Math.min(1.5, shock));
        return Math.max(MIN_PRICE, Math.min(baseSpot * 4.0, candidate));
    }

    private double nextStrikePrice() {
        int offsetSteps = random.nextInt(5) - 2; // -10% to +10% around baseStrike in 5% steps
        return Math.max(MIN_PRICE, baseStrike * (1.0 + offsetSteps * 0.05));
    }

    private double nextVolatility() {
        if (baseVolatility == 0.0) {
            return 0.0;
        }
        double delta = 0.02 * (random.nextDouble() - 0.5);
        return Math.max(MIN_VOLATILITY, baseVolatility + delta);
    }

    private double nextMaturity() {
        if (baseMaturityYears == 0.0) {
            return 0.0;
        }
        double factor = 0.5 + random.nextDouble(); // 0.5x to 1.5x baseline maturity
        return Math.max(MIN_MATURITY_YEARS, baseMaturityYears * factor);
    }
}
