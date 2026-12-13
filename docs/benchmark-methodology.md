# Benchmark methodology

The PanamaMatrix benchmark runner measures how long a workload takes and how much work it completes per second. The Week 1 scalar baseline will use the team's completed Monte Carlo pricer. The Day 2 demonstration measures a deterministic sum of square roots to exercise the runner with a repeatable workload.

## Run the demonstration

With Java 25 and Maven configured, run these commands in PowerShell at the repository root.

```powershell
mvn clean compile
java -cp target/classes com.panamamatrix.benchmark.BenchmarkDemo
```

The demo uses 1,000, 10,000, 100,000, and 1,000,000 operations per trial, with three warm-up rounds and five measured rounds for each count. One operation is one square-root calculation and addition to the running sum. The table gives the latency of a whole trial in milliseconds and the throughput in operations per second. The values are measured on each run and will vary.

Run `mvn clean verify` to check the runner and its statistics. The tests use controlled timestamps and synthetic durations, so the results do not depend on machine speed.

## How a trial is measured

Pass the benchmark name, operations per trial, warm-up count, measured count, and workload to `ScalarBenchmark.run`. The workload is an `IntFunction<?>` that receives the operation count as an `int`, completes that many operations synchronously, and returns the computed output. Set up any fixed inputs before calling the runner and keep console output and report formatting outside the workload.

Warm-up rounds run the same function with the same input count. Repeated execution gives the JVM's just-in-time (JIT) compiler a chance to turn frequently executed bytecode into optimized machine code. Three rounds are a demonstration setting. The amount of warm-up needed depends on the workload and JVM.

Measured trials run sequentially. The runner reads `System.nanoTime()` immediately before and after each workload invocation and subtracts the readings to obtain elapsed nanoseconds. This elapsed time includes waiting or interruptions during the call. The clock's effective resolution depends on the platform. If a trial produces a non-positive duration, the runner stops and reports the problem so the caller can increase the work per trial. [Java 25 `System.nanoTime()` reference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/System.html#nanoTime())

The runner publishes the workload output to a `volatile` field after timing each measured invocation. This makes the computed value observable and helps prevent the JVM from discarding the work. The field is cleared when the run ends. A workload exception propagates to the caller and ends the run without returning partial measurements.

## Read the statistics

`BenchmarkResult` keeps the measured durations in an immutable list in execution order. Warm-up rounds contribute no time or operations to the statistics.

| Statistic | Calculation and meaning |
| --- | --- |
| Trial latency | End reading minus start reading, in nanoseconds, for a whole workload invocation. |
| Minimum and maximum | Shortest and longest measured trial. |
| Average | Sum of measured durations divided by the number of measured trials. |
| Median | Middle duration after sorting. For an even number of trials, use the average of the two middle durations. |
| Average in milliseconds | Average nanoseconds divided by 1,000,000. |
| Throughput | `(operations per trial × measured trial count) / (sum of measured nanoseconds / 1,000,000,000)`. |

For example, two measured trials of 25 operations each that take 100 ms and 400 ms complete 50 operations in 0.5 seconds, or 100 operations per second. The sum of measured times is the basis for throughput across both rounds.

## Connect Monte Carlo pricing

Once Thilak's simulation is available on the shared branch, use the confirmed signature to time terminal-price generation. The example assumes an existing `OptionParameters parameters`, `long seed`, and `int simulationCount`.

```java
BenchmarkResult simulation = ScalarBenchmark.run(
        "Scalar Monte Carlo terminal-price simulation", simulationCount, 3, 5,
        count -> ScalarMonteCarloPricer.simulateTerminalPrices(parameters, count, seed));
```

The returned `double[]` is the workload output. Each operation represents one simulated path. This invocation measures terminal-price generation, including allocation inside the method. Once the pricing method is complete, verify its actual signature and pass a lambda that calls that method and returns the calculated price. Time all stages included in the agreed pricing contract, such as generating paths, computing payoffs, and discounting. Report the two benchmark scopes separately so an isolated simulation or mathematical loop is never presented as a full pricing result.

Use the same hardware, JDK and JVM settings, financial inputs, random seed, simulation counts, and equivalent numerical work for later comparisons. Keep the timed boundary consistent, check that the implementations produce equivalent outputs within an agreed tolerance, and record the configuration with the results. Repeatable inputs help distinguish the effect of a code change from changes in the workload.

## Limitations

This timer is suitable for an initial project baseline. Garbage collection, scheduling, background activity, CPU frequency, timer overhead, and JIT compilation can all affect a short run. The volatile field may keep the previous trial's output reachable during the next trial, which matters for workloads returning large arrays. Run one benchmark at a time and use enough work per trial to be measurable. A dedicated harness such as JMH offers more experimental control, including separate JVM processes and configurable warm-up and measurement iterations. [OpenJDK JMH](https://github.com/openjdk/jmh)
