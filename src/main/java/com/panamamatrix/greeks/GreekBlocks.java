package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;

/** Internal eight-row operation on validated, non-aliased columns. */
final class GreekBlocks {
    private GreekBlocks() {
    }

    /**
     * Returns the SIMD lane mask, with bit zero corresponding to offset.
     * An arithmetic failure propagates to the caller, which must discard the batch.
     */
    static int calculate(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] delta, double[] gamma, double[] vegaPerPoint,
            double[] thetaPerDay) {
        int lower = half(spot, strike, rate, volatility, years, offset,
                delta, gamma, vegaPerPoint, thetaPerDay);
        int upper = half(spot, strike, rate, volatility, years, offset + 4,
                delta, gamma, vegaPerPoint, thetaPerDay);
        int mask = lower | (upper << 4);
        if (mask != 0xff) {
            recover(spot, strike, rate, volatility, years, offset, delta, gamma,
                    vegaPerPoint, thetaPerDay, mask);
        }
        return mask;
    }

    static int half(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] delta, double[] gamma, double[] vegaPerPoint,
            double[] thetaPerDay) {
        int mask = GreekFastPath.calculate(spot, strike, rate, volatility, years, offset,
                delta, gamma, vegaPerPoint, thetaPerDay);
        if (mask != 0) {
            return mask;
        }
        return VectorGreeksKernel.calculate(spot, strike, rate, volatility, years, offset,
                delta, gamma, vegaPerPoint, thetaPerDay);
    }

    private static void recover(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] years, int offset, double[] delta, double[] gamma, double[] vegaPerPoint,
            double[] thetaPerDay, int mask) {
        int missing = 0xff ^ mask;
        while (missing != 0) {
            int i = offset + Integer.numberOfTrailingZeros(missing);
            GreeksResult result = ScalarGreeks.calculate(new OptionParameters(
                    spot[i], strike[i], rate[i], volatility[i], years[i]));
            delta[i] = result.delta();
            gamma[i] = result.gamma();
            vegaPerPoint[i] = result.vegaPerPoint();
            thetaPerDay[i] = result.thetaPerDay();
            missing &= missing - 1;
        }
    }
}
