# Week 1 scalar Monte Carlo baseline

This baseline records the time and sustained path rate of the original scalar European call implementation. A trial calls `ScalarMonteCarloPricer.priceEuropeanCall` once. It generates seeded Gaussian draws and terminal stock prices into a Java `double[]`, calculates the nonnegative call payoffs, averages them, and discounts the result. Allocation inside the pricer is part of the measured workload. The pricer uses heap arrays and is independent of the off-heap module.

## Configuration

| Setting | Recorded value |
| --- | --- |
| Spot / strike | 100.0 / 100.0 |
| Annual risk-free rate / annual volatility | 0.05 / 0.20 |
| Maturity / seed | 1.0 year / 42 |
| Path counts in execution order | 1,000 → 10,000 → 100,000 → 1,000,000 |
| Rounds per count | 3 warm-up, then 5 measured, all sequential in one JVM |
| Run start | 11 December 2026, 18:49:34.423 IST (UTC+05:30, Java zone `Asia/Calcutta`) |
| Run ID | `711a93a6-f3b3-4355-8a1e-107b0b0b527d` |
| CPU | Intel Core i5-10210U @ 1.60 GHz, 4 cores, 8 logical processors, 8 available to Java |
| RAM | 8 GiB installed (8,589,934,592 bytes) |
| Operating system | Windows 11 Home Single Language, build 26300, x64 (`amd64` in Java) |
| JVM | Microsoft OpenJDK 25.0.5.1+2-LTS, no explicit JVM arguments, maximum heap 2,101,346,304 bytes |
| Garbage collector | G1 (young, concurrent, and old-generation management beans) |
| Source | Pricer last changed at `8857c8d`, inputs at `586ef73`. Day 4 used uncommitted benchmark and exporter sources on candidate `54b0525`. |

The SHA-256 of the measured `MonteCarloBenchmark.java` was `460859d421fcd854fee82e2fb2b3c5a9f8f1047746b58486f5380ec2545f204d`. The exporter source hash was `d35e422e8560628492609c50f6b4f4a61c41da3245b16d6a0932d7308bb951d9`.

## Measurement method

`ScalarBenchmark` uses `System.nanoTime()` around the full workload. Three preliminary calls per count give the JVM a chance to compile and optimize active code. The raw CSV then records the five measured elapsed durations in execution order. After **all** measured rounds finish, the entry point invokes the same seeded pricer once per count to obtain the displayed premium. Those calls, console output, and report writing are outside the measured trials, so retrieving the displayed premium cannot warm later timed runs. [Java 25 elapsed-time API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/System.html#nanoTime())

- Elapsed nanoseconds = end reading − start reading. Milliseconds = nanoseconds ÷ 1,000,000.
- Mean = sum of measured durations ÷ number of measured rounds. The median is the middle sorted duration for the five samples. The extrema are the shortest and longest measured rounds.
- Throughput in paths/s = (paths per trial × measured rounds) ÷ (sum of measured nanoseconds ÷ 1,000,000,000).

## Observed results

| Paths per trial | Estimated call premium | Min (ms) | Max (ms) | Mean (ms) | Median (ms) | Paths/s |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 11.137244496802186 | 0.451900 | 0.756500 | 0.542280 | 0.478300 | 1,844,065.80 |
| 10,000 | 10.539642039659666 | 1.782700 | 4.403500 | 3.098800 | 3.632200 | 3,227,055.63 |
| 100,000 | 10.44506406947663 | 10.206500 | 10.769200 | 10.582240 | 10.634800 | 9,449,795.13 |
| 1,000,000 | 10.44440146627177 | 95.301000 | 103.771100 | 99.000420 | 97.642700 | 10,100,967.25 |

Independent recalculation from the raw CSV matched the summaries for all four counts. The one-million-path premium exactly matched the earlier seed-42 verification. Each premium is specific to the configured option inputs and sampled path count.

Mean time rises with the path count as each trial generates and prices more paths. Observed throughput increases across this run, with a smaller gain between the 100,000 and 1,000,000 path trials. Fixed overhead and JVM warm-up are possible contributors. Ascending counts share one JVM, so the run cannot isolate their effects from execution order or scheduling. These results describe the scalar implementation on this machine. SIMD and off-heap speedups remain unmeasured.

## Reproduce and verify

Run from the project root. Use a separate report destination to retain the recorded CSV pair.

```powershell
mvn clean package
java -cp target/classes com.panamamatrix.benchmark.MonteCarloBenchmark --output-dir=target/reproduced-baseline
```

Without arguments, the Java command writes to `reports/`. The supported overrides are `--counts=1000,10000,100000,1000000`, `--seed=42`, `--warmup=3`, `--measured=5`, and `--output-dir=reports`. Pass each option in `--name=value` form. Path counts and measured rounds must be positive, path counts must be unique, and warm-up rounds may be zero.

The [summary CSV](../reports/week1-baseline.csv) contains four rows and the [raw trials CSV](../reports/week1-baseline-trials.csv) contains twenty measured rows. Match their `run_id` values before comparing statistics. The exporter writes both files completely before replacement and publishes the summary last. If interrupted or a write fails, treat a missing or mismatched pair as incomplete. An export interrupted while holding the output lock can be rerun in a fresh directory.

## Limits and future comparisons

This was one JVM launch with five measured rounds per count. The timings include pauses or scheduling inside the workload. JIT compilation, GC, CPU frequency, and background activity can affect them. Background activity and power settings were not independently controlled or verified. Use comparable run conditions and multiple fresh JVM launches when estimating a speedup.

For a future Vector API comparison, agree on numerical equivalence first. Keep option inputs, seed, path counts, workload boundaries, and comparable JVM and hardware conditions fixed. Verify precision and output tolerances, and account for any changes in random-number generation, data layout, or allocation. Report those differences with the measurements so changes in the algorithm or numerical work are visible.
