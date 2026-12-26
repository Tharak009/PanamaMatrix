// PanamaMatrix - Week 1 (Scalar) & Week 2 (Java Vector API SIMD) Live Demo
// Run from repository root:
//   jshell --class-path target/classes --add-modules jdk.incubator.vector demos/linkedin-week1-week2.jsh
// (If default PATH points to an older JDK, run with "$env:JAVA_HOME\bin\jshell.exe".)

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import com.panamamatrix.vector.VectorMonteCarloPricer;

int passed = 0;
int failed = 0;

double REL_TOL = 1e-5;
double EXTREME_REF = 3.0130105444238e-111;
double EXTREME_REL_TOL = 1e-10;
long BITS_100003 = 0x4024e3b660c51b92L;
long BITS_1000000 = 0x4024e388992f89c7L;

String hex(double v) {
    return "0x" + Long.toHexString(Double.doubleToRawLongBits(v));
}

boolean bitEqual(double a, double b) {
    return Double.doubleToRawLongBits(a) == Double.doubleToRawLongBits(b);
}

boolean relClose(double ref, double actual, double tol) {
    if (!Double.isFinite(ref) || !Double.isFinite(actual)) {
        return false;
    }
    if (ref == 0.0) {
        return actual == 0.0;
    }
    return Math.abs(actual - ref) / Math.abs(ref) <= tol;
}

void record(boolean ok, String detail) {
    if (ok) {
        passed++;
        System.out.println("Result        : PASS" + (detail.isEmpty() ? "" : " (" + detail + ")"));
    } else {
        failed++;
        System.out.println("Result        : FAIL" + (detail.isEmpty() ? "" : " (" + detail + ")"));
    }
    System.out.println();
}

void runPriceTest(
        String id,
        String title,
        String pathMode,
        OptionParameters params,
        int paths,
        long seed,
        String expectedLabel,
        java.util.function.BiPredicate<Double, Double> validator,
        String detail) {
    System.out.println(id + " - " + title);
    System.out.println("Inputs        : S0=" + params.currentStockPrice()
            + ", K=" + params.strikePrice()
            + ", r=" + params.annualRiskFreeRate()
            + ", sigma=" + params.annualVolatility()
            + ", T=" + params.timeToMaturityYears()
            + ", paths=" + paths + ", seed=" + seed);
    System.out.println("Execution     : " + pathMode);
    try {
        double scalar = ScalarMonteCarloPricer.priceEuropeanCall(params, paths, seed);
        double vector = VectorMonteCarloPricer.priceEuropeanCall(params, paths, seed);
        System.out.printf("Week 1 Scalar : %.12g  (%s)%n", scalar, hex(scalar));
        System.out.printf("Week 2 Public : %.12g  (%s)%n", vector, hex(vector));
        System.out.println("Expected      : " + expectedLabel);
        boolean ok = validator.test(scalar, vector);
        record(ok, ok ? detail : "validation mismatch");
    } catch (Throwable t) {
        System.out.println("Error         : " + t.getClass().getSimpleName() + ": " + t.getMessage());
        record(false, "unexpected exception");
    }
}

OptionParameters STANDARD = new OptionParameters(100, 100, 0.05, 0.2, 1);

System.out.println("============================================================");
System.out.println("  PANAMAMATRIX - WEEK 1 & WEEK 2 LIVE DEMONSTRATION");
System.out.println("  Java " + System.getProperty("java.version") + " | Scalar vs. Vector API (SIMD)");
System.out.println("============================================================");
System.out.println();

// TEST 01 — Immediate expiry (deterministic short-circuit)
runPriceTest(
    "TEST 01",
    "Immediate Expiry",
    "Deterministic shortcut (T = 0; delegates to scalar)",
    new OptionParameters(125, 110, 0, 0.2, 0),
    17, 42L,
    "15.0 (exact)",
    (s, v) -> s == 15.0 && v == 15.0,
    "exact match"
);

// TEST 02 — Zero volatility (deterministic short-circuit)
double detExpected = (100.0 * Math.exp(0.05) - 90.0) * Math.exp(-0.05);
runPriceTest(
    "TEST 02",
    "Zero Volatility",
    "Deterministic shortcut (sigma = 0; delegates to scalar)",
    new OptionParameters(100, 90, 0.05, 0, 1),
    4097, 42L,
    String.format("%.10f  (100*e^0.05 - 90)*e^-0.05", detExpected),
    (s, v) -> bitEqual(s, detExpected) && bitEqual(v, detExpected),
    "exact deterministic formula"
);

// TEST 03 — Irregular SIMD path count (100,003)
runPriceTest(
    "TEST 03",
    "Irregular SIMD Path Count (Tail Handling)",
    "Guarded Java Vector API SIMD path",
    STANDARD,
    100_003, 42L,
    "Vector bits 0x" + Long.toHexString(BITS_100003) + " & rel. err <= 1e-5",
    (s, v) -> Double.doubleToRawLongBits(v) == BITS_100003 && relClose(s, v, REL_TOL),
    "published IEEE-754 bits match"
);

// TEST 04 — One million simulation paths
runPriceTest(
    "TEST 04",
    "One Million Simulation Paths",
    "Guarded Java Vector API SIMD path",
    STANDARD,
    1_000_000, 42L,
    "Vector bits 0x" + Long.toHexString(BITS_1000000) + " & rel. err <= 1e-5",
    (s, v) -> Double.doubleToRawLongBits(v) == BITS_1000000 && relClose(s, v, REL_TOL),
    "published IEEE-754 bits match"
);

// TEST 05 — Batch boundary plus one (4,097)
runPriceTest(
    "TEST 05",
    "Batch Boundary Plus One",
    "Guarded Java Vector API SIMD path (4096 + 1 tail path)",
    STANDARD,
    4_097, 42L,
    "Finite prices & rel. err <= 1e-5",
    (s, v) -> Double.isFinite(s) && Double.isFinite(v) && relClose(s, v, REL_TOL),
    "finite & within tolerance"
);

// TEST 06 — Precision-sensitive scalar fallback
runPriceTest(
    "TEST 06",
    "Precision-Sensitive Scalar Fallback",
    "Scalar fallback replay (not SIMD execution)",
    new OptionParameters(100, 99.999999, 0.01, 0.2, 1e-12),
    100_003, 77L,
    "Bit-exact equality with Week 1 scalar reference",
    (s, v) -> Double.isFinite(s) && bitEqual(s, v),
    "bit-exact scalar replay"
);

// TEST 07 — Extreme numerical range / discounting fallback
runPriceTest(
    "TEST 07",
    "Extreme Numerical Range / Discounting",
    "Safe scalar fallback (not SIMD speed)",
    new OptionParameters(1e200, 1e-200, 746, Math.sqrt(1492), 1),
    1, 0L,
    "~3.0130105444238e-111 & bit-exact scalar equality",
    (s, v) -> relClose(EXTREME_REF, s, EXTREME_REL_TOL) && bitEqual(s, v),
    "bit-exact safe fallback"
);

// TEST 08 — Seeded repeatability check (two live invocations)
System.out.println("TEST 08 - Seeded Repeatability (Two Live Calls)");
System.out.println("Inputs        : STANDARD, paths=100003, seed=42");
try {
    double first = VectorMonteCarloPricer.priceEuropeanCall(STANDARD, 100_003, 42L);
    double second = VectorMonteCarloPricer.priceEuropeanCall(STANDARD, 100_003, 42L);
    System.out.printf("Call 1        : %.12g  (%s)%n", first, hex(first));
    System.out.printf("Call 2        : %.12g  (%s)%n", second, hex(second));
    System.out.println("Expected      : Bit-exact identical output across calls");
    record(bitEqual(first, second), "deterministic repeatability");
} catch (Throwable t) {
    System.out.println("Error         : " + t.getClass().getSimpleName() + ": " + t.getMessage());
    record(false, "unexpected exception");
}

// TEST 09 — Invalid simulation count rejection
System.out.println("TEST 09 - Invalid Simulation Count Rejection");
System.out.println("Inputs        : STANDARD, paths=0, seed=42");
boolean scalarRejected = false;
boolean vectorRejected = false;
try {
    ScalarMonteCarloPricer.priceEuropeanCall(STANDARD, 0, 42L);
} catch (IllegalArgumentException e) {
    scalarRejected = true;
}
try {
    VectorMonteCarloPricer.priceEuropeanCall(STANDARD, 0, 42L);
} catch (IllegalArgumentException e) {
    vectorRejected = true;
}
System.out.println("Week 1 Scalar : " + (scalarRejected ? "Rejected (IllegalArgumentException)" : "NOT rejected"));
System.out.println("Week 2 Public : " + (vectorRejected ? "Rejected (IllegalArgumentException)" : "NOT rejected"));
System.out.println("Expected      : Both reject simulationCount <= 0");
record(scalarRejected && vectorRejected, "input validation parity");

int total = passed + failed;
System.out.println("============================================================");
if (failed == 0) {
    System.out.println("  FINAL SUMMARY : ALL " + total + "/" + total + " TESTS PASSED (0 FAILED)");
} else {
    System.out.println("  FINAL SUMMARY : FAILED - " + passed + " PASSED, " + failed + " FAILED (OF " + total + ")");
}
System.out.println("  Official benchmark results: see Member 1 Final Report");
System.out.println("  Note: JShell timings are NOT official benchmark evidence.");
System.out.println("============================================================");

/exit
