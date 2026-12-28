package com.panamamatrix.week3;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.week3.Week3IntegrationFixture.ExpectedGreeks;
import com.panamamatrix.week3.Week3IntegrationFixture.FixtureRow;
import com.panamamatrix.week3.Week3IntegrationFixture.ToleranceBudget;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Week3IntegrationFixtureTest {

    private static final double INV_SQRT_TWO_PI = 1.0 / Math.sqrt(2.0 * Math.PI);
    private static final double REFERENCE_TOLERANCE = 1e-12;

    private record AnalyticalGreeks(
            double delta,
            double gamma,
            double vegaPerPoint,
            double thetaPerDay,
            double vegaAnnual,
            double thetaAnnual) {
    }

    @Test
    void loadsAllTwentyFourRowsWithMonotonicAlignedSequenceIds() throws IOException {
        List<FixtureRow> rows = Week3IntegrationFixture.loadDefaultFixture();
        assertEquals(24, rows.size());

        long expectedId = 1001L;
        for (FixtureRow row : rows) {
            assertEquals(expectedId, row.sequenceId());
            OptionParameters params = row.parameters();
            assertEquals(row.tick().spot(), params.currentStockPrice());
            assertEquals(row.tick().strike(), params.strikePrice());
            expectedId++;
        }

        Set<String> labels = rows.stream()
                .map(r -> r.tick().caseLabel())
                .collect(Collectors.toSet());
        assertEquals(24, labels.size());
        assertTrue(labels.contains("atm_baseline_canonical"));
        assertTrue(labels.contains("near_expiry_tiny_positive_t"));
        assertTrue(labels.contains("expiry_boundary_t0_atm_kink"));
        assertTrue(labels.contains("zero_vol_boundary_sigma0_itm"));
    }

    @Test
    void unitScalingAndAnalyticalBlackScholesMatchAllFixtureRows() throws IOException {
        List<FixtureRow> rows = Week3IntegrationFixture.loadDefaultFixture();
        for (FixtureRow row : rows) {
            ExpectedGreeks expected = row.expected();
            assertUnitScaling(expected);

            AnalyticalGreeks ref = computeAnalyticalReference(row.parameters());
            Week3IntegrationFixture.assertMatchesExpected(
                    expected,
                    ref.delta(),
                    ref.gamma(),
                    ref.vegaPerPoint(),
                    ref.thetaPerDay(),
                    REFERENCE_TOLERANCE);

            // Also verify annualized Vega and Theta match before unit scaling.
            Week3IntegrationFixture.assertMatchesExpected(
                    new ExpectedGreeks(
                            expected.sequenceId(),
                            expected.delta(),
                            expected.gamma(),
                            expected.vegaAnnual(),
                            expected.thetaAnnual(),
                            expected.vegaAnnual(),
                            expected.thetaAnnual(),
                            expected.boundaryRule(),
                            expected.caseLabel()),
                    ref.delta(),
                    ref.gamma(),
                    ref.vegaAnnual(),
                    ref.thetaAnnual(),
                    REFERENCE_TOLERANCE);
        }
    }

    @Test
    void verifiesBoundaryKinkAndAssertsFailuresProperly() throws IOException {
        List<FixtureRow> rows = Week3IntegrationFixture.loadDefaultFixture();
        FixtureRow atmRow = rows.getFirst();
        FixtureRow expiryItm = rows.get(21);
        FixtureRow expiryKink = rows.get(22);
        FixtureRow zeroVolItm = rows.get(23);

        assertEquals(1022L, expiryItm.sequenceId());
        assertEquals("expiry_t0_itm", expiryItm.expected().boundaryRule());
        assertEquals(1.0, expiryItm.expected().delta());
        assertEquals(0.0, expiryItm.expected().gamma());
        assertEquals(0.0, expiryItm.expected().vegaPerPoint());
        assertEquals(-0.05 * 100.0 / 365.0, expiryItm.expected().thetaPerDay(), 1e-16);

        assertEquals(1023L, expiryKink.sequenceId());
        assertEquals("expiry_t0_atm_kink", expiryKink.expected().boundaryRule());
        assertTrue(Double.isNaN(expiryKink.expected().delta()));
        assertTrue(Double.isNaN(expiryKink.expected().gamma()));
        assertEquals(0.0, expiryKink.expected().vegaPerPoint());
        assertTrue(Double.isNaN(expiryKink.expected().thetaPerDay()));

        assertEquals(1024L, zeroVolItm.sequenceId());
        assertEquals("zero_vol_sigma0_itm", zeroVolItm.expected().boundaryRule());
        assertEquals(1.0, zeroVolItm.expected().delta());
        assertEquals(0.0, zeroVolItm.expected().gamma());
        assertEquals(0.0, zeroVolItm.expected().vegaPerPoint());

        Week3IntegrationFixture.assertMatchesExpected(
                expiryKink.expected(), Double.NaN, Double.NaN, 0.0, Double.NaN, 1e-15);

        assertThrows(AssertionError.class, () -> Week3IntegrationFixture.assertMatchesExpected(
                expiryKink.expected(), 0.5, Double.NaN, 0.0, Double.NaN, 1e-12));
        assertThrows(AssertionError.class, () -> Week3IntegrationFixture.assertMatchesExpected(
                atmRow.expected(), Double.NaN, atmRow.expected().gamma(),
                atmRow.expected().vegaPerPoint(), atmRow.expected().thetaPerDay(), 1e-12));
        assertThrows(AssertionError.class, () -> Week3IntegrationFixture.assertMatchesExpected(
                atmRow.expected(), atmRow.expected().delta() + 1e-3, atmRow.expected().gamma(),
                atmRow.expected().vegaPerPoint(), atmRow.expected().thetaPerDay(), 1e-6));
        assertThrows(IllegalArgumentException.class, () -> Week3IntegrationFixture.assertMatchesExpected(
                atmRow.expected(), atmRow.expected().delta(), atmRow.expected().gamma(),
                atmRow.expected().vegaPerPoint(), atmRow.expected().thetaPerDay(), -1e-6));
    }

    @Test
    void enforcesToleranceBudgetAndRejectsMisalignedStreams() {
        ExpectedGreeks expected = new ExpectedGreeks(
                1001L, 0.63683065, 0.01876201, 0.37524034, -0.01757267,
                37.524034, -6.414027, "regular_black_scholes", "atm_baseline_canonical");

        ToleranceBudget deltaBudget = new ToleranceBudget(2e-7, 2e-6);
        ToleranceBudget gammaBudget = new ToleranceBudget(1e-10, 1e-5);
        ToleranceBudget vegaBudget = new ToleranceBudget(1e-8, 5e-6);
        ToleranceBudget thetaBudget = new ToleranceBudget(1e-9, 1e-5);

        Week3IntegrationFixture.assertWithinBudget(
                expected,
                expected.delta() + 1e-7,
                expected.gamma(),
                expected.vegaPerPoint(),
                expected.thetaPerDay(),
                deltaBudget, gammaBudget, vegaBudget, thetaBudget);

        String ticksCsv = """
                sequence_id,spot,strike,rate,volatility,time_to_maturity_years,case_label
                1001,100.0,100.0,0.05,0.20,1.0,atm_baseline_canonical
                """;
        String wrongExpectedCsv = """
                sequence_id,delta,gamma,vega_per_point,theta_per_day,vega_annual,theta_annual,boundary_rule,case_label
                1002,0.5,0.01,0.3,-0.01,30.0,-3.65,regular_black_scholes,atm_baseline_canonical
                """;

        assertThrows(IllegalArgumentException.class, () -> Week3IntegrationFixture.load(
                new ByteArrayInputStream(ticksCsv.getBytes(StandardCharsets.UTF_8)),
                new ByteArrayInputStream(wrongExpectedCsv.getBytes(StandardCharsets.UTF_8))));
    }

    private static void assertUnitScaling(ExpectedGreeks expected) {
        if (Double.isNaN(expected.vegaAnnual())) {
            assertTrue(Double.isNaN(expected.vegaPerPoint()));
        } else {
            double scaledVega = expected.vegaAnnual() * 0.01;
            assertEquals(scaledVega, expected.vegaPerPoint(), 1e-14 * Math.max(1.0, Math.abs(scaledVega)));
        }

        if (Double.isNaN(expected.thetaAnnual())) {
            assertTrue(Double.isNaN(expected.thetaPerDay()));
        } else {
            double scaledTheta = expected.thetaAnnual() / 365.0;
            assertEquals(scaledTheta, expected.thetaPerDay(), 1e-14 * Math.max(1.0, Math.abs(scaledTheta)));
        }
    }

    private static AnalyticalGreeks computeAnalyticalReference(OptionParameters p) {
        double s = p.currentStockPrice();
        double k = p.strikePrice();
        double r = p.annualRiskFreeRate();
        double sigma = p.annualVolatility();
        double t = p.timeToMaturityYears();

        if (t == 0.0) {
            if (s < k) {
                return new AnalyticalGreeks(0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
            }
            if (s == k) {
                return new AnalyticalGreeks(Double.NaN, Double.NaN, 0.0, Double.NaN, 0.0, Double.NaN);
            }
            double thetaAnn = -r * k;
            return new AnalyticalGreeks(1.0, 0.0, 0.0, thetaAnn / 365.0, 0.0, thetaAnn);
        }

        if (sigma == 0.0) {
            double discK = k * Math.exp(-r * t);
            double logMoneyness = Math.log(s / k) + r * t;
            if ((r == 0.0 && s < k) || (r != 0.0 && logMoneyness < 0.0)) {
                return new AnalyticalGreeks(0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
            }
            if ((r == 0.0 && s == k) || (r != 0.0 && logMoneyness == 0.0)) {
                double vegaAnn = s * Math.sqrt(t) * INV_SQRT_TWO_PI;
                double thetaAnn = r == 0.0 ? 0.0 : Double.NaN;
                double thetaDay = r == 0.0 ? 0.0 : Double.NaN;
                return new AnalyticalGreeks(Double.NaN, Double.NaN, vegaAnn * 0.01, thetaDay, vegaAnn, thetaAnn);
            }
            double thetaAnn = -r * discK;
            return new AnalyticalGreeks(1.0, 0.0, 0.0, thetaAnn / 365.0, 0.0, thetaAnn);
        }

        double rootT = Math.sqrt(t);
        double w = sigma * rootT;
        double logRatio = Math.abs(s - k) <= k * 0.5
                ? Math.log1p((s - k) / k)
                : Math.log(s) - Math.log(k);
        double center = Math.fma(r, t, logRatio) / w;
        double d1 = center + 0.5 * w;
        double d2 = center - 0.5 * w;

        double phiD1 = INV_SQRT_TWO_PI * Math.exp(-0.5 * d1 * d1);
        double nD1 = normalCdf(d1);
        double nD2 = normalCdf(d2);
        double discK = k * Math.exp(-r * t);

        double delta = nD1;
        double gamma = phiD1 / (s * w);
        double vegaAnnual = s * phiD1 * rootT;
        double vegaPerPoint = vegaAnnual * 0.01;
        double thetaAnnual = -(s * phiD1 * sigma / (2.0 * rootT) + r * discK * nD2);
        double thetaPerDay = thetaAnnual / 365.0;

        return new AnalyticalGreeks(delta, gamma, vegaPerPoint, thetaPerDay, vegaAnnual, thetaAnnual);
    }

    private static double normalCdf(double x) {
        double a = Math.abs(x);
        double pdf = INV_SQRT_TWO_PI * Math.exp(-0.5 * a * a);
        if (a < 2.0) {
            double term = a;
            double sum = term;
            for (int n = 3; ; n += 2) {
                term *= a * a / n;
                if (sum + term == sum) {
                    return Math.fma(pdf, Math.copySign(sum, x), 0.5);
                }
                sum += term;
            }
        }
        double fraction = 0.0;
        for (int n = 128; n > 0; n--) {
            fraction = n / (a + fraction);
        }
        double tail = pdf / (a + fraction);
        return x < 0.0 ? tail : 1.0 - tail;
    }
}
