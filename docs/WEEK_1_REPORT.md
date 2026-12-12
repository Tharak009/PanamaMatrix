# PanamaMatrix — Week 1 Completion Report

| Report field | Value |
| --- | --- |
| Project | PanamaMatrix — Off-Heap Quantitative Pricing Engine |
| Week | 1, 4–12 December 2026 |
| Prepared by | Tharak, Member 3 — Performance and Integration Developer |
| Repository | [Tharak009/PanamaMatrix](https://github.com/Tharak009/PanamaMatrix) |

## 1. Project overview and Week 1 objectives

PanamaMatrix is a Java pricing project that establishes a scalar Monte Carlo option-pricing reference and a tested off-heap float storage module. Week 1 had two objectives:

1. Allocate a contiguous 2 GiB region outside the Java heap with the Foreign Function & Memory API (FFM) and write raw float data safely.
2. Implement a traditional scalar, Java-array Monte Carlo pricing algorithm and record its performance baseline.

Both objectives have project evidence in the repository. The scalar baseline and CSVs are documented in the next sections. Yash recorded the progressive and 2 GiB memory demonstration on his own machine; that evidence is attributed separately below.

## 2. Problem statement

Monte Carlo pricing repeats calculations over many simulated market paths. The scalar implementation provides a simple correctness and performance reference. The memory module evaluates large native float storage with explicit ownership and lifetime rules. A baseline makes later comparisons possible, while tests make memory addressing and pricing behavior easier to verify.

## 3. Technology stack and build environment

| Component | Week 1 value |
| --- | --- |
| Language and runtime | Java 25 LTS |
| Local final integration build | Microsoft OpenJDK `25.0.5.1+2-LTS`, Windows 11, `amd64` |
| Maven | Apache Maven `3.9.9` |
| Tests | JUnit Jupiter 5 through Maven Surefire |
| Native memory | Java Foreign Function & Memory API (`MemorySegment`, confined `Arena`) |
| Repository | Git; `Member-A-Tharak`, `Member-B-Thilak`, `Member-C-Yash`, `testing-integration`, and `main` |

The scalar benchmark ran on Tharak's machine, documented separately in [scalar-baseline.md](scalar-baseline.md): Intel Core i5-10210U at 1.60 GHz, 8 GiB RAM, Windows 11 Home Single Language x64, Microsoft OpenJDK 25.0.5.1, G1 garbage collector, no explicit JVM arguments, and maximum heap 2,101,346,304 bytes. Yash's memory run used a different machine and is identified in [memory-demonstration.md](memory-demonstration.md).

## 4. Team responsibilities and contributions

| Contributor | Week 1 work |
| --- | --- |
| Tharak — Member 3 | Maven project foundation, reusable benchmark framework, scalar benchmark and CSV workflow, independent memory and pricing integration tests, integration reviews, CLI safety correction, and project documentation. |
| Thilak — Member 2 | `OptionParameters`, the seeded scalar Monte Carlo European call pricer, and pricing unit tests. |
| Yash — Member 1 | FFM allocation manager, indexed and bulk float store, arena lifecycle tests, progressive scaling tests, and the 2 GiB allocation demonstration and evidence. |

The individual implementations were integrated through pull requests into `testing-integration`, followed by a release pull request to `main`. Normal merge commits preserve the original commit histories and contributor authorship.

## 5. System architecture and packages

The project remains a single-module Maven application.

```text
com.panamamatrix
├── Main.java
├── OptionParameters.java
├── ScalarMonteCarloPricer.java
├── benchmark/
│   ├── BenchmarkResult.java
│   ├── ScalarBenchmark.java
│   ├── BenchmarkDemo.java
│   ├── MonteCarloBenchmark.java
│   └── CsvReportExporter.java
└── memory/
    ├── OffHeapMemoryManager.java
    ├── FloatMemoryStore.java
    └── MemoryAllocationDemo.java
```

The scalar pricing code remains independent of the off-heap module. It uses ordinary Java `double[]` arrays. The memory module exposes native `float` storage for later experiments, while the benchmark package accepts a caller-supplied workload and measures it without owning the financial formula.

## 6. Off-heap memory implementation

`OffHeapMemoryManager` owns the FFM arena and provides `allocateFloats(long)` and `allocateBytes(long)`. It reports its `MemorySegment`, byte size, float capacity, and open state, and releases the allocation with `close()`.

The full demonstration size is `2,147,483,648` bytes. At four bytes per float, the segment capacity is `536,870,912` values. Sizes, capacities, indexes, and byte offsets use `long`, so calculations remain valid above the 32-bit integer limit.

## 7. Arena lifecycle and memory safety

The manager uses a confined arena. The creating thread owns access and closure. Closing the arena invalidates its segment and every store view that shares the segment's scope. Wrong-thread access is rejected by FFM, and callers use try-with-resources for deterministic cleanup. Tests verify that a rejected cross-thread operation does not prevent the owner from using or closing its allocation.

The tests check Java-side lifetime and access rules. They do not use heap usage or process memory as a proxy for when the operating system reclaims native pages.

## 8. Single and bulk float operations

`FloatMemoryStore` supports:

- `float get(long index)` and `void set(long index, float value)` for single elements.
- `void writeBulk(long startIndex, float[] values)` for a full source array.
- `void writeBulk(long startIndex, float[] values, int offset, int length)` for a selected source range.

For element index `i`, the byte offset is `i * (long) Float.BYTES`. Bulk writes validate source and destination ranges before copying, so invalid ranges do not partially change destination memory. A valid zero-length copy can use one-past-end indexes and still checks the segment's scope, ownership, mutability, and alignment.

## 9. Progressive allocation and 2 GiB demonstration

`MemoryAllocationDemo` fills memory in chunks using a reusable 256 KiB heap buffer. It can allocate the progressive stages of 1 MiB, 64 MiB, 256 MiB, 1 GiB, and 2 GiB. For the 2 GiB allocation it writes across the entire segment, then reads back distinct first, second, middle, and last sentinels and selected interior positions. It does not individually read back every float.

Yash ran and recorded the progressive sequence and 2 GiB result on his machine: Oracle Java `25.0.1`, Maven `3.9.16`, Windows 11 amd64, Intel Core i5-13420H, and 15.68 GiB visible RAM. His documented output reports 2 GiB allocated, selected value verification passed, and arena closure successful. Tharak did not rerun those large allocations during final integration. See [memory-demonstration.md](memory-demonstration.md) for the recorded evidence and environment.

## 10. Scalar Monte Carlo pricing algorithm

`ScalarMonteCarloPricer.priceEuropeanCall(OptionParameters, int, long)` performs the complete scalar pricing workload. It generates seeded Gaussian draws, calculates terminal stock prices under a risk-neutral geometric Brownian motion model, applies European call payoffs, averages them, and discounts the result. The implementation stores terminal prices in a Java `double[]` and does not depend on native memory.

## 11. Benchmark methodology

The reusable `ScalarBenchmark` runner accepts a name, operations per trial, warm-up count, measured count, and an `IntFunction<?>` workload. It uses `System.nanoTime()` around only the workload call. The result is consumed so the calculation is not trivially discarded. Warm-up calls are excluded from measured statistics. `BenchmarkResult` derives minimum, maximum, mean, median, milliseconds, and throughput from measured nanosecond samples.

For each simulation count, the official workflow runs three warm-up calls and five measured calls in sequence. The same financial parameters and seed are used throughout. The displayed premium is obtained with a separate, untimed pricing call after that count's measured trials complete. Console formatting and CSV writing happen outside the measured intervals.

The manual harness gives an initial project baseline; it does not provide all the controls of a dedicated benchmark harness such as JMH. Timings can vary with JIT compilation, garbage collection, operating-system scheduling, CPU frequency, and other machine activity. A single run does not establish performance for every machine or market input.

## 12. Official benchmark configuration and results

| Input | Value |
| --- | ---: |
| Spot price | 100.0 |
| Strike price | 100.0 |
| Risk-free rate | 0.05 |
| Volatility | 0.20 |
| Maturity | 1.0 year |
| Random seed | 42 |
| Warm-up rounds per count | 3 |
| Measured rounds per count | 5 |

Timing is the full scalar call-pricing workload for one trial. Mean is the arithmetic mean of its five measured durations. Throughput is total measured paths divided by total measured seconds.

| Paths | Estimated premium | Mean time (ms) | Throughput (paths/s) |
|---:|---:|---:|---:|
| 1,000 | 11.137244496802186 | 0.542280 | 1,844,065.80 |
| 10,000 | 10.539642039659666 | 3.098800 | 3,227,055.63 |
| 100,000 | 10.44506406947663 | 10.582240 | 9,449,795.13 |
| 1,000,000 | 10.44440146627177 | 99.000420 | 10,100,967.25 |

This is the Week 1 scalar, heap-array baseline. It is not evidence of a SIMD or off-heap speedup. The one-million-path premium is specific to these inputs and seed.

## 13. CSV reports and run identifier

The summary and raw trial files come from the same run, which has ID `711a93a6-f3b3-4355-8a1e-107b0b0b527d`. The summary contains four rows, one per path count. The raw file contains 20 measured durations, five per count. Warm-up durations are not included.

- [Summary CSV](../reports/week1-baseline.csv)
- [Raw trial CSV](../reports/week1-baseline-trials.csv)
- [Detailed scalar baseline and environment](scalar-baseline.md)

The CSVs are unchanged from the published official measurements. Reproduce the run into a separate directory to preserve them:

```powershell
mvn clean package
java -cp target/classes com.panamamatrix.benchmark.MonteCarloBenchmark --output-dir=target/week1-reproduction
```

## 14. Automated testing and actual results

The final Week 1 Maven suite discovered 87 tests: **85 passed, 0 failed, 0 errored, and 2 skipped**. The two skips are the opt-in progressive scaling test (up to 1 GiB) and the opt-in full 2 GiB JUnit test. The default build therefore avoids large native allocations.

The suite includes startup behavior, scalar pricing correctness, benchmark statistics and CSV export, pricing-benchmark compatibility, single and bulk float access, native-segment integration, arena lifecycle, CLI safety, and the opt-in memory test declarations. Class-level results are in `target/surefire-reports/` after running Maven. See [memory-testing.md](memory-testing.md) for the memory test breakdown.

## 15. Git branch and integration workflow

The team used this flow:

```text
Member-A-Tharak ─┐
Member-B-Thilak ─┼── pull requests → testing-integration ── release PR → main
Member-C-Yash ───┘
```

The individual contributions were reviewed on their exact published revisions, combined on `testing-integration`, and verified with Maven before the final release merge. Teammates' individual branches were not rewritten or used as targets for another contributor's work. Normal merge commits preserved contributor history.

## 16. Build and execution instructions

From the repository root, compile and verify the full default suite:

```powershell
mvn clean compile
mvn clean test
mvn clean verify
```

Run the existing startup application and sample benchmark:

```powershell
java -jar target/panamamatrix-0.1.0-SNAPSHOT.jar
java -cp target/classes com.panamamatrix.benchmark.BenchmarkDemo
```

The no-argument memory demo is safe and uses 1 MiB. Large options are explicit:

```powershell
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --2gib
java -cp target/classes com.panamamatrix.memory.MemoryAllocationDemo --progressive
```

The full-size commands require sufficient native memory and are not part of the normal test run.

## 17. Known limitations

- The scalar baseline is one recorded run on one machine with five measured trials per count. It is a starting point, not a universal performance claim.
- The harness is a simple manual benchmark rather than JMH and does not control system load, CPU power state, or all runtime effects.
- Yash's 2 GiB evidence validates allocation and selected reads after full chunked writes. It does not read every float back individually, and Tharak did not repeat the allocation.
- Default tests use small allocations. The large progressive and 2 GiB tests remain opt-in.
- Future implementations must use equivalent numerical workloads and account for differences in precision, data layout, random-number generation, allocation behavior, and JVM conditions.

## 18. Week 1 completion and Week 2 scope

Week 1 delivered the scalar pricing reference, official baseline data, tested off-heap float storage, a recorded full-size memory demonstration, and the integration and documentation workflow. No Week 2 implementation is included in this report.

Future work may compare the baseline with Vector API/SIMD approaches, alternative memory layouts, native C, or garbage-collector configurations. Those comparisons require separate implementation and equivalent-workload validation. They are planned and have not been completed in Week 1.
