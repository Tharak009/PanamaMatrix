package com.panamamatrix.week3;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.panamamatrix.greeks.GreeksResult;
import com.panamamatrix.greeks.VectorGreeks;
import com.panamamatrix.ingestion.BackpressurePolicy;
import com.panamamatrix.ingestion.IngestionMetrics;
import com.panamamatrix.ingestion.OffHeapTickStore;
import com.panamamatrix.ingestion.SeededTickSource;
import com.panamamatrix.week3.OffHeapGreeksBridge.IndexedGreeks;
import com.panamamatrix.week3.Week3IntegrationFixture.FixtureRow;
import com.panamamatrix.week3.Week3IntegrationFixture.TickInput;
import com.panamamatrix.week3.Week3IntegrationFixture.ToleranceBudget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Week3EndToEndPipelineTest {

    // Day 4 SIMD budgets from GREEKS-API-CONTRACT.md: |actual - ref| <= A + R * |ref|
    private static final ToleranceBudget SIMD_DELTA_BUDGET = new ToleranceBudget(2e-7, 2e-6);
    private static final ToleranceBudget SIMD_GAMMA_BUDGET = new ToleranceBudget(1e-10, 1e-5);
    private static final ToleranceBudget SIMD_VEGA_BUDGET = new ToleranceBudget(1e-8, 5e-6);
    private static final ToleranceBudget SIMD_THETA_BUDGET = new ToleranceBudget(1e-9, 1e-5);
    private static final double SCALAR_TOLERANCE = 1e-12;

    @ParameterizedTest
    @ValueSource(ints = {8, 5, 10, 24})
    void evaluatesFixtureEndToEndPreservingIdentityOrderAccuracyAndAccounting(int batchSize)
            throws IOException {
        List<FixtureRow> fixture = Week3IntegrationFixture.loadDefaultFixture();
        assertEquals(24, fixture.size());

        final OffHeapGreeksPipeline pipeline = OffHeapGreeksPipeline.create(32, batchSize);
        try (pipeline) {
            for (FixtureRow row : fixture) {
                TickInput tick = row.tick();
                assertTrue(pipeline.submit(
                        tick.sequenceId(),
                        tick.spot(),
                        tick.strike(),
                        tick.rate(),
                        tick.volatility(),
                        tick.timeToMaturityYears()));
            }

            int drained = pipeline.drain();
            assertEquals(24, drained);

            List<IndexedGreeks> outputs = pipeline.results();
            assertFixtureOutputsMatch(fixture, outputs, false);

            if (batchSize >= 8) {
                assertTrue(pipeline.totalSimdRows() > 0,
                        "Expected SIMD evaluation rows for batchSize=" + batchSize);
            } else {
                assertEquals(0, pipeline.totalSimdRows());
            }

            IngestionMetrics metrics = pipeline.metrics();
            assertAccountingInvariants(metrics, 24, 24, 0, 24, 0, 0);
        }

        assertFalse(pipeline.isOpen());
        assertThrows(IllegalStateException.class, () -> pipeline.submit(9999L, 100.0, 100.0, 0.05, 0.2, 1.0));
        assertThrows(IllegalStateException.class, pipeline::drain);
    }

    @Test
    void asyncConsumerHandlesMultiLapWraparoundAndCleanArenaShutdown()
            throws IOException, InterruptedException {
        List<FixtureRow> fixture = Week3IntegrationFixture.loadDefaultFixture();

        // Capacity 8 with 24 ticks forces 3 full laps and split wraparound batches of size <= 5.
        final OffHeapGreeksPipeline pipeline = OffHeapGreeksPipeline.create(
                8,
                5,
                BackpressurePolicy.BLOCK_WITH_TIMEOUT,
                Duration.ofSeconds(5),
                VectorGreeks::calculateBatch);
        try (pipeline) {
            pipeline.startConsumer();
            for (FixtureRow row : fixture) {
                TickInput tick = row.tick();
                assertTrue(pipeline.submit(
                        tick.sequenceId(),
                        tick.spot(),
                        tick.strike(),
                        tick.rate(),
                        tick.volatility(),
                        tick.timeToMaturityYears()));
            }

            pipeline.stopAccepting();
            assertFalse(pipeline.submit(2000L, 100.0, 100.0, 0.05, 0.2, 1.0));
            assertTrue(pipeline.awaitDrain(Duration.ofSeconds(5)));

            assertFixtureOutputsMatch(fixture, pipeline.results(), false);
            assertAccountingInvariants(pipeline.metrics(), 24, 24, 0, 24, 0, 0);
        }

        assertFalse(pipeline.isOpen());
    }

    @Test
    void scalarParityEvaluatorMatchesExpectedFixtureWithinTightTolerance() throws IOException {
        List<FixtureRow> fixture = Week3IntegrationFixture.loadDefaultFixture();

        try (OffHeapGreeksPipeline pipeline = OffHeapGreeksPipeline.create(
                32,
                8,
                BackpressurePolicy.REJECT_NEW,
                Duration.ZERO,
                OffHeapGreeksBridge::evaluateScalarBatch)) {
            for (FixtureRow row : fixture) {
                TickInput tick = row.tick();
                assertTrue(pipeline.submit(
                        tick.sequenceId(),
                        tick.spot(),
                        tick.strike(),
                        tick.rate(),
                        tick.volatility(),
                        tick.timeToMaturityYears()));
            }
            assertEquals(24, pipeline.drain());
            assertFixtureOutputsMatch(fixture, pipeline.results(), true);
            assertEquals(0, pipeline.totalSimdRows());
            assertAccountingInvariants(pipeline.metrics(), 24, 24, 0, 24, 0, 0);
        }
    }

    @Test
    void directOffHeapTickStoreSlicesAndWraparoundStitchingPreserveDoublePrecision() throws IOException {
        List<FixtureRow> fixture = Week3IntegrationFixture.loadDefaultFixture();
        long[] outIds = new long[24];
        double[] outDelta = new double[24];
        double[] outGamma = new double[24];
        double[] outVega = new double[24];
        double[] outTheta = new double[24];

        MemorySegment closedSlice;
        try (OffHeapTickStore store = OffHeapTickStore.allocate(24)) {
            for (int i = 0; i < 24; i++) {
                TickInput tick = fixture.get(i).tick();
                store.write(
                        i, tick.sequenceId(), tick.spot(), tick.strike(),
                        tick.rate(), tick.volatility(), tick.timeToMaturityYears());
            }

            // Stitch two contiguous slices simulating a wraparound boundary split (10 + 14).
            int simdFirst = OffHeapGreeksBridge.evaluateSlice(
                    store.slice(0, 10), 10, 0, outIds, outDelta, outGamma, outVega, outTheta);
            int simdSecond = OffHeapGreeksBridge.evaluateSlice(
                    store.slice(10, 14), 14, 10, outIds, outDelta, outGamma, outVega, outTheta);
            assertTrue(simdFirst + simdSecond > 0);

            for (int i = 0; i < 24; i++) {
                FixtureRow row = fixture.get(i);
                assertEquals(row.sequenceId(), outIds[i]);
                Week3IntegrationFixture.assertWithinBudget(
                        row.expected(),
                        outDelta[i], outGamma[i], outVega[i], outTheta[i],
                        SIMD_DELTA_BUDGET, SIMD_GAMMA_BUDGET, SIMD_VEGA_BUDGET, SIMD_THETA_BUDGET);
            }

            // Zero-length slice writes nothing.
            double sentinel = -999.0;
            double[] sentinelDelta = {sentinel};
            assertEquals(0, OffHeapGreeksBridge.evaluateSlice(
                    store.slice(0, 1), 0, 0, new long[]{77L},
                    sentinelDelta, new double[1], new double[1], new double[1]));
            assertEquals(sentinel, sentinelDelta[0]);

            // Alias rejection and undersized slice rejection.
            assertThrows(IllegalArgumentException.class, () -> OffHeapGreeksBridge.evaluateSlice(
                    store.slice(0, 1), 2, 0, new long[2],
                    new double[2], new double[2], new double[2], new double[2]));
            assertThrows(IllegalArgumentException.class, () -> OffHeapGreeksBridge.evaluateSlice(
                    store.slice(0, 1), 1, 0, new long[1],
                    sentinelDelta, sentinelDelta, new double[1], new double[1]));

            closedSlice = store.slice(0, 1);
        }

        assertThrows(IllegalStateException.class, () -> OffHeapGreeksBridge.evaluateSlice(
                closedSlice, 1, 0, new long[1],
                new double[1], new double[1], new double[1], new double[1]));
    }

    @Test
    void bridgePreservesCallerArraysAndPipelineAccountsFailedBatchesOnArithmeticException()
            throws IOException {
        List<FixtureRow> fixture = Week3IntegrationFixture.loadDefaultFixture();

        // Direct bridge transactional check: caller arrays keep sentinel values if evaluator throws.
        long[] ids = {-1L, -2L};
        double[] d = {-1.0, -2.0};
        double[] g = {-3.0, -4.0};
        double[] v = {-5.0, -6.0};
        double[] th = {-7.0, -8.0};

        try (OffHeapTickStore store = OffHeapTickStore.allocate(2)) {
            TickInput t0 = fixture.get(0).tick();
            TickInput t1 = fixture.get(1).tick();
            store.write(0, t0.sequenceId(), t0.spot(), t0.strike(), t0.rate(), t0.volatility(), t0.timeToMaturityYears());
            store.write(1, t1.sequenceId(), t1.spot(), t1.strike(), t1.rate(), t1.volatility(), t1.timeToMaturityYears());

            assertThrows(ArithmeticException.class, () -> OffHeapGreeksBridge.evaluateSlice(
                    store.slice(0, 2), 2, 0, ids, d, g, v, th,
                    (s, k, r, vol, t, len, od, og, ov, oth) -> {
                        od[0] = 42.0;
                        throw new ArithmeticException("Simulated mid-batch overflow");
                    }));
        }
        assertEquals(-1L, ids[0]);
        assertEquals(-1.0, d[0]);
        assertEquals(-3.0, g[0]);
        assertEquals(-5.0, v[0]);
        assertEquals(-7.0, th[0]);

        // Pipeline accounting check: first batch of 5 fails, second batch of 3 succeeds cleanly.
        AtomicInteger callCount = new AtomicInteger(0);
        try (OffHeapGreeksPipeline pipeline = OffHeapGreeksPipeline.create(
                8,
                5,
                BackpressurePolicy.REJECT_NEW,
                Duration.ZERO,
                (s, k, r, vol, t, len, od, og, ov, oth) -> {
                    if (callCount.incrementAndGet() == 1) {
                        od[0] = 999.0;
                        throw new ArithmeticException("Injected batch 1 failure");
                    }
                    return VectorGreeks.calculateBatch(s, k, r, vol, t, len, od, og, ov, oth);
                })) {
            for (int i = 0; i < 8; i++) {
                TickInput tick = fixture.get(i).tick();
                assertTrue(pipeline.submit(
                        tick.sequenceId(), tick.spot(), tick.strike(),
                        tick.rate(), tick.volatility(), tick.timeToMaturityYears()));
            }
            assertEquals(8, pipeline.drain());

            List<IndexedGreeks> results = pipeline.results();
            assertEquals(3, results.size());
            assertEquals(1006L, results.get(0).sequenceId());
            assertEquals(1007L, results.get(1).sequenceId());
            assertEquals(1008L, results.get(2).sequenceId());
            assertAccountingInvariants(pipeline.metrics(), 8, 8, 0, 3, 5, 1);
        }
    }

    @Test
    void rejectNewBackpressureAccountsDroppedTicksWithoutSilentLoss() throws IOException {
        List<FixtureRow> fixture = Week3IntegrationFixture.loadDefaultFixture();

        try (OffHeapGreeksPipeline pipeline = OffHeapGreeksPipeline.create(8, 8)) {
            int accepted = 0;
            int dropped = 0;
            for (int i = 0; i < 12; i++) {
                TickInput tick = fixture.get(i).tick();
                if (pipeline.submit(
                        tick.sequenceId(), tick.spot(), tick.strike(),
                        tick.rate(), tick.volatility(), tick.timeToMaturityYears())) {
                    accepted++;
                } else {
                    dropped++;
                }
            }
            assertEquals(8, accepted);
            assertEquals(4, dropped);
            assertEquals(8, pipeline.drain());
            assertEquals(8, pipeline.results().size());
            assertAccountingInvariants(pipeline.metrics(), 12, 8, 4, 8, 0, 0);
        }
    }

    @Test
    void seededTickSourceStreamsCleanlyThroughOffHeapBridge() {
        SeededTickSource source = SeededTickSource.withDefaults(42L);
        int count = 24;
        long[] ids = new long[count];
        double[] delta = new double[count];
        double[] gamma = new double[count];
        double[] vega = new double[count];
        double[] theta = new double[count];

        try (OffHeapTickStore store = OffHeapTickStore.allocate(count)) {
            source.writeBatch(store, 0L, count);
            int simdRows = OffHeapGreeksBridge.evaluateSlice(
                    store.slice(0L, count), count, ids, delta, gamma, vega, theta);
            assertTrue(simdRows > 0);
            for (int i = 0; i < count; i++) {
                assertEquals(i + 1L, ids[i]);
                assertTrue(Double.isFinite(delta[i]) && delta[i] >= 0.0 && delta[i] <= 1.0);
                assertTrue(Double.isFinite(gamma[i]) && gamma[i] >= 0.0);
                assertTrue(Double.isFinite(vega[i]) && vega[i] >= 0.0);
                assertTrue(Double.isFinite(theta[i]));
            }
        }
    }

    private static void assertFixtureOutputsMatch(
            List<FixtureRow> fixture,
            List<IndexedGreeks> outputs,
            boolean useScalarTolerance) {
        assertEquals(fixture.size(), outputs.size());
        long[] expectedIds = fixture.stream().mapToLong(FixtureRow::sequenceId).toArray();
        long[] actualIds = outputs.stream().mapToLong(IndexedGreeks::sequenceId).toArray();
        assertTrue(Arrays.equals(expectedIds, actualIds), "Output sequence IDs drifted from input order");

        for (int i = 0; i < fixture.size(); i++) {
            FixtureRow expectedRow = fixture.get(i);
            GreeksResult actual = outputs.get(i).greeks();
            if (useScalarTolerance) {
                Week3IntegrationFixture.assertMatchesExpected(
                        expectedRow.expected(),
                        actual.delta(), actual.gamma(), actual.vegaPerPoint(), actual.thetaPerDay(),
                        SCALAR_TOLERANCE);
            } else {
                Week3IntegrationFixture.assertWithinBudget(
                        expectedRow.expected(),
                        actual.delta(), actual.gamma(), actual.vegaPerPoint(), actual.thetaPerDay(),
                        SIMD_DELTA_BUDGET, SIMD_GAMMA_BUDGET, SIMD_VEGA_BUDGET, SIMD_THETA_BUDGET);
            }
        }

        // Explicitly confirm boundary kink (1023: T=0, S=K) retains NaN on undefined derivatives only.
        GreeksResult kink = outputs.get(22).greeks();
        assertEquals(1023L, outputs.get(22).sequenceId());
        assertTrue(Double.isNaN(kink.delta()));
        assertTrue(Double.isNaN(kink.gamma()));
        assertEquals(0.0, kink.vegaPerPoint());
        assertTrue(Double.isNaN(kink.thetaPerDay()));
    }

    private static void assertAccountingInvariants(
            IngestionMetrics metrics,
            long expectedSubmitted,
            long expectedAccepted,
            long expectedDropped,
            long expectedProcessed,
            long expectedFailed,
            long expectedFailedBatches) {
        assertEquals(expectedSubmitted, metrics.submittedTicks());
        assertEquals(expectedAccepted, metrics.acceptedTicks());
        assertEquals(expectedDropped, metrics.droppedTicks());
        assertEquals(expectedProcessed, metrics.processedTicks());
        assertEquals(expectedFailed, metrics.failedTicks());
        assertEquals(expectedFailedBatches, metrics.failedBatches());
        assertEquals(0L, metrics.inFlightTicks());
        assertEquals(metrics.submittedTicks(), metrics.acceptedTicks() + metrics.droppedTicks());
        assertEquals(metrics.acceptedTicks(), metrics.processedTicks() + metrics.failedTicks());
    }
}
