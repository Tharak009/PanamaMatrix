# Week 1 memory testing and final results

**Status date:** 12 December 2026

**Purpose:** verify native float addressing, bulk-copy behavior, arena lifecycle, and integration with the documented large-memory demonstration.

## What the memory tests cover

| Test class | Discovered | Passed by default | Skipped by default | Coverage |
| --- | ---: | ---: | ---: | --- |
| `OffHeapMemoryManagerTest` | 5 | 5 | 0 | Allocation validation, capacity, scope liveness, and thread confinement. |
| `FloatMemoryStoreUnitTest` | 10 | 9 | 1 | Single and bulk float access, source and destination ranges, empty copies, lifecycle checks, and chunked copying. |
| `MemoryIntegrationTest` | 7 | 7 | 0 | Interoperation with raw `MemorySegment` access, shared and independent stores, aligned slices, boundary indexes, and rejected writes. |
| `MemoryLifecycleTest` | 6 | 6 | 0 | Shared-view invalidation, independent arenas, try-with-resources cleanup, rejected cross-thread access and close, and repeat allocations. |
| `BulkMemoryIntegrationTest` | 4 | 4 | 0 | Raw-segment reads, slice placement, alias visibility, source-array independence, allocation isolation, and failure preservation. |
| `MemoryAllocationDemoTest` | 7 | 6 | 1 | Safe CLI modes, small allocations, output, invalid arguments, failure reporting, and the opt-in 2 GiB test. |
| **Memory tests total** | **39** | **37** | **2** | The two skipped tests are the optional 1 GiB progressive allocation and 2 GiB demonstration tests. |

The memory table is a subset of the full project test suite. The final integrated `mvn clean test` and `mvn clean verify` reported **87 tests, 85 passed, 0 failures, 0 errors, and 2 skipped**. The skipped tests are intentionally gated by opt-in properties.

Earlier reports describe earlier revisions. Day 4's full project suite had 80 discovered tests, 79 passing and one skipped. Yash's final memory contribution added three discovered tests, including one opt-in test. The CLI safety tests add four more. The resulting current total is 87; the earlier counts are retained only as historical milestones in the project report.

## Addressing and arena safety

Each float occupies four bytes. `FloatMemoryStore` maps element index `i` to the byte offset `i * (long) Float.BYTES`. Capacity and offsets use `long`, since a 2 GiB allocation is 2,147,483,648 bytes and contains 536,870,912 float elements. Bounds are validated before native memory changes. Bulk writes validate the source array, source range, and destination range before the copy. The agreed contract permits a valid zero-length copy at the one-past-end positions while still checking liveness, ownership, mutability, and destination alignment.

`OffHeapMemoryManager` owns an `Arena.ofConfined()`. Only the creating thread may use or close a live allocation. Closing the arena invalidates all views that share its scope. Wrong-thread operations throw `WrongThreadException`; access after closure throws `IllegalStateException`. Read-only or misaligned float access is rejected by FFM with `IllegalArgumentException` when the access is attempted. The contract does not promise that a wrapper constructor rejects those views.

The ordinary suite keeps allocations small. The default demonstration is limited to 1 MiB, and it uses a reusable 256 KiB heap buffer. Arena tests validate Java-side scope and ownership behavior. They do not infer immediate operating-system memory reclamation from JVM heap or process-memory measurements.

## Final demonstration behavior and evidence

`MemoryAllocationDemo` writes the segment in 256 KiB chunks, then reads back the first, second, middle, last, and selected interior positions. The demo does not individually read back every float. The first, second, middle, and last sentinel values are distinct and exactly representable at the tested positions.

Yash performed and documented the progressive and 2 GiB executions on his own machine. His environment was Oracle Java 25.0.1, Maven 3.9.16, Windows 11 amd64, Intel Core i5-13420H, and 15.68 GiB visible RAM. His recorded 2 GiB output reports 2,147,483,648 bytes, 536,870,912 floats, sentinel read verification passed, and successful arena closure. Full command output and his focused test evidence are in [memory-demonstration.md](memory-demonstration.md). This evidence is separate from Tharak's Microsoft OpenJDK scalar benchmark environment.

The current CLI defaults to 1 MiB when no arguments are supplied. `--small` also selects 1 MiB. `--2gib` and `--progressive` explicitly request large allocations. `--bytes=<n>` explicitly requests a positive byte count divisible by four. Invalid arguments fail with `IllegalArgumentException`; a failed read verification or arena-close summary throws `IllegalStateException` instead of returning a successful command result.

## Progressive scaling and opt-in tests

Normal `mvn clean verify` does not allocate 1 GiB or 2 GiB. The existing progressive scaling test is opt-in:

```powershell
mvn test "-Dpanama.scaleTest=true"
```

It requests 1 MiB, 64 MiB, 256 MiB, and 1 GiB sequentially, releasing each allocation before the next. It writes selected windows and samples selected values. This verifies allocation and selected address access; it is not an exhaustive write-and-read sweep of every float.

The full-size JUnit test is separately opt-in:

```powershell
mvn test "-Dpanama.largeMemoryTest=true"
```

The Java demonstration has explicit full-size options:

```powershell
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --2gib
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --progressive
```

These commands can reserve and write substantial native memory. Use them only after checking the machine's available resources. They were not run as part of the final normal integration build; Yash's recorded run is the evidence for the full-size demonstration.

## Limitations and remaining work

- The default tests exercise 64-bit bounds logic using small allocations. They do not independently validate every index in a 2 GiB segment.
- The progressive test's index-derived float values are not unique at very large indexes because `float` cannot represent every adjacent integer. The demonstration therefore uses distinct boundary sentinels and bounded chunk-pattern values.
- The 2 GiB demonstration writes every float but verifies only selected boundary and interior positions. It does not read back all 536,870,912 values individually.
- Allocation capacity, selected data correctness, exhaustive content validation, and operating-system reclamation are separate claims.
- Week 1 is complete. Vector API/SIMD comparisons, native C, and other future optimizations are outside this verification and remain planned work.
