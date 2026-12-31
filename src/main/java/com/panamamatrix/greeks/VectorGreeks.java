package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

import java.util.Objects;

/** Black-Scholes sensitivities for dividend-free European calls. */
public final class VectorGreeks {
    private static final VectorSpecies<Double> DOUBLES = DoubleVector.SPECIES_256;
    private static final VectorSpecies<Long> LONGS = LongVector.SPECIES_256;
    private static final VectorSpecies<Float> F128 = FloatVector.SPECIES_128;
    private static final DoubleVector ZERO = DoubleVector.zero(DOUBLES);
    private static final DoubleVector MAX = DoubleVector.broadcast(DOUBLES, Double.MAX_VALUE);
    private static final LongVector L_ONE = LongVector.broadcast(LONGS, 1L);
    private static final LongVector L_MAX = LongVector.broadcast(LONGS, Double.doubleToRawLongBits(Double.MAX_VALUE));
    private static final LongVector L_ABS = LongVector.broadcast(LONGS, 0x7fff_ffff_ffff_ffffL);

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
        VectorGreeksFloat8.Scratch sc = VectorGreeksFloat8.scratch();
        boolean preloaded = length <= VectorGreeksFloat8.PRELOAD_CAP;
        if (preloaded) {
            validateAndPreload(spot, strike, rate, volatility, maturityYears, length,
                    delta, gamma, vegaPerPoint, thetaPerDay, sc);
        } else {
            validate(spot, strike, rate, volatility, maturityYears, length,
                    delta, gamma, vegaPerPoint, thetaPerDay);
        }

        VectorGreeksKernel.Scratch ksc = null;
        int packCount = 0;
        int simdRows = 0;
        int aligned = length & ~7;
        int i = 0;
        while (i < aligned) {
            int chunkLen = Math.min(VectorGreeksFloat8.CHUNK, aligned - i);
            int groupMask = preloaded
                    ? VectorGreeksFloat8.calculatePreloadedChunk(i, chunkLen,
                            delta, gamma, vegaPerPoint, thetaPerDay, sc)
                    : VectorGreeksFloat8.calculateMaskedChunk(spot, strike, rate, volatility,
                            maturityYears, i, chunkLen, delta, gamma, vegaPerPoint, thetaPerDay, sc);
            int fullMask = (1 << (chunkLen >>> 3)) - 1;
            if (groupMask == fullMask) {
                simdRows += chunkLen;
                i += chunkLen;
                continue;
            }
            simdRows += Integer.bitCount(groupMask) << 3;
            int dirty = fullMask ^ groupMask;
            while (dirty != 0) {
                int g = Integer.numberOfTrailingZeros(dirty);
                dirty &= dirty - 1;
                int written = sc.laneMasks[g];
                simdRows += Integer.bitCount(written);
                int row = i + (g << 3);
                int missing = 0xff ^ written;
                while (missing != 0) {
                    int j = row + Integer.numberOfTrailingZeros(missing);
                    missing &= missing - 1;
                    double tVal = maturityYears[j];
                    double vVal = volatility[j];
                    if (tVal == 0.0 || vVal == 0.0) {
                        GreekRecovery.calculateInto(spot[j], strike[j], rate[j], vVal, tVal,
                                delta, gamma, vegaPerPoint, thetaPerDay, j);
                        continue;
                    }
                    if (ksc == null) {
                        ksc = VectorGreeksKernel.scratch();
                    }
                    ksc.packIdx[packCount] = j;
                    ksc.packS[packCount] = spot[j];
                    ksc.packK[packCount] = strike[j];
                    ksc.packR[packCount] = rate[j];
                    ksc.packV[packCount] = vVal;
                    ksc.packT[packCount] = tVal;
                    if (++packCount == 4) {
                        simdRows += VectorGreeksKernel.flushPacked(4, delta, gamma, vegaPerPoint, thetaPerDay, ksc);
                        packCount = 0;
                    }
                }
            }
            i += chunkLen;
        }
        if (packCount != 0) {
            simdRows += VectorGreeksKernel.flushPacked(packCount, delta, gamma, vegaPerPoint, thetaPerDay, ksc);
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
        checkHeader(spot, strike, rate, volatility, maturityYears, length,
                delta, gamma, vegaPerPoint, thetaPerDay);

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

    private static void validateAndPreload(double[] spot, double[] strike, double[] rate,
            double[] volatility, double[] maturityYears, int length, double[] delta,
            double[] gamma, double[] vegaPerPoint, double[] thetaPerDay,
            VectorGreeksFloat8.Scratch sc) {
        checkHeader(spot, strike, rate, volatility, maturityYears, length,
                delta, gamma, vegaPerPoint, thetaPerDay);
        LongVector acc = LongVector.zero(LONGS);
        int i = 0;
        for (; i <= length - 8; i += 8) {
            DoubleVector s0 = DoubleVector.fromArray(DOUBLES, spot, i);
            DoubleVector s1 = DoubleVector.fromArray(DOUBLES, spot, i + 4);
            DoubleVector k0 = DoubleVector.fromArray(DOUBLES, strike, i);
            DoubleVector k1 = DoubleVector.fromArray(DOUBLES, strike, i + 4);
            DoubleVector r0 = DoubleVector.fromArray(DOUBLES, rate, i);
            DoubleVector r1 = DoubleVector.fromArray(DOUBLES, rate, i + 4);
            DoubleVector v0 = DoubleVector.fromArray(DOUBLES, volatility, i);
            DoubleVector v1 = DoubleVector.fromArray(DOUBLES, volatility, i + 4);
            DoubleVector t0 = DoubleVector.fromArray(DOUBLES, maturityYears, i);
            DoubleVector t1 = DoubleVector.fromArray(DOUBLES, maturityYears, i + 4);
            // Exact 64-bit IEEE-754 bit-OR range check (handles NaN, +-Inf, -0.0, MIN_VALUE, MAX_VALUE).
            LongVector bs0 = s0.reinterpretAsLongs(), bs1 = s1.reinterpretAsLongs();
            LongVector bk0 = k0.reinterpretAsLongs(), bk1 = k1.reinterpretAsLongs();
            LongVector br0 = r0.reinterpretAsLongs(), br1 = r1.reinterpretAsLongs();
            LongVector bv0 = v0.add(ZERO).reinterpretAsLongs(), bv1 = v1.add(ZERO).reinterpretAsLongs();
            LongVector bt0 = t0.add(ZERO).reinterpretAsLongs(), bt1 = t1.add(ZERO).reinterpretAsLongs();
            LongVector bad0 = bs0.or(bs0.sub(L_ONE)).or(L_MAX.sub(bs0))
                    .or(bk0.or(bk0.sub(L_ONE)).or(L_MAX.sub(bk0)))
                    .or(L_MAX.sub(br0.and(L_ABS)))
                    .or(bv0.or(L_MAX.sub(bv0)))
                    .or(bt0.or(L_MAX.sub(bt0)));
            LongVector bad1 = bs1.or(bs1.sub(L_ONE)).or(L_MAX.sub(bs1))
                    .or(bk1.or(bk1.sub(L_ONE)).or(L_MAX.sub(bk1)))
                    .or(L_MAX.sub(br1.and(L_ABS)))
                    .or(bv1.or(L_MAX.sub(bv1)))
                    .or(bt1.or(L_MAX.sub(bt1)));
            acc = acc.or(bad0.or(bad1));
            ((FloatVector) s0.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.ps, i);
            ((FloatVector) s1.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.ps, i + 4);
            ((FloatVector) k0.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pk, i);
            ((FloatVector) k1.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pk, i + 4);
            ((FloatVector) s0.sub(k0).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pdiff, i);
            ((FloatVector) s1.sub(k1).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pdiff, i + 4);
            ((FloatVector) s0.add(k0).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.psum, i);
            ((FloatVector) s1.add(k1).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.psum, i + 4);
            ((FloatVector) r0.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pr, i);
            ((FloatVector) r1.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pr, i + 4);
            ((FloatVector) v0.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pv, i);
            ((FloatVector) v1.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pv, i + 4);
            ((FloatVector) t0.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pt, i);
            ((FloatVector) t1.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pt, i + 4);
        }
        if ((acc.reduceLanes(VectorOperators.OR) & Long.MIN_VALUE) != 0L) {
            validateScalar(spot, strike, rate, volatility, maturityYears, 0, i);
        }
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
            ((FloatVector) s.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.ps, i);
            ((FloatVector) k.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pk, i);
            ((FloatVector) s.sub(k).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pdiff, i);
            ((FloatVector) s.add(k).convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.psum, i);
            ((FloatVector) r.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pr, i);
            ((FloatVector) v.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pv, i);
            ((FloatVector) t.convertShape(VectorOperators.D2F, F128, 0)).intoArray(sc.pt, i);
        }
        if (i < length) {
            validateScalar(spot, strike, rate, volatility, maturityYears, i, length);
        }
    }

    private static void checkHeader(double[] spot, double[] strike, double[] rate,
            double[] volatility, double[] maturityYears, int length, double[] delta,
            double[] gamma, double[] vegaPerPoint, double[] thetaPerDay) {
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
