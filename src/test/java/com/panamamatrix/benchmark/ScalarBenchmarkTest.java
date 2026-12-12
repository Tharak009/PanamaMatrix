package com.panamamatrix.benchmark;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScalarBenchmarkTest {
    @Test
    void passesTheOperationCountToEveryRoundAndRecordsOnlyMeasuredTimes() {
        var operationsSeen = new ArrayList<Integer>();
        var timestamps = LongStream.of(100, 110, 200, 230, 300, 340, 400, 460, 500, 590).iterator();
        BenchmarkResult result = ScalarBenchmark.run("test workload", 12, 3, 5, count -> {
            operationsSeen.add(count);
            return Math.sqrt(count);
        }, timestamps::nextLong);

        assertEquals(Collections.nCopies(8, 12), operationsSeen);
        assertEquals("test workload", result.name());
        assertEquals(12, result.operationsPerTrial());
        assertEquals(3, result.warmupRounds());
        assertEquals(5, result.measuredRounds());
        assertEquals(List.of(10L, 30L, 40L, 60L, 90L), result.measuredTimesNanos());
        assertEquals(46.0, result.averageNanos());
        assertFalse(timestamps.hasNext());
    }

    @Test
    void callsTheClockImmediatelyBeforeAndAfterTheMeasuredWorkload() {
        var events = new ArrayList<String>();
        BenchmarkResult result = ScalarBenchmark.run("order", 12, 1, 1, count -> {
            events.add("workload");
            return count;
        }, () -> {
            events.add("clock");
            return events.size() * 10L;
        });

        assertEquals(List.of("workload", "clock", "workload", "clock"), events);
        assertEquals(List.of(20L), result.measuredTimesNanos());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveOperationCounts(int count) {
        assertThrows(IllegalArgumentException.class,
                () -> ScalarBenchmark.run("test", count, 0, 1, ScalarBenchmarkTest::unexpectedWorkload));
    }

    @Test
    void rejectsNegativeWarmupRounds() {
        assertThrows(IllegalArgumentException.class,
                () -> ScalarBenchmark.run("test", 1, -1, 1, ScalarBenchmarkTest::unexpectedWorkload));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveMeasuredRounds(int rounds) {
        assertThrows(IllegalArgumentException.class,
                () -> ScalarBenchmark.run("test", 1, 0, rounds, ScalarBenchmarkTest::unexpectedWorkload));
    }

    @Test
    void rejectsNullWorkloads() {
        assertThrows(NullPointerException.class, () -> ScalarBenchmark.run("test", 1, 0, 1, null));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void propagatesTheOriginalExceptionAndStopsAtTheFailedRound(int failingInvocation) {
        var invocations = new AtomicInteger();
        var clock = new AtomicInteger();
        var workloadFailure = new ArithmeticException("workload failed");

        var thrown = assertThrows(ArithmeticException.class,
                () -> ScalarBenchmark.run("test", 1, 1, 4, count -> {
                    if (invocations.incrementAndGet() == failingInvocation) {
                        throw workloadFailure;
                    }
                    return count;
                }, clock::incrementAndGet));

        assertSame(workloadFailure, thrown);
        assertEquals(failingInvocation, invocations.get());
    }

    @Test
    void failsClearlyWhenTheTimerCannotResolveATrial() {
        var thrown = assertThrows(IllegalStateException.class,
                () -> ScalarBenchmark.run("test", 1, 0, 1, count -> count, () -> 10L));

        assertTrue(thrown.getMessage().contains("Measured trial 1"));
    }

    private static Object unexpectedWorkload(int count) {
        throw new AssertionError("invalid configuration executed the workload");
    }
}
