package com.panamamatrix.nativeapi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeIntegrationTest {

    private static final OptionParameters STANDARD_OPTION =
            new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);

    @Test
    void recoversRepresentableDiscountedPayoffWhenDiscountFactorUnderflows() {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        // Regression inputs from Week 2 integration review:
        // drift = (1000 - 2000/2) * 1 = 0, exp(-1000) underflows to 0, yet log-space product is finite.
        var extremePreparedParams = new OptionParameters(1e300, 1.0, 1000.0, Math.sqrt(2000.0), 1.0);
        var seededUnderflowParams = new OptionParameters(1e200, 1.0, 1000.0, Math.sqrt(2000.0), 1.0);

        try (NativePricingBridge bridge = NativePricingBridge.openDefault();
             Arena arena = Arena.ofConfined()) {
            MemorySegment normals = arena.allocate(ValueLayout.JAVA_DOUBLE, 1L);
            normals.set(ValueLayout.JAVA_DOUBLE, 0L, 0.0);

            double expectedPrepared = Math.exp(Math.log(1e300 - 1.0) - 1000.0);
            double actualPrepared = bridge.priceEuropeanCallFromNormals(normals, 1L, extremePreparedParams);
            assertTrue(Double.isFinite(actualPrepared) && actualPrepared > 0.0);
            assertEquals(expectedPrepared, actualPrepared, expectedPrepared * 1e-12);

            double expectedSeeded = ScalarMonteCarloPricer.priceEuropeanCall(seededUnderflowParams, 1, 1L);
            double actualSeeded = bridge.priceEuropeanCall(seededUnderflowParams, 1, 1L);
            assertTrue(Double.isFinite(actualSeeded) && actualSeeded > 0.0);
            assertEquals(expectedSeeded, actualSeeded, expectedSeeded * 1e-12);
        }
    }

    @Test
    void rejectsPositivePremiumThatUnderflowsToZeroParityWithScalarPricer() {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        var underflowParams = new OptionParameters(100.0, 1.0, 1000.0, 0.0, 1.0);

        try (NativePricingBridge bridge = NativePricingBridge.openDefault();
             Arena arena = Arena.ofConfined()) {
            MemorySegment normals = arena.allocate(ValueLayout.JAVA_DOUBLE, 1L);
            normals.set(ValueLayout.JAVA_DOUBLE, 0L, 0.0);

            assertThrows(ArithmeticException.class,
                    () -> ScalarMonteCarloPricer.priceEuropeanCall(underflowParams, 1, 1L));
            assertThrows(ArithmeticException.class,
                    () -> bridge.priceEuropeanCallFromNormals(normals, 1L, underflowParams));
        }
    }

    @Test
    void matchesScalarPricerAcrossBoundaryCasesAndMultipleSampleSizes() {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        try (NativePricingBridge bridge = NativePricingBridge.openDefault()) {
            int[] sampleCounts = {1, 7, 8, 64, 1_000, 10_000};
            for (int count : sampleCounts) {
                double scalar = ScalarMonteCarloPricer.priceEuropeanCall(STANDARD_OPTION, count, 42L);
                double nativePrice = bridge.priceEuropeanCall(STANDARD_OPTION, count, 42L);
                assertEquals(scalar, nativePrice, 1e-12, "Mismatch for count=" + count);
            }

            // Zero volatility & zero maturity & deep out-of-the-money zero payoff
            var zeroVol = new OptionParameters(100.0, 95.0, 0.05, 0.0, 1.0);
            assertEquals(
                    ScalarMonteCarloPricer.priceEuropeanCall(zeroVol, 16, 7L),
                    bridge.priceEuropeanCall(zeroVol, 16, 7L),
                    1e-12);

            var zeroMaturity = new OptionParameters(120.0, 100.0, 0.05, 0.25, 0.0);
            assertEquals(20.0, bridge.priceEuropeanCall(zeroMaturity, 8, 7L), 1e-12);

            var zeroPayoff = new OptionParameters(50.0, 100.0, 0.05, 0.0, 1.0);
            assertEquals(0.0, bridge.priceEuropeanCall(zeroPayoff, 8, 7L), 1e-12);
        }
    }

    @Test
    void rejectsNonFiniteDrawsReadOnlyTargetsAndMisalignedSegments() {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        try (NativeMathFunctions nativeMath = NativeMathFunctions.openDefault();
             Arena arena = Arena.ofConfined()) {
            MemorySegment normals = arena.allocate(ValueLayout.JAVA_DOUBLE, 2L);
            normals.setAtIndex(ValueLayout.JAVA_DOUBLE, 0L, 0.0);
            normals.setAtIndex(ValueLayout.JAVA_DOUBLE, 1L, Double.NaN);

            assertThrows(ArithmeticException.class,
                    () -> nativeMath.priceEuropeanCallFromNormals(normals, 2L, STANDARD_OPTION));

            normals.setAtIndex(ValueLayout.JAVA_DOUBLE, 1L, Double.POSITIVE_INFINITY);
            assertThrows(ArithmeticException.class,
                    () -> nativeMath.priceEuropeanCallFromNormals(normals, 2L, STANDARD_OPTION));

            MemorySegment a = arena.allocate(ValueLayout.JAVA_FLOAT, 4L);
            MemorySegment b = arena.allocate(ValueLayout.JAVA_FLOAT, 4L);
            MemorySegment out = arena.allocate(ValueLayout.JAVA_FLOAT, 4L);

            assertThrows(IllegalArgumentException.class,
                    () -> nativeMath.multiplyFloatArrays(a, b, out.asReadOnly(), 4L));
            assertThrows(IllegalArgumentException.class,
                    () -> nativeMath.calculateCallPayoffs(a, -1.0f, out, 4L));

            MemorySegment misaligned = arena.allocate(16L, 4L).asSlice(1L, 8L);
            assertThrows(IllegalArgumentException.class,
                    () -> nativeMath.addFloatArrays(misaligned, b, out, 2L));
        }
    }

    @Test
    void enforcesWrongThreadClosedCallerBufferAndBoundLookupLifetime() throws InterruptedException {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        // 1. Wrong-thread access on confined caller buffer and wrong-thread close
        try (NativeMathFunctions nativeMath = NativeMathFunctions.openDefault()) {
            MemorySegment normals;
            try (Arena bufferArena = Arena.ofConfined()) {
                normals = bufferArena.allocate(ValueLayout.JAVA_DOUBLE, 2L);
                normals.setAtIndex(ValueLayout.JAVA_DOUBLE, 0L, 0.0);
                normals.setAtIndex(ValueLayout.JAVA_DOUBLE, 1L, 0.0);

                var wrongThreadBufferFailure = new AtomicReference<Throwable>();
                var wrongThreadCloseFailure = new AtomicReference<Throwable>();
                Thread other = new Thread(() -> {
                    try {
                        nativeMath.priceEuropeanCallFromNormals(normals, 2L, STANDARD_OPTION);
                    } catch (Throwable t) {
                        wrongThreadBufferFailure.set(t);
                    }
                    try {
                        nativeMath.close();
                    } catch (Throwable t) {
                        wrongThreadCloseFailure.set(t);
                    }
                });
                other.start();
                other.join();

                assertTrue(wrongThreadBufferFailure.get() instanceof WrongThreadException,
                        "Expected WrongThreadException, got: " + wrongThreadBufferFailure.get());
                assertTrue(wrongThreadCloseFailure.get() instanceof WrongThreadException,
                        "Expected WrongThreadException on close, got: " + wrongThreadCloseFailure.get());
            }

            // Closed caller buffer rejected on owner thread
            assertThrows(IllegalStateException.class,
                    () -> nativeMath.priceEuropeanCallFromNormals(normals, 2L, STANDARD_OPTION));
        }

        // 2. Caller-managed bind(lookup, lookupArena) tracks lookupArena without owning it
        Arena callerArena = Arena.ofConfined();
        try (callerArena) {
            SymbolLookup lookup = NativeLibraryLoader.loadDefault(callerArena);
            NativeMathFunctions bound = NativeMathFunctions.bind(lookup, callerArena);
            assertTrue(bound.isOpen());
            assertEquals(12.0f, bound.multiplyValues(3.0f, 4.0f), 1e-6f);

            // Closing non-owning wrapper leaves callerArena open
            bound.close();
            assertTrue(callerArena.scope().isAlive());
            assertTrue(bound.isOpen());
            assertEquals(7.0f, bound.addValues(3.0f, 4.0f), 1e-6f);
        }

        // After callerArena closes, bound wrapper reports closed and rejects calls
        assertThrows(IllegalStateException.class,
                () -> NativeMathFunctions.bind(name -> java.util.Optional.empty(), callerArena));

        Arena secondCaller = Arena.ofConfined();
        SymbolLookup secondLookup = NativeLibraryLoader.loadDefault(secondCaller);
        NativeMathFunctions tracked = NativeMathFunctions.bind(secondLookup, secondCaller);
        secondCaller.close();
        assertFalse(tracked.isOpen());
        assertThrows(IllegalStateException.class, () -> tracked.multiplyValues(2.0f, 3.0f));
    }
}
