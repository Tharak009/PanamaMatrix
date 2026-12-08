package com.panamamatrix;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApplicationTest {
    @Test
    @ResourceLock(Resources.SYSTEM_OUT)
    void mainPrintsTheStartupBanner() {
        var output = new ByteArrayOutputStream();
        PrintStream originalOutput = System.out;

        try (var capturedOutput = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setOut(capturedOutput);
            try {
                Main.main(new String[0]);
            } finally {
                System.setOut(originalOutput);
            }
        }

        assertEquals("""
                ================================
                        PANAMAMATRIX
                Quantitative Pricing Engine
                ================================

                Project Version: 0.1.0-SNAPSHOT
                Development Phase: Week 1
                Application initialized successfully.
                """, output.toString(StandardCharsets.UTF_8));
    }
}
