package com.panamamatrix.benchmark;

import java.io.IOException;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryManagerMXBean;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;

/**
 * Command-line runner for Week 2 pricing comparisons and CSV report generation.
 *
 * <p>Defaults to a safe output location under {@code target/week2-comparison} and runs
 * a scalar-vs-scalar verification comparison until optimized candidates are wired in.</p>
 */
public final class PricingComparisonCli {
    static final Path DEFAULT_OUTPUT_DIRECTORY = Path.of("target", "week2-comparison");

    private static final OptionParameters DEFAULT_PARAMETERS = new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);
    private static final String SCALAR_REFERENCE_NAME = "Scalar Monte Carlo (reference)";
    private static final String SCALAR_VERIFICATION_NAME = "Scalar Monte Carlo (verification)";
    private static final double NANOS_PER_MILLISECOND = 1_000_000.0;
    private static final String USAGE = """
            Usage: PricingComparisonCli [--counts=1000,10000,100000,1000000] [--seed=42]
                                        [--warmup=3] [--measured=5] [--tolerance=0.0]
                                        [--output-dir=target/week2-comparison]
            """;

    private PricingComparisonCli() {
    }

    /** Executes the CLI comparison in scalar-vs-scalar verification mode. */
    public static void main(String[] args) throws IOException {
        int exitCode = run(args, System.out, System.err);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    /** Runs scalar-vs-scalar self-verification and writes Week 2 comparison CSV files. */
    static int run(String[] args, PrintStream out, PrintStream err) throws IOException {
        return run(args, SCALAR_REFERENCE_NAME, ScalarMonteCarloPricer::priceEuropeanCall,
                SCALAR_VERIFICATION_NAME, ScalarMonteCarloPricer::priceEuropeanCall, out, err);
    }

    /** Runs a comparison between the provided reference and candidate pricing functions. */
    static int run(
            String[] args,
            String referenceName,
            PricingFunction reference,
            String candidateName,
            PricingFunction candidate,
            PrintStream out,
            PrintStream err) throws IOException {
        Objects.requireNonNull(args, "args");
        Objects.requireNonNull(referenceName, "referenceName");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(candidateName, "candidateName");
        Objects.requireNonNull(candidate, "candidate");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(err, "err");

        if (args.length == 1 && "--help".equals(args[0])) {
            out.print(USAGE);
            return 0;
        }

        Configuration config;
        try {
            config = parseArguments(args);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            err.print(USAGE);
            return 2;
        }

        printEnvironment(config, referenceName, candidateName, out);
        var results = PricingComparisonBenchmark.compare(
                DEFAULT_PARAMETERS,
                referenceName,
                reference,
                candidateName,
                candidate,
                config.counts(),
                config.seed(),
                config.warmup(),
                config.measured());
        String runId = ComparisonCsvExporter.export(
                config.outputDirectory(), DEFAULT_PARAMETERS, config.seed(), results, config.tolerance());

        printResults(results, config.tolerance(), out);
        Path normalizedDir = config.outputDirectory().toAbsolutePath().normalize();
        out.println("Run ID: " + runId);
        out.println("Summary CSV: " + normalizedDir.resolve(ComparisonCsvExporter.SUMMARY_FILE_NAME));
        out.println("Trials CSV: " + normalizedDir.resolve(ComparisonCsvExporter.TRIALS_FILE_NAME));

        boolean allWithinTolerance = results.stream().allMatch(row -> row.isWithinTolerance(config.tolerance()));
        if (!allWithinTolerance) {
            err.printf(Locale.ROOT,
                    "Candidate premium exceeded maximum absolute tolerance %s for at least one path count.%n",
                    config.tolerance());
            return 1;
        }
        return 0;
    }

    record Configuration(
            List<Integer> counts,
            long seed,
            int warmup,
            int measured,
            double tolerance,
            Path outputDirectory) {
    }

    static Configuration parseArguments(String[] args) {
        Objects.requireNonNull(args, "args");
        List<Integer> counts = List.of(1_000, 10_000, 100_000, 1_000_000);
        long seed = 42L;
        int warmup = 3;
        int measured = 5;
        double tolerance = 0.0;
        Path outputDirectory = DEFAULT_OUTPUT_DIRECTORY;

        var seen = new HashSet<String>();
        for (String arg : args) {
            if (arg == null) {
                throw new IllegalArgumentException("Arguments must not be null");
            }
            String[] pair = arg.split("=", 2);
            if (pair.length != 2 || pair[1].isBlank() || !seen.add(pair[0])) {
                throw new IllegalArgumentException("Expected a unique --option=value argument: " + arg);
            }
            String value = pair[1];
            switch (pair[0]) {
                case "--counts" -> counts = parseCounts(value);
                case "--seed" -> seed = Long.parseLong(value);
                case "--warmup" -> warmup = Integer.parseInt(value);
                case "--measured" -> measured = Integer.parseInt(value);
                case "--tolerance" -> tolerance = parseTolerance(value);
                case "--output-dir" -> outputDirectory = Path.of(value);
                default -> throw new IllegalArgumentException("Unknown option: " + pair[0]);
            }
        }
        return new Configuration(validatedCounts(counts, warmup, measured),
                seed, warmup, measured, validateTolerance(tolerance), outputDirectory);
    }

    private static List<Integer> parseCounts(String value) {
        try {
            return Arrays.stream(value.split(",", -1)).map(Integer::valueOf).toList();
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("Invalid integer in --counts: " + value, failure);
        }
    }

    private static double parseTolerance(String value) {
        try {
            return validateTolerance(Double.parseDouble(value));
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("Invalid numeric value for --tolerance: " + value, failure);
        }
    }

    private static double validateTolerance(double tolerance) {
        if (!Double.isFinite(tolerance) || tolerance < 0.0) {
            throw new IllegalArgumentException("--tolerance must be finite and non-negative: " + tolerance);
        }
        return tolerance;
    }

    private static List<Integer> validatedCounts(List<Integer> simulationCounts, int warmupRounds, int measuredRounds) {
        var counts = List.copyOf(simulationCounts);
        if (counts.isEmpty() || new HashSet<>(counts).size() != counts.size()) {
            throw new IllegalArgumentException("Simulation counts must be nonempty and distinct");
        }
        for (int count : counts) {
            BenchmarkResult.validateConfiguration("PricingComparisonCli", count, warmupRounds);
        }
        if (measuredRounds <= 0) {
            throw new IllegalArgumentException("measuredRounds must be positive");
        }
        return counts;
    }

    private static void printEnvironment(
            Configuration config,
            String referenceName,
            String candidateName,
            PrintStream out) {
        var runtime = Runtime.getRuntime();
        var collectors = ManagementFactory.getGarbageCollectorMXBeans().stream()
                .map(MemoryManagerMXBean::getName)
                .toList();
        out.println("PanamaMatrix Week 2 pricing comparison");
        out.println("Run started at " + ZonedDateTime.now());
        out.println("Java " + System.getProperty("java.runtime.version") + " (" + System.getProperty("java.vendor")
                + "), " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
                + System.getProperty("os.arch"));
        out.printf(Locale.ROOT, "JVM processors: %d, max heap: %d bytes%n",
                runtime.availableProcessors(), runtime.maxMemory());
        out.println("JVM arguments: " + ManagementFactory.getRuntimeMXBean().getInputArguments());
        out.println("Garbage collectors: " + collectors);
        out.println("Reference: " + referenceName + " | Candidate: " + candidateName);
        out.printf(Locale.ROOT, "%s, seed %d, counts %s, %d warm-up and %d measured rounds, tolerance %s%n",
                DEFAULT_PARAMETERS, config.seed(), config.counts(), config.warmup(), config.measured(),
                config.tolerance());
    }

    private static void printResults(
            List<PricingComparisonBenchmark.ComparisonResult> results,
            double tolerance,
            PrintStream out) {
        out.printf(Locale.ROOT, "%10s %13s %13s %13s %13s %12s %12s %12s %9s%n",
                "Paths", "Ref Mean(ms)", "Cand Mean(ms)", "Ref Med(ms)", "Cand Med(ms)",
                "Mean Spd", "Med Spd", "Abs Diff", "Tol OK");
        for (var row : results) {
            var ref = row.reference().benchmarkResult();
            var cand = row.candidate().benchmarkResult();
            out.printf(Locale.ROOT, "%,10d %13.6f %13.6f %13.6f %13.6f %12.4f %12.4f %12.6g %9s%n",
                    row.simulationCount(),
                    ref.averageMillis(),
                    cand.averageMillis(),
                    ref.medianNanos() / NANOS_PER_MILLISECOND,
                    cand.medianNanos() / NANOS_PER_MILLISECOND,
                    row.speedupRatio(),
                    row.medianSpeedupRatio(),
                    row.absolutePremiumDifference(),
                    row.isWithinTolerance(tolerance));
        }
    }
}
