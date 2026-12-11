# Week 1 Day 7 — Off-Heap Memory Demonstration & Verification Evidence

**Owner:** Member 1 (`com.panamamatrix.memory`)  
**Scope:** Native off-heap allocation, `Arena.ofConfined()` lifecycle, indexed/bulk `float` storage, progressive scaling (`1 MiB -> 2 GiB`), and deterministic release.

## 1. Environment

| Parameter | Observed Value |
| --- | --- |
| JDK | Oracle Java `25.0.1` LTS (`build 25.0.1+8-LTS-27`, 64-Bit Server VM) |
| Build Tool | Apache Maven `3.9.16` |
| CPU | `13th Gen Intel(R) Core(TM) i5-13420H` |
| System RAM | `15.68 GiB` total visible physical memory |
| Operating System | Windows 11 (`amd64`) |

## 2. Implemented Off-Heap Memory Module

- [`OffHeapMemoryManager.java`](../src/main/java/com/panamamatrix/memory/OffHeapMemoryManager.java) — Allocates contiguous, 4-byte aligned native memory using `Arena.ofConfined()`, validates positive/aligned/non-overflowing sizes, enforces thread confinement, and releases native memory deterministically via `AutoCloseable.close()`.
- [`FloatMemoryStore.java`](../src/main/java/com/panamamatrix/memory/FloatMemoryStore.java) — Reads and writes single floats (`get`, `set`) and chunked batches (`writeBulk`) via `ValueLayout.JAVA_FLOAT` and `long` byte offsets (`index * Float.BYTES`), validating bounds before mutating memory.
- [`MemoryAllocationDemo.java`](../src/main/java/com/panamamatrix/memory/MemoryAllocationDemo.java) — Streams raw float data into native memory using a `65,536`-float (`256 KiB`) reusable heap buffer, verifies first, second, middle, last, and interior chunk positions, and confirms clean `Arena` closure.

## 3. How to Run the Demonstration and Tests

Run from the repository root (`PanamaMatrix/`):

```powershell
# Default verification (runs small-memory tests only; skips opt-in 1 GiB / 2 GiB tests)
mvn clean verify

# Full verification including opt-in progressive scaling (up to 1 GiB) and 2 GiB check
mvn test "-Dpanama.scaleTest=true" "-Dpanama.largeMemoryTest=true"

# Progressive CLI demonstration (1 MiB -> 64 MiB -> 256 MiB -> 1 GiB -> 2 GiB)
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --progressive

# Direct 2 GiB CLI demonstration (or --small for 1 MiB, --bytes=<n> for custom size)
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo
```

## 4. Measured Progressive & 2 GiB Demonstration Output

Executed `java -cp target\classes com.panamamatrix.memory.MemoryAllocationDemo --progressive`:

```text
Allocated memory: 1048576 bytes (262144 floats)
Index 0 (byte offset 0): 100.5
Index 1 (byte offset 4): 120.3
Middle index 131072 (byte offset 524288): 256.75
Last index 262143 (byte offset 1048572): 999.25
Read verification: PASSED
Arena closed: SUCCESS

Allocated memory: 67108864 bytes (16777216 floats)
Index 0 (byte offset 0): 100.5
Index 1 (byte offset 4): 120.3
Middle index 8388608 (byte offset 33554432): 256.75
Last index 16777215 (byte offset 67108860): 999.25
Read verification: PASSED
Arena closed: SUCCESS

Allocated memory: 268435456 bytes (67108864 floats)
Index 0 (byte offset 0): 100.5
Index 1 (byte offset 4): 120.3
Middle index 33554432 (byte offset 134217728): 256.75
Last index 67108863 (byte offset 268435452): 999.25
Read verification: PASSED
Arena closed: SUCCESS

Allocated memory: 1073741824 bytes (268435456 floats)
Index 0 (byte offset 0): 100.5
Index 1 (byte offset 4): 120.3
Middle index 134217728 (byte offset 536870912): 256.75
Last index 268435455 (byte offset 1073741820): 999.25
Read verification: PASSED
Arena closed: SUCCESS

Allocated memory: 2147483648 bytes (536870912 floats)
Index 0 (byte offset 0): 100.5
Index 1 (byte offset 4): 120.3
Middle index 268435456 (byte offset 1073741824): 256.75
Last index 536870911 (byte offset 2147483644): 999.25
Read verification: PASSED
Arena closed: SUCCESS
```

## 5. Automated Test Evidence

Executed `mvn test "-Dpanama.scaleTest=true" "-Dpanama.largeMemoryTest=true"`:

| Test Suite | Run | Failures | Errors | Skipped | Elapsed |
| --- | ---: | ---: | ---: | ---: | ---: |
| `com.panamamatrix.ApplicationTest` | 1 | 0 | 0 | 0 | `0.083 s` |
| `com.panamamatrix.memory.FloatMemoryStoreUnitTest` | 10 | 0 | 0 | 0 | `0.612 s` |
| `com.panamamatrix.memory.MemoryAllocationDemoTest` | 3 | 0 | 0 | 0 | `1.908 s` |
| `com.panamamatrix.memory.OffHeapMemoryManagerTest` | 5 | 0 | 0 | 0 | `0.030 s` |
| **Total** | **19** | **0** | **0** | **0** | **BUILD SUCCESS (`5.601 s`)** |

With default `mvn clean verify` (without opt-in large-memory flags), `17` unit/integration checks execute and pass (`19` discovered, `2` opt-in large-memory tests skipped, `0` failures, `0` errors).
