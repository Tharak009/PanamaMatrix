package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;

import static com.panamamatrix.greeks.ScalarGreeks.calculate;
import static java.lang.Double.MAX_VALUE;
import static java.lang.Double.MIN_VALUE;
import static java.lang.Double.NaN;
import static org.junit.jupiter.api.Assertions.*;

class ScalarGreeksTest {
    // Independently rounded from Python Decimal at 900 digits, using the
    // alternating erf series and Machin's formula for pi. See the reference note.
    @Test
    void matchesCanonicalAtTheMoneyCallInReportedUnits() {
        GreeksResult actual = calculate(new OptionParameters(100, 100, .05, .2, 1));
        ordinary(.6368306511756191, actual.delta());
        ordinary(.01876201734584689, actual.gamma());
        ordinary(.37524034691693786, actual.vegaPerPoint());
        ordinary(-.017572678209419716, actual.thetaPerDay());
        ordinary(37.524034691693786, actual.vegaPerPoint() * 100);
        ordinary(-6.414027546438197, actual.thetaPerDay() * 365);
    }

    @Test
    void matchesDeepMoneynessAndLowVolatilityReferences() {
        check(250, 100, .05, .15, 1,
                .9999999999641215, 6.375737795738666e-12, 5.977254183504999e-10, -.01303054007267925);
        check(40, 100, .05, .15, 1,
                5.980836783531007e-9, 5.8475337223433535e-9, 1.4034080933624048e-8, -3.2034658964347207e-10);
        check(98, 100, .02, .005, .25,
                6.015391863179699e-10, 1.5312050947772185e-8, 1.8382117162800507e-9, -8.265115462823321e-12);
    }

    @Test
    void matchesHighVolatilityAndNearExpiryReferences() {
        check(85, 100, .03, 2, 2,
                .9158933614112141, .0006421375794863232, .1855777604715474, -.025990270760241723);
        check(100, 100, .05, .2, 1.0 / 365,
                .5073081488738823, .3810251337488012, .020878089520482257, -.21567217314070689);
        check(100, 100, .05, .2, .0001,
                .5013962951306352, 1.9946991844372424, .003989398368874485, -1.0998433327082204);
    }

    @Test
    void negativeRatesCanMakeElapsedTimeIncreaseValue() {
        check(150, 100, -.05, .2, 1,
                .969763255115092, .002282893623774316, .10273021306984421, .010913354362913434);
        check(100, 100, -.05, .2, 1,
                .4403823076297575, .019723966545394444, .3944793309078889, -.005577660579548002);
    }

    @Test
    void retainsThetaSignWhenDecayAndCarryNearlyCancel() {
        check(100, 100, -.13468192241689525, .2, 1,
                .28318369180462793, .01692319524485879, .3384639048971758, -5.172238215883893e-19);
    }

    @Test
    void handlesBothSidesOfNormalSeriesSwitch() {
        for (double vol : new double[]{Math.nextDown(4.0), 4.0, Math.nextUp(4.0)}) {
            check(100, 100, 0, vol, 1,
                    .9772498680518208, .00013497741628297014, .05399096651318805, -.02958409124010304);
        }
    }

    @Test
    void expiryTakesPrecedenceAndPreservesDefinedFields() {
        check(101, 100, .05, MAX_VALUE, -0.0, 1, 0, 0, -.05 * 100 / 365);
        check(99, 100, -.05, 0, 0, 0, 0, 0, 0);
        check(100, 100, .05, .2, 0, NaN, NaN, 0, NaN);
        check(100, 100, -.05, -0.0, -0.0, NaN, NaN, 0, NaN);
        check(MAX_VALUE, 2, MAX_VALUE, 0, 0, 1, 0, 0, -(MAX_VALUE / 365) * 2);
    }

    @Test
    void deterministicCallUsesDiscountedStrikeAndRightVega() {
        check(100, 100, .05, -0.0, 1, 1, 0, 0, -5 * StrictMath.exp(-.05) / 365);
        check(100, 100, -.05, 0, 1, 0, 0, 0, 0);
        check(100, 100, -0.0, 0, 4, NaN, NaN, .7978845608028654, 0);
        check(Math.nextUp(100.0), 100, 0, 0, 1, 1, 0, 0, 0);
        check(Math.nextDown(100.0), 100, 0, 0, 1, 0, 0, 0, 0);
    }

    @Test
    void roundedDiscountCannotCreateAKink() {
        check(1, 1, 1e-20, 0, 1, 1, 0, 0, -1e-20 / 365);
        check(1, 1, -1e-20, 0, 1, 0, 0, 0, 0);
        double r = -Math.ulp(1.0);
        check(Math.nextUp(1.0), 1, r, 0, 1, 0, 0, 0, 0);
        check(Math.nextUp(1.0), 1, Math.nextUp(r), 0, 1, 1, 0, 0, -r / 365);
        check(1, 1, -MIN_VALUE, 0, MIN_VALUE, 0, 0, 0, 0);
        check(1, 1, -MAX_VALUE, 0, MAX_VALUE, 0, 0, 0, 0);
    }

    @Test
    void resolvesNearStrikeCancellationWithTinyPositiveVolatility() {
        check(Math.nextUp(1.0), 1, -Math.ulp(1.0), 1e-32, 1,
                .006847024455314905, 1.9110445437929158e30, .00019110445437929167, 4.165328329020345e-21);
        check(1, 1, 0, 1e-300, 1,
                .5, 3.9894228040143264e299, .003989422804014327, -5.464962745225105e-304);
        check(1, 1, 0, .2, MIN_VALUE,
                .5, 8.974034642622626e161, 8.867524443018136e-165, -4.917279256231577e157);
    }

    @Test
    void recoversExtremeRatiosAndDiscountFactors() {
        check(1e-300, 1e300, 1381.55, .5, 1,
                .5978896251086804, 7.737428592026336e299, 3.8687142960131676e-303, -1.517700645124805e-300);
        check(1e300, 1e-300, -1381.55, .5, 1,
                .5995225952363304, 7.729263753523289e-301, 3.864631876761645e297, 1.5201445196304305e300);
        check(1e308, 1e-308, -750, 0, 1, 1, 0, 0, 1.080512577011261e18);
        check(1e160, 1e-160, -750, 20, 1,
                1, 2.2458833591417613e-181, 4.491766718283523e138, 7.354407623539585e139);
    }

    @Test
    void avoidsOverflowingVolatilitySquareAndPrematureProductUnderflow() {
        check(1e-150, 1e-150, 0, 1e160, 1e-320,
                .6914614814008625, 3.520677764580849e149, 3.5206385695e-313, -4.822846252850478e166);
        check(1e308, 1e308, 0, 1e-308, 1e-308,
                .5, 3.989422804014327e153, 3.9894228040143265e151, -5.464962745225105e150);
        check(1, 1, 0, 1e-160, 1e308,
                .5000001994711402, 398942.2804013828, 3.989422804013828e151, -5.464964e-318);
    }

    @Test
    void preservesSubnormalTailsAndRecoversDensityBelowDoubleRange() {
        check(1, 1, -38.25, 1, 1,
                3.760960994665e-312, 1.42075766319724e-310, 1.4207576632e-312, 1.89346399226e-313);
        check(1, 1, -38.8, 1, 1,
                3.063e-321, 1.17434e-319, 1.176e-321, 1.6e-322);
        check(1e9, 1e9, 3.87e-14, 1e-15, 1,
                1, 2.408e-320, 2.40803e-319, -1.0602739726026988e-7);
        check(1e-308, 1e-308, 0, 1, 1,
                .6914624612740131, 3.5206532676429953e307, 3.520653267643e-311, -4.8228126954e-312);
    }

    @Test
    void failsExplicitlyForUnrepresentableDefinedResults() {
        fails(1, 1, 0, MIN_VALUE, 1);
        fails(1, 1, 0, 1e308, 1e308);
        fails(1, 1, -40, 1, 1);
        fails(1, 1, 40, 1, 1);
        fails(1e308, 1e308, 0, 1e-160, 1e308);
        fails(1e308, 1e308, 0, 1e155, 1e-310);
        fails(1, 1, 0, 1e-308, 1e308);
        fails(2, 1, MAX_VALUE, 0, MAX_VALUE);
        fails(MAX_VALUE, MAX_VALUE / 2, MAX_VALUE, 0, 0);
        fails(MIN_VALUE, MIN_VALUE, 0, 0, 1);
    }

    @Test
    void respectsRecordValidationAndRejectsNull() {
        assertThrows(NullPointerException.class, () -> calculate(null));
        assertThrows(IllegalArgumentException.class, () -> new OptionParameters(0, 1, 0, .2, 1));
        assertThrows(IllegalArgumentException.class, () -> new OptionParameters(1, -1, 0, .2, 1));
        assertThrows(IllegalArgumentException.class, () -> new OptionParameters(1, 1, 0, -.2, 1));
        assertThrows(IllegalArgumentException.class, () -> new OptionParameters(1, 1, 0, .2, -1));
        for (double invalid : new double[]{NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new OptionParameters(invalid, 1, 0, .2, 1));
            assertThrows(IllegalArgumentException.class, () -> new OptionParameters(1, invalid, 0, .2, 1));
            assertThrows(IllegalArgumentException.class, () -> new OptionParameters(1, 1, invalid, .2, 1));
            assertThrows(IllegalArgumentException.class, () -> new OptionParameters(1, 1, 0, invalid, 1));
            assertThrows(IllegalArgumentException.class, () -> new OptionParameters(1, 1, 0, .2, invalid));
        }
    }

    @Test
    void repeatsExactBitsWithoutChangingInputs() {
        for (OptionParameters p : new OptionParameters[]{
                new OptionParameters(100, 100, .05, .2, 1),
                new OptionParameters(1, 1, -38.25, 1, 1),
                new OptionParameters(1, 1, 0, 0, 1)}) {
            OptionParameters copy = new OptionParameters(p.currentStockPrice(), p.strikePrice(),
                    p.annualRiskFreeRate(), p.annualVolatility(), p.timeToMaturityYears());
            GreeksResult first = calculate(p);
            for (int i = 0; i < 10; i++) {
                GreeksResult next = calculate(p);
                assertArrayEquals(bits(first), bits(next));
                assertEquals(copy, p);
            }
        }
    }

    private static long[] bits(GreeksResult value) {
        return new long[]{Double.doubleToRawLongBits(value.delta()), Double.doubleToRawLongBits(value.gamma()),
                Double.doubleToRawLongBits(value.vegaPerPoint()), Double.doubleToRawLongBits(value.thetaPerDay())};
    }

    private static void fails(double s, double k, double r, double vol, double t) {
        OptionParameters input = new OptionParameters(s, k, r, vol, t);
        assertThrows(ArithmeticException.class, () -> calculate(input));
    }

    private static void ordinary(double expected, double actual) {
        assertEquals(expected, actual, 1e-12 + 1e-11 * Math.abs(expected));
    }

    private static void check(double s, double k, double r, double vol, double t,
            double delta, double gamma, double vega, double theta) {
        GreeksResult actual = calculate(new OptionParameters(s, k, r, vol, t));
        precise("delta", delta, actual.delta());
        precise("gamma", gamma, actual.gamma());
        precise("vega", vega, actual.vegaPerPoint());
        precise("theta", theta, actual.thetaPerDay());
    }

    private static void precise(String field, double expected, double actual) {
        if (Double.isNaN(expected) || Math.abs(expected) < Double.MIN_NORMAL) {
            assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual), field);
        } else {
            assertEquals(expected, actual, 1e-11 * Math.abs(expected), field);
        }
    }
}
