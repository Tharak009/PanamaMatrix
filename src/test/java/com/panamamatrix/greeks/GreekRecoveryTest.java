package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GreekRecoveryTest {
    @Test
    void keepsTheSignAcrossAdjacentRatesAtThetaCancellation() {
        double r = -.13468192241689525;
        double[] rates = {Math.nextDown(r), r, Math.nextUp(r)};
        double[] theta = {6.558628089608019e-19, -5.172238215883893e-19, -1.6903104521375808e-18};
        for (int i = 0; i < rates.length; i++) {
            var p = new OptionParameters(100, 100, rates[i], .2, 1);
            var result = GreekRecovery.calculate(p);
            assertEquals(Math.signum(theta[i]), Math.signum(result.thetaPerDay()));
            assertEquals(theta[i], result.thetaPerDay(), Math.abs(theta[i]) * 1e-12);
        }
    }

    @Test
    void preservesUncertainBoundariesAndUnrepresentableResults() {
        var kink = new OptionParameters(100, 100, -0.0, -0.0, 1);
        assertEquals(ScalarGreeks.calculate(kink), GreekRecovery.calculate(kink));
        var extreme = new OptionParameters(1, 1, -38.25, 1, 1);
        assertEquals(ScalarGreeks.calculate(extreme), GreekRecovery.calculate(extreme));
        assertThrows(ArithmeticException.class, () -> GreekRecovery.calculate(
                new OptionParameters(1, 1, 0, Double.MIN_VALUE, 1)));
        assertThrows(ArithmeticException.class, () -> GreekRecovery.calculate(
                new OptionParameters(1, 1, 800, 0, 1)));
    }

    @Test
    void recoversExtremeMoneynessAndNearExpiryAgainstTheReference() {
        for (var p : new OptionParameters[]{
                new OptionParameters(35, 100, .03, .2, 1),
                new OptionParameters(54, 100, -.03, .12, .5),
                new OptionParameters(Math.nextUp(100.), 100, .03, .2, 1e-12),
                new OptionParameters(100, 100, -.05, 0, 1),
                new OptionParameters(105, 100, .05, 0, 1)}) {
            var ref = ScalarGreeks.calculate(p);
            var actual = GreekRecovery.calculate(p);
            double[] expected = {ref.delta(), ref.gamma(), ref.vegaPerPoint(), ref.thetaPerDay()};
            double[] output = {actual.delta(), actual.gamma(), actual.vegaPerPoint(), actual.thetaPerDay()};
            for (int j = 0; j < 4; j++) {
                assertEquals(Math.signum(expected[j]), Math.signum(output[j]));
                assertEquals(expected[j], output[j], Math.abs(expected[j]) * 1e-10);
            }
        }
    }
}
