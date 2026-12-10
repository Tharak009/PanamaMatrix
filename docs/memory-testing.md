# Week 1 Day 3 memory and integration testing

On 10 December 2026, the local integration candidate combined the benchmark runner, the scalar Monte Carlo pricer, and the off-heap memory module. The memory checks verify that indexed float operations address the intended bytes and that memory access respects the lifetime and ownership of the allocation.

## Existing and new memory coverage

| Test class | Tests passed | Coverage |
| --- | ---: | --- |
| `OffHeapMemoryManagerTest` | 5 | Native allocation, capacity, alignment, invalid allocation sizes, post-close access, and cross-thread reads. |
| `FloatMemoryStoreUnitTest` | 5 | First, middle, and last values, neighboring values, special floats, constructor and index validation, cross-thread reads, and operations after closure. |
| `MemoryIntegrationTest` | 7 | Reads and writes between `FloatMemoryStore` and raw `MemorySegment`, shared and independent storage, aligned slices and adjacent values, extreme indexes, read-only views, and misaligned slices. |
| `MemoryLifecycleTest` | 6 | Invalidation of multiple views, independent arena lifetimes, cleanup when a workload throws, rejected cross-thread writes and closes with recovery on the owner thread, and repeated small allocations with closed views staying invalid. |

Each `float` occupies four bytes. A store maps element index `i` to byte offset `i * (long) Float.BYTES` relative to the start of its segment or slice. The tests exercise this mapping in both directions using the native float layout and check that extreme indexes are rejected before arithmetic can wrap. Capacities and offsets use `long` because 2 GiB is 2,147,483,648 bytes, one byte beyond `Integer.MAX_VALUE`. The default tests exercise this arithmetic with small segments. Addressing within a full-sized segment is still pending verification.

`OffHeapMemoryManager` owns an `Arena.ofConfined()`. The creating thread can access the memory and close the live arena. Closing invalidates all views sharing its scope. An attempted write or close from another thread throws `WrongThreadException`, and the tests verify that the owner can still use the allocation afterward. The new thread tests use a bounded wait. The largest successful native allocation in the default suite is 4 KiB. Arena tests check access and scope state without using JVM heap usage or process memory as a proxy for operating-system reclamation. [Java 25 Arena API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html)

## API review and differences

- `OffHeapMemoryManager` checks positive and float-aligned allocation size, rejects overflow in `allocateFloats`, and rejects `segment()` after closure. A live `segment()` call checks liveness and can return a reference to a non-owner. The FFM segment enforces confinement on byte access. A live wrong-thread `close()` throws, while calling `close()` after owner closure is a no-op even from another thread. The current manager Javadoc could clarify these two boundaries.
- `FloatMemoryStore` validates non-null, positive size divisible by four, and a live scope when wrapping a segment. Its float operations check index bounds. With a valid index, the FFM API enforces confinement and liveness. A read-only view supports reads and rejects writes with `IllegalArgumentException`. A slice with a misaligned base address can satisfy the constructor's size checks, and `JAVA_FLOAT` access then throws `IllegalArgumentException` for both `get` and `set`. Those alignment and mutability checks are FFM access rules. The project contract does not currently specify constructor rejection for those views. [Java 25 MemorySegment API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/MemorySegment.html)
- The pricing method's Javadoc lists `IllegalArgumentException` for null parameters. The actual call reaches `Objects.requireNonNull` and throws `NullPointerException`. This documentation mismatch does not affect supported pricing inputs.

## Scalar pricing and benchmark compatibility

All six existing `ScalarMonteCarloPricerTest` tests passed. An independent smoke check called `priceEuropeanCall` with 1,000,000 paths, seed `42`, spot and strike `100.0`, annual rate `0.05`, volatility `0.20`, and maturity `1.0`. The finite, nonnegative premium was **10.44440146627177**.

`PricingBenchmarkIntegrationTest` passed the real pricer to `ScalarBenchmark` with 10,000 paths per call, seed `42`, three warm-ups and five measured trials. It compared all eight premiums with a direct seeded invocation. Controlled clock readings verified the five measured durations and the aggregate throughput formula. The same configuration ran through the public runner with the real clock and produced five positive durations of 5,319,800, 6,751,900, 7,497,300, 5,249,600, and 2,701,700 ns. The observed throughput was 1,816,840.66 paths/s. These figures are a local compatibility check. The official scalar baseline remains pending.

## Maven verification

| Stage | Commands | Tests per test command | Failures / errors / skips |
| --- | --- | ---: | --- |
| Personal branch and candidate after Tharak's fast-forward | `mvn clean verify` | 23 | 0 / 0 / 0 |
| After Thilak's merge | `mvn clean verify` | 29 | 0 / 0 / 0 |
| After Yash's merge, before Day 3 additions | `mvn clean compile`, `mvn test`, `mvn clean verify` | 39 | 0 / 0 / 0 |
| Candidate with Day 3 tests | `mvn clean test`, `mvn clean verify` | 53 | 0 / 0 / 0 |

The combined existing coverage was 1 startup test, 22 benchmark tests, 6 pricing tests, and 10 memory tests. Day 3 added 13 memory tests and one pricing benchmark test. The build used Microsoft OpenJDK 25.0.5.1 and Maven 3.9.9 with the existing shared configuration. The packaged application printed its usual startup banner, and `BenchmarkDemo` ran all four square-root workloads.

## Pending bulk-memory test plan

Both `writeBulk` overloads are pending. Run the following cases when Yash's implementation is available and its contract is agreed.

| Case | What to verify |
| --- | --- |
| Full copy | Copy the entire array and verify values and order with individual reads. |
| Nonzero destination | Start inside the store and verify sentinel values just before and after the written range. |
| Source slice | Copy from a nonzero source offset and verify that exactly the requested length is written. |
| Last element | Copy a range that ends exactly at the last valid index. |
| Null source | Exercise both overloads and confirm the agreed exception, tentatively `NullPointerException`. |
| Invalid source range | Cover negative offset or length, offset beyond the array, and combinations whose sum exceeds the source length or the `int` range. Confirm exception types. |
| Destination overflow | Request a copy beyond capacity, including a one-element overrun. Cover negative start, past-capacity start, `Long.MIN_VALUE`, and `Long.MAX_VALUE` without attempting a large allocation. |
| Zero length | Agree whether it is a no-op, what one-past-end source and destination offsets mean for an empty copy, and whether null, scope, or ownership checks still apply. |
| Failed write | Use destination sentinels to confirm neighbors survive valid writes and that the validated destination remains intact on rejection where the contract guarantees validation before any copy. |
| Closed arena | Use an otherwise valid request after the owner closes and check the agreed scope exception. |
| Cross-thread write | Attempt a valid request on a live confined allocation from another thread and verify rejection and owner access afterward. |
| Chunked source | Reuse a small buffer across chunks, including the final short chunk. Verify order, chunk boundaries, and neighboring data without allocating a heap array as large as the native segment. |

Confirm exact source and destination exception types and which checks take precedence when several inputs are invalid. Confirm partial-write guarantees for validation failures before testing them.

## Remaining Week 1 work

- Day 4. Review Yash's bulk API when available, run the pending tests, and wire the full scalar pricer into the project benchmark workflow. Agree on equivalent workloads and the run configuration for the official baseline.
- Day 5. Coordinate progressive native-memory checks and the allocation demo with Yash. Make the 2 GiB check opt-in on a suitable machine. Verify capacity and boundary reads and writes at the first, middle, and last float indexes, then verify closure. Record the official pricing baseline and export its CSV once the workloads, inputs, and environment have been verified.
