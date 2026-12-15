package com.panamamatrix.nativeapi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeLibraryLoaderTest {

    private static final List<String> EXPECTED_SYMBOLS = List.of(
            "multiply_values",
            "add_values",
            "calculate_payoff",
            "multiply_float_arrays",
            "add_float_arrays",
            "calculate_call_payoffs",
            "price_european_call_from_normals",
            "price_european_call_from_float_normals");

    @Test
    void mapsOperatingSystemNamesToExpectedLibraryFileNames() {
        assertEquals("native_math.dll", NativeLibraryLoader.platformLibraryFileName("Windows 11"));
        assertEquals("libnative_math.dylib", NativeLibraryLoader.platformLibraryFileName("Mac OS X"));
        assertEquals("libnative_math.so", NativeLibraryLoader.platformLibraryFileName("Linux"));
        assertEquals("libnative_math.so", NativeLibraryLoader.platformLibraryFileName(null));
    }

    @Test
    void honorsLibraryPathSystemPropertyOverrideAndFallsBackToBuildDirectory(@TempDir Path tempDir) {
        String previous = System.getProperty(NativeLibraryLoader.LIBRARY_PATH_PROPERTY);
        try {
            Path custom = tempDir.resolve("custom_math.dll");
            System.setProperty(NativeLibraryLoader.LIBRARY_PATH_PROPERTY, custom.toString());
            assertEquals(custom.toAbsolutePath().normalize(), NativeLibraryLoader.defaultLibraryPath());

            System.clearProperty(NativeLibraryLoader.LIBRARY_PATH_PROPERTY);
            Path fallback = NativeLibraryLoader.defaultLibraryPath();
            assertEquals(
                    Path.of("native", "build", NativeLibraryLoader.platformLibraryFileName())
                            .toAbsolutePath().normalize(),
                    fallback);
        } finally {
            if (previous == null) {
                System.clearProperty(NativeLibraryLoader.LIBRARY_PATH_PROPERTY);
            } else {
                System.setProperty(NativeLibraryLoader.LIBRARY_PATH_PROPERTY, previous);
            }
        }
    }

    @Test
    void rejectsNullMissingLibraryAndClosedArena(@TempDir Path tempDir) {
        try (Arena arena = Arena.ofConfined()) {
            assertThrows(NullPointerException.class, () -> NativeLibraryLoader.load(null, arena));
            assertThrows(NullPointerException.class,
                    () -> NativeLibraryLoader.load(Path.of("missing.dll"), null));

            Path missing = tempDir.resolve("does_not_exist.dll");
            IllegalStateException missingEx = assertThrows(IllegalStateException.class,
                    () -> NativeLibraryLoader.load(missing, arena));
            assertTrue(missingEx.getMessage().contains("Compiled native library not found"));
            assertFalse(Files.exists(missing));
        }

        Arena closedArena = Arena.ofConfined();
        closedArena.close();
        assertThrows(IllegalStateException.class,
                () -> NativeLibraryLoader.load(Path.of("native", "build", "native_math.dll"), closedArena));
    }

    @Test
    void validatesFindSymbolArguments() {
        SymbolLookup emptyLookup = name -> java.util.Optional.empty();
        assertThrows(NullPointerException.class, () -> NativeLibraryLoader.findSymbol(null, "add_values"));
        assertThrows(NullPointerException.class, () -> NativeLibraryLoader.findSymbol(emptyLookup, null));
        assertThrows(IllegalArgumentException.class, () -> NativeLibraryLoader.findSymbol(emptyLookup, "  "));
        assertThrows(IllegalStateException.class,
                () -> NativeLibraryLoader.findSymbol(emptyLookup, "non_existent_symbol"));
    }

    @Test
    void loadsCompiledNativeLibraryAndLocatesAllExportedSymbols() {
        Assumptions.assumeTrue(NativeLibraryLoader.isDefaultLibraryAvailable(),
                "Compiled native library not present at " + NativeLibraryLoader.defaultLibraryPath());

        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup lookup = NativeLibraryLoader.loadDefault(arena);
            for (String symbol : EXPECTED_SYMBOLS) {
                MemorySegment address = NativeLibraryLoader.findSymbol(lookup, symbol);
                assertTrue(address.address() != 0L, "Expected non-zero symbol address for " + symbol);
            }

            assertThrows(IllegalStateException.class,
                    () -> NativeLibraryLoader.findSymbol(lookup, "missing_native_symbol"));
        }
    }
}
