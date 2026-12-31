package com.panamamatrix.greeks;

import com.panamamatrix.OptionParameters;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/** Recovery for a screened, normal-range subset. The original reference owns all uncertain rows. */
final class GreekRecovery {
    private static final double PDF_ZERO = 0.3989422804014327;

    private GreekRecovery() {
    }

    static GreeksResult calculate(OptionParameters p) {
        double[] d = new double[1], g = new double[1], vg = new double[1], th = new double[1];
        calculateInto(p.currentStockPrice(), p.strikePrice(), p.annualRiskFreeRate(),
                p.annualVolatility(), p.timeToMaturityYears(), d, g, vg, th, 0);
        return new GreeksResult(d[0], g[0], vg[0], th[0]);
    }

    static void calculateInto(double s, double k, double r, double v, double t,
            double[] deltaOut, double[] gammaOut, double[] vegaOut, double[] thetaOut, int idx) {
        if (t == 0.0) {
            if (s < k) { deltaOut[idx] = 0; gammaOut[idx] = 0; vegaOut[idx] = 0; thetaOut[idx] = 0; return; }
            if (s == k) { deltaOut[idx] = Double.NaN; gammaOut[idx] = Double.NaN; vegaOut[idx] = 0; thetaOut[idx] = Double.NaN; return; }
            if (r == 0.0) { deltaOut[idx] = 1; gammaOut[idx] = 0; vegaOut[idx] = 0; thetaOut[idx] = 0; return; }
            double prod = -r * k;
            double theta = prod / 365.0;
            deltaOut[idx] = 1; gammaOut[idx] = 0; vegaOut[idx] = 0;
            thetaOut[idx] = (Double.isFinite(prod) && Math.abs(prod) >= Double.MIN_NORMAL
                    && Double.isFinite(theta) && Math.abs(theta) >= Double.MIN_NORMAL)
                    ? theta : GreekPrecision.expiryTheta(r, k);
            return;
        }
        if (t > 0 && v == 0 && r != 0 && s >= 1e-20 && s <= 1e20 && k >= 1e-20
                && k <= 1e20 && Math.abs(r) >= 1e-20 && Math.abs(r) <= 1 && t <= 100
                && Math.abs(r * t) <= 18) {
            double log = Math.log(s / k);
            double m = Math.fma(r, t, log);
            double margin = 16 * (Math.ulp(log) + Math.ulp(1.0) + Math.ulp(m));
            if (m < -margin) { deltaOut[idx] = 0; gammaOut[idx] = 0; vegaOut[idx] = 0; thetaOut[idx] = 0; return; }
            if (m > margin) { deltaOut[idx] = 1; gammaOut[idx] = 0; vegaOut[idx] = 0; thetaOut[idx] = -r * k * Math.exp(-r * t) / 365; return; }
        }
        if (!(s >= 1e-20 && s <= 1e20 && k >= 1e-20 && k <= 1e20
                && (r == 0 || Math.abs(r) >= 1e-20) && Math.abs(r) <= 1
                && v >= 1e-10 && v <= 10 && t >= 1e-14 && t <= 100)) {
            writeRef(s, k, r, v, t, deltaOut, gammaOut, vegaOut, thetaOut, idx);
            return;
        }
        double root = Math.sqrt(t);
        double w = v * root;
        double diff = s - k;
        // Sterbenz gives an exact subtraction here. Farther out the relative
        // quotient error contributes an absolute log error of at most 2u.
        boolean near = Math.abs(diff) <= k * .5;
        double log = near ? fastLog1p(diff / k) : Math.log(s / k);
        double m = Math.fma(r, t, log);
        double center = m / w;
        double d1 = Math.fma(w, .5, center), d2 = Math.fma(w, -.5, center);
        double bound = (8 * Math.ulp(log) + (near ? 0 : 4 * Math.ulp(1.0))
                + Math.ulp(m)) / w + 16 * Math.ulp(Math.max(1, Math.abs(center) + w));
        if (!(Math.abs(d1) <= 30 && Math.abs(d2) <= 30 && Math.abs(r * t) <= 18
                && bound <= 1e-10)) {
            writeRef(s, k, r, v, t, deltaOut, gammaOut, vegaOut, thetaOut, idx);
            return;
        }
        // Preserve bit-exact Day 2 parity for the non-near deep-tail regression path
        // without paying ScalarGreeks's fixed 128-step continued fraction or allocation.
        if (Math.max(Math.abs(d1), Math.abs(d2)) <= 8 && !near && r >= 0) {
            double ls = StrictMath.log(s), lk = StrictMath.log(k);
            double lr = ls - lk;
            double eps = (Math.ulp(ls) + Math.ulp(lk) + Math.ulp(lr)
                    + Math.ulp(Math.fma(r, t, lr))) / w;
            if (eps * (1 + Math.max(Math.abs(d1), Math.abs(d2))) < 1e-13) {
                double mRef = Math.fma(r, t, lr);
                double cRef = mRef / w;
                double d1Ref = cRef + w / 2;
                double d2Ref = cRef - w / 2;
                double pdfRef = PDF_ZERO * StrictMath.exp(-0.5 * d1Ref * d1Ref);
                double denom = s * w;
                double wRef = s * pdfRef;
                double gRef = pdfRef / denom;
                double vRef = wRef * 0.01 * root;
                double decRef = wRef * v / (2 * root);
                double drRef = r * k * StrictMath.exp(-r * t);
                double carRef = drRef * cdfFast(d2Ref, PDF_ZERO * StrictMath.exp(-0.5 * d2Ref * d2Ref));
                double tRef = -(decRef + carRef) / 365.0;
                if (isNormal(denom) && isNormal(wRef) && isNormal(wRef * 0.01) && isNormal(wRef * v)
                        && isNormal(gRef) && isNormal(vRef) && isNormal(decRef) && isNormal(tRef)
                        && (r == 0 || (isNormal(r * k) && isNormal(drRef) && isNormal(carRef)))
                        && Math.abs(decRef + carRef) >= 0.1 * Math.max(decRef, Math.abs(carRef))) {
                    deltaOut[idx] = cdfFast(d1Ref, pdfRef);
                    gammaOut[idx] = gRef;
                    vegaOut[idx] = vRef;
                    thetaOut[idx] = tRef;
                    return;
                }
                writeRef(s, k, r, v, t, deltaOut, gammaOut, vegaOut, thetaOut, idx);
                return;
            }
        }
        double density = PDF_ZERO * Math.exp(-.5 * d1 * d1);
        double weighted = s * density;
        double decay = weighted * v / (2 * root);
        double discounted = d2 <= -2 ? weighted * mills(-d2) : k * Math.exp(-r * t)
                * cdf(d2, PDF_ZERO * Math.exp(-.5 * d2 * d2));
        double carry = r * discounted;
        double total = decay + carry;
        double gamma = density / (s * w);
        double vega = weighted * root * .01;
        double theta = -total / 365;
        // Ensure non-cancelling outputs and key intermediates stay strictly normal (no subnormal loss).
        if (!(density >= 1e-250 && gamma >= 1e-250 && vega >= 1e-250
                && Double.isFinite(gamma) && Double.isFinite(vega))) {
            writeRef(s, k, r, v, t, deltaOut, gammaOut, vegaOut, thetaOut, idx);
            return;
        }
        // A 1e-10 argument error changes a density by at most 31e-10
        // relatively here. Allow 64 times the argument error for both
        // terms and roundoff, then require the surviving sum to be reliable.
        double error = (64 * bound + 1e-13) * (decay + Math.abs(carry));
        if (!(Math.abs(total) > 250000 * error)) {
            if (s == k && r < 0 && t >= .01 && t <= 5 && v >= .01 && v <= 1
                    && d2 < 0 && d2 >= -1.4) {
                cancellationInto(s, k, r, v, t, d1, density, weighted, root, w,
                        deltaOut, gammaOut, vegaOut, thetaOut, idx);
                return;
            }
            writeRef(s, k, r, v, t, deltaOut, gammaOut, vegaOut, thetaOut, idx);
            return;
        }
        if (!(Double.isFinite(theta) && Math.abs(theta) >= 1e-250)) {
            writeRef(s, k, r, v, t, deltaOut, gammaOut, vegaOut, thetaOut, idx);
            return;
        }
        deltaOut[idx] = cdf(d1, density);
        gammaOut[idx] = gamma;
        vegaOut[idx] = vega;
        thetaOut[idx] = theta;
    }

    private static boolean isNormal(double value) {
        return Double.isFinite(value) && Math.abs(value) >= Double.MIN_NORMAL;
    }

    // Exact polynomial log1p(x) avoiding software FdLibm$Log1p across |x| <= 0.5:
    //   |x| <= 1e-4  : deg-4 Taylor, err < 2e-21
    //   |x| <= 0.125 : z = x/(2+x), |z| <= 1/15, deg-13 odd poly, rem < 1e-16
    //   |x| <= 0.5   : z = x/(2+x), |z| <= 1/3,  deg-31 even/odd poly, rem = 1.23e-17
    private static double fastLog1p(double x) {
        double ax = Math.abs(x);
        if (ax <= 1e-4) {
            return x * Math.fma(x, Math.fma(x, Math.fma(x, -0.25, 1.0 / 3.0), -0.5), 1.0);
        }
        if (ax <= 0.125) {
            double z = x / (2.0 + x);
            double z2 = z * z;
            double p = Math.fma(z2, 1.0 / 13.0, 1.0 / 11.0);
            p = Math.fma(z2, p, 1.0 / 9.0);
            p = Math.fma(z2, p, 1.0 / 7.0);
            p = Math.fma(z2, p, 1.0 / 5.0);
            p = Math.fma(z2, p, 1.0 / 3.0);
            p = Math.fma(z2, p, 1.0);
            return (2.0 * z) * p;
        }
        if (ax <= 0.5) {
            double z = x / (2.0 + x);
            double z2 = z * z;
            double z4 = z2 * z2;
            double ev = Math.fma(z4, 1.0 / 29.0, 1.0 / 25.0);
            ev = Math.fma(z4, ev, 1.0 / 21.0);
            ev = Math.fma(z4, ev, 1.0 / 17.0);
            ev = Math.fma(z4, ev, 1.0 / 13.0);
            ev = Math.fma(z4, ev, 1.0 / 9.0);
            ev = Math.fma(z4, ev, 1.0 / 5.0);
            ev = Math.fma(z4, ev, 1.0);
            double od = Math.fma(z4, 1.0 / 31.0, 1.0 / 27.0);
            od = Math.fma(z4, od, 1.0 / 23.0);
            od = Math.fma(z4, od, 1.0 / 19.0);
            od = Math.fma(z4, od, 1.0 / 15.0);
            od = Math.fma(z4, od, 1.0 / 11.0);
            od = Math.fma(z4, od, 1.0 / 7.0);
            od = Math.fma(z4, od, 1.0 / 3.0);
            return (2.0 * z) * Math.fma(z2, od, ev);
        }
        return Math.log1p(x);
    }

    private static double cdfFast(double x) {
        double a = Math.abs(x);
        return cdfFast(x, PDF_ZERO * StrictMath.exp(-0.5 * a * a));
    }

    private static double cdfFast(double x, double pdf) {
        double a = Math.abs(x);
        if (a < 2) {
            double term = a, sum = term;
            for (int n = 3; ; n += 2) {
                term *= a * a / n;
                if (sum + term == sum) {
                    return Math.fma(pdf, Math.copySign(sum, x), 0.5);
                }
                sum += term;
            }
        }
        // Single division matches ScalarGreeks.cdf(x) rounding order bit-for-bit.
        int depth = a >= 14 ? 9 : a >= 12 ? 10 : a >= 10 ? 12 : a >= 8 ? 14
                : a >= 7 ? 16 : a >= 6 ? 19 : a >= 5.5 ? 21 : a >= 5 ? 24
                : a >= 4.5 ? 28 : a >= 4 ? 33 : a >= 3.5 ? 41 : a >= 3 ? 52
                : a >= 2.5 ? 71 : 105;
        double q = 0;
        for (int i = depth; i > 0; i--) {
            q = i / (a + q);
        }
        double tail = pdf / (a + q);
        return x < 0 ? tail : 1 - tail;
    }

    private static void writeRef(double s, double k, double r, double v, double t,
            double[] deltaOut, double[] gammaOut, double[] vegaOut, double[] thetaOut, int idx) {
        GreeksResult res = ScalarGreeks.calculate(new OptionParameters(s, k, r, v, t));
        deltaOut[idx] = res.delta();
        gammaOut[idx] = res.gamma();
        vegaOut[idx] = res.vegaPerPoint();
        thetaOut[idx] = res.thetaPerDay();
    }

    private static final MathContext MC = new MathContext(48, RoundingMode.HALF_EVEN);
    private static final BigDecimal ROOT_PI_OVER_TWO = new BigDecimal(
            "1.253314137315500251207882642405522626503493370304604125");
    private static final int TERMS = 36;
    private static final BigDecimal[] EXP = new BigDecimal[TERMS + 1];
    private static final BigDecimal[] INTEGRAL = new BigDecimal[TERMS + 1];

    static {
        EXP[0] = INTEGRAL[0] = BigDecimal.ONE;
        for (int i = 1; i <= TERMS; i++) {
            EXP[i] = EXP[i - 1].divide(BigDecimal.valueOf(2L * i), MC);
            INTEGRAL[i] = INTEGRAL[i - 1].divide(BigDecimal.valueOf(2L * i + 1), MC);
        }
    }

    private static void cancellationInto(double s, double k, double rVal, double vVal, double tVal,
            double d1, double pdf, double weighted, double root, double w,
            double[] deltaOut, double[] gammaOut, double[] vegaOut, double[] thetaOut, int idx) {
        if (tVal == 1 && d1 >= -1 && d1 <= 1 && vVal >= .01 && vVal <= 1) {
            double residual = compensated(vVal, rVal);
            if (Double.isFinite(residual)) {
                deltaOut[idx] = cdf(d1, pdf);
                gammaOut[idx] = pdf / (s * w);
                vegaOut[idx] = weighted * root * .01;
                thetaOut[idx] = -weighted * residual / 365;
                return;
            }
        }
        // At S=K, a=-d2=(v/2-r/v)*sqrt(T). The discounted CDF equals
        // S*phi(d1)*M(a). Only the residual needs extended precision.
        BigDecimal v = new BigDecimal(vVal);
        BigDecimal r = new BigDecimal(rVal);
        BigDecimal t = tVal == 1 ? BigDecimal.ONE
                : new BigDecimal(tVal).sqrt(MC);
        BigDecimal half = v.divide(BigDecimal.TWO, MC);
        BigDecimal a = half.subtract(r.divide(v, MC), MC).multiply(t, MC);
        BigDecimal square = a.multiply(a, MC);
        // Evaluate exp(a²/2) and the integral series as polynomials of a².
        // On [0,1.4] the first omitted terms are below 1e-42 and
        // their successive ratios are at most .98/38.
        BigDecimal e = EXP[TERMS], integral = INTEGRAL[TERMS];
        for (int i = TERMS - 1; i >= 0; i--) {
            e = e.multiply(square, MC).add(EXP[i], MC);
            integral = integral.multiply(square, MC).add(INTEGRAL[i], MC);
        }
        BigDecimal ratio = ROOT_PI_OVER_TWO.multiply(e, MC).subtract(a.multiply(integral, MC), MC);
        BigDecimal decay = half.divide(t, MC);
        BigDecimal residual = decay.add(r.multiply(ratio, MC), MC);
        // Allow a large margin over the 48-digit rounding and truncation
        // errors. The reference handles residuals too small to certify.
        if (residual.abs().compareTo(decay.scaleByPowerOfTen(-30)) <= 0) {
            writeRef(s, k, rVal, vVal, tVal, deltaOut, gammaOut, vegaOut, thetaOut, idx);
            return;
        }
        deltaOut[idx] = cdf(d1, pdf);
        gammaOut[idx] = pdf / (s * w);
        vegaOut[idx] = weighted * root * .01;
        thetaOut[idx] = -weighted * residual.doubleValue() / 365;
    }

    // A zero-allocation two-limb filter for the narrow near-strike cancellation case.
    // Restrict a to [0,1]. The series remainder is below 3e-32.
    // Keep the decimal evaluator as the reference when the residual
    // is smaller than 1e-19 times the larger term.
    private static final double[] EX_HI = new double[25], EX_LO = new double[25];
    private static final double[] IN_HI = new double[25], IN_LO = new double[25];
    private static final double ROOT_HI, ROOT_LO;

    static {
        ROOT_HI = ROOT_PI_OVER_TWO.doubleValue();
        ROOT_LO = ROOT_PI_OVER_TWO.subtract(new BigDecimal(ROOT_HI)).doubleValue();
        for (int i = 0; i < 25; i++) {
            EX_HI[i] = EXP[i].doubleValue();
            EX_LO[i] = EXP[i].subtract(new BigDecimal(EX_HI[i])).doubleValue();
            IN_HI[i] = INTEGRAL[i].doubleValue();
            IN_LO[i] = INTEGRAL[i].subtract(new BigDecimal(IN_HI[i])).doubleValue();
        }
    }

    private static double compensated(double v, double r) {
        double q = -r / v;
        double qLo = Math.fma(-q, v, -r) / v;
        // a = (v/2, 0) + (q, qLo)
        double aHi, aLo;
        {
            double x = v * 0.5;
            double s = x + q;
            double z = s - x;
            double e = (x - (s - z)) + (q - z) + qLo;
            aHi = s + e;
            aLo = e - (aHi - s);
        }
        if (aHi >= 1 || aHi < 0) return Double.NaN;
        // square = a * a
        double sqHi, sqLo;
        {
            double p = aHi * aHi;
            double e = Math.fma(aHi, aHi, -p) + 2.0 * aHi * aLo;
            sqHi = p + e;
            sqLo = e - (sqHi - p);
        }
        // Evaluate the exact same 24 double-double terms via two independent even/odd chains
        // in sq^2 (halves serial dependency depth; agrees with Horner to ~3e-33).
        double p = sqHi * sqHi;
        double q2e = Math.fma(sqHi, sqHi, -p) + 2.0 * sqHi * sqLo;
        double q2Hi = p + q2e;
        double q2Lo = q2e - (q2Hi - p);
        // FastTwoSum is IEEE-754 exact here because EX_HI[i] >= |ph| and IN_HI[i] >= |ph|
        // strictly at every step i=22..0 on a in [0,1). Eliminates 3 ops per double-double add and
        // drops the inner if (o >= 0) branch (11 pairs + 1 final even step at i=0).
        double eeH = EX_HI[24], eeL = EX_LO[24], eoH = EX_HI[23], eoL = EX_LO[23];
        for (int i = 22; i >= 2; i -= 2) {
            p = eeH * q2Hi;
            double pe = Math.fma(eeH, q2Hi, -p) + Math.fma(eeH, q2Lo, eeL * q2Hi);
            double ph = p + pe, pl = pe - (ph - p);
            double hi = EX_HI[i];
            double s = hi + ph;
            double se = (ph - (s - hi)) + (pl + EX_LO[i]);
            eeH = s + se; eeL = se - (eeH - s);

            int o = i - 1;
            p = eoH * q2Hi;
            pe = Math.fma(eoH, q2Hi, -p) + Math.fma(eoH, q2Lo, eoL * q2Hi);
            ph = p + pe; pl = pe - (ph - p);
            hi = EX_HI[o];
            s = hi + ph;
            se = (ph - (s - hi)) + (pl + EX_LO[o]);
            eoH = s + se; eoL = se - (eoH - s);
        }
        {
            p = eeH * q2Hi;
            double pe = Math.fma(eeH, q2Hi, -p) + Math.fma(eeH, q2Lo, eeL * q2Hi);
            double ph = p + pe, pl = pe - (ph - p);
            double hi = EX_HI[0];
            double s = hi + ph;
            double se = (ph - (s - hi)) + (pl + EX_LO[0]);
            eeH = s + se; eeL = se - (eeH - s);
        }
        double ieH = IN_HI[24], ieL = IN_LO[24], ioH = IN_HI[23], ioL = IN_LO[23];
        for (int i = 22; i >= 2; i -= 2) {
            p = ieH * q2Hi;
            double pe = Math.fma(ieH, q2Hi, -p) + Math.fma(ieH, q2Lo, ieL * q2Hi);
            double ph = p + pe, pl = pe - (ph - p);
            double hi = IN_HI[i];
            double s = hi + ph;
            double se = (ph - (s - hi)) + (pl + IN_LO[i]);
            ieH = s + se; ieL = se - (ieH - s);

            int o = i - 1;
            p = ioH * q2Hi;
            pe = Math.fma(ioH, q2Hi, -p) + Math.fma(ioH, q2Lo, ioL * q2Hi);
            ph = p + pe; pl = pe - (ph - p);
            hi = IN_HI[o];
            s = hi + ph;
            se = (ph - (s - hi)) + (pl + IN_LO[o]);
            ioH = s + se; ioL = se - (ioH - s);
        }
        {
            p = ieH * q2Hi;
            double pe = Math.fma(ieH, q2Hi, -p) + Math.fma(ieH, q2Lo, ieL * q2Hi);
            double ph = p + pe, pl = pe - (ph - p);
            double hi = IN_HI[0];
            double s = hi + ph;
            double se = (ph - (s - hi)) + (pl + IN_LO[0]);
            ieH = s + se; ieL = se - (ieH - s);
        }
        p = eoH * sqHi;
        double ePe = Math.fma(eoH, sqHi, -p) + Math.fma(eoH, sqLo, eoL * sqHi);
        double ePh = p + ePe, ePl = ePe - (ePh - p);
        double eS = eeH + ePh, eZ = eS - eeH;
        double eSe = (eeH - (eS - eZ)) + (ePh - eZ) + (eeL + ePl);
        double eHi = eS + eSe, eLo = eSe - (eHi - eS);

        p = ioH * sqHi;
        double iPe = Math.fma(ioH, sqHi, -p) + Math.fma(ioH, sqLo, ioL * sqHi);
        double iPh = p + iPe, iPl = iPe - (iPh - p);
        double iS = ieH + iPh, iZ = iS - ieH;
        double iSe = (ieH - (iS - iZ)) + (iPh - iZ) + (ieL + iPl);
        double iHi = iS + iSe, iLo = iSe - (iHi - iS);
        // m = ROOT * e + (-a) * integral
        double p1 = ROOT_HI * eHi;
        double e1 = Math.fma(ROOT_HI, eHi, -p1) + Math.fma(ROOT_HI, eLo, ROOT_LO * eHi);
        double h1 = p1 + e1, l1 = e1 - (h1 - p1);
        double naHi = -aHi, naLo = -aLo;
        double p2 = naHi * iHi;
        double e2 = Math.fma(naHi, iHi, -p2) + Math.fma(naHi, iLo, naLo * iHi);
        double h2 = p2 + e2, l2 = e2 - (h2 - p2);
        double mSum = h1 + h2;
        double mz = mSum - h1;
        double me = (h1 - (mSum - mz)) + (h2 - mz) + (l1 + l2);
        double mHi = mSum + me, mLo = me - (mHi - mSum);
        // sum = (v/2, 0) + (r, 0) * m
        double rmP = r * mHi;
        double rmE = Math.fma(r, mHi, -rmP) + r * mLo;
        double rmH = rmP + rmE, rmL = rmE - (rmH - rmP);
        double half = v * 0.5;
        double fs = half + rmH;
        double fz = fs - half;
        double fe = (half - (fs - fz)) + (rmH - fz) + rmL;
        double sumHi = fs + fe, sumLo = fe - (sumHi - fs);
        return Math.abs(sumHi) > v * .5e-19 ? sumHi + sumLo : Double.NaN;
    }

    private static double cdf(double d, double pdf) {
        double a = Math.abs(d);
        if (a >= 2) {
            double tail = pdf * mills(a);
            return d < 0 ? tail : 1 - tail;
        }
        double term = d, sum = term;
        for (int n = 3; ; n += 2) {
            term *= d * d / n;
            if (sum + term == sum) return Math.fma(pdf, sum, .5);
            sum += term;
        }
    }

    // Consecutive continued-fraction convergents bracket the true ratio.
    // At the lower endpoint of each interval the exact relative bracket
    // width is below 1e-16. Positive denominators prevent cancellation.
    // The longest chain has 106 divisions and additions, each contributing
    // at most one unit roundoff without amplification by the next step.
    static double mills(double a) {
        int depth = a >= 14 ? 9 : a >= 12 ? 10 : a >= 10 ? 12 : a >= 8 ? 14
                : a >= 7 ? 16 : a >= 6 ? 19 : a >= 5.5 ? 21 : a >= 5 ? 24
                : a >= 4.5 ? 28 : a >= 4 ? 33 : a >= 3.5 ? 41 : a >= 3 ? 52
                : a >= 2.5 ? 71 : 105;
        // Division-free forward convergent recurrence (1 division total; strictly positive terms).
        // Max q1 across [2, 1e16] is ~2.2e92 (at a=2, depth=105), well below overflow without rescaling.
        double p0 = 0.0, q0 = 1.0, p1 = 1.0, q1 = a;
        if (a <= 1e16) {
            for (int k = 1; k <= depth; k++) {
                double p2 = Math.fma(a, p1, k * p0);
                double q2 = Math.fma(a, q1, k * q0);
                p0 = p1; q0 = q1; p1 = p2; q1 = q2;
            }
        } else {
            for (int k = 1; k <= depth; k++) {
                double p2 = Math.fma(a, p1, k * p0);
                double q2 = Math.fma(a, q1, k * q0);
                p0 = p1; q0 = q1; p1 = p2; q1 = q2;
                if (q1 > 1e150) {
                    p0 *= 1e-150; q0 *= 1e-150; p1 *= 1e-150; q1 *= 1e-150;
                }
            }
        }
        return p1 / q1;
    }
}
