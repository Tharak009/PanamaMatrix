# Week 1 memory and integration testing

On 10 December 2026, the local integration candidate combined the benchmark runner, the scalar Monte Carlo pricer, and the off-heap memory module. The memory checks verify that indexed float operations address the intended bytes and that memory access respects the lifetime and ownership of the allocation.

## Existing and new memory coverage

| Test class | Tests passed | Coverage |
| --- | ---: | --- |
| `OffHeapMemoryManagerTest` | 5 | Native allocation, capacity, alignment, invalid allocation sizes, post-close access, and cross-thread reads. |
| `FloatMemoryStoreUnitTest` | 5 | First, middle, and last values, neighboring values, special floats, constructor and index validation, cross-thread reads, and operations after closure. |
| `MemoryIntegrationTest` | 7 | Reads and writes between `FloatMemoryStore` and raw `MemorySegment`, shared and independent storage, aligned slices and adjacent values, extreme indexes, read-only views, and misaligned slices. |
| `MemoryLifecycleTest` | 6 | Invalidation of multiple views, independent arena lifetimes, cleanup when a workload throws, rejected cross-thread writes and closes with recovery on the owner thread, and repeated small allocations with closed views staying invalid. |

Each `float` occupies four bytes. A store maps element index `i` to byte offset `i * (long) Float.BYTES` relative to the start of its segment or slice. The tests exercise this mapping in both directions using the native float layout and check that extreme indexes are rejected before arithmetic can wrap. Capacities and offsets use `long` because 2 GiB is 2,147,483,648 bytes, one byte beyond `Integer.MAX_VALUE`. The default tests exercise this arithmetic with small segments. Addressing within a full-sized segment is still pending verification.

`OffHeapMemoryManager` owns an `Arena.ofConfined()`. The creating thread can access the memory and close the live arena. Closing invalidates all views sharing its scope. An attempted write or close from another thread throws `WrongThreadException`, and the lifecycle tests verify that the owner can still use the allocation afterward. Those thread tests use a bounded wait. The Day 3 suite allocated up to 4 KiB. With the Day 4 chunked test, the normal suite allocates up to 1 MiB. Arena tests check access and scope state without using JVM heap usage or process memory as a proxy for operating-system reclamation. [Java 25 Arena API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html)

## API review and differences

- `OffHeapMemoryManager` checks positive and float-aligned allocation size, rejects overflow in `allocateFloats`, and rejects `segment()` after closure. Yash's Day 4 Javadoc clarifies that the getter checks liveness and the FFM segment enforces confinement on byte access. A live wrong-thread `close()` throws. Calling `close()` after owner closure is a no-op.
- `FloatMemoryStore` validates non-null, positive size divisible by four, and a live scope when wrapping a segment. Its float operations check index bounds. With a valid index, the FFM API enforces confinement and liveness. A read-only view supports reads and rejects writes with `IllegalArgumentException`. A slice with a misaligned base address can satisfy the constructor's size checks, and `JAVA_FLOAT` access then throws `IllegalArgumentException` for both `get` and `set`. Those alignment and mutability checks are FFM access rules. The project contract does not currently specify constructor rejection for those views. [Java 25 MemorySegment API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/MemorySegment.html)
- The pricing method's Javadoc lists `IllegalArgumentException` for null parameters. The actual call reaches `Objects.requireNonNull` and throws `NullPointerException`. This documentation mismatch does not affect supported pricing inputs.

## Scalar pricing and benchmark compatibility

All six existing `ScalarMonteCarloPricerTest` tests passed. An independent smoke check called `priceEuropeanCall` with 1,000,000 paths, seed `42`, spot and strike `100.0`, annual rate `0.05`, volatility `0.20`, and maturity `1.0`. The finite, nonnegative premium was **10.44440146627177**.

`PricingBenchmarkIntegrationTest` passed the real pricer to `ScalarBenchmark` with 10,000 paths per call, seed `42`, three warm-ups and five measured trials. It compared all eight premiums with a direct seeded invocation. Controlled clock readings verified the five measured durations and the aggregate throughput formula. The Day 3 real-clock compatibility check measured 1,816,840.66 paths/s. The separate [Day 4 scalar baseline](scalar-baseline.md) records the full configuration and all official measured trials.

## Maven verification

| Stage | Commands | Tests per test command | Failures / errors / skips |
| --- | --- | ---: | --- |
| Personal branch and candidate after Tharak's fast-forward | `mvn clean verify` | 23 | 0 / 0 / 0 |
| After Thilak's merge | `mvn clean verify` | 29 | 0 / 0 / 0 |
| After Yash's merge, before Day 3 additions | `mvn clean compile`, `mvn test`, `mvn clean verify` | 39 | 0 / 0 / 0 |
| Candidate with Day 3 tests | `mvn clean test`, `mvn clean verify` | 53 | 0 / 0 / 0 |
| Day 4 after Yash's merge | `mvn clean verify` | 58 | 0 / 0 / 1 |
| Day 4 after independent tests and benchmark reporting | `mvn clean test`, `mvn clean verify` | 80 | 0 / 0 / 1 |

The combined existing coverage was 1 startup test, 22 benchmark tests, 6 pricing tests, and 10 memory tests. Day 3 added 13 memory tests and one pricing benchmark test. The build used Microsoft OpenJDK 25.0.5.1 and Maven 3.9.9 with the existing shared configuration. The packaged application printed its usual startup banner, and `BenchmarkDemo` ran all four square-root workloads.

## Day 4 bulk-write verification

Yash's `fb2951a` implements both overloads of `writeBulk` and is merged into the local review candidate. The [memory API contract](memory-api-contract.md) specifies the validation order. The store checks nullness, the source slice, and then the destination range before calling `MemorySegment.copy`. Null throws `NullPointerException`, invalid ranges throw `IndexOutOfBoundsException`, and FFM checks the arena and destination view. FFM throws `IllegalStateException` for a closed arena, `WrongThreadException` for a wrong-thread access, and `IllegalArgumentException` for read-only or misaligned access. A valid empty copy can use the end of both ranges and still checks scope and thread ownership.

Yash's `FloatMemoryStoreUnitTest` now runs nine tests and skips one. Its four new ordinary tests cover complete and partial copies, sentinels, range rejection and no partial writes, empty-copy checks, lifecycle and destination checks, and reusable chunks including a short final chunk over 1 MiB. The independent `BulkMemoryIntegrationTest` added four passing cases. It reads parent bytes and floats directly to verify slice placement, alias visibility, source-array independence, isolated allocations, preservation after rejected copies, and argument validation order on a closed arena. The reviewed behavior matched the bulk contract in these cases.

## Day 5 opt-in scaling

With separate approval and sufficient available Windows physical memory and commit headroom, run Yash's existing opt-in test.

```powershell
mvn test "-Dpanama.scaleTest=true"
```

It requests contiguous segments of 1 MiB, 64 MiB, 256 MiB, and 1 GiB in sequence, releasing each before the next. It writes selected beginning, middle, and tail windows with a reusable buffer and checks three positions. Allocating a segment establishes the requested capacity. Sampling windows demonstrates access at selected offsets. An exhaustive sweep would write and verify every float, which the scaling test does not do.

The optional test uses index-derived float values. Adjacent expressions such as `268_435_454L + 0.5f` and `268_435_455L + 0.5f` both round to the same float, so this pattern provides weaker evidence that neighboring addresses differ. For the full demonstration, Yash can use distinct, exactly representable values at and around the first, middle, and last indexes.

The full 2 GiB demonstration remains pending. For `MemoryAllocationDemo.java`, agree on an explicit opt-in trigger, check available resources, request `2_147_483_648L` bytes or `536_870_912L` floats, and derive each byte offset with `long` arithmetic. The first, middle, and last float indexes are `0L`, `268_435_456L`, and `536_870_911L`. Values such as `1.25f`, `-2.5f`, and `3.75f` distinguish those positions. Verify capacity, sentinel reads, and owner closure, and report the exact range actually written and validated. The existing `panama.scaleTest` switch only covers up to 1 GiB.
