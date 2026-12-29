package com.panamamatrix.greeks;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/** Internal primitives for screened lanes. All normal arguments must be finite and in [-6, 6]. */
final class VectorNormal {
    static final VectorSpecies<Float> FLOATS = FloatVector.SPECIES_256;
    static final VectorSpecies<Double> DOUBLES = DoubleVector.SPECIES_256;
    private static final double PDF_ZERO = 0.39894228040143267794;
    // Coefficients of M(3 + 3y), in ascending powers of y. Hoisted splats
    // keep the polynomial small enough for C2 to inline.
    private static final DoubleVector M0 = DoubleVector.broadcast(DOUBLES, 0.304590298710123);
    private static final DoubleVector M1 = DoubleVector.broadcast(DOUBLES, -0.25868731160907854);
    private static final DoubleVector M2 = DoubleVector.broadcast(DOUBLES, 0.20656344194848375);
    private static final DoubleVector M3 = DoubleVector.broadcast(DOUBLES, -0.15637160896069582);
    private static final DoubleVector M4 = DoubleVector.broadcast(DOUBLES, 0.11293162455130794);
    private static final DoubleVector M5 = DoubleVector.broadcast(DOUBLES, -0.07819197265250218);
    private static final DoubleVector M6 = DoubleVector.broadcast(DOUBLES, 0.052109470995079066);
    private static final DoubleVector M7 = DoubleVector.broadcast(DOUBLES, -0.03353463362471443);
    private static final DoubleVector M8 = DoubleVector.broadcast(DOUBLES, 0.020896766459760248);
    private static final DoubleVector M9 = DoubleVector.broadcast(DOUBLES, -0.012637969254041637);
    private static final DoubleVector M10 = DoubleVector.broadcast(DOUBLES, 0.007432435401127418);
    private static final DoubleVector M11 = DoubleVector.broadcast(DOUBLES, -0.004258499114368111);
    private static final DoubleVector M12 = DoubleVector.broadcast(DOUBLES, 0.0023824610682402596);
    private static final DoubleVector M13 = DoubleVector.broadcast(DOUBLES, -0.001300937272824362);
    private static final DoubleVector M14 = DoubleVector.broadcast(DOUBLES, 0.000689645497573312);
    private static final DoubleVector M15 = DoubleVector.broadcast(DOUBLES, -0.00036129412133468895);
    private static final DoubleVector M16 = DoubleVector.broadcast(DOUBLES, 0.0001954762263011563);
    private static final DoubleVector M17 = DoubleVector.broadcast(DOUBLES, -0.0000975537426541603);
    private static final DoubleVector M18 = DoubleVector.broadcast(DOUBLES, 0.00003474748102891586);
    private static final DoubleVector M19 = DoubleVector.broadcast(DOUBLES, -0.00001764027906817894);
    private static final DoubleVector M20 = DoubleVector.broadcast(DOUBLES, 0.00002036994127300241);
    private static final DoubleVector M21 = DoubleVector.broadcast(DOUBLES, -0.000009073013914924325);
    private static final DoubleVector M22 = DoubleVector.broadcast(DOUBLES, -0.0000026757988111528745);
    private static final DoubleVector M23 = DoubleVector.broadcast(DOUBLES, 0.000001039283623765162);
    private static final DoubleVector M24 = DoubleVector.broadcast(DOUBLES, 0.0000018366246969376432);
    private static final DoubleVector M25 = DoubleVector.broadcast(DOUBLES, -7.838477431213974e-7);

    private VectorNormal() {
    }

    static VectorMask<Float> supported(FloatVector x) {
        return x.abs().compare(VectorOperators.LE, 6f);
    }

    // Widen before the square and CDF evaluation. A rounded float density
    // reused in the central difference can reverse adjacent probabilities.
    static DoubleVector widen(FloatVector x, int part) {
        return (DoubleVector) x.convertShape(VectorOperators.F2D, DOUBLES, part);
    }

    static VectorMask<Double> supported(DoubleVector x) {
        return x.abs().compare(VectorOperators.LE, 6.0);
    }

    static VectorMask<Float> expSupported(FloatVector x) {
        return x.abs().compare(VectorOperators.LE, 32f);
    }

    static DoubleVector density(DoubleVector x) {
        return expDouble(x.mul(-0.5).mul(x)).mul(PDF_ZERO);
    }

    // For finite inputs in [-32, 32], reduce by a split ln(2) and scale
    // an eighth-degree Taylor polynomial by a normal power of two.
    static FloatVector exp(FloatVector x) {
        FloatVector half = x.reinterpretAsInts().and(Integer.MIN_VALUE)
                .or(0x3f000000).reinterpretAsFloats();
        IntVector power = (IntVector) x.fma(FloatVector.broadcast(FLOATS, 1.4426950408889634f), half)
                .convert(VectorOperators.F2I, 0);
        FloatVector n = (FloatVector) power.convert(VectorOperators.I2F, 0);
        FloatVector r = n.fma(FloatVector.broadcast(FLOATS, -0x1.62e4p-1f), x);
        r = n.fma(FloatVector.broadcast(FLOATS, -1.428606765330187e-6f), r);
        FloatVector p = FloatVector.broadcast(FLOATS, 1f / 40320);
        p = p.fma(r, FloatVector.broadcast(FLOATS, 1f / 5040))
                .fma(r, FloatVector.broadcast(FLOATS, 1f / 720))
                .fma(r, FloatVector.broadcast(FLOATS, 1f / 120))
                .fma(r, FloatVector.broadcast(FLOATS, 1f / 24))
                .fma(r, FloatVector.broadcast(FLOATS, 1f / 6))
                .fma(r, FloatVector.broadcast(FLOATS, 0.5f))
                .fma(r, FloatVector.broadcast(FLOATS, 1f))
                .fma(r, FloatVector.broadcast(FLOATS, 1f));
        return p.mul(power.add(127).lanewise(VectorOperators.LSHL, 23).reinterpretAsFloats());
    }

    // The density exponent lies in [-18, 0]. Split ln(2) for range reduction
    // and use the degree-12 Taylor polynomial on the reduced interval.
    static DoubleVector expDouble(DoubleVector x) {
        // A 1.5 * 2^52 bias rounds to a whole number in this small exponent range.
        // The biased bits supply the scale without a scalar double-to-long cast.
        DoubleVector bias = DoubleVector.broadcast(DOUBLES, 0x1.8p52);
        DoubleVector biased = x.fma(DoubleVector.broadcast(DOUBLES, 1.4426950408889634), bias);
        DoubleVector n = biased.sub(bias);
        DoubleVector r = n.fma(DoubleVector.broadcast(DOUBLES, -0x1.62e42fee00000p-1), x);
        r = n.fma(DoubleVector.broadcast(DOUBLES, -1.9082149292705877e-10), r);
        DoubleVector scale = biased.reinterpretAsLongs().add(1023)
                .lanewise(VectorOperators.LSHL, 52).reinterpretAsDoubles();
        return exponentialPolynomial(r).mul(scale);
    }

    // N(-a) = phi(a) M(a), where M is the normal Mills ratio.
    // Interpolate M on [0, 6] at 26 Chebyshev-Lobatto nodes in y = (a-3)/3.
    // The coefficient generator uses 120-digit arithmetic. Use the
    // small probability directly for negative arguments, including the tail.
    static DoubleVector cdf(DoubleVector x, DoubleVector pdf) {
        DoubleVector y = x.abs().sub(3.0).mul(1.0 / 3);
        DoubleVector tail = pdf.mul(mills(y));
        return tail.blend(tail.neg().add(1.0), x.compare(VectorOperators.GE, 0.0));
    }

    private static DoubleVector exponentialPolynomial(DoubleVector x) {
        return DoubleVector.broadcast(DOUBLES, 2.08767569878681e-9)
                .fma(x, DoubleVector.broadcast(DOUBLES, 2.505210838544172e-8))
                .fma(x, DoubleVector.broadcast(DOUBLES, 2.755731922398589e-7))
                .fma(x, DoubleVector.broadcast(DOUBLES, 0.0000027557319223985893))
                .fma(x, DoubleVector.broadcast(DOUBLES, 0.0000248015873015873))
                .fma(x, DoubleVector.broadcast(DOUBLES, 0.0001984126984126984))
                .fma(x, DoubleVector.broadcast(DOUBLES, 0.001388888888888889))
                .fma(x, DoubleVector.broadcast(DOUBLES, 0.008333333333333333))
                .fma(x, DoubleVector.broadcast(DOUBLES, 0.041666666666666664))
                .fma(x, DoubleVector.broadcast(DOUBLES, 0.16666666666666666))
                .fma(x, DoubleVector.broadcast(DOUBLES, 0.5))
                .fma(x, DoubleVector.broadcast(DOUBLES, 1))
                .fma(x, DoubleVector.broadcast(DOUBLES, 1));
    }

    // Two independent Horner chains shorten the dependency path.
    private static DoubleVector mills(DoubleVector x) {
        DoubleVector square = x.mul(x);
        DoubleVector even = M24;
        DoubleVector odd = M25;
        even = even.fma(square, M22);
        odd = odd.fma(square, M23);
        even = even.fma(square, M20);
        odd = odd.fma(square, M21);
        even = even.fma(square, M18);
        odd = odd.fma(square, M19);
        even = even.fma(square, M16);
        odd = odd.fma(square, M17);
        even = even.fma(square, M14);
        odd = odd.fma(square, M15);
        even = even.fma(square, M12);
        odd = odd.fma(square, M13);
        even = even.fma(square, M10);
        odd = odd.fma(square, M11);
        even = even.fma(square, M8);
        odd = odd.fma(square, M9);
        even = even.fma(square, M6);
        odd = odd.fma(square, M7);
        even = even.fma(square, M4);
        odd = odd.fma(square, M5);
        even = even.fma(square, M2);
        odd = odd.fma(square, M3);
        even = even.fma(square, M0);
        odd = odd.fma(square, M1);
        return odd.fma(x, even);
    }

    // DLMF 4.6.4. Only positive finite inputs with a normal, finite sum
    // and |(spot - strike) / (spot + strike)| <= 1/8 are eligible.
    static VectorMask<Double> logSupported(DoubleVector spot, DoubleVector strike) {
        DoubleVector sum = spot.add(strike);
        return spot.compare(VectorOperators.GT, 0.0).and(strike.compare(VectorOperators.GT, 0.0))
                .and(sum.test(VectorOperators.IS_FINITE))
                .and(sum.compare(VectorOperators.GE, Double.MIN_NORMAL))
                .and(spot.sub(strike).abs().compare(VectorOperators.LE, sum.mul(0.125)));
    }

    static DoubleVector logRatio(DoubleVector spot, DoubleVector strike) {
        DoubleVector z = spot.sub(strike).div(spot.add(strike));
        DoubleVector square = z.mul(z);
        DoubleVector p = DoubleVector.broadcast(DOUBLES, 1.0 / 13);
        p = p.fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 11));
        p = p.fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 9));
        p = p.fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 7));
        p = p.fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 5));
        p = p.fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 3));
        p = p.fma(square, DoubleVector.broadcast(DOUBLES, 1.0 / 1));
        return z.mul(2).mul(p);
    }
}
