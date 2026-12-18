# Week 2 — Native C Library Integration Guide

**Owner:** Member 2 — Native C Integration Developer (`src/main/c` & `com.panamamatrix.nativeapi`)  
**Java / API Baseline:** Java 25 LTS Project Panama Foreign Function & Memory (FFM) API (`Arena`, `Linker`, `SymbolLookup`, `FunctionDescriptor`, `MemorySegment`)  
**Native Standard:** C11 (`native_math.h` / `native_math.c`)

## 1. Overview & Architecture

The native integration module bridges Java 25 directly to a compiled C shared library (`native_math`) without JNI boilerplate or wrapper headers:

| Component | Path | Responsibility |
| --- | --- | --- |
| C Header | `src/main/c/native_math.h` | Declares exported C functions with `PANAMA_EXPORT` (`__declspec(dllexport)` on Windows) and fixed-width `<stdint.h>` integer types. |
| C Implementation | `src/main/c/native_math.c` | Implements scalar math, contiguous off-heap array operations, payoff kernels, and risk-neutral GBM European call pricing (with log-space discount underflow recovery). |
| Build Configuration | `native/build-native.ps1`, `native/build-native.sh`, `native/Makefile` | Compiles `native_math.c` into `native/build/native_math.dll` (Windows), `libnative_math.so` (Linux), or `libnative_math.dylib` (macOS). |
| Library Loader | `com.panamamatrix.nativeapi.NativeLibraryLoader` | Resolves platform library paths (`-Dpanama.native.library.path` or `native/build/`) and loads exported symbols via `SymbolLookup.libraryLookup`. |
| FFM Downcalls | `com.panamamatrix.nativeapi.NativeMathFunctions` | Binds all 8 C functions via `Linker.nativeLinker()` and validates native off-heap `MemorySegment` liveness, alignment, writability, and capacity before every call. |
| Pricing Bridge | `com.panamamatrix.nativeapi.NativePricingBridge` | Exposes `priceEuropeanCall(OptionParameters, int, long)` (matching `PricingFunction`) and off-heap `MemorySegment` pricing entry points. |

## 2. Prerequisites & Toolchain Setup

Java 25 runs in 64-bit (`amd64`), so the compiled shared library **must** be 64-bit (`pei-x86-64` on Windows):
- **Windows:** Install a 64-bit C compiler such as WinLibs `x86_64` GCC (for example, `winget install BrechtSanders.WinLibs.POSIX.UCRT`, verified with GCC `16.2.0` `x86_64-w64-mingw32-gcc.exe`), LLVM `clang`, or MSVC `cl.exe`. Legacy 32-bit MinGW (`mingw32`) cannot target 64-bit Java 25 and is automatically skipped by `native/build-native.ps1`.
- **Linux / macOS:** `gcc`, `clang`, or `cc` with C11 and `-lm`.

## 3. Building the Shared Library

Run from the repository root (`PanamaMatrix/`):

### Windows (PowerShell — Recommended)

```powershell
powershell -ExecutionPolicy Bypass -File .\native\build-native.ps1
```

Expected output (verified locally with WinLibs `x86_64-w64-mingw32-gcc.exe`):
- `Built shared library: ...\native\build\native_math.dll (50692 bytes)`
- `file format pei-x86-64`

### GNU Make (Windows or POSIX)

```powershell
# Windows with 64-bit MinGW-w64 GCC
mingw32-make -C native CC=x86_64-w64-mingw32-gcc clean all

# Linux / macOS
make -C native clean all
```

`native/Makefile` tracks both `src/main/c/native_math.c` and `src/main/c/native_math.h` so header-only edits trigger an automatic rebuild.

### POSIX Shell (Linux / macOS / MSYS)

```sh
sh ./native/build-native.sh
```

Compiled shared libraries under `native/build/` are ignored by `.gitignore` and regenerated locally via the scripts above.

## 4. Exported C Functions & Java FFM ABI Mapping

| C Function | C Signature | Panama `FunctionDescriptor` |
| --- | --- | --- |
| `multiply_values` | `float (float, float)` | `(JAVA_FLOAT, JAVA_FLOAT) -> JAVA_FLOAT` |
| `add_values` | `float (float, float)` | `(JAVA_FLOAT, JAVA_FLOAT) -> JAVA_FLOAT` |
| `calculate_payoff` | `float (float, float)` | `(JAVA_FLOAT, JAVA_FLOAT) -> JAVA_FLOAT` |
| `multiply_float_arrays` | `int32_t (const float*, const float*, float*, int64_t)` | `(ADDRESS, ADDRESS, ADDRESS, JAVA_LONG) -> JAVA_INT` |
| `add_float_arrays` | `int32_t (const float*, const float*, float*, int64_t)` | `(ADDRESS, ADDRESS, ADDRESS, JAVA_LONG) -> JAVA_INT` |
| `calculate_call_payoffs` | `int32_t (const float*, float, float*, int64_t)` | `(ADDRESS, JAVA_FLOAT, ADDRESS, JAVA_LONG) -> JAVA_INT` |
| `price_european_call_from_normals` | `double (const double*, int64_t, double, double, double, double, double)` | `(ADDRESS, JAVA_LONG, JAVA_DOUBLE×5) -> JAVA_DOUBLE` |
| `price_european_call_from_float_normals` | `double (const float*, int64_t, double, double, double, double, double)` | `(ADDRESS, JAVA_LONG, JAVA_DOUBLE×5) -> JAVA_DOUBLE` |

Using `<stdint.h>` (`int32_t`, `int64_t`) guarantees consistent 32-bit and 64-bit integer widths across Windows LLP64 and Linux/macOS LP64 ABIs.

## 5. Java Usage & Lifetime Rules

```java
OptionParameters params = new OptionParameters(100.0, 100.0, 0.05, 0.20, 1.0);
try (NativePricingBridge bridge = NativePricingBridge.openDefault()) {
    double premium = bridge.priceEuropeanCall(params, 10_000, 42L);
}
```

- **Library & Arena ownership:** `openDefault()` and `open(Path)` own a confined `Arena` that stays alive until `close()`. When using caller-managed loading, prefer `NativeMathFunctions.bind(lookup, lookupArena)` so `isOpen()` tracks `lookupArena` without closing it.
- **Buffer validation:** Array and normal-draw buffers must be live, native off-heap, properly aligned (`4` bytes for `float`, `8` bytes for `double`), writable for output targets, and sized for `count` elements using `long` arithmetic.
- **Override path & native access flag:** Pass `-Dpanama.native.library.path=<path>` to override the library location, and pass `--enable-native-access=ALL-UNNAMED` when running Java 25 to avoid restricted FFM method warnings.

## 6. Final Verification Results

Verified after building `native/build/native_math.dll` on Windows 11 (`amd64`), JDK `25.0.1`, Apache Maven `3.9.16`:

```powershell
mvn clean verify
```

| Test Suite | Run | Failures | Errors | Skipped | Elapsed |
| --- | ---: | ---: | ---: | ---: | ---: |
| `com.panamamatrix.nativeapi.NativeLibraryLoaderTest` | 5 | 0 | 0 | 0 | `0.028 s` |
| `com.panamamatrix.nativeapi.NativePricingBridgeTest` | 4 | 0 | 0 | 0 | `0.046 s` |
| `com.panamamatrix.nativeapi.NativeIntegrationTest` | 5 | 0 | 0 | 0 | `0.116 s` |
| **Full Repository (`mvn clean verify`)** | **101** | **0** | **0** | **2** | **`7.539 s` (`BUILD SUCCESS`)** |

*(The 2 skipped tests are the opt-in Week 1 large-memory tests in `FloatMemoryStoreUnitTest` and `MemoryAllocationDemoTest`; all 14 native integration, loader, and pricing-bridge tests ran and passed.)*
