package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

import java.util.Objects;

/** Black-Scholes sensitivities for dividend-free European calls. */
public final class VectorGreeks {
    private static final VectorSpecies<Double> DOUBLES = DoubleVector.SPECIES_256;
    private static final DoubleVector ZERO = DoubleVector.zero(DOUBLES);
    private static final DoubleVector MAX = DoubleVector.broadcast(DOUBLES, Double.MAX_VALUE);

    private VectorGreeks() {
    }

    /**
     * Calculates the four sensitivities in {@link GreeksResult} units for the first
     * {@code length} rows. Input columns may share storage. Each output must have
     * distinct storage. Callers must keep the arrays stable throughout the call.
     *
     * @return number of rows evaluated by SIMD, excluding scalar recovery and tails
     * @throws NullPointerException if any column is null
     * @throws IllegalArgumentException for invalid lengths, aliases or active inputs;
     *         validation completes before any output is written
     * @throws ArithmeticException if a result cannot be represented reliably;
     *         discard all outputs from the failed batch
     */
    public static int calculateBatch(double[] spot, double[] strike, double[] rate,
            double[] volatility, double[] maturityYears, int length, double[] delta,
            double[] gamma, double[] vegaPerPoint, double[] thetaPerDay) {
        validate(spot, strike, rate, volatility, maturityYears, length,
                delta, gamma, vegaPerPoint, thetaPerDay);

        VectorGreeksFloat8.Scratch sc = VectorGreeksFloat8.scratch();
        int simdRows = 0;
        int aligned = length & ~7;
        int i = 0;
        while (i < aligned) {
            int chunkLen = Math.min(VectorGreeksFloat8.CHUNK, aligned - i);
            int groupMask = VectorGreeksFloat8.calculateMaskedChunk(spot, strike, rate, volatility,
                    maturityYears, i, chunkLen, delta, gamma, vegaPerPoint, thetaPerDay, sc);
            int fullMask = (1 << (chunkLen >>> 3)) - 1;
            if (groupMask == fullMask) {
                simdRows += chunkLen;
                i += chunkLen;
                continue;
            }
            for (int off = 0, g = 0; off < chunkLen; off += 8, g++) {
                int written = sc.laneMasks[g];
                if (written == 0xff) {
                    simdRows += 8;
                    continue;
                }
                int row = i + off;
                int mask = written;
                if ((written & 0x0f) == 0) {
                    mask |= VectorGreeksKernel.calculate(spot, strike, rate, volatility, maturityYears,
                            row, delta, gamma, vegaPerPoint, thetaPerDay);
                }
                if ((written & 0xf0) == 0) {
                    mask |= VectorGreeksKernel.calculate(spot, strike, rate, volatility, maturityYears,
                            row + 4, delta, gamma, vegaPerPoint, thetaPerDay) << 4;
                }
                int missing = 0xff ^ mask;
                while (missing != 0) {
                    int j = row + Integer.numberOfTrailingZeros(missing);
                    GreeksResult result = GreekRecovery.calculate(new OptionParameters(
                            spot[j], strike[j], rate[j], volatility[j], maturityYears[j]));
                    delta[j] = result.delta();
                    gamma[j] = result.gamma();
                    vegaPerPoint[j] = result.vegaPerPoint();
                    thetaPerDay[j] = result.thetaPerDay();
                    missing &= missing - 1;
                }
                simdRows += Integer.bitCount(mask);
            }
            i += chunkLen;
        }
        for (; i < length; i++) {
            GreeksResult result = ScalarGreeks.calculate(new OptionParameters(
                    spot[i], strike[i], rate[i], volatility[i], maturityYears[i]));
            delta[i] = result.delta();
            gamma[i] = result.gamma();
            vegaPerPoint[i] = result.vegaPerPoint();
            thetaPerDay[i] = result.thetaPerDay();
        }
        return simdRows;
    }

    static void validate(double[] spot, double[] strike, double[] rate, double[] volatility,
            double[] maturityYears, int length, double[] delta, double[] gamma,
            double[] vegaPerPoint, double[] thetaPerDay) {
        Objects.requireNonNull(spot, "spot");
        Objects.requireNonNull(strike, "strike");
        Objects.requireNonNull(rate, "rate");
        Objects.requireNonNull(volatility, "volatility");
        Objects.requireNonNull(maturityYears, "maturityYears");
        Objects.requireNonNull(delta, "delta");
        Objects.requireNonNull(gamma, "gamma");
        Objects.requireNonNull(vegaPerPoint, "vegaPerPoint");
        Objects.requireNonNull(thetaPerDay, "thetaPerDay");

        if (length < 0 || length > spot.length || length > strike.length || length > rate.length
                || length > volatility.length || length > maturityYears.length
                || length > delta.length || length > gamma.length
                || length > vegaPerPoint.length || length > thetaPerDay.length) {
            throw new IllegalArgumentException("Invalid active length or insufficient column capacity");
        }
        if (delta == gamma || delta == vegaPerPoint || delta == thetaPerDay
                || gamma == vegaPerPoint || gamma == thetaPerDay || vegaPerPoint == thetaPerDay
                || aliasesInput(delta, spot, strike, rate, volatility, maturityYears)
                || aliasesInput(gamma, spot, strike, rate, volatility, maturityYears)
                || aliasesInput(vegaPerPoint, spot, strike, rate, volatility, maturityYears)
                || aliasesInput(thetaPerDay, spot, strike, rate, volatility, maturityYears)) {
            throw new IllegalArgumentException("Output columns must have distinct storage");
        }

        int i = 0;
        for (; i <= length - 4; i += 4) {
            DoubleVector s = DoubleVector.fromArray(DOUBLES, spot, i);
            DoubleVector k = DoubleVector.fromArray(DOUBLES, strike, i);
            DoubleVector r = DoubleVector.fromArray(DOUBLES, rate, i);
            DoubleVector v = DoubleVector.fromArray(DOUBLES, volatility, i);
            DoubleVector t = DoubleVector.fromArray(DOUBLES, maturityYears, i);
            VectorMask<Double> ok = s.compare(VectorOperators.GT, ZERO).and(s.compare(VectorOperators.LE, MAX))
                    .and(k.compare(VectorOperators.GT, ZERO)).and(k.compare(VectorOperators.LE, MAX))
                    .and(r.abs().compare(VectorOperators.LE, MAX))
                    .and(v.compare(VectorOperators.GE, ZERO)).and(v.compare(VectorOperators.LE, MAX))
                    .and(t.compare(VectorOperators.GE, ZERO)).and(t.compare(VectorOperators.LE, MAX));
            if (!ok.allTrue()) {
                validateScalar(spot, strike, rate, volatility, maturityYears, i, i + 4);
            }
        }
        if (i < length) {
            validateScalar(spot, strike, rate, volatility, maturityYears, i, length);
        }
    }

    private static void validateScalar(double[] spot, double[] strike, double[] rate,
            double[] volatility, double[] maturityYears, int from, int to) {
        for (int i = from; i < to; i++) {
            if (!Double.isFinite(spot[i]) || spot[i] <= 0 || !Double.isFinite(strike[i])
                    || strike[i] <= 0 || !Double.isFinite(rate[i])
                    || !Double.isFinite(volatility[i]) || volatility[i] < 0
                    || !Double.isFinite(maturityYears[i]) || maturityYears[i] < 0) {
                throw new IllegalArgumentException("Invalid option parameters at row " + i);
            }
        }
    }

    private static boolean aliasesInput(double[] output, double[] spot, double[] strike,
            double[] rate, double[] volatility, double[] maturityYears) {
        return output == spot || output == strike || output == rate
                || output == volatility || output == maturityYears;
    }
}
