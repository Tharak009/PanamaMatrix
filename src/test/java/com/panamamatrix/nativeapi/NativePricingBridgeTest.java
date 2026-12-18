package com.panamamatrix.nativeapi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Random;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.panamamatrix.OptionParameters;
import com.panamamatrix.ScalarMonteCarloPricer;
import com.panamamatrix.memory.FloatMemoryStore;
import com.panamamatrix.memory.OffHeapMemoryManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativePricingBridgeTest {

    private static final OptionParameters STANDARD_OPTION =
            new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);

    @Test
    void invokesScalarMathFunctionsThroughNativeDowncalls() {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        try (NativeMathFunctions nativeMath = NativeMathFunctions.openDefault()) {
            assertEquals(7.0f, nativeMath.multiplyValues(3.5f, 2.0f), 1e-6f);
            assertEquals(5.75f, nativeMath.addValues(3.5f, 2.25f), 1e-6f);
            assertEquals(15.0f, nativeMath.calculatePayoff(115.0f, 100.0f), 1e-6f);
            assertEquals(0.0f, nativeMath.calculatePayoff(95.0f, 100.0f), 1e-6f);
        }
    }

    @Test
    void invokesArrayAndOffHeapSegmentOperations() {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        try (NativeMathFunctions nativeMath = NativeMathFunctions.openDefault();
             var aMgr = OffHeapMemoryManager.allocateFloats(4);
             var bMgr = OffHeapMemoryManager.allocateFloats(4);
             var outMgr = OffHeapMemoryManager.allocateFloats(4)) {
            var aStore = new FloatMemoryStore(aMgr.segment());
            var bStore = new FloatMemoryStore(bMgr.segment());
            var outStore = new FloatMemoryStore(outMgr.segment());

            aStore.writeBulk(0L, new float[]{2.0f, 4.0f, -3.0f, 110.0f});
            bStore.writeBulk(0L, new float[]{5.0f, -1.5f, 2.0f, 0.5f});

            nativeMath.multiplyFloatArrays(aMgr.segment(), bMgr.segment(), outMgr.segment(), 4L);
            assertEquals(10.0f, outStore.get(0L), 1e-6f);
            assertEquals(-6.0f, outStore.get(1L), 1e-6f);
            assertEquals(-6.0f, outStore.get(2L), 1e-6f);
            assertEquals(55.0f, outStore.get(3L), 1e-6f);

            nativeMath.addFloatArrays(aMgr.segment(), bMgr.segment(), outMgr.segment(), 4L);
            assertEquals(7.0f, outStore.get(0L), 1e-6f);
            assertEquals(2.5f, outStore.get(1L), 1e-6f);

            nativeMath.calculateCallPayoffs(aMgr.segment(), 100.0f, outMgr.segment(), 4L);
            assertEquals(0.0f, outStore.get(0L), 1e-6f);
            assertEquals(10.0f, outStore.get(3L), 1e-6f);
        }
    }

    @Test
    void nativePricingMatchesScalarMonteCarloPricerAndSupportsOffHeapFloatBuffers() {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        try (NativePricingBridge bridge = NativePricingBridge.openDefault()) {
            int paths = 10_000;
            long seed = 42L;

            double scalarPremium = ScalarMonteCarloPricer.priceEuropeanCall(STANDARD_OPTION, paths, seed);
            double nativePremium = bridge.priceEuropeanCall(STANDARD_OPTION, paths, seed);
            assertEquals(scalarPremium, nativePremium, 1e-12);

            // Also verify float normal draws stored via Week 1 OffHeapMemoryManager
            try (var floatNormalsMgr = OffHeapMemoryManager.allocateFloats(paths)) {
                var store = new FloatMemoryStore(floatNormalsMgr.segment());
                Random random = new Random(seed);
                for (int i = 0; i < paths; i++) {
                    store.set(i, (float) random.nextGaussian());
                }
                double nativeFloatPremium = bridge.priceEuropeanCallFromFloatNormals(
                        floatNormalsMgr.segment(), paths, STANDARD_OPTION);
                assertEquals(scalarPremium, nativeFloatPremium, 1e-4);
            }
        }
    }

    @Test
    void enforcesLifecycleOwnershipAndBufferValidation() {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        NativePricingBridge bridge = NativePricingBridge.openDefault();
        assertTrue(bridge.functions().isOpen());

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment smallBuffer = arena.allocate(ValueLayout.JAVA_DOUBLE, 2L);
            assertThrows(IndexOutOfBoundsException.class,
                    () -> bridge.priceEuropeanCallFromNormals(smallBuffer, 3L, STANDARD_OPTION));
            assertThrows(IllegalArgumentException.class,
                    () -> bridge.priceEuropeanCallFromNormals(smallBuffer, 0L, STANDARD_OPTION));
            assertThrows(IllegalArgumentException.class,
                    () -> bridge.priceEuropeanCall(STANDARD_OPTION, 0, 42L));

            MemorySegment heapSegment = MemorySegment.ofArray(new double[]{0.0, 0.0});
            assertThrows(IllegalArgumentException.class,
                    () -> bridge.priceEuropeanCallFromNormals(heapSegment, 2L, STANDARD_OPTION));
        }

        bridge.close();
        assertFalse(bridge.functions().isOpen());
        assertThrows(IllegalStateException.class,
                () -> bridge.priceEuropeanCall(STANDARD_OPTION, 100, 42L));
        assertThrows(IllegalStateException.class,
                () -> bridge.functions().multiplyValues(2.0f, 3.0f));
    }
}
