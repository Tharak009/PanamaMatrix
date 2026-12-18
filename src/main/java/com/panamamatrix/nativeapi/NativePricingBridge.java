package com.panamamatrix.nativeapi;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Random;

import com.panamamatrix.OptionParameters;

/**
 * Connects Java European call option pricing with the native C {@code native_math} library.
 *
 * <p>Implements the {@code (OptionParameters, int, long) -> double} pricing signature so it can be
 * supplied directly to {@code PricingComparisonBenchmark}, and also supports pricing directly from
 * caller-managed off-heap {@link MemorySegment} normal buffers.
 */
public final class NativePricingBridge implements AutoCloseable {

    private final NativeMathFunctions functions;
    private final boolean ownsFunctions;

    private NativePricingBridge(NativeMathFunctions functions, boolean ownsFunctions) {
        this.functions = Objects.requireNonNull(functions, "functions must not be null");
        this.ownsFunctions = ownsFunctions;
    }

    /**
     * Opens the default native shared library and creates a bridge owning its library lifetime.
     *
     * @return a ready-to-call {@link NativePricingBridge}
     */
    public static NativePricingBridge openDefault() {
        return new NativePricingBridge(NativeMathFunctions.openDefault(), true);
    }

    /**
     * Opens the shared library at {@code libraryPath} and creates a bridge owning its library lifetime.
     *
     * @param libraryPath path to compiled native shared library
     * @return a ready-to-call {@link NativePricingBridge}
     */
    public static NativePricingBridge open(Path libraryPath) {
        return new NativePricingBridge(NativeMathFunctions.open(libraryPath), true);
    }

    /**
     * Wraps a caller-managed {@link NativeMathFunctions} instance without taking ownership of its lifetime.
     *
     * @param functions non-null bound native functions
     * @return a bridge delegating calls to {@code functions}
     */
    public static NativePricingBridge using(NativeMathFunctions functions) {
        return new NativePricingBridge(functions, false);
    }

    /**
     * Exposes the underlying native math bindings.
     *
     * @return underlying {@link NativeMathFunctions}
     */
    public NativeMathFunctions functions() {
        return functions;
    }

    /**
     * Prices a European call option by generating seeded standard normal draws into an off-heap
     * native buffer and invoking {@code price_european_call_from_normals} in C.
     *
     * @param parameters      validated option parameters
     * @param simulationCount positive number of simulated paths
     * @param seed            seed for the reproducible {@link Random} Gaussian sequence
     * @return discounted average European call payoff computed in native C
     */
    public double priceEuropeanCall(OptionParameters parameters, int simulationCount, long seed) {
        Objects.requireNonNull(parameters, "parameters must not be null");
        if (simulationCount <= 0) {
            throw new IllegalArgumentException("simulationCount must be positive: " + simulationCount);
        }
        if (!functions.isOpen()) {
            throw new IllegalStateException("NativePricingBridge has already been closed.");
        }

        try (Arena drawArena = Arena.ofConfined()) {
            MemorySegment normals = drawArena.allocate(ValueLayout.JAVA_DOUBLE, simulationCount);
            Random random = new Random(seed);
            for (int i = 0; i < simulationCount; i++) {
                normals.setAtIndex(ValueLayout.JAVA_DOUBLE, i, random.nextGaussian());
            }
            return functions.priceEuropeanCallFromNormals(normals, simulationCount, parameters);
        }
    }

    /**
     * Prices a European call option from a caller-owned off-heap buffer of {@code double} standard normal draws.
     *
     * @param normalsBuffer   native 8-byte aligned {@link MemorySegment} holding at least {@code count} doubles
     * @param count           positive number of draws to evaluate
     * @param parameters      validated option parameters
     * @return discounted average European call payoff computed in native C
     */
    public double priceEuropeanCallFromNormals(
            MemorySegment normalsBuffer, long count, OptionParameters parameters) {
        return functions.priceEuropeanCallFromNormals(normalsBuffer, count, parameters);
    }

    /**
     * Prices a European call option from a caller-owned off-heap buffer of {@code float} standard normal draws.
     *
     * @param floatNormalsBuffer native 4-byte aligned {@link MemorySegment} holding at least {@code count} floats
     * @param count              positive number of draws to evaluate
     * @param parameters         validated option parameters
     * @return discounted average European call payoff computed in native C
     */
    public double priceEuropeanCallFromFloatNormals(
            MemorySegment floatNormalsBuffer, long count, OptionParameters parameters) {
        return functions.priceEuropeanCallFromFloatNormals(floatNormalsBuffer, count, parameters);
    }

    /**
     * Closes the owned {@link NativeMathFunctions} if created via {@link #openDefault()} or {@link #open(Path)}.
     */
    @Override
    public void close() {
        if (ownsFunctions) {
            functions.close();
        }
    }
}
