# Week 2 Benchmark Comparison Plan

## Purpose

Week 1 established a scalar Monte Carlo European call pricer and a measured baseline. Week 2 introduces optimized approaches, including a Vector API kernel and possibly native code. This document defines how to compare complete pricing implementations fairly. The comparison framework supplies no vector or native pricing implementation and does not claim that either is faster.

## Week 1 scalar reference

The reference implementation is `ScalarMonteCarloPricer.priceEuropeanCall`. It simulates seeded paths, allocates a Java `double[]` for terminal prices, computes call payoffs, averages them, and discounts the estimate. Its recorded Week 1 run is:

| Setting | Value |
| --- | ---: |
| Spot price | 100.0 |
| Strike price | 100.0 |
| Risk-free rate | 0.05 |
| Volatility | 0.20 |
| Maturity | 1.0 year |
| Seed | 42 |
| Warm-up rounds | 3 |
| Measured rounds | 5 |
| One-million-path premium | 10.44440146627177 |
| One-million-path mean | 99.000420 ms |
| One-million-path throughput | 10,100,967.25 paths/s |
| Official run ID | `711a93a6-f3b3-4355-8a1e-107b0b0b527d` |

These are Week 1 scalar measurements only. They are not SIMD, Vector API, native, or off-heap performance results. The original CSVs are preserved at [week1-baseline.csv](../reports/week1-baseline.csv) and [week1-baseline-trials.csv](../reports/week1-baseline-trials.csv); see [scalar-baseline.md](scalar-baseline.md) for the full setup and observations.

## Comparison architecture

`PricingFunction` is a small functional interface for one complete pricing call:

```java
double price(OptionParameters parameters, int simulationCount, long seed);
```

The scalar method can be supplied directly as a method reference:

```java
PricingFunction scalar = ScalarMonteCarloPricer::priceEuropeanCall;
```

When a vectorized pricing implementation and its API are agreed and available, it can use the same interface, for example `VectorMonteCarloPricer::priceEuropeanCall`. That is a future integration point, not a class implemented by this work. A native implementation can also be adapted through a Java method that performs the native call and returns a premium. The comparison layer needs neither implementation's internal algorithm.

`PricingComparisonBenchmark.compare(...)` accepts financial parameters, two names and functions, an ordered list of path counts, one seed, and warm-up and measured round counts. It returns immutable paired results. Each side retains the existing `BenchmarkResult` statistics and adds the implementation name and an untimed estimated premium. A comparison exposes its path count, speedup ratio, and absolute premium difference.

The public entry point is:

```java
public static List<PricingComparisonBenchmark.ComparisonResult> compare(
    OptionParameters parameters,
    String referenceName, PricingFunction reference,
    String candidateName, PricingFunction candidate,
    List<Integer> simulationCounts,
    long seed, int warmupRounds, int measuredRounds
);
```

For example, callers can pass `ScalarMonteCarloPricer::priceEuropeanCall` as the reference and later supply an actual optimized pricer through the candidate function. The candidate remains caller-provided; this framework does not define a placeholder implementation.

The first function is the reference (normally scalar); the second is the candidate. For each path count, both execute once in each round, sequentially on the caller's thread. The order starts with the reference and alternates each round. Warm-up calls are not timed or included in result statistics. After all measured trials for all path counts finish, the harness performs one extra untimed call to each implementation and reports those returned premiums. This keeps premium probes from warming later measured trials. Pricing failures propagate; non-finite or negative premiums and non-positive measured durations fail the comparison rather than being reported as valid results.

## Inputs and reproducibility

For a comparison, use the same `OptionParameters`, simulation count, seed, warm-up count, and measured-round count for both implementations. Keep the path-count list order explicit and record it. Use the same seed, but also verify that both implementations interpret it as equivalent random input. If the vector or native implementation changes the random-number generator or path sequence, report that difference; a matching seed alone does not prove equivalent samples.

The benchmark reports differences but does not decide numerical equivalence. No accuracy tolerance is selected here. The team should first define an appropriate tolerance using the optimized algorithm's numerical tests, precision choices, and intended application requirements. A completed timing comparison is not evidence that two premiums are numerically equivalent.

## Run the comparison CLI

```powershell
mvn clean package
java -cp target/classes com.panamamatrix.benchmark.PricingComparisonCli --counts=1000,10000 --seed=42 --warmup=3 --measured=5 --tolerance=0 --output-dir=target/week2-comparison
```

The CLI runs the scalar pricer in both roles to check the comparison workflow. Its default tolerance of zero checks that the seeded scalar calls produce the same premium. Use a separate `--output-dir` for each run you want to retain, since the exporter replaces the Week 2 files in the selected directory.

The summary CSV records the applied threshold as `max_absolute_premium_difference` and each row's result as `within_tolerance`. The CLI saves both CSVs before returning exit code 1 when any comparison exceeds the threshold, so the failed assessment remains available for review. Calls to the exporter that omit a tolerance leave these two columns blank. Use the shared run ID to pair `week2-comparison.csv` with `week2-comparison-trials.csv`.

## Timing and derived measures

The harness uses `System.nanoTime()` for elapsed time. It reads the clock immediately before and after each measured pricing call. Console output and report writing are outside those intervals. The internal `LongSupplier` clock seam is package-private and used for deterministic tests; normal callers use the system clock.

- Elapsed trial time = end clock reading − start clock reading, in nanoseconds.
- Mean time = sum of measured trial durations ÷ measured-round count.
- Median = middle sorted duration, or the average of the middle pair for an even count.
- Throughput = (simulation count × measured rounds) ÷ (sum of measured nanoseconds ÷ 1,000,000,000), in paths per second.
- Candidate speedup ratio = reference mean time ÷ candidate mean time. A value above 1 means the candidate took less time in this measurement; it does not by itself establish a general performance improvement.
- Absolute premium difference = absolute value of reference premium − candidate premium.

Warm-up rounds give the JVM opportunities to load and compile active code. Alternating order reduces a fixed position advantage, but does not remove all order, thermal, garbage-collection, or scheduling effects. For stronger conclusions, run multiple fresh JVM processes and compare the resulting distributions rather than relying on one process.

## Keep the benchmark boundary fair

Two different comparisons must remain distinct:

1. **Kernel-level:** compare equivalent isolated work, such as scalar array multiplication versus a vector multiplication kernel.
2. **End-to-end pricing:** compare the complete scalar Monte Carlo pricer with a complete vectorized or native Monte Carlo pricer.

Do not compare an isolated multiplication kernel directly with the complete Monte Carlo engine. For end-to-end work, both implementations must perform equivalent financial calculations and path counts. Record relevant differences in random generation, `float` versus `double` precision, allocations, data layout, and memory access. An observed difference cannot be attributed to SIMD alone if the implementations perform different work.

## Environment and reporting requirements

For each future comparison, save a separate report and raw-trial file in a Week 2 output location. Do not overwrite the official Week 1 reports. A useful report should include:

- Run identifier, timestamp, implementation names, and source revision for each implementation.
- Financial inputs, seed, simulation counts and execution order.
- Warm-up and measured round counts and every measured duration in nanoseconds.
- Per-implementation minimum, maximum, mean, median, and throughput.
- Estimated premiums, absolute premium difference, and the agreed numerical-equivalence assessment (including the tolerance and test basis).
- Operating system and architecture, CPU model and available processor count, installed RAM, Java vendor/version, JVM arguments, maximum heap, and garbage collector.
- Any known workload, RNG, precision, allocation, or layout differences.

Use locale-independent numeric formatting and retain enough precision to recompute summaries from raw trials. Match summary and trial files with a run ID.

## Limitations

This is a simple manual Java harness, not a replacement for JMH. It does not fully control CPU frequency, operating-system scheduling, background load, garbage collection, or process-to-process variation. Alternating trial order helps with one source of bias but does not make a single run a rigorous experiment. The timed method call includes whatever allocations and garbage collection are part of the complete pricing implementation. The harness measures complete pricing functions; isolated vector kernels need their own clearly bounded, equivalent kernel benchmark.

No Week 2 performance conclusion exists until real optimized implementations are integrated, correctness and numerical behavior are validated, and measurements are actually collected under documented conditions.
