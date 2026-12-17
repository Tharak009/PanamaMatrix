package com.panamamatrix.nativeapi;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.Objects;

import com.panamamatrix.OptionParameters;

/**
 * Downcall bindings to the {@code native_math} shared library using Project Panama's
 * {@link Linker} and {@link FunctionDescriptor} APIs.
 *
 * <p>When opened via {@link #openDefault()} or {@link #open(Path)}, this instance owns
 * a confined {@link Arena} that keeps the loaded native library alive until {@link #close()}.
 */
public final class NativeMathFunctions implements AutoCloseable {

    private static final FunctionDescriptor BINARY_FLOAT_DESCRIPTOR = FunctionDescriptor.of(
            ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT);

    private static final FunctionDescriptor ARRAY_BINARY_FLOAT_DESCRIPTOR = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG);

    private static final FunctionDescriptor ARRAY_PAYOFF_DESCRIPTOR = FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG);

    private static final FunctionDescriptor PRICING_FROM_NORMALS_DESCRIPTOR = FunctionDescriptor.of(
            ValueLayout.JAVA_DOUBLE,
            ValueLayout.ADDRESS, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE,
            ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE);

    private final Arena lifetimeArena;
    private final boolean ownsArena;
    private final MethodHandle multiplyValuesHandle;
    private final MethodHandle addValuesHandle;
    private final MethodHandle calculatePayoffHandle;
    private final MethodHandle multiplyFloatArraysHandle;
    private final MethodHandle addFloatArraysHandle;
    private final MethodHandle calculateCallPayoffsHandle;
    private final MethodHandle priceFromDoubleNormalsHandle;
    private final MethodHandle priceFromFloatNormalsHandle;

    private NativeMathFunctions(
            Arena lifetimeArena, boolean ownsArena, SymbolLookup lookup, Linker linker) {
        this.lifetimeArena = lifetimeArena;
        this.ownsArena = ownsArena;
        this.multiplyValuesHandle = downcall(linker, lookup, "multiply_values", BINARY_FLOAT_DESCRIPTOR);
        this.addValuesHandle = downcall(linker, lookup, "add_values", BINARY_FLOAT_DESCRIPTOR);
        this.calculatePayoffHandle = downcall(linker, lookup, "calculate_payoff", BINARY_FLOAT_DESCRIPTOR);
        this.multiplyFloatArraysHandle = downcall(
                linker, lookup, "multiply_float_arrays", ARRAY_BINARY_FLOAT_DESCRIPTOR);
        this.addFloatArraysHandle = downcall(
                linker, lookup, "add_float_arrays", ARRAY_BINARY_FLOAT_DESCRIPTOR);
        this.calculateCallPayoffsHandle = downcall(
                linker, lookup, "calculate_call_payoffs", ARRAY_PAYOFF_DESCRIPTOR);
        this.priceFromDoubleNormalsHandle = downcall(
                linker, lookup, "price_european_call_from_normals", PRICING_FROM_NORMALS_DESCRIPTOR);
        this.priceFromFloatNormalsHandle = downcall(
                linker, lookup, "price_european_call_from_float_normals", PRICING_FROM_NORMALS_DESCRIPTOR);
    }

    /**
     * Loads the default compiled {@code native_math} shared library and binds all exported symbols.
     *
     * @return a new {@link NativeMathFunctions} owning a confined {@link Arena}
     */
    public static NativeMathFunctions openDefault() {
        Arena arena = Arena.ofConfined();
        try {
            SymbolLookup lookup = NativeLibraryLoader.loadDefault(arena);
            return new NativeMathFunctions(arena, true, lookup, Linker.nativeLinker());
        } catch (Throwable failure) {
            arena.close();
            throw failure;
        }
    }

    /**
     * Loads the shared library at {@code libraryPath} and binds all exported symbols.
     *
     * @param libraryPath path to the compiled shared library
     * @return a new {@link NativeMathFunctions} owning a confined {@link Arena}
     */
    public static NativeMathFunctions open(Path libraryPath) {
        Objects.requireNonNull(libraryPath, "libraryPath must not be null");
        Arena arena = Arena.ofConfined();
        try {
            SymbolLookup lookup = NativeLibraryLoader.load(libraryPath, arena);
            return new NativeMathFunctions(arena, true, lookup, Linker.nativeLinker());
        } catch (Throwable failure) {
            arena.close();
            throw failure;
        }
    }

    /**
     * Binds all exported symbols from a caller-managed {@link SymbolLookup} without tracking
     * an {@link Arena}. Because the lookup's scope is not supplied, {@link #isOpen()} remains
     * {@code true} and downcall lifetime remains the caller's responsibility; prefer
     * {@link #bind(SymbolLookup, Arena)} when lifetime inspection is desired.
     *
     * @param lookup non-null {@link SymbolLookup} for {@code native_math}
     * @return a bound {@link NativeMathFunctions} instance without an owned {@link Arena}
     */
    public static NativeMathFunctions bind(SymbolLookup lookup) {
        Objects.requireNonNull(lookup, "lookup must not be null");
        return new NativeMathFunctions(null, false, lookup, Linker.nativeLinker());
    }

    /**
     * Binds all exported symbols from a caller-managed {@link SymbolLookup} and tracks
     * {@code lookupArena}'s scope liveness without closing it on {@link #close()}.
     *
     * @param lookup      non-null {@link SymbolLookup} for {@code native_math}
     * @param lookupArena live {@link Arena} whose scope backs {@code lookup}
     * @return a bound {@link NativeMathFunctions} instance observing {@code lookupArena}
     */
    public static NativeMathFunctions bind(SymbolLookup lookup, Arena lookupArena) {
        Objects.requireNonNull(lookup, "lookup must not be null");
        Objects.requireNonNull(lookupArena, "lookupArena must not be null");
        if (!lookupArena.scope().isAlive()) {
            throw new IllegalStateException("lookupArena scope must be alive when binding native symbols.");
        }
        return new NativeMathFunctions(lookupArena, false, lookup, Linker.nativeLinker());
    }

    /**
     * Returns whether this binding instance is open for native downcalls.
     *
     * @return {@code true} if no tracked arena is closed
     */
    public boolean isOpen() {
        return lifetimeArena == null || lifetimeArena.scope().isAlive();
    }

    /**
     * Calls C {@code multiply_values(a, b)}.
     */
    public float multiplyValues(float a, float b) {
        ensureOpen();
        try {
            return (float) multiplyValuesHandle.invokeExact(a, b);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    /**
     * Calls C {@code add_values(a, b)}.
     */
    public float addValues(float a, float b) {
        ensureOpen();
        try {
            return (float) addValuesHandle.invokeExact(a, b);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    /**
     * Calls C {@code calculate_payoff(stock, strike)}.
     */
    public float calculatePayoff(float stock, float strike) {
        ensureOpen();
        try {
            return (float) calculatePayoffHandle.invokeExact(stock, strike);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    /**
     * Calls C {@code multiply_float_arrays(a, b, result, count)} over native off-heap segments.
     */
    public void multiplyFloatArrays(MemorySegment a, MemorySegment b, MemorySegment result, long count) {
        ensureOpen();
        validateBuffer(a, count, Float.BYTES, ValueLayout.JAVA_FLOAT.byteAlignment(), false, "a");
        validateBuffer(b, count, Float.BYTES, ValueLayout.JAVA_FLOAT.byteAlignment(), false, "b");
        validateBuffer(result, count, Float.BYTES, ValueLayout.JAVA_FLOAT.byteAlignment(), true, "result");

        int status;
        try {
            status = (int) multiplyFloatArraysHandle.invokeExact(a, b, result, count);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
        if (status != 0) {
            throw new IllegalArgumentException("Native multiply_float_arrays rejected inputs (status=" + status + ")");
        }
    }

    /**
     * Calls C {@code add_float_arrays(a, b, result, count)} over native off-heap segments.
     */
    public void addFloatArrays(MemorySegment a, MemorySegment b, MemorySegment result, long count) {
        ensureOpen();
        validateBuffer(a, count, Float.BYTES, ValueLayout.JAVA_FLOAT.byteAlignment(), false, "a");
        validateBuffer(b, count, Float.BYTES, ValueLayout.JAVA_FLOAT.byteAlignment(), false, "b");
        validateBuffer(result, count, Float.BYTES, ValueLayout.JAVA_FLOAT.byteAlignment(), true, "result");

        int status;
        try {
            status = (int) addFloatArraysHandle.invokeExact(a, b, result, count);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
        if (status != 0) {
            throw new IllegalArgumentException("Native add_float_arrays rejected inputs (status=" + status + ")");
        }
    }

    /**
     * Calls C {@code calculate_call_payoffs(terminalPrices, strike, payoffs, count)} over native segments.
     */
    public void calculateCallPayoffs(
            MemorySegment terminalPrices, float strike, MemorySegment payoffs, long count) {
        ensureOpen();
        if (!Float.isFinite(strike) || strike < 0.0f) {
            throw new IllegalArgumentException("strike must be finite and nonnegative: " + strike);
        }
        validateBuffer(terminalPrices, count, Float.BYTES, ValueLayout.JAVA_FLOAT.byteAlignment(),
                false, "terminalPrices");
        validateBuffer(payoffs, count, Float.BYTES, ValueLayout.JAVA_FLOAT.byteAlignment(),
                true, "payoffs");

        int status;
        try {
            status = (int) calculateCallPayoffsHandle.invokeExact(terminalPrices, strike, payoffs, count);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
        if (status != 0) {
            throw new IllegalArgumentException(
                    "Native calculate_call_payoffs rejected inputs (status=" + status + ")");
        }
    }

    /**
     * Calls C {@code price_european_call_from_normals} with pre-generated {@code double} standard normal draws.
     */
    public double priceEuropeanCallFromNormals(
            MemorySegment normals, long count, OptionParameters parameters) {
        ensureOpen();
        Objects.requireNonNull(parameters, "parameters must not be null");
        validateBuffer(normals, count, Double.BYTES, ValueLayout.JAVA_DOUBLE.byteAlignment(),
                false, "normals");

        double premium;
        try {
            premium = (double) priceFromDoubleNormalsHandle.invokeExact(
                    normals,
                    count,
                    parameters.currentStockPrice(),
                    parameters.strikePrice(),
                    parameters.annualRiskFreeRate(),
                    parameters.annualVolatility(),
                    parameters.timeToMaturityYears());
        } catch (Throwable failure) {
            throw propagate(failure);
        }
        if (!Double.isFinite(premium) || premium < 0.0) {
            throw new ArithmeticException("Native pricing returned non-finite or negative premium: " + premium);
        }
        return premium;
    }

    /**
     * Calls C {@code price_european_call_from_float_normals} with pre-generated {@code float} standard normal draws.
     */
    public double priceEuropeanCallFromFloatNormals(
            MemorySegment normals, long count, OptionParameters parameters) {
        ensureOpen();
        Objects.requireNonNull(parameters, "parameters must not be null");
        validateBuffer(normals, count, Float.BYTES, ValueLayout.JAVA_FLOAT.byteAlignment(),
                false, "normals");

        double premium;
        try {
            premium = (double) priceFromFloatNormalsHandle.invokeExact(
                    normals,
                    count,
                    parameters.currentStockPrice(),
                    parameters.strikePrice(),
                    parameters.annualRiskFreeRate(),
                    parameters.annualVolatility(),
                    parameters.timeToMaturityYears());
        } catch (Throwable failure) {
            throw propagate(failure);
        }
        if (!Double.isFinite(premium) || premium < 0.0) {
            throw new ArithmeticException("Native float pricing returned non-finite or negative premium: " + premium);
        }
        return premium;
    }

    @Override
    public void close() {
        if (ownsArena && lifetimeArena.scope().isAlive()) {
            lifetimeArena.close();
        }
    }

    private static MethodHandle downcall(
            Linker linker, SymbolLookup lookup, String symbolName, FunctionDescriptor descriptor) {
        MemorySegment address = NativeLibraryLoader.findSymbol(lookup, symbolName);
        return linker.downcallHandle(address, descriptor);
    }

    private void ensureOpen() {
        if (!isOpen()) {
            throw new IllegalStateException("NativeMathFunctions arena has already been closed.");
        }
    }

    private static void validateBuffer(
            MemorySegment segment,
            long count,
            long elementBytes,
            long alignment,
            boolean requireWritable,
            String name) {
        Objects.requireNonNull(segment, name + " must not be null");
        if (count <= 0) {
            throw new IllegalArgumentException("count must be positive: " + count);
        }
        if (!segment.scope().isAlive()) {
            throw new IllegalStateException(name + " memory segment arena has already been closed.");
        }
        if (!segment.isNative()) {
            throw new IllegalArgumentException(name + " must be a native off-heap MemorySegment.");
        }
        if (requireWritable && segment.isReadOnly()) {
            throw new IllegalArgumentException(name + " must be writable.");
        }
        if (segment.address() % alignment != 0) {
            throw new IllegalArgumentException(
                    name + " address is not " + alignment + "-byte aligned: " + segment.address());
        }
        long capacity = segment.byteSize() / elementBytes;
        if (count > capacity) {
            throw new IndexOutOfBoundsException(
                    name + " element capacity " + capacity + " is smaller than requested count " + count);
        }
    }

    private static RuntimeException propagate(Throwable failure) {
        if (failure instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        if (failure instanceof Error error) {
            throw error;
        }
        return new IllegalStateException("Unexpected checked exception from native downcall", failure);
    }
}
