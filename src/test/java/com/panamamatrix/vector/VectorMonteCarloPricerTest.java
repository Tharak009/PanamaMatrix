package com.panamamatrix.vector;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.FloatVector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class VectorMonteCarloPricerTest {
    private static final OptionParameters STANDARD = new OptionParameters(100, 100, .05, .2, 1);

    @Test
    void gaussianSequenceMatchesJavaRandomBitForBit() {
        for (long seed : new long[]{42L, 77L, -1L, Long.MIN_VALUE, Long.MAX_VALUE}) {
            var expected = new Random(seed);
            var actual = new VectorMonteCarloPricer.GaussianSequence(seed);
            int draws = seed == 42L ? 1_000_003 : 20_003;
            for (int draw = 0; draw < draws; draw++) {
                assertEquals(Double.doubleToRawLongBits(expected.nextGaussian()),
                        Double.doubleToRawLongBits(actual.nextGaussian()),
                        "seed=" + seed + ", draw=" + draw);
            }
        }
    }
    private static final int BATCH = VectorMonteCarloPricer.BATCH_CAPACITY;

    @Test
    void bufferedDrawsAndScreeningMaximumMatchRandomAcrossBlockBoundaries() {
        for (long seed : new long[]{42, 77, -1, Long.MIN_VALUE, Long.MAX_VALUE}) {
            for (int count : new int[]{32_767, 32_768, 32_769, 65_537, 100_003, 250_001}) {
                var expected = new Random(seed);
                var batches = new VectorMonteCarloPricer.GaussianBatches(seed, count);
                float[] draws = new float[BATCH];
                double peak = 0.0;
                for (int remaining = count; remaining > 0; remaining -= BATCH) {
                    int active = Math.min(remaining, BATCH);
                    if (active < BATCH) {
                        draws[active] = Float.NaN;
                    }
                    batches.fill(draws, active);
                    for (int i = 0; i < active; i++) {
                        double draw = expected.nextGaussian();
                        assertEquals(Float.floatToRawIntBits((float) draw), Float.floatToRawIntBits(draws[i]));
                        peak = Math.max(peak, Math.abs(draw));
                    }
                    if (active < BATCH) {
                        assertTrue(Float.isNaN(draws[active]));
                    }
                }
                assertEquals(Double.doubleToRawLongBits(peak), Double.doubleToRawLongBits(batches.maxAbsDraw()));
            }
        }
    }

    @Test
    void preservesPublishedSeededPricesThroughTenMillionPaths() {
        int[] counts = {100_003, 1_000_000, 10_000_000};
        long[] bits = {0x4024e3b660c51b92L, 0x4024e388992f89c7L, 0x4024e630894c257aL};
        for (int i = 0; i < counts.length; i++) {
            assertEquals(bits[i], Double.doubleToRawLongBits(price(STANDARD, counts[i], 42)));
        }
    }

    @Test
    void replaysTheOriginalSeedWhenAPreparedRequestFailsScreening() {
        var nearStrike = new OptionParameters(100, 99.999999, .01, .2, 1e-12);
        int paths = 100_003;
        assertTrue(Double.isNaN(VectorMonteCarloPricer.tryVectorPrice(nearStrike, paths, 77)));
        assertEquals(Double.doubleToRawLongBits(ScalarMonteCarloPricer.priceEuropeanCall(nearStrike, paths, 77)),
                Double.doubleToRawLongBits(price(nearStrike, paths, 77)));
    }

    @Test
    void validatesInputsLikeScalarPricer() {
        assertThrows(NullPointerException.class, () -> price(null, 1, 42));
        for (int count : new int[]{0, -1}) {
            assertThrows(IllegalArgumentException.class, () -> price(STANDARD, count, 42));
        }
    }

    @Test
    void supportedRequestsUseSimdAndPreserveSeededDrawOrder() {
        for (int count : new int[]{1, 7, 8, 9, 15, 16, 17, BATCH - 1, BATCH, BATCH + 1,
                100_003}) {
            double vector = VectorMonteCarloPricer.tryVectorPrice(STANDARD, count, 42);
            assertTrue(Double.isFinite(vector), "expected SIMD for count " + count);
            assertEquals(vector, price(STANDARD, count, 42));
            assertEquals(vector, price(STANDARD, count, 42));
            double expected = reference(STANDARD, count, 42);
            assertEquals(expected, vector, expected * 1e-5, "count " + count);
        }
        assertNotEquals(price(STANDARD, 17, 42), price(STANDARD, 17, 43));
    }

    @Test
    void pricesMoneynessAndDiscountsPositiveAndNegativeRates() {
        for (double rate : new double[]{-.05, .05}) {
            for (double strike : new double[]{80, 100, 120}) {
                for (double volatility : new double[]{.2, .35}) {
                    var parameters = new OptionParameters(100, strike, rate, volatility, 1.5);
                    double expected = reference(parameters, 10_003, 77);
                    double vector = VectorMonteCarloPricer.tryVectorPrice(parameters, 10_003, 77);
                    // A small out-of-the-money premium may exceed the float error budget.
                    if (strike <= 100) {
                        assertTrue(Double.isFinite(vector), "expected SIMD for rate " + rate
                                + ", strike " + strike + ", volatility " + volatility);
                    }
                    assertEquals(expected, price(parameters, 10_003, 77), expected * 1e-5);
                }
            }
        }
        var deepOut = new OptionParameters(100, 10_000, .05, .2, 1);
        assertEquals(0.0, VectorMonteCarloPricer.tryVectorPrice(deepOut, 17, 42));
    }

    @Test
    void supportedLargePayoffsRemainFiniteAfterAccumulation() {
        var p = new OptionParameters(0x1p126, 1, 0, .001, 1);
        double vector = VectorMonteCarloPricer.tryVectorPrice(p, BATCH + 1, 42);
        double expected = reference(p, BATCH + 1, 42);
        assertTrue(Double.isFinite(vector));
        assertTrue(expected * (BATCH + 1) > Float.MAX_VALUE);
        assertEquals(expected, vector, expected * 1e-5);
    }

    @Test
    void preservesDeterministicExpiryAndZeroVolatilityPrices() {
        for (double strike : new double[]{90, 100, 110}) {
            var expiry = new OptionParameters(100, strike, Double.MAX_VALUE, Double.MAX_VALUE, 0);
            assertEquals(Math.max(100 - strike, 0), price(expiry, BATCH + 1, 12));
            for (double rate : new double[]{-.05, .05}) {
                var deterministic = new OptionParameters(100, strike, rate, 0, 2);
                double expected = Math.max(100 * Math.exp(2 * rate) - strike, 0) * Math.exp(-2 * rate);
                assertEquals(expected, price(deterministic, 17, 42));
                assertEquals(expected, price(deterministic, BATCH + 1, 43));
            }
        }
    }

    @Test
    void replaysOriginalScalarRequestForUnsupportedRangesAndDiscounting() {
        var largeSpot = new OptionParameters(1e40, 1e40, .05, .2, 1);
        var tinyStrike = new OptionParameters(100, Double.MIN_VALUE, .05, .2, 1);
        var subnormalExp = new OptionParameters(1e38, 1e-9, -103, .05, 1);
        var overflowExp = new OptionParameters(1e-30, 1, 100, .05, 1);
        var zeroExp = new OptionParameters(1e38, 1e-90, -200, .05, 1);
        var extremeDiscount = new OptionParameters(1e200, 1e-200, 746, Math.sqrt(1492), 1);
        for (var p : new OptionParameters[]{largeSpot, tinyStrike, subnormalExp, overflowExp, zeroExp}) {
            assertTrue(Double.isNaN(VectorMonteCarloPricer.tryVectorPrice(p, 9, 42)));
            assertEquals(ScalarMonteCarloPricer.priceEuropeanCall(p, 9, 42), price(p, 9, 42));
        }
        assertEquals(3.0130105444238e-111, price(extremeDiscount, 1, 0), 4e-123);
        var discountOnly = new OptionParameters(100, 90, 746, Math.sqrt(1492), 1);
        assertTrue(Double.isNaN(VectorMonteCarloPricer.tryVectorPrice(discountOnly, 1, 0)));
        assertEquals(ScalarMonteCarloPricer.priceEuropeanCall(discountOnly, 1, 0), price(discountOnly, 1, 0));
        var invalidTerminal = new OptionParameters(100, 100, 0, Double.MAX_VALUE, 1);
        assertThrows(ArithmeticException.class, () -> price(invalidTerminal, 9, 42));
    }

    @Test
    void replaysWhenFloatRoundingCouldEraseASmallPositivePayoff() {
        long seed = 42;
        var nearStrike = new OptionParameters(100, Math.nextDown(100.0), 0, 1e-18, 1);
        double referencePrice = ScalarMonteCarloPricer.priceEuropeanCall(nearStrike, 1, seed);
        assertTrue(referencePrice > 0.0);
        assertTrue(Double.isNaN(VectorMonteCarloPricer.tryVectorPrice(nearStrike, 1, seed)));
        assertEquals(referencePrice, price(nearStrike, 1, seed));
    }

    @Test
    void precisionScreenReplaysAPositivePayoffAndAcceptsANearbyRequest() {
        int count = 17;
        long seed = 42;
        // Near-constant terminal prices around 100. Moving the strike from 99 to 98
        // roughly doubles the premium while leaving absolute rounding exposure similar.
        var rejected = new OptionParameters(100, 99, 0, .001, 1);
        var accepted = new OptionParameters(100, 98, 0, .001, 1);
        var random = new Random(seed);
        float[] draws = new float[count];
        for (int i = 0; i < count; i++) {
            draws[i] = (float) random.nextGaussian();
        }
        double sum = VectorOperations.sumCallPayoffs(draws, count,
                VectorOperations.GbmCoefficients.from(rejected));
        assertTrue(Double.isFinite(sum) && sum > 0.0);
        assertTrue(Double.isNaN(VectorMonteCarloPricer.tryVectorPrice(rejected, count, seed)));
        assertEquals(ScalarMonteCarloPricer.priceEuropeanCall(rejected, count, seed),
                price(rejected, count, seed));

        double vector = VectorMonteCarloPricer.tryVectorPrice(accepted, count, seed);
        assertTrue(Double.isFinite(vector));
        double expected = reference(accepted, count, seed);
        assertEquals(expected, vector, expected * 1e-5);
        assertEquals(vector, price(accepted, count, seed));
    }

    @Test
    void lateBatchRejectionReplaysAllPathsFromTheOriginalSeed() {
        long seed = 0;
        double firstMinimum;
        double secondMinimum;
        float[] draws = new float[BATCH];
        // Construct a strike-independent exponent boundary between two seeded batch minima.
        do {
            var random = new Random(seed++);
            firstMinimum = Double.POSITIVE_INFINITY;
            secondMinimum = Double.POSITIVE_INFINITY;
            for (int i = 0; i < BATCH; i++) {
                double draw = random.nextGaussian();
                firstMinimum = Math.min(firstMinimum, draw);
                draws[i] = (float) draw;
            }
            for (int i = 0; i < BATCH; i++) {
                secondMinimum = Math.min(secondMinimum, random.nextGaussian());
            }
        } while (firstMinimum - secondMinimum < 0.1 && seed < 64);
        assertTrue(firstMinimum - secondMinimum >= 0.1);
        long matchedSeed = seed - 1;
        double drift = Math.log(Float.MIN_NORMAL) - (firstMinimum + secondMinimum) / 2;
        var p = new OptionParameters(1e38, 1, drift + .5, 1, 1);
        var coefficients = VectorOperations.GbmCoefficients.from(p);
        assertTrue(VectorOperations.sumCallPayoffs(draws, BATCH, coefficients) > 0);
        var random = new Random(matchedSeed);
        for (int i = 0; i < BATCH; i++) {
            random.nextGaussian();
        }
        for (int i = 0; i < BATCH; i++) {
            draws[i] = (float) random.nextGaussian();
        }
        assertThrows(VectorOperations.UnsupportedFloatPath.class,
                () -> VectorOperations.sumCallPayoffs(draws, BATCH, coefficients));
        assertTrue(Double.isNaN(VectorMonteCarloPricer.tryVectorPrice(p, 2 * BATCH, matchedSeed)));
        assertEquals(ScalarMonteCarloPricer.priceEuropeanCall(p, 2 * BATCH, matchedSeed),
                price(p, 2 * BATCH, matchedSeed));
    }

    private static double price(OptionParameters p, int count, long seed) {
        return VectorMonteCarloPricer.priceEuropeanCall(p, count, seed);
    }

    @Test
    void freshJvmsAgreeAcrossTieredCompilation(@TempDir Path logs) throws Exception {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        String javaCommand = Path.of(System.getProperty("java.home"), "bin",
                windows ? "java.exe" : "java").toString();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        for (int count : new int[]{100_003, 1_000_000}) {
            String firstRun = null;
            for (int run = 0; run < 2; run++) {
                Path log = logs.resolve(count + "-" + run + ".log");
                var command = new ArrayList<>(List.of(javaCommand, "-Xmx512m", "-XX:+PrintCompilation",
                        "--add-modules=jdk.incubator.vector", "-cp", classpath,
                        RepeatabilityProbe.class.getName(), Integer.toString(count)));
                if (run == 1) {
                    command.add(1, "-Xbatch");
                }
                var child = new ProcessBuilder(command)
                        .redirectErrorStream(true).redirectOutput(log.toFile()).start();
                if (!child.waitFor(90, TimeUnit.SECONDS)) {
                    child.destroyForcibly();
                    fail("Repeatability probe timed out for " + count + " paths");
                }
                String output = Files.readString(log);
                assertEquals(0, child.exitValue(), () -> output);
                // Require an optimized compilation before the final repeated prices.
                int warmed = output.indexOf("PROBE WARM");
                assertTrue(warmed >= 0);
                assertTrue(output.substring(0, warmed).lines().anyMatch(line ->
                        line.matches("\\s*\\d+\\s+\\d+\\s+[%!bsn ]*4\\s+.*"
                                + "(VectorOperations::sumCallPayoffs|VectorMonteCarloPricer::tryVectorPrice).*")),
                        "pricing did not reach tier 4 before warm observations");
                // PrintCompilation shares the child's output stream and can prepend text
                // to a probe line when both write concurrently. Extract the result marker
                // from anywhere in the line while retaining the full raw-bit comparison.
                List<String> results = output.lines()
                        .map(line -> {
                            int marker = line.indexOf("PROBE RESULT ");
                            return marker < 0 ? null : line.substring(marker);
                        })
                        .filter(result -> result != null)
                        .toList();
                assertEquals(1, results.size(), () -> output);
                if (firstRun != null) {
                    assertEquals(firstRun, results.getFirst());
                }
                firstRun = results.getFirst();
            }
            System.out.println(firstRun);
        }
    }

    public static final class RepeatabilityProbe {
        public static void main(String[] args) {
            int count = Integer.parseInt(args[0]);
            var exponents = fixedExponents();
            float[] coldExponential = VectorOperations.deterministicExp(exponents).toArray();
            double first = price(STANDARD, count, 42);
            long bits = Double.doubleToRawLongBits(first);
            for (int call = 2; call <= 35; call++) {
                if (call == 31) {
                    System.out.println("PROBE WARM");
                }
                long current = Double.doubleToRawLongBits(price(STANDARD, count, 42));
                if (current != bits) {
                    throw new AssertionError("Paths=" + count + " call=" + call + " first="
                            + Long.toHexString(bits) + " actual=" + Long.toHexString(current));
                }
            }
            for (int paths : new int[]{7, 8, 9, 4095, 4096, 4097}) {
                double result = VectorMonteCarloPricer.tryVectorPrice(STANDARD, paths, 42);
                assertTrue(Double.isFinite(result));
                for (int repeat = 0; repeat < 3; repeat++) {
                    assertEquals(Double.doubleToRawLongBits(result),
                            Double.doubleToRawLongBits(price(STANDARD, paths, 42)));
                }
            }
            assertEquals(bits, Double.doubleToRawLongBits(
                    VectorMonteCarloPricer.tryVectorPrice(STANDARD, count, 42)));
            assertRawFloatBits(coldExponential, VectorOperations.deterministicExp(exponents));
            double scalar = ScalarMonteCarloPricer.priceEuropeanCall(STANDARD, count, 42);
            double absolute = Math.abs(first - scalar);
            double relative = absolute / scalar;
            assertTrue(relative <= 1e-5);
            System.out.println("PROBE RESULT paths=" + count + " vectorBits=" + Long.toHexString(bits)
                    + " scalarBits=" + Long.toHexString(Double.doubleToRawLongBits(scalar))
                    + " vector=" + first + " scalar=" + scalar + " abs=" + absolute + " rel=" + relative
                    + " SIMD=true");
        }
    }

    @Test
    void fixedExponentsStayBitwiseIdenticalFromFirstCallThroughWarmup() {
        var exponents = fixedExponents();
        float[] first = VectorOperations.deterministicExp(exponents).toArray();
        for (int lane = 0; lane < first.length; lane++) {
            double reference = StrictMath.exp(exponents.lane(lane));
            assertEquals(reference, first[lane], reference * (6 * 0x1p-24));
        }
        assertEquals(Float.floatToRawIntBits(VectorOperations.referenceExp(exponents.lane(0))),
                Float.floatToRawIntBits(first[0]));
        for (int call = 0; call < 20_000; call++) {
            assertRawFloatBits(first, VectorOperations.deterministicExp(exponents));
        }
    }

    private static FloatVector fixedExponents() {
        float[] inputs = {0x1.1f03fap-3f, -87f, -.35f, -0.0f, .35f, 1f, 20f, 88f};
        return FloatVector.fromArray(FloatVector.SPECIES_256, inputs, 0);
    }

    private static void assertRawFloatBits(float[] expected, FloatVector actual) {
        for (int lane = 0; lane < expected.length; lane++) {
            assertEquals(Float.floatToRawIntBits(expected[lane]), Float.floatToRawIntBits(actual.lane(lane)));
        }
    }

    @Test
    void matchesScalarAcrossFinancialScalesAndVolatility() {
        OptionParameters[] cases = {
            new OptionParameters(1e-30, 8e-31, -.05, .22, 1),
            new OptionParameters(1e30, 1.2e30, .075, .65, 2),
            new OptionParameters(100, 100, -.025, 1.5, 1),
            new OptionParameters(100, 99.999999, .01, .2, 1e-12),
            new OptionParameters(Double.MIN_NORMAL, Double.MIN_VALUE, .04, .3, 1)
        };
        int simdCases = 0;
        int replayCases = 0;
        for (OptionParameters p : cases) {
            for (long seed : new long[]{42, 77}) {
                int count = 4097;
                double expected = ScalarMonteCarloPricer.priceEuropeanCall(p, count, seed);
                double actual = price(p, count, seed);
                double vector = VectorMonteCarloPricer.tryVectorPrice(p, count, seed);
                assertTrue(Double.isFinite(actual) && actual >= 0);
                if (Double.isNaN(vector)) {
                    replayCases++;
                    assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual));
                } else {
                    simdCases++;
                    assertEquals(expected, actual, Math.abs(expected) * 1e-5);
                }
            }
        }
        assertTrue(simdCases > 0 && replayCases > 0);
        System.out.println("Financial-scale fixtures: SIMD=" + simdCases + " scalar replay=" + replayCases);
    }

    private static double reference(OptionParameters p, int count, long seed) {
        var random = new Random(seed);
        double sigma = p.annualVolatility();
        double time = p.timeToMaturityYears();
        double sum = 0;
        for (int i = 0; i < count; i++) {
            double exponent = (p.annualRiskFreeRate() - sigma * sigma / 2) * time
                    + (sigma * Math.sqrt(time)) * random.nextGaussian();
            sum += Math.max(p.currentStockPrice() * Math.exp(exponent) - p.strikePrice(), 0);
        }
        return (sum / count) * Math.exp(-p.annualRiskFreeRate() * time);
    }
}
