package com.panamamatrix.memory;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryAllocationDemoTest {

    @Test
    void verifiesSmallOneMebibyteAllocationAndOutputFormat() {
        var bytes = new ByteArrayOutputStream();
        MemoryAllocationDemo.VerificationSummary summary;
        try (var out = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            summary = MemoryAllocationDemo.verifyAndPrint(1L * 1024L * 1024L, out);
        }

        assertEquals(1_048_576L, summary.allocatedBytes());
        assertEquals(262_144L, summary.floatCapacity());
        assertEquals(100.5f, summary.firstValue());
        assertEquals(120.3f, summary.secondValue());
        assertEquals(256.75f, summary.middleValue());
        assertEquals(999.25f, summary.lastValue());
        assertTrue(summary.verificationPass());
        assertTrue(summary.arenaClosed());

        String output = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("Allocated memory: 1048576 bytes (262144 floats)"));
        assertTrue(output.contains("Index 0 (byte offset 0): 100.5"));
        assertTrue(output.contains("Index 1 (byte offset 4): 120.3"));
        assertTrue(output.contains("Read verification: PASSED"));
        assertTrue(output.contains("Arena closed: SUCCESS"));
    }

    @Test
    void handlesMinimalCapacities() {
        MemoryAllocationDemo.VerificationSummary oneFloat = MemoryAllocationDemo.verifyAllocation(Float.BYTES);
        assertEquals(1L, oneFloat.floatCapacity());
        assertEquals(100.5f, oneFloat.firstValue());
        assertTrue(oneFloat.verificationPass());
        assertTrue(oneFloat.arenaClosed());

        MemoryAllocationDemo.VerificationSummary twoFloats = MemoryAllocationDemo.verifyAllocation(2L * Float.BYTES);
        assertEquals(2L, twoFloats.floatCapacity());
        assertEquals(100.5f, twoFloats.firstValue());
        assertEquals(999.25f, twoFloats.lastValue());
        assertTrue(twoFloats.verificationPass());
        assertTrue(twoFloats.arenaClosed());

        MemoryAllocationDemo.VerificationSummary threeFloats = MemoryAllocationDemo.verifyAllocation(3L * Float.BYTES);
        assertEquals(3L, threeFloats.floatCapacity());
        assertEquals(100.5f, threeFloats.firstValue());
        assertEquals(256.75f, threeFloats.middleValue());
        assertEquals(999.25f, threeFloats.lastValue());
        assertTrue(threeFloats.verificationPass());
        assertTrue(threeFloats.arenaClosed());
    }

    @Test
    void noArgumentsAndSmallFlagRunOnlyTheSafeOneMebibyteDemo() {
        String defaultOutput = runAndCaptureOutput(new String[0]);
        String smallOutput = runAndCaptureOutput(new String[]{"--small"});

        assertTrue(defaultOutput.contains("Allocated memory: 1048576 bytes (262144 floats)"));
        assertTrue(defaultOutput.contains("Arena closed: SUCCESS"));
        assertTrue(smallOutput.contains("Allocated memory: 1048576 bytes (262144 floats)"));
        assertTrue(smallOutput.contains("Read verification: PASSED"));
    }

    @Test
    void largeAndProgressiveModesRequireExplicitFlagsWithoutAllocatingDuringParsing() {
        MemoryAllocationDemo.DemoOptions twoGib =
                MemoryAllocationDemo.parseArguments(new String[]{"--2gib"});
        MemoryAllocationDemo.DemoOptions progressive =
                MemoryAllocationDemo.parseArguments(new String[]{"--progressive"});

        assertEquals(MemoryAllocationDemo.TWO_GIB_BYTES, twoGib.byteSize());
        assertFalse(twoGib.progressive());
        assertTrue(progressive.progressive());
    }

    @Test
    void acceptsValidCustomByteSizeAndRejectsInvalidCliArguments() {
        String output = runAndCaptureOutput(new String[]{"--bytes=16"});
        assertTrue(output.contains("Allocated memory: 16 bytes (4 floats)"));
        assertTrue(output.contains("Arena closed: SUCCESS"));

        assertThrows(IllegalArgumentException.class,
                () -> MemoryAllocationDemo.parseArguments(new String[]{"--unknown"}));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryAllocationDemo.parseArguments(new String[]{"--small", "--extra"}));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryAllocationDemo.parseArguments(new String[]{null}));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryAllocationDemo.parseArguments(new String[]{"--bytes=bad"}));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryAllocationDemo.parseArguments(new String[]{"--bytes=0"}));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryAllocationDemo.parseArguments(new String[]{"--bytes=3"}));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryAllocationDemo.parseArguments(new String[]{"--bytes=9223372036854775808"}));
    }

    @Test
    void failedVerificationCannotBeReportedAsSuccessful() {
        var verificationFailed = new MemoryAllocationDemo.VerificationSummary(
                Float.BYTES, 1L, 0.0f, 0.0f, 0.0f, 0.0f, false, true);
        var arenaCloseFailed = new MemoryAllocationDemo.VerificationSummary(
                Float.BYTES, 1L, 100.5f, 100.5f, 100.5f, 100.5f, true, false);

        assertThrows(IllegalStateException.class,
                () -> MemoryAllocationDemo.requireSuccessful(verificationFailed));
        assertThrows(IllegalStateException.class,
                () -> MemoryAllocationDemo.requireSuccessful(arenaCloseFailed));
    }

    @Test
    @Tag("large-memory")
    @EnabledIfSystemProperty(named = "panama.largeMemoryTest", matches = "true")
    void verifiesFullTwoGibibyteAllocationAndReleasesArena() {
        var bytes = new ByteArrayOutputStream();
        MemoryAllocationDemo.VerificationSummary summary;
        try (var out = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            summary = MemoryAllocationDemo.verifyAndPrint(MemoryAllocationDemo.TWO_GIB_BYTES, out);
        }

        assertEquals(2_147_483_648L, summary.allocatedBytes());
        assertEquals(536_870_912L, summary.floatCapacity());
        assertEquals(100.5f, summary.firstValue());
        assertEquals(120.3f, summary.secondValue());
        assertEquals(256.75f, summary.middleValue());
        assertEquals(999.25f, summary.lastValue());
        assertTrue(summary.verificationPass());
        assertTrue(summary.arenaClosed());

        String output = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("Allocated memory: 2147483648 bytes (536870912 floats)"));
        assertTrue(output.contains("Middle index 268435456 (byte offset 1073741824): 256.75"));
        assertTrue(output.contains("Last index 536870911 (byte offset 2147483644): 999.25"));
        assertTrue(output.contains("Read verification: PASSED"));
        assertTrue(output.contains("Arena closed: SUCCESS"));
    }

    private static String runAndCaptureOutput(String[] arguments) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            MemoryAllocationDemo.run(arguments, out);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
