package com.panamamatrix.nativeapi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/**
 * Resolves and loads the compiled {@code native_math} shared library using Project Panama's
 * {@link SymbolLookup} API.
 *
 * <p>Library resolution checks the {@value #LIBRARY_PATH_PROPERTY} system property first, then
 * falls back to {@code native/build/<platform-library-name>} relative to the working directory.
 */
public final class NativeLibraryLoader {

    /**
     * System property allowing callers or tests to override the compiled shared library path.
     */
    public static final String LIBRARY_PATH_PROPERTY = "panama.native.library.path";

    private static final String LIBRARY_BASE_NAME = "native_math";

    private NativeLibraryLoader() {
    }

    /**
     * Returns the expected shared library file name for the current operating system.
     *
     * @return {@code native_math.dll} on Windows, {@code libnative_math.dylib} on macOS, or
     *         {@code libnative_math.so} on other POSIX platforms
     */
    public static String platformLibraryFileName() {
        return platformLibraryFileName(System.getProperty("os.name", ""));
    }

    static String platformLibraryFileName(String osName) {
        String normalized = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        if (normalized.contains("win")) {
            return LIBRARY_BASE_NAME + ".dll";
        }
        if (normalized.contains("mac") || normalized.contains("darwin")) {
            return "lib" + LIBRARY_BASE_NAME + ".dylib";
        }
        return "lib" + LIBRARY_BASE_NAME + ".so";
    }

    /**
     * Resolves the library path from {@value #LIBRARY_PATH_PROPERTY} if set and non-blank,
     * otherwise returning {@code native/build/<platform-library-name>}.
     *
     * @return normalized absolute path where the native shared library is expected
     */
    public static Path defaultLibraryPath() {
        String configuredPath = System.getProperty(LIBRARY_PATH_PROPERTY);
        if (configuredPath != null && !configuredPath.isBlank()) {
            return Path.of(configuredPath.trim()).toAbsolutePath().normalize();
        }
        return Path.of("native", "build", platformLibraryFileName()).toAbsolutePath().normalize();
    }

    /**
     * Returns whether the resolved default native shared library file currently exists on disk.
     *
     * @return {@code true} if {@link #defaultLibraryPath()} points to an existing regular file
     */
    public static boolean isDefaultLibraryAvailable() {
        return Files.isRegularFile(defaultLibraryPath());
    }

    /**
     * Loads the default native shared library into a {@link SymbolLookup} bound to {@code arena}.
     *
     * @param arena lifetime scope controlling when the loaded native library may be unloaded
     * @return {@link SymbolLookup} for locating exported C symbols
     * @throws NullPointerException  if {@code arena} is {@code null}
     * @throws IllegalStateException if {@code arena} is closed or the native library file does not exist
     */
    public static SymbolLookup loadDefault(Arena arena) {
        return load(defaultLibraryPath(), arena);
    }

    /**
     * Loads the shared library at {@code libraryPath} into a {@link SymbolLookup} bound to {@code arena}.
     *
     * @param libraryPath path to the compiled shared library ({@code .dll}, {@code .so}, or {@code .dylib})
     * @param arena       lifetime scope controlling when the loaded native library may be unloaded
     * @return {@link SymbolLookup} for locating exported C symbols
     * @throws NullPointerException  if {@code libraryPath} or {@code arena} is {@code null}
     * @throws IllegalStateException if {@code arena} is closed or {@code libraryPath} is not a regular file
     * @throws IllegalArgumentException if the OS rejects loading the library (for example, wrong architecture)
     */
    public static SymbolLookup load(Path libraryPath, Arena arena) {
        Objects.requireNonNull(libraryPath, "libraryPath must not be null");
        Objects.requireNonNull(arena, "arena must not be null");

        if (!arena.scope().isAlive()) {
            throw new IllegalStateException("Arena scope must be alive before loading native library.");
        }

        Path normalizedPath = libraryPath.toAbsolutePath().normalize();
        if (!Files.isRegularFile(normalizedPath)) {
            throw new IllegalStateException(
                    "Compiled native library not found at: " + normalizedPath
                            + ". Build it first with native/build-native.ps1 (Windows) or native/build-native.sh (POSIX).");
        }

        return SymbolLookup.libraryLookup(normalizedPath, arena);
    }

    /**
     * Finds a required exported symbol in {@code lookup}.
     *
     * @param lookup     non-null native {@link SymbolLookup}
     * @param symbolName non-null, non-blank exported C function name
     * @return memory segment representing the native symbol address
     * @throws NullPointerException     if {@code lookup} or {@code symbolName} is {@code null}
     * @throws IllegalArgumentException if {@code symbolName} is blank
     * @throws IllegalStateException    if the symbol is missing from the loaded library
     */
    public static MemorySegment findSymbol(SymbolLookup lookup, String symbolName) {
        Objects.requireNonNull(lookup, "lookup must not be null");
        Objects.requireNonNull(symbolName, "symbolName must not be null");
        if (symbolName.isBlank()) {
            throw new IllegalArgumentException("symbolName must not be blank");
        }
        return lookup.find(symbolName)
                .orElseThrow(() -> new IllegalStateException(
                        "Required native symbol not found in library: " + symbolName));
    }
}
