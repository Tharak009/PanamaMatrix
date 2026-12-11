package com.panamamatrix.benchmark;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryManagerMXBean;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.LongSupplier;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;

/** Measures complete scalar European call pricing with a fixed seed per run. */
public final class MonteCarloBenchmark {
    private static final String NAME = "Scalar Monte Carlo European Call";
    private static final OptionParameters DEFAULT_PARAMETERS = new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);
    private static final String USAGE = """
            Usage: MonteCarloBenchmark [--counts=1000,10000,100000,1000000] [--seed=42]
                                       [--warmup=3] [--measured=5] [--output-dir=reports]
            """;

    private MonteCarloBenchmark() {
    }

    /** Pairs measured timings with an untimed estimate for the same inputs, seed, and path count. */
    public record Measurement(BenchmarkResult timing, double estimatedCallPremium) {
        public Measurement {
            Objects.requireNonNull(timing, "timing");
            if (!Double.isFinite(estimatedCallPremium) || estimatedCallPremium < 0.0) {
                throw new IllegalArgumentException("The estimated call premium must be finite and nonnegative");
            }
        }
    }

    /** Returns measurements in the supplied simulation-count order. */
    public static List<Measurement> run(OptionParameters parameters, List<Integer> simulationCounts,
            long seed, int warmupRounds, int measuredRounds) {
        return run(parameters, simulationCounts, seed, warmupRounds, measuredRounds, System::nanoTime);
    }

    static List<Measurement> run(OptionParameters parameters, List<Integer> simulationCounts,
            long seed, int warmupRounds, int measuredRounds, LongSupplier nanoTime) {
        Objects.requireNonNull(parameters, "parameters");
        var counts = validatedCounts(simulationCounts, warmupRounds, measuredRounds);
        var timings = new ArrayList<BenchmarkResult>(counts.size());
        for (int count : counts) {
            timings.add(ScalarBenchmark.run(NAME, count, warmupRounds, measuredRounds,
                    paths -> ScalarMonteCarloPricer.priceEuropeanCall(parameters, paths, seed), nanoTime));
        }

        // Obtain the displayed premiums after all timings so these calls cannot warm later trials.
        return timings.stream()
                .map(timing -> new Measurement(timing, ScalarMonteCarloPricer.priceEuropeanCall(
                        parameters, timing.operationsPerTrial(), seed)))
                .toList();
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 1 && "--help".equals(args[0])) {
            System.out.print(USAGE);
            return;
        }
        Configuration config;
        try {
            config = parseArguments(args);
        } catch (IllegalArgumentException failure) {
            System.err.println(failure.getMessage());
            System.err.print(USAGE);
            System.exit(2);
            return;
        }

        printEnvironment(config);
        var measurements = run(DEFAULT_PARAMETERS, config.counts(), config.seed(), config.warmup(), config.measured());
        CsvReportExporter.export(config.outputDirectory(), DEFAULT_PARAMETERS, config.seed(), measurements);
        printResults(measurements);
        System.out.println("Reports written to " + config.outputDirectory().toAbsolutePath().normalize());
    }

    record Configuration(List<Integer> counts, long seed, int warmup, int measured, Path outputDirectory) {
    }

    static Configuration parseArguments(String[] args) {
        List<Integer> counts = List.of(1_000, 10_000, 100_000, 1_000_000);
        long seed = 42L;
        int warmup = 3;
        int measured = 5;
        Path outputDirectory = Path.of("reports");
        var seen = new HashSet<String>();
        for (String arg : args) {
            String[] pair = arg.split("=", 2);
            if (pair.length != 2 || pair[1].isBlank() || !seen.add(pair[0])) {
                throw new IllegalArgumentException("Expected a unique --option=value argument: " + arg);
            }
            String value = pair[1];
            switch (pair[0]) {
                case "--counts" -> counts = Arrays.stream(value.split(",", -1)).map(Integer::valueOf).toList();
                case "--seed" -> seed = Long.parseLong(value);
                case "--warmup" -> warmup = Integer.parseInt(value);
                case "--measured" -> measured = Integer.parseInt(value);
                case "--output-dir" -> outputDirectory = Path.of(value);
                default -> throw new IllegalArgumentException("Unknown option: " + pair[0]);
            }
        }
        return new Configuration(validatedCounts(counts, warmup, measured), seed, warmup, measured, outputDirectory);
    }

    private static List<Integer> validatedCounts(List<Integer> simulationCounts, int warmupRounds, int measuredRounds) {
        var counts = List.copyOf(simulationCounts);
        if (counts.isEmpty() || new HashSet<>(counts).size() != counts.size()) {
            throw new IllegalArgumentException("Simulation counts must be nonempty and distinct");
        }
        for (int count : counts) {
            BenchmarkResult.validateConfiguration(NAME, count, warmupRounds);
        }
        if (measuredRounds <= 0) {
            throw new IllegalArgumentException("measuredRounds must be positive");
        }
        return counts;
    }

    private static void printEnvironment(Configuration config) {
        var runtime = Runtime.getRuntime();
        var collectors = ManagementFactory.getGarbageCollectorMXBeans().stream().map(MemoryManagerMXBean::getName).toList();
        System.out.println("PanamaMatrix Week 1 scalar pricing baseline");
        System.out.println("Run started at " + ZonedDateTime.now());
        System.out.println("Java " + System.getProperty("java.runtime.version") + " (" + System.getProperty("java.vendor")
                + "), " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
                + System.getProperty("os.arch"));
        System.out.printf(Locale.ROOT, "JVM processors: %d, max heap: %d bytes%n",
                runtime.availableProcessors(), runtime.maxMemory());
        System.out.println("JVM arguments: " + ManagementFactory.getRuntimeMXBean().getInputArguments());
        System.out.println("Garbage collectors: " + collectors);
        System.out.printf(Locale.ROOT, "%s, seed %d, counts %s, %d warm-up and %d measured rounds per count%n",
                DEFAULT_PARAMETERS, config.seed(), config.counts(), config.warmup(), config.measured());
    }

    private static void printResults(List<Measurement> measurements) {
        System.out.printf(Locale.ROOT, "%12s %8s %9s %16s %12s %12s %12s %12s %18s%n",
                "Paths", "Warm-up", "Measured", "Est. premium", "Min (ms)", "Max (ms)", "Avg (ms)", "Median (ms)",
                "Throughput (paths/s)");
        for (Measurement measurement : measurements) {
            var timing = measurement.timing();
            System.out.printf(Locale.ROOT, "%,12d %8d %9d %16.10f %12.6f %12.6f %12.6f %12.6f %,18.2f%n",
                    timing.operationsPerTrial(), timing.warmupRounds(), timing.measuredRounds(),
                    measurement.estimatedCallPremium(), timing.minNanos() / 1_000_000.0,
                    timing.maxNanos() / 1_000_000.0, timing.averageMillis(), timing.medianNanos() / 1_000_000.0,
                    timing.throughputOperationsPerSecond());
        }
    }
}
