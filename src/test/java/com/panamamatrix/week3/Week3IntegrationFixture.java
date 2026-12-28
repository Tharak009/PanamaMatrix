package com.panamamatrix.week3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.panamamatrix.OptionParameters;

/**
 * Shared Week 3 integration fixture loader and assertion helper bridging
 * {@code week3/deterministic-ticks-v1.csv} and {@code week3/deterministic-greeks-expected-v1.csv}.
 */
public final class Week3IntegrationFixture {

    public static final String TICKS_RESOURCE = "week3/deterministic-ticks-v1.csv";
    public static final String EXPECTED_GREEKS_RESOURCE = "week3/deterministic-greeks-expected-v1.csv";

    private static final String TICKS_HEADER =
            "sequence_id,spot,strike,rate,volatility,time_to_maturity_years,case_label";
    private static final String EXPECTED_HEADER =
            "sequence_id,delta,gamma,vega_per_point,theta_per_day,vega_annual,theta_annual,boundary_rule,case_label";

    private Week3IntegrationFixture() {
    }

    /** Validated deterministic option tick input. */
    public record TickInput(
            long sequenceId,
            double spot,
            double strike,
            double rate,
            double volatility,
            double timeToMaturityYears,
            String caseLabel) {

        public TickInput {
            if (sequenceId <= 0) {
                throw new IllegalArgumentException("sequenceId must be positive: " + sequenceId);
            }
            if (caseLabel == null || caseLabel.isBlank()) {
                throw new IllegalArgumentException("caseLabel must be non-blank");
            }
            new OptionParameters(spot, strike, rate, volatility, timeToMaturityYears);
        }

        /** Converts this tick's market parameters into an immutable {@link OptionParameters}. */
        public OptionParameters toOptionParameters() {
            return new OptionParameters(spot, strike, rate, volatility, timeToMaturityYears);
        }
    }

    /** Expected analytical Black-Scholes sensitivities and boundary classification for a tick. */
    public record ExpectedGreeks(
            long sequenceId,
            double delta,
            double gamma,
            double vegaPerPoint,
            double thetaPerDay,
            double vegaAnnual,
            double thetaAnnual,
            String boundaryRule,
            String caseLabel) {

        public ExpectedGreeks {
            if (sequenceId <= 0) {
                throw new IllegalArgumentException("sequenceId must be positive: " + sequenceId);
            }
            requireNotInfinite("delta", delta);
            requireNotInfinite("gamma", gamma);
            requireNotInfinite("vegaPerPoint", vegaPerPoint);
            requireNotInfinite("thetaPerDay", thetaPerDay);
            requireNotInfinite("vegaAnnual", vegaAnnual);
            requireNotInfinite("thetaAnnual", thetaAnnual);
            if (boundaryRule == null || boundaryRule.isBlank()) {
                throw new IllegalArgumentException("boundaryRule must be non-blank");
            }
            if (caseLabel == null || caseLabel.isBlank()) {
                throw new IllegalArgumentException("caseLabel must be non-blank");
            }
        }
    }

    /** Paired deterministic input tick and expected Greek outputs sharing one sequence ID. */
    public record FixtureRow(TickInput tick, ExpectedGreeks expected) {

        public FixtureRow {
            Objects.requireNonNull(tick, "tick must not be null");
            Objects.requireNonNull(expected, "expected must not be null");
            if (tick.sequenceId() != expected.sequenceId()) {
                throw new IllegalArgumentException("Mismatched sequence_id: tick="
                        + tick.sequenceId() + ", expected=" + expected.sequenceId());
            }
            if (!tick.caseLabel().equals(expected.caseLabel())) {
                throw new IllegalArgumentException("Mismatched case_label for sequence_id "
                        + tick.sequenceId() + ": tick=" + tick.caseLabel()
                        + ", expected=" + expected.caseLabel());
            }
        }

        public long sequenceId() {
            return tick.sequenceId();
        }

        public OptionParameters parameters() {
            return tick.toOptionParameters();
        }
    }

    /** Absolute and relative error budget matching {@code |actual - expected| <= absolute + relative * |expected|}. */
    public record ToleranceBudget(double absolute, double relative) {

        public ToleranceBudget {
            if (!Double.isFinite(absolute) || absolute < 0.0) {
                throw new IllegalArgumentException("absolute tolerance must be finite and nonnegative: " + absolute);
            }
            if (!Double.isFinite(relative) || relative < 0.0) {
                throw new IllegalArgumentException("relative tolerance must be finite and nonnegative: " + relative);
            }
        }

        double allowanceFor(double expectedValue) {
            return absolute + relative * Math.abs(expectedValue);
        }
    }

    /** Loads the canonical Week 3 v1 deterministic ticks paired with expected Greeks. */
    public static List<FixtureRow> loadDefaultFixture() throws IOException {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = Week3IntegrationFixture.class.getClassLoader();
        }
        try (InputStream ticksStream = openRequiredResource(loader, TICKS_RESOURCE);
             InputStream expectedStream = openRequiredResource(loader, EXPECTED_GREEKS_RESOURCE)) {
            return load(ticksStream, expectedStream);
        }
    }

    /** Loads and validates paired deterministic tick and expected-Greek CSV streams. */
    public static List<FixtureRow> load(InputStream ticksStream, InputStream expectedStream) throws IOException {
        Objects.requireNonNull(ticksStream, "ticksStream must not be null");
        Objects.requireNonNull(expectedStream, "expectedStream must not be null");

        List<TickInput> ticks = readTicks(ticksStream);
        List<ExpectedGreeks> expectedRows = readExpectedGreeks(expectedStream);
        if (ticks.size() != expectedRows.size()) {
            throw new IllegalArgumentException("Fixture row count mismatch: ticks="
                    + ticks.size() + ", expected=" + expectedRows.size());
        }

        List<FixtureRow> joined = new ArrayList<>(ticks.size());
        long previousSequenceId = Long.MIN_VALUE;
        for (int i = 0; i < ticks.size(); i++) {
            TickInput tick = ticks.get(i);
            if (tick.sequenceId() <= previousSequenceId) {
                throw new IllegalArgumentException("sequence_id must be strictly increasing: previous="
                        + previousSequenceId + ", current=" + tick.sequenceId());
            }
            previousSequenceId = tick.sequenceId();
            joined.add(new FixtureRow(tick, expectedRows.get(i)));
        }
        return List.copyOf(joined);
    }

    /**
     * Asserts that evaluated Greeks match {@code expected} within a flat absolute tolerance
     * and preserves canonical {@code Double.NaN} at undefined boundary kinks.
     */
    public static void assertMatchesExpected(
            ExpectedGreeks expected,
            double delta,
            double gamma,
            double vegaPerPoint,
            double thetaPerDay,
            double tolerance) {
        ToleranceBudget flatBudget = new ToleranceBudget(tolerance, 0.0);
        assertWithinBudget(expected, delta, gamma, vegaPerPoint, thetaPerDay,
                flatBudget, flatBudget, flatBudget, flatBudget);
    }

    /** Asserts that evaluated Greeks satisfy field-specific {@code A + R * |expected|} error budgets. */
    public static void assertWithinBudget(
            ExpectedGreeks expected,
            double delta,
            double gamma,
            double vegaPerPoint,
            double thetaPerDay,
            ToleranceBudget deltaBudget,
            ToleranceBudget gammaBudget,
            ToleranceBudget vegaBudget,
            ToleranceBudget thetaBudget) {
        Objects.requireNonNull(expected, "expected must not be null");
        Objects.requireNonNull(deltaBudget, "deltaBudget must not be null");
        Objects.requireNonNull(gammaBudget, "gammaBudget must not be null");
        Objects.requireNonNull(vegaBudget, "vegaBudget must not be null");
        Objects.requireNonNull(thetaBudget, "thetaBudget must not be null");

        assertMetricMatches("delta", expected.sequenceId(), expected.delta(), delta, deltaBudget);
        assertMetricMatches("gamma", expected.sequenceId(), expected.gamma(), gamma, gammaBudget);
        assertMetricMatches("vegaPerPoint", expected.sequenceId(), expected.vegaPerPoint(), vegaPerPoint, vegaBudget);
        assertMetricMatches("thetaPerDay", expected.sequenceId(), expected.thetaPerDay(), thetaPerDay, thetaBudget);
    }

    private static void assertMetricMatches(
            String metric,
            long sequenceId,
            double expectedValue,
            double actualValue,
            ToleranceBudget budget) {
        if (Double.isNaN(expectedValue)) {
            if (!Double.isNaN(actualValue)) {
                throw new AssertionError("Expected undefined (NaN) " + metric
                        + " for sequence_id " + sequenceId + " but got " + actualValue);
            }
            return;
        }
        if (!Double.isFinite(actualValue)) {
            throw new AssertionError("Expected finite " + metric + "=" + expectedValue
                    + " for sequence_id " + sequenceId + " but got " + actualValue);
        }
        double diff = Math.abs(actualValue - expectedValue);
        double allowed = budget.allowanceFor(expectedValue);
        if (diff > allowed) {
            throw new AssertionError("Metric " + metric + " out of tolerance for sequence_id "
                    + sequenceId + ": expected=" + expectedValue + ", actual=" + actualValue
                    + ", diff=" + diff + ", allowed=" + allowed);
        }
    }

    private static InputStream openRequiredResource(ClassLoader loader, String resource) {
        InputStream stream = loader.getResourceAsStream(resource);
        if (stream == null) {
            throw new IllegalStateException("Missing required test resource: " + resource);
        }
        return stream;
    }

    private static List<TickInput> readTicks(InputStream stream) throws IOException {
        List<TickInput> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            if (!TICKS_HEADER.equals(header)) {
                throw new IllegalArgumentException("Unexpected ticks CSV header: " + header);
            }
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = line.split(",", -1);
                if (parts.length != 7) {
                    throw new IllegalArgumentException("Expected 7 tick columns, got " + parts.length + ": " + line);
                }
                rows.add(new TickInput(
                        Long.parseLong(parts[0]),
                        Double.parseDouble(parts[1]),
                        Double.parseDouble(parts[2]),
                        Double.parseDouble(parts[3]),
                        Double.parseDouble(parts[4]),
                        Double.parseDouble(parts[5]),
                        parts[6]));
            }
        }
        return rows;
    }

    private static List<ExpectedGreeks> readExpectedGreeks(InputStream stream) throws IOException {
        List<ExpectedGreeks> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            if (!EXPECTED_HEADER.equals(header)) {
                throw new IllegalArgumentException("Unexpected expected-Greeks CSV header: " + header);
            }
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = line.split(",", -1);
                if (parts.length != 9) {
                    throw new IllegalArgumentException(
                            "Expected 9 expected-Greeks columns, got " + parts.length + ": " + line);
                }
                rows.add(new ExpectedGreeks(
                        Long.parseLong(parts[0]),
                        parseDoubleOrNaN(parts[1]),
                        parseDoubleOrNaN(parts[2]),
                        parseDoubleOrNaN(parts[3]),
                        parseDoubleOrNaN(parts[4]),
                        parseDoubleOrNaN(parts[5]),
                        parseDoubleOrNaN(parts[6]),
                        parts[7],
                        parts[8]));
            }
        }
        return rows;
    }

    private static double parseDoubleOrNaN(String raw) {
        return "NaN".equals(raw) ? Double.NaN : Double.parseDouble(raw);
    }

    private static void requireNotInfinite(String field, double value) {
        if (Double.isInfinite(value)) {
            throw new IllegalArgumentException(field + " must not be infinite: " + value);
        }
    }
}
