# Week 1 Day 1 — Off-Heap Memory API & Arena Ownership Contract

**Owner:** Member 1 (Core Memory Developer — Off-heap allocation, `Arena` lifecycle, and float read/write operations)  
**Target Package:** `com.panamamatrix.memory`  
**Java / API Baseline:** Java 25 LTS Foreign Function & Memory (FFM) API (`java.lang.foreign.Arena`, `MemorySegment`, `ValueLayout.JAVA_FLOAT`)

## 1. Purpose

This document defines the Day 1 agreed memory module API, validation contract, and `Arena` ownership rules so Member 2 (pricing) and Member 3 (testing, benchmarking, and integration) can design tests and integration skeletons ahead of Days 2–5 implementation.

## 2. Planned Classes (Days 2–5)

| Class | Planned Day | Responsibility |
| --- | --- | --- |
| `OffHeapMemoryManager` | Day 2 | Configurable off-heap allocation, input validation, aligned native allocation via `Arena.ofConfined()`, and deterministic release (`AutoCloseable`). |
| `FloatMemoryStore` | Days 3–4 | Index-validated single and bulk `float` read/write operations over a `MemorySegment` using `ValueLayout.JAVA_FLOAT` and `long` byte-offset arithmetic (`index * Float.BYTES`). |
| `MemoryAllocationDemo` | Days 5 & 7 | Progressive allocation demonstration up to 2 GiB (`2,147,483,648` bytes / `536,870,912` floats), boundary read/write verification (first, middle, last), and clean `Arena` closure. |

## 3. Agreed Public API Signatures

### 3.1 `com.panamamatrix.memory.OffHeapMemoryManager`

Implements `AutoCloseable`:

- `public static OffHeapMemoryManager allocateFloats(long floatCount)` — allocates contiguous native memory for `floatCount` elements (`floatCount * Float.BYTES` bytes), aligned to `ValueLayout.JAVA_FLOAT.byteAlignment()`.
- `public static OffHeapMemoryManager allocateBytes(long byteSize)` — allocates contiguous native memory of `byteSize` bytes (must be `> 0` and a multiple of `Float.BYTES` when backing float storage).
- `public MemorySegment segment()` — returns the managed off-heap `MemorySegment`.
- `public long byteSize()` — returns total allocated size in bytes.
- `public long floatCapacity()` — returns `byteSize() / Float.BYTES`.
- `public boolean isOpen()` — returns whether the underlying `Arena` scope is still alive.
- `public void close()` — closes the confined `Arena`, releasing native memory immediately without waiting for GC.

### 3.2 `com.panamamatrix.memory.FloatMemoryStore`

- `public FloatMemoryStore(MemorySegment segment)` — wraps a non-null `MemorySegment` whose `byteSize()` is `> 0` and aligned/divisible by `Float.BYTES`.
- `public long capacity()` — returns total number of `float` slots (`segment.byteSize() / Float.BYTES`).
- `public float get(long index)` — reads one `float` at byte offset `index * Float.BYTES`.
- `public void set(long index, float value)` — writes one `float` at byte offset `index * Float.BYTES`.
- `public void writeBulk(long startIndex, float[] values)` — writes a batch of floats starting at `startIndex` using `MemorySegment.copy` or chunked writes without requiring a full-size heap array.
- `public void writeBulk(long startIndex, float[] values, int offset, int length)` — writes a slice of `values` starting at `startIndex`.

## 4. Input Validation & Exception Contract

Agreed behavior for Member 3's unit tests (`FloatMemoryStoreTest`, `MemoryLifecycleTest`, `MemoryIntegrationTest`):

- **Invalid allocation size (`<= 0`, non-multiple of 4 bytes for float store, or `floatCount * 4L` `long` overflow):** throws `IllegalArgumentException`.
- **Null `MemorySegment` or `float[]`:** throws `NullPointerException`.
- **Negative or out-of-range float index (`index < 0 || index >= capacity()`):** throws `IndexOutOfBoundsException`.
- **`writeBulk` validation order & partial-write guarantee:**
  1. Source array null check (`Objects.requireNonNull(values)`) -> `NullPointerException`.
  2. Source slice check (`Objects.checkFromIndexSize(offset, length, values.length)`) -> `IndexOutOfBoundsException`.
  3. Destination range check (`Objects.checkFromIndexSize(startIndex, (long) length, capacity())`) -> `IndexOutOfBoundsException` (safely handles `Long.MIN_VALUE`, `Long.MAX_VALUE`, and one-element overruns without `long` wrap).
  4. Native copy via `MemorySegment.copy(...)` -> FFM enforces liveness (`IllegalStateException`), thread confinement (`WrongThreadException`), and mutability/alignment (`IllegalArgumentException` on read-only or misaligned slices).
  - Because checks 1–3 complete before step 4, rejected calls never partially modify destination memory.
  - **Zero-length copy (`length == 0`):** allows valid one-past-end bounds (`offset == values.length` and `startIndex == capacity()`), writes nothing, and still runs null, bounds, liveness, thread-confinement, mutability (`IllegalArgumentException` on read-only), and alignment (`IllegalArgumentException` on misaligned slice) checks.
- **Read/write/segment access after `Arena` closure (`close()`):** throws `IllegalStateException`.

## 5. `Arena` Ownership & Lifecycle Rules

1. **Confined ownership:** `OffHeapMemoryManager` uses `Arena.ofConfined()`. Only the thread that creates the manager may access its `MemorySegment` or call `close()`. Cross-thread access throws `WrongThreadException`.
2. **Deterministic release:** Callers must manage `OffHeapMemoryManager` via `try-with-resources` or call `close()` in a `finally` block. Calling `close()` after the arena is already closed is a no-op; calling `close()` on a live arena from a non-owning thread throws `WrongThreadException`.
3. **64-bit (`long`) addressing:** All byte offsets and capacities use `long` arithmetic (`index * (long) Float.BYTES`), because `2 GiB = 2,147,483,648` bytes exceeds `Integer.MAX_VALUE` (`2,147,483,647`).
4. **Progressive scaling & opt-in large-memory tests:**
   - Default `mvn test` / `mvn clean verify` runs small-memory unit tests (up to `1 MiB` = `262,144` floats via chunked bulk writes).
   - Progressive scaling (`1 MiB -> 64 MiB -> 256 MiB -> 1 GiB`) is opt-in via `-Dpanama.scaleTest=true`.
   - Full `2 GiB` (`2,147,483,648` bytes = `536,870,912` floats) verification is opt-in (gated behind `-Dpanama.largeMemoryTest=true` / JUnit `@Tag("large-memory")`) so default builds stay safe on constrained environments.
