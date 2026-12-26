package com.panamamatrix.benchmark;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import com.panamamatrix.vector.VectorMonteCarloPricer;
import com.panamamatrix.vector.VectorOperations;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

/** Reproducible prepared-draw and complete-pricing comparisons for the Week 2 review. */
public final class Week2Benchmark {
    private static final OptionParameters PARAMETERS = new OptionParameters(100, 100, .05, .2, 1);
    // Absolute premium budget for the standard market configuration used by this run.
    // About 0.001% of the standard premium, above float rounding and below sampling variation.
    public static final double PREMIUM_TOLERANCE = 0.0001;

    private Week2Benchmark() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 1 || args[0].isBlank()) {
            throw new IllegalArgumentException("Supply one new output directory");
        }
        Path root = Path.of(args[0]);
        Files.createDirectory(root);
        var counts = List.of(1_000, 10_000, 100_000, 1_000_000);
        var pricing = PricingComparisonBenchmark.compare(PARAMETERS,
                "Week1 scalar double pricing", ScalarMonteCarloPricer::priceEuropeanCall,
                "Guarded float SIMD pricing", VectorMonteCarloPricer::priceEuropeanCall,
                counts, 42, 10, 10);
        export(root.resolve("pricing"), pricing);
        for (int count : counts) {
            double[] draws = new double[count];
            var random = new Random(42);
            float[] narrowed = new float[count];
            for (int i = 0; i < count; i++) {
                draws[i] = random.nextGaussian();
                narrowed[i] = (float) draws[i];
            }
            final double[] prepared = draws;
            PricingFunction reference = (p, n, s) -> doubleMath(p, prepared);
            PricingFunction vector = (p, n, s) -> vectorMath(p, narrowed);
            PricingFunction scalarFloat = (p, n, s) -> floatMath(p, narrowed);
            double expected = reference.price(PARAMETERS, count, 42);
            requireAgreement(expected, vector.price(PARAMETERS, count, 42));
            requireAgreement(expected, scalarFloat.price(PARAMETERS, count, 42));
            export(root.resolve("math-double-" + count),
                    PricingComparisonBenchmark.compare(PARAMETERS,
                            "Prepared draws double reference", reference, "Prepared draws float SIMD", vector,
                            List.of(count), 42, 10, 10));
            export(root.resolve("math-float-" + count),
                    PricingComparisonBenchmark.compare(PARAMETERS,
                            "Prepared draws scalar float control", scalarFloat, "Prepared draws float SIMD", vector,
                            List.of(count), 42, 10, 10));
        }
    }

    private static void export(Path directory,
            List<PricingComparisonBenchmark.ComparisonResult> rows) throws Exception {
        String runId = ComparisonCsvExporter.export(directory, PARAMETERS, 42, rows, PREMIUM_TOLERANCE);
        for (var row : rows) {
            System.out.printf(java.util.Locale.ROOT,
                    "%s paths=%d mean_speedup=%.6f error=%.9g accepted=%s run=%s%n",
                    directory, row.simulationCount(), row.speedupRatio(),
                    row.absolutePremiumDifference(), row.isWithinTolerance(PREMIUM_TOLERANCE), runId);
        }
        if (rows.stream().anyMatch(row -> !row.isWithinTolerance(PREMIUM_TOLERANCE))) {
            throw new IllegalStateException("Pricing error budget exceeded in " + directory);
        }
    }

    static void requireAgreement(double expected, double actual) {
        if (!Double.isFinite(actual) || actual < 0 || Math.abs(expected - actual) > PREMIUM_TOLERANCE) {
            throw new IllegalStateException("Prepared-draw validation failed");
        }
    }

    static double doubleMath(OptionParameters p, double[] draws) {
        double drift = (p.annualRiskFreeRate() - p.annualVolatility() * p.annualVolatility() / 2)
                * p.timeToMaturityYears();
        double scale = p.annualVolatility() * Math.sqrt(p.timeToMaturityYears());
        double[] prices = new double[draws.length];
        for (int i = 0; i < draws.length; i++) {
            prices[i] = p.currentStockPrice() * Math.exp(drift + scale * draws[i]);
        }
        double mean = 0;
        for (int i = 0; i < prices.length; i++) {
            mean += (Math.max(prices[i] - p.strikePrice(), 0) - mean) / (i + 1.0);
        }
        return mean * Math.exp(-p.annualRiskFreeRate() * p.timeToMaturityYears());
    }

    static double vectorMath(OptionParameters p, float[] draws) {
        float[] prices = new float[draws.length];
        float[] payoffs = new float[draws.length];
        VectorOperations.terminalPrices(p, draws, prices);
        VectorOperations.callPayoffs(p, prices, payoffs);
        return discountedMean(p, payoffs);
    }

    static double floatMath(OptionParameters p, float[] draws) {
        float drift = (float) ((p.annualRiskFreeRate() - p.annualVolatility() * p.annualVolatility() / 2)
                * p.timeToMaturityYears());
        float scale = (float) (p.annualVolatility() * Math.sqrt(p.timeToMaturityYears()));
        float[] prices = new float[draws.length];
        float[] payoffs = new float[draws.length];
        for (int i = 0; i < draws.length; i++) {
            prices[i] = (float) Math.exp(Math.fma(draws[i], scale, drift)) * (float) p.currentStockPrice();
        }
        for (int i = 0; i < draws.length; i++) {
            payoffs[i] = Math.max(prices[i] - (float) p.strikePrice(), 0f);
        }
        return discountedMean(p, payoffs);
    }

    private static double discountedMean(OptionParameters p, float[] payoffs) {
        double mean = 0;
        for (int i = 0; i < payoffs.length; i++) {
            mean += (payoffs[i] - mean) / (i + 1.0);
        }
        return mean * Math.exp(-p.annualRiskFreeRate() * p.timeToMaturityYears());
    }
}

