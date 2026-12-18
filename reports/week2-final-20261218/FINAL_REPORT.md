# Week 2 final candidate verification — 18 December 2026

Week 2 is **not fully accepted**: the local combined Java build, regression correctness, repeatability and measured mathematical target pass; native runtime acceptance is blocked and the consistently 4x complete-pricing goal is missed. PR #10 is prepared for review and remains a draft pending a separate merge decision.

## Sources and integration

Tested combined revision: `73fbd958fa4c2ac5b1741e28f2c94caa891a4831`.

- Thilak vector: `241006ef78cb2d43e4d20edc9b163af67f84888c`.
- Yash native: `783c3d0133fe6ef43648867fd1188510570d8706`.
- Starting Member A: `65ccfa6651402067645733a163b420997cd3111e`.
- Shared base: `1ba739283fbb6210903650f0a78ba299d70915fa`; main remains `6690cf6`.

Ancestor checks showed neither latest teammate tip was already present. Ordinary merges `4838ac2` (vector) then `73fbd95` (native) preserve original authorship, with no conflicts. Vector-only verification ran before the native merge. Candidate retained on `codex/week2-final-review` at `C:\Users\p lakshmi swetha\.codex\worktrees\week2-final\PanaMatrix`; no available attachment tool could link this new worktree to the chat. Member-A was fast-forwarded to the tested candidate. Previous recovery branches/worktrees and untracked planning documents were retained.

PR #10 carries all unmerged Week 2 work, not just today's evidence: comparison/reporting framework, Vector API module configuration, vector implementations/tests, native loader/FFM bridge/C/build configuration/tests, historical evidence and current reports. Before today's final evidence commit this was 43 commits and 139 changed files versus testing-integration. `pr10-outgoing-history.txt` and `pr10-outgoing-stat.txt` capture that reviewed candidate scope; the final evidence commit adds this report/evidence and updated PR notes. Teammate branches and main remain read-only.

## Environment and protocol

Intel i5-10210U @ 1.60 GHz, eight Java-visible processors; Windows 11 amd64; Microsoft OpenJDK 25.0.5.1+2-LTS; Maven 3.9.9. Default G1 JVM and ergonomic heap, no manually fixed power/background-process state. Runtime flag `--add-modules jdk.incubator.vector`; Maven also uses `--enable-native-access=ALL-UNNAMED`. Metadata: `environment.json`.

Financial regression inputs: spot 100, strike 100, annual risk-free rate .05, annual volatility .20, maturity 1 year, seed 42. Existing absolute premium tolerance .0001, unchanged. Mathematical and complete-pricing measurements are distinct. Three fresh JVMs, 1,000,000 paths, 10 warmups and 10 measured rounds per implementation; existing comparison runner alternates implementation order and records each duration using nanoTime. Summary statistic is arithmetic mean; speedup = reference mean / vector mean. Throughput = measured paths / measured seconds. All nine CSV summaries reconcile with their 180 individual trial rows; final-summary.csv and final-trials.csv combine those records, retaining run IDs and exact revisions. Original per-JVM pairs are also retained.

Complete pricing times the original scalar method versus the latest guarded vector public method, including draws, allocation, computation and screening. Vector uses request-local Java-compatible LCG/polar Gaussian generation and, for these counts, a common ForkJoin pool (default parallelism seven, up to four polar blocks including caller participation), while scalar uses serial Java Random. Therefore this is a whole-implementation comparison, not isolated SIMD speedup. The seed stream is designed to match Java Random in order, not introduce a different random stream.

Prepared mathematical timings reuse the Day 6 workload with identical prepared double Gaussian draws and pre-narrowed float arrays. RNG and narrowing are outside both timed kernels. Week 1-derived double reference includes exp, payoff, prices-array allocation and online mean; float scalar control uses float FMA/exp/prices/payoffs and online mean. Vector uses fused payoff kernel, double lane widening/accumulation, fixed final lane sum and discount. It avoids the reference's output arrays and online-mean divisions. These allocation, aggregation, float precision and fusion differences are disclosed: reported ratios are not solely attributable to SIMD. Numerical validation precedes timing; outputs are retained by the existing comparison harness. No native timings were taken.

## Correctness and repeatability

The existing tests passed for GaussianSequence bit parity with Java Random (seed 42 for 1,000,003 draws, four further seeds for 20,003 each), batched narrowed draws and maximum tracking across 32,767/32,768/32,769, 65,537, 100,003, and 250,001 counts for five seeds; published premiums through ten million paths; scalar replay; payoff clamping, lane widening, deterministic exponential envelope and financial boundaries. This verifies the stream/boundary behavior where parity is promised, not the accuracy of every possible financial input.

Corrected independent probe: 3 fresh processes, each tests 100,003 then 1,000,000 paths. First scalar and vector calls are recorded before 20 warmup calls per implementation, followed by 10 recorded warmed pairs. A separate direct tryVectorPrice finite check after warmup asserts stochastic SIMD acceptance. This confirms no whole-request scalar fallback for the standard cases; exceptional exponent blocks can still use per-lane StrictMath fallback. All exact comparisons use Double.doubleToLongBits.

| Paths | Scalar value / bits | Vector value / bits | Absolute pricing error | Exact repeatability |
|---:|---|---|---:|---|
|100,003|10.444750726954819 / 4024e3b65e06494e|10.444750808773993 / 4024e3b660c51b92|8.181917365845948e-8|3/3 first values consistent across JVMs; 30/30 warmed scalar and vector match respective first values|
|1,000,000|10.444401466271770 / 4024e38896c7dd08|10.444401537945750 / 4024e388992f89c7|7.167397875207371e-8|3/3 first values consistent across JVMs; 30/30 warmed scalar and vector match respective first values|

Both errors pass .0001. No repeatability mismatch was reproduced on this revision under these conditions. This does not prove repeatability across every environment. No new mismatch required JIT diagnosis. Original 29fb800 and Day 6 evidence are preserved.

## Actual performance and acceptance

| Fresh JVM | Double mathematical reference (ms) | Vector math (ms) | Math speedup | Matched float math speedup | Complete-pricing speedup |
|---:|---:|---:|---:|---:|---:|
|1|26.7852|2.6987|9.925223x|10.926504x|3.883768x|
|2|35.06484|3.41612|10.264522x|9.921266x|3.189688x|
|3|25.0473|2.19444|11.413983x|11.362664x|3.242772x|

All runs pass tolerance: error 7.167397875207371e-8 versus double reference and 1.60749848987507e-8 versus float control. Mathematical mandatory minimum >=4x passes for this workload, and the 6–8x objective is exceeded in this comparison. Complete pricing consistently >=4x **does not pass** by mean-time ratio. Retain these results; do not select median or favorable runs to change acceptance. RNG, request scheduling and allocation are additional costs in complete pricing; their exact shares were not profiled on this final revision, so the dominant remaining bottleneck is unresolved. Further count-matrix coverage can be added later; the requested focused million-path check is complete.

## Native review, evidence and remaining dependency

Yash's latest source adds log-space discount recovery and zero-underflow rejection matching the scalar policy, header prerequisites in Makefile, live-segment parity tests, wrong-thread/closed-buffer checks and caller-owned lookup-Arena tracking. FunctionDescriptor mapping reviewed: double return, ADDRESS, JAVA_LONG for int64_t, five JAVA_DOUBLE values; float buffers use their corresponding C export. Buffer validation checks native storage, live scope, alignment and long-based capacity; FFM must enforce thread access on invocation, which remains runtime-unverified locally. Library and draw Arenas remain live during downcalls. Original contribution is preserved unchanged.

Windows build was attempted with native/build-native.ps1: **no usable x64 compiler**. Legacy C:\MinGW is not accepted by the build script. No WinLibs/LLVM/MSVC candidate was found; WSL command reports subsystem not installed. No compatible alternate execution environment was available for this combined SHA. Thus DLL architecture/symbols, actual Java-to-C downcalls, runtime extreme-discount parity and header-only rebuild execution are **not verified here**. Makefile source now lists both C and header prerequisites, resolving the missing dependency by inspection; an actual header-touch rebuild remains pending. No remote execution job was started or teammate message sent.

`YASH_NATIVE_EVIDENCE.md` is copied verbatim from docs/NATIVE_INTEGRATION.md at Yash's reviewed revision. Its reported Windows 11 amd64 / JDK 25.0.1 / Maven 3.9.16 run (14 native tests passed, complete Yash-branch suite 101 discovered with 2 skips) belongs to Yash's machine and branch, not Tharak's combined candidate. It cannot replace missing combined-runtime verification.

Next native commands on a compatible Windows x64 compiler: build with native/build-native.ps1; inspect PE machine type (AMD64/0x8664) and exports; run mvn clean verify and require loader, bridge and NativeIntegrationTest to execute without native skips. Tests cover the extreme prepared zero-draw regression (spot 1e300, strike 1, rate 1000, volatility sqrt(2000), maturity 1) and positive-price underflow rejection. With GNU Make, touch only the header in the isolated worktree, verify make schedules/rebuilds the DLL, restore header timestamp/content as appropriate, and retain transcript. Native timings remain pending until these pass.

## Build, smoke checks and protected evidence

Vector-only build: 193 discovered, 190 passed, zero failures/errors, three skips. Final combined mvn clean verify: **202 discovered, 190 passed, 0 failures, 0 errors, 12 skipped**. Exact suite counts: surefire-counts.csv. Skips: FloatMemoryStoreUnitTest scaling (1), MemoryAllocationDemoTest 2 GiB (1), NativeLibraryLoaderTest DLL load (1), NativePricingBridgeTest (4), NativeIntegrationTest (5). Four loader validation tests run; they do not establish native pricing execution. No native pass is inferred from Maven success.

Startup JAR, sample benchmark, safe --small memory demo and separate scalar reproduction into target/week2-final-reproduction executed successfully using the combined candidate classes. Text outputs retained. No large-memory test was run.

Week 1 SHA256 remains: summary 60fe9aedfb5a6217d6cdb4b80dbfeaf5499f41a6ec6d10289e57a316dce3dd63; raw 81d6755f047bc571a4c5def16712d3ae4d21be8182dcd231f35bcb814d4732cf. Preliminary Week 2 CSVs are unchanged. protected-hashes.csv records these plus their SHA256. The original Week 1 and preliminary reports were not regenerated.

## Reproduce

At the tested source candidate, run mvn clean verify. Then compile saved diagnostic harnesses (PowerShell):

```powershell
$e = 'reports/week2-final-20261218'
javac --add-modules jdk.incubator.vector -cp target/classes -d target/final-probe "$e/RepeatabilityProbe.java" "$e/FinalBenchmark.java"
java --add-modules jdk.incubator.vector -cp 'target/final-probe;target/classes' com.panamamatrix.vector.RepeatabilityProbe final 1
java --add-modules jdk.incubator.vector -cp 'target/final-probe;target/classes' com.panamamatrix.vector.FinalBenchmark target/new-final-jvm-1
```

Repeat both java commands in new processes with process labels 2 and 3 and distinct new benchmark destinations. FinalBenchmark requires a new directory. Production sources were not modified for measurements. Native build flags and limitations are above. Environment details and individual run timestamps/IDs are persisted in the CSVs and environment.json.

## Handoff

Local integration, source review, repeatability and focused vector evidence are complete. Pending acceptance: compatible combined native execution and consistent >=4x full-pricing goal. PR #10 must retain these open outcomes; its merge requires separate approval. Week 3 and main release were outside this work.

