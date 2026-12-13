# Week 1 off-heap memory demonstration and evidence

**Implementation owner:** Yash (Member 1, `com.panamamatrix.memory`)

**Execution evidence:** Yash's machine and published Week 1 branch contribution at [`ffac99c`](https://github.com/Tharak009/PanamaMatrix/commit/ffac99c6dcebe325b92e87056b9c4c97602785c4).
**Purpose:** record progressive native allocation, chunked float writes, selected read-back checks, and arena closure.

The progressive and 2 GiB executions below were performed and documented by Yash on his machine. Tharak did not independently rerun the large-memory demonstration during final integration.

## Yash's recorded environment

| Parameter | Observed value on Yash's machine |
| --- | --- |
| JDK | Oracle Java `25.0.1` LTS (`build 25.0.1+8-LTS-27`, 64-Bit Server VM) |
| Build tool | Apache Maven `3.9.16` |
| CPU | `13th Gen Intel(R) Core(TM) i5-13420H` |
| System RAM | `15.68 GiB` total visible physical memory |
| Operating system | Windows 11 (`amd64`) |

These details belong to Yash's memory evidence. Tharak's scalar benchmark used a separate Windows 11 system with Microsoft OpenJDK 25.0.5.1, documented in [scalar-baseline.md](scalar-baseline.md).

## Implementation

- `OffHeapMemoryManager` owns a confined `Arena` and allocates native memory using `long` sizes.
- `FloatMemoryStore` supports single float reads and writes plus both `writeBulk` overloads. A float index maps to `index * (long) Float.BYTES`.
- `MemoryAllocationDemo` streams data through a reusable 65,536-float (256 KiB) heap buffer. The 2 GiB size is 2,147,483,648 bytes and holds 536,870,912 floats.
- The demo writes every float in the segment in chunks. It reads back the first, second, middle, last, and selected interior values. It does not individually read back every float.
- Distinct boundary sentinels are `100.5`, `120.3`, `256.75`, and `999.25`.

## Safe command-line usage

After compiling the project, no arguments run only the 1 MiB demonstration. `--small` also selects 1 MiB. Large memory requests require explicit flags:

```powershell
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --small
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --bytes=1048576

# Explicitly requests a contiguous 2 GiB allocation
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --2gib

# Explicitly requests all stages through 2 GiB
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --progressive
```

Invalid options fail with `IllegalArgumentException`. A failed verification or failed arena-close status raises `IllegalStateException` so the process cannot silently report success. The default Maven suite keeps both large memory tests opt-in.

## Yash's recorded progressive and 2 GiB output

Yash documented the following output from `java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --progressive` on his machine:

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

This is evidence of a 2 GiB contiguous allocation, a chunked write across the allocation, selected boundary and interior value checks, and successful arena closure. It is not an exhaustive read-back of every float.

## Test evidence and scope

Yash's original test note records 19 tests across his branch's startup and memory-focused classes when the opt-in tests were enabled. Its default form reported 17 passing checks and two skipped large-memory checks. That focused, earlier branch result is not the full integrated project count.

The final Week 1 integrated project ran **87 tests: 85 passed, 0 failures, 0 errors, 2 skipped**. The skipped tests are the opt-in 1 GiB progressive test and 2 GiB JUnit test. The full suite was built on Tharak's Microsoft OpenJDK 25.0.5.1 and Maven 3.9.9 environment. See [memory-testing.md](memory-testing.md) for the per-class breakdown.

For deliberate future large-memory verification, the JUnit gates are:

```powershell
mvn test "-Dpanama.scaleTest=true"
mvn test "-Dpanama.largeMemoryTest=true"
```

These can reserve and write substantial native memory. They are not part of normal verification. The evidence above is retained rather than rerunning the large allocations during final integration.
