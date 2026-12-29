package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class GreekTailRegressionTest {
    @Test
    void screensBothRatesUsingTheSecondStandardizedArgument() {
        double[] spot = new double[8], strike = new double[8], rate = new double[8];
        double[] volatility = new double[8], years = new double[8];
        Arrays.fill(spot, 100);
        Arrays.fill(strike, 100);
        Arrays.fill(rate, .05);
        Arrays.fill(volatility, .2);
        Arrays.fill(years, 1);
        spot[0] = spot[1] = 40;
        volatility[0] = volatility[1] = .15;
        rate[0] = .025;
        double[][] result = new double[4][8];
        assertEquals(7, VectorGreeks.calculateBatch(spot, strike, rate, volatility, years, 8,
                result[0], result[1], result[2], result[3]));

        // Independent 160-digit analytical references rounded to binary64.
        double[][] expected = {
                {2.219580015037877e-9, 2.2301878952906257e-9, 5.352450948697502e-9, -1.1591879688774644e-10},
                {5.980836783531007e-9, 5.8475337223433535e-9, 1.4034080933624048e-8, -3.2034658964347207e-10}
        };
        for (int i = 0; i < 2; i++) {
            for (int j = 0; j < 4; j++) {
                assertEquals(expected[i][j], result[j][i], Math.abs(expected[i][j]) * 1e-10);
            }
        }
        var scalar = ScalarGreeks.calculate(new OptionParameters(40, 100, .025, .15, 1));
        assertArrayEquals(new double[]{scalar.delta(), scalar.gamma(), scalar.vegaPerPoint(), scalar.thetaPerDay()},
                new double[]{result[0][0], result[1][0], result[2][0], result[3][0]});
    }
}
