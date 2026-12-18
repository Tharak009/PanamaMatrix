# Week 2 integration and measurement review

Status as of 15 December 2026 IST. Week 2 acceptance remains pending because native pricing integration and the minimum 4× mathematical speedup requirement are unresolved.

## Audit and source ownership

Read the Week 2 three-member Word plan, the Project 2 brief in PROJECT.pdf, the 15 December handoff, and the benchmark plan. The Word document proposes vector ownership for Yash and native ownership for Thilak. Live history assigns the implemented vector work to Thilak and native work to Yash. This review follows live authorship.

Fetched origin and found main 6690cf6, testing-integration 1ba7392, Member-A-Tharak b01e2f8, Member-B-Thilak 29fb800 and Member-C-Yash 5f9c783. No open PRs were returned by the GitHub connector. The five local tolerance-reporting edits were present, verified and committed once as 149ac3e.

Constructed codex/week2-integration-review from origin/testing-integration, merged Member A and then the exact Member B and Member C revisions with normal merge commits. Configuration commit 4424ed3 enables the Java 25 incubator module for compilation and tests and native access for tests. Candidate merge commits are 3e57352, 788d2f1 and 8f27fed. The personal branch was fast-forwarded to this verified local foundation before further Member A work. Remote publishing is pending authorization.

## Verification

| Stage | Discovered | Passed | Failures | Errors | Skips |
| --- | ---: | ---: | ---: | ---: | ---: |
| Existing benchmark with recovered tolerance fix | 134 | 132 | 0 | 0 | 2 |
| Combined vector foundation | 175 | 173 | 0 | 0 | 2 |
| Combined native loader foundation | 180 | 177 | 0 | 0 | 3 |
| Final combined numerical review | 182 | 179 | 0 | 0 | 3 |

Every stage ran mvn clean verify. The three skips are progressive scaling, the 2 GiB memory test, and native symbol lookup without an available compiled library. The final suite includes the existing near-strike, deterministic, float-domain and batch-boundary tests. Added tests independently verify prepared math and assert a finite internal SIMD result for all timed path counts and lane/batch boundaries.

A new exact-equality assertion initially failed at one million paths after JIT compilation, with values 10.4444015499711 and 10.444401548744619. Vector exponential rounding can vary with compilation. Corrected that new assertion to the predeclared financial budget and retained the finite internal-path assertion and scalar-reference comparison. The final build passed. The initial benchmark commit was created before that failure was diagnosed, so the following test correction commit is required with it.

Existing Arena tests cover live access, rejected closed access, independent allocations, wrong-thread writes and close, exceptional cleanup, and repeated cycles. No duplicate lifecycle tests were added. Physical OS memory reclamation was not measured. These tests establish Java segment scope and ownership behavior.

Startup JAR, square-root sample benchmark, safe 1 MiB memory demo and the original scalar financial benchmark all executed successfully. Runtime logs are in reports/week2-review. The scalar reproduction wrote into target/week1-review.

## Measurement protocol

Production benchmark revision 37eb1c1, vector source 29fb800, native source 5f9c783. Original scalar pricing source is unchanged from the Week 1 release. The later correction affects test assertions only.

Run on Windows 11 amd64 with Microsoft OpenJDK 25.0.5.1+2 LTS, Maven 3.9.9, Intel Core i5-10210U at 1.60 GHz, 8 logical processors, and 8,403,931,136 installed RAM bytes reported by CIM. JVM default max heap is approximately 1.96 GiB. The only explicit benchmark flag is --add-modules jdk.incubator.vector. G1 is the default collector on the previously verified matching setup. Hardware and heap output is retained in environment.txt. Background applications and CPU power settings were not controlled.

Three fresh JVM processes ran sequentially, with counts 1,000, 10,000, 100,000 and 1,000,000, seed 42, and 10 warm-ups plus 10 measured rounds per implementation. Pricing inputs are spot 100, strike 100, rate .05, volatility .2, maturity 1 year. Pricing invocations alternate order using PricingComparisonBenchmark.

Predeclared maximum absolute premium difference is 0.0001 for this configuration, about 0.001% of its premium. It permits float rounding while remaining small against Monte Carlo sampling variation at these counts. It is a review policy for these inputs, not a general financial accuracy guarantee. The team's review of that policy remains pending.

Prepared-draw runs generate doubles with Random.nextGaussian once and narrow to float before timing. The double primary reference uses Week 1-derived double GBM, terminal prices, call payoffs and an online double mean. The float scalar control uses float FMA, float exponential adaptation, float spot/strike and the same online double mean. The vector candidate uses Thilak's public VectorOperations terminal-price and payoff routines, then that same online mean. Float candidates allocate two float arrays per invocation; the double reference allocates one double array. RNG and narrowing are excluded from all kernel timings, while allocation, validation, EXP, payoff and aggregation costs remain included. This explicit workload avoids an isolated multiplication versus complete-pricing comparison.

Complete pricing compares the original scalar pricer with VectorMonteCarloPricer. Its costs include RNG and float conversion inside batches, allocations, safeguards and aggregation. The vector path uses the same seeded Gaussian sequence, float math, fused operations and batched double reduction. Tests directly call its internal stochastic method and confirm a finite SIMD-path result at each measured count. Deterministic zero-volatility or zero-maturity cases delegate to scalar pricing. Unsupported float-domain requests or failed error screening replay the scalar workload. Those fallbacks are covered by the teammate tests and are excluded from claims about the representative SIMD measurements.

## Actual million-path mean speedup

Ratios are reference mean duration divided by candidate mean duration.

| Fresh JVM | End-to-end pricing | Prepared math vs double | Prepared math vs scalar float |
| --- | ---: | ---: | ---: |
| 1 | 1.400432 | 1.974633 | 2.374179 |
| 2 | 1.437311 | 1.936656 | 2.295846 |
| 3 | 1.432836 | 2.479599 | 2.188362 |

The 4× mathematical requirement was missed. Ten-round measurements on smaller counts also show compilation and ordering variability. The shared scalar online mean has a loop-carried dependency and remains in all prepared math variants. The production fused SIMD pricing code instead uses vector-to-double reductions, but its end-to-end result includes Gaussian generation and screening. No profile was collected to attribute precise percentages to those costs. Optimizing the prepared aggregation would change this workload and requires another declared protocol and fresh measurements.

The million-path vector pricing premium is approximately 10.44440155. Its absolute difference was about 8.25e-8. Every reported row passed the 0.0001 budget. These are initial local measurements, with a required target still open.

## Evidence

The preliminary deliverables are [benchmark summaries](../reports/week2-preliminary-benchmark.csv) and [individual trials](../reports/week2-preliminary-trials.csv). They contain 36 summary rows and 720 measured durations from the three saved JVM runs. Each run ID identifies a source CSV pair. The original exporter records its timestamp when writing the report after measurement. The vector source is commit 29fb8004f558896bb87dea0da0ef425396ed56ff, as established by the candidate merge history. The arithmetic mean of each role's raw nanoseconds divided by 1,000,000 gives its execution time in milliseconds. Speedup divides the scalar mean by the vector mean. Relative error divides absolute premium difference by the absolute scalar premium and is undefined for a zero scalar premium. All saved workloads return comparable discounted premiums, including the prepared math workloads. The 4× flag is evaluated per mathematical row. Complete pricing has no mathematical target flag.

Run `python scripts/export_week2_preliminary.py` from the repository root to regenerate the two files from the saved evidence. The script verifies trial counts, positive durations, mean times, speedup and premium differences against the source summaries. The scalar float control is identified separately from the primary double reference.

### Java Flight Recorder follow-up

A separate profile run on the published benchmark revision 77d29c9 used JDK 25's profile settings and the same Week2Benchmark workload. It recorded 524 execution samples, 949 allocation samples and 22 garbage collections over seven seconds. Stack frames included Random.nextGaussian in 276 samples and the prepared float discountedMean in 52 samples. Vector terminalPrices and evaluateGbm also appeared. These inclusive frame counts overlap and cannot be interpreted as CPU percentages. The scalar online mean has a dependency between successive iterations. Gaussian generation is part of complete pricing and is excluded from prepared math. Profile timings are diagnostic and the three unprofiled runs remain the reported measurements.

Thilak can reproduce with `java --add-modules jdk.incubator.vector -XX:StartFlightRecording=filename=target/week2-profile.jfr,settings=profile,dumponexit=true -cp target/classes com.panamamatrix.benchmark.Week2Benchmark target/week2-profile-new` and inspect the recording in JDK Mission Control. Review the prepared-draw aggregation and vector EXP costs before changing the pricing kernel. The recording covers all workloads together, so a focused per-workload profile is needed to attribute precise kernel costs.

Each of jvm-1, jvm-2 and jvm-3 under reports/week2-review contains pricing plus math-double-COUNT and math-float-COUNT directories. Each has week2-comparison.csv and week2-comparison-trials.csv with a shared unique run ID, exact nanosecond trials, seed, inputs, durations, throughput, mean and median ratios, error and tolerance outcome. The process logs retain each run ID and per-count outcomes.

Reproduce in a new directory with:

```powershell
mvn clean verify
java --add-modules jdk.incubator.vector -cp target/classes com.panamamatrix.benchmark.Week2Benchmark reports/week2-new-jvm
```

Run that command in three separate JVM processes with different output directories. The destination must be new. The existing PricingComparisonCli remains the scalar smoke workflow. Native loader execution needs --enable-native-access=ALL-UNNAMED when used.

Week 1 CSV SHA-256 values matched before and after this work:
- summary 60fe9aedfb5a6217d6cdb4b80dbfeaf5499f41a6ec6d10289e57a316dce3dd63
- raw 81d6755f047bc571a4c5def16712d3ae4d21be8182dcd231f35bcb814d4732cf

## Native handoff to Yash

The loader can load a library and resolve symbols. No production Java pricing downcall exists at 5f9c783. The local compiler reports mingw32 and a matching 64-bit compiler was unavailable. Native pricing throughput, ABI invocation, live Java-to-C segment test and downcall lifetime evidence are pending.

For a future double-draw pricing downcall, the C declaration uses const double*, int64_t, and five doubles, returning double. Verify ADDRESS, JAVA_LONG and the five JAVA_DOUBLE arguments with JAVA_DOUBLE return against the actual 64-bit platform ABI and export. Allocate a native aligned double buffer, check count against byteSize / Double.BYTES using long arithmetic, keep its Arena and library lookup alive for the full call, and test close rejection and equivalent Java math. The buffer ownership must remain explicit.

Discount-underflow parity still differs. C panama_discount_average directly multiplies average_payoff by exp(-rate*maturity), whereas scalar Java uses log-space recovery for extreme discount factors and rejects a positive premium that rounds to zero. A regression input for prepared draws is spot 1e300, strike 1, rate 1000, volatility sqrt(2000), maturity 1 and draw zero. Drift is approximately zero, terminal stock stays finite, and the direct discount factor rounds to zero despite a representable combined premium. The source-level gap is verified; executable native parity remains pending.

The native Makefile still omits native_math.h from target prerequisites. Yash should add the header dependency and verify a header-only edit rebuilds the library. Preserve his source ownership when coordinating these fixes.

## Completion status

Completed local audit, recovery of tolerance reporting, ordinary-history combined candidate, Java 25 module configuration, vector numerical integration, existing lifecycle review, three fresh JVM measurement runs, raw and summary evidence, and final ordinary functional checks. Native end-to-end acceptance, OS page-reclamation evidence and the minimum SIMD mathematical speedup remain pending. Week 2 must stay open until those acceptance decisions are resolved. PR text is prepared locally for testing-integration. Main and teammate branches were not modified. No remote publishing occurred.


## 16 December 2026 — Day 6 independent verification

Reviewed Thilak `7ca65d688e1b320c6fa7e2fa052ea36560306c51` and Yash `a7f83f07eee274904e71d646047f8febe4daccb8`. Isolated candidate `codex/week2-day6-review` at `4f1045b7b2d3ab9798b060d303fd786d0543a6ac`, located at `C:\Users\p lakshmi swetha\.codex\worktrees\week2-day6\PanaMatrix`. Started from Member-A `161111f` (the existing Week 2 candidate, already containing reviewed older teammate contributions), then ordinary-merged vector and native revisions one at a time, without conflicts. Shared `testing-integration` remains `1ba7392`. Main and teammate branches were not written.

Environment: Intel i5-10210U, Windows 11 amd64, Microsoft JDK 25.0.5.1+2-LTS, Maven 3.9.9. Java Vector module enabled by existing Maven configuration. No large memory tests executed.

Vector-only clean verification discovered 186 tests: 183 passed, zero failures/errors, three skips. Combined clean verification discovered 190 tests: **183 passed, zero failures/errors, seven skipped**. Four additional skips are NativePricingBridgeTest due to missing compiled DLL; remaining skips are the existing optional memory/native loader checks. Logs are in `reports/week2-day6-20261216/vector-verify.txt` and `combined-verify.txt`.

### Exact repeatability and correctness

Reused the corrected probe with an additional untimed direct `tryVectorPrice` finite-result assertion after warmup to reject scalar replay. Three fresh processes, each testing 100,003 then 1,000,000 paths; scalar/vector first calls followed by 20 warmup invocations per implementation and 10 recorded warmed calls. Seed 42; spot/strike 100, rate .05, volatility .20, maturity 1. Compare `Double.doubleToLongBits`. All 30 warmed scalar and all 30 warmed vector observations per count match the corresponding first-call bits. First-call bits match across all three JVMs. The previous 100,003-path mismatch was **not reproduced on the new revision**. SIMD internal pricing was finite for both cases; no full-pricing scalar replay was observed. Internal exceptional EXP blocks can still use per-lane StrictMath as designed.

| Paths | Scalar premium / bits | New vector premium / bits | Absolute error | Acceptance |
|---:|---|---|---:|---|
|100,003|10.444750726954819 / 4024e3b65e06494e|10.444750808773993 / 4024e3b660c51b92|8.181917365845948e-8|Pass, <= 0.0001|
|1,000,000|10.444401466271770 / 4024e38896c7dd08|10.444401537945750 / 4024e388992f89c7|7.167397875207371e-8|Pass, <= 0.0001|

`reports/week2-repeatability-20261216/` preserves the original 29fb800 investigation. New authoritative 66-row samples: `reports/week2-day6-20261216/repeatability.csv`; probe source and per-JVM files are alongside. The fix replaces fused-kernel JDK EXP with an explicit bounded float-FMA polynomial (StrictMath fallback outside its range), fixes lane reduction order and uses StrictMath discount/guard operations. Its new financial and exponential-boundary tests passed. These simultaneous changes do not prove which original operation caused the old mismatch.

### Focused one-million-path measurements

Three separate JVMs; seed 42, same standard financial configuration, ten warmups and ten measured rounds per implementation; existing comparison engine alternates order. Raw/summary exports and run IDs retained in `reports/week2-day6-20261216/jvm-{1,2,3}/`. Diagnostic harness `Day6Benchmark.java` uses the actual fused `sumCallPayoffs` candidate on identical prepared Gaussian draws (float narrowing performed before timing). Double reference follows Week 1 double exp/payoff/online mean math. Matched float control is also retained. RNG excluded from both prepared-draw timings, included in both complete-pricing timings. Allocations in implementations remain timed. Double reference allocates a prices array and uses online mean, while vector uses fused accumulation; gains include fusion, aggregation and allocation differences, not SIMD alone. Precision differs (double reference versus narrowed float SIMD). No native speedup is claimed.

| Fresh JVM | Double-reference mathematical speedup | Matched float control speedup | Complete-pricing speedup |
|---:|---:|---:|---:|
|1|8.715214x|8.895342x|1.517653x|
|2|9.051831x|8.814029x|1.665822x|
|3|8.421159x|8.929396x|1.492987x|

Absolute premium error versus double reference was 7.16739788e-8; versus matched float control 1.60749849e-8. All exports passed absolute tolerance .0001. Mathematical minimum 4x passed for this workload on this candidate, with observed ratios above 6–8x; complete pricing minimum 4x missed. Do not generalize to every configuration or attribute the whole ratio solely to SIMD. Fresh-JVM raw trials remain available; the preliminary published CSVs are unchanged. Extend the count/input matrix on 17 December.

### Native bridge review and blocker

A real Java pricing downcall is now published. Descriptor is double return, ADDRESS, JAVA_LONG (`int64_t`), five JAVA_DOUBLE values. Bridge allocates aligned live off-heap double normals in a confined Arena, generates the same seeded Java Gaussian sequence, invokes C before closing the buffer Arena; owned library Arena closes via AutoCloseable. Validation rejects nonnative, closed, undersized and misaligned buffers. Existing tests include live Java segment calls, seeded scalar pricing parity and owned-library closure. These four tests were skipped locally, so runtime ABI, downcall and parity acceptance are **pending**, not passed.

Native build was attempted using `native/build-native.ps1`: no usable Windows x64 compiler found. Installed `C:\MinGW\bin\gcc.exe` fails to launch with an Illegal System DLL Relocation error. Build transcript: `native-build.txt`. Do not install or change the toolchain implicitly. Supply a working Windows x64 GCC/LLVM/MSVC to unblock, then build DLL and rerun native tests with `--enable-native-access=ALL-UNNAMED` as configured/documented.

The C underflow parity issue is still present by source inspection: `panama_discount_average` directly multiplies by `exp(-rate*maturity)` while scalar uses log-space recovery. Retain regression parameters spot 1e300, strike 1, rate 1000, volatility sqrt(2000), maturity 1, prepared draw zero. Runtime reproduction awaits compiler. `native/Makefile` still depends only on the C source, omitting `native_math.h`; header-only rebuild remains unresolved. Yash handoff: fix discount recovery/rejection parity and add header prerequisites, then validate the bridge on a compatible compiler. Caller-managed `bind` reports open without tracking caller Arena; actual downcall lifetime must remain caller responsibility. Wrong-thread and closed caller-buffer behavior merits native-enabled follow-up.

### Functional checks and tomorrow

Startup JAR, sample benchmark, 1 MiB memory demo (verification passed; Arena closed), and scalar benchmark reproduction into `target/day6-reproduction` completed. Evidence text files reside with Day 6 results. Official Week 1 SHA256 values still match: summary `60fe9aedfb5a6217d6cdb4b80dbfeaf5499f41a6ec6d10289e57a316dce3dd63`, raw `81d6755f047bc571a4c5def16712d3ae4d21be8182dcd231f35bcb814d4732cf`. No original baseline or preliminary CSV was overwritten.

17 December: obtain usable x64 native toolchain and Yash parity/header fixes; rerun native tests proving no downcall skips; expand fresh-JVM vector matrix and numerical cases; retain mathematical/full-pricing distinction; assess complete-pricing target honestly; rerun combined verification on final revisions and finalize report. Draft PR #10 depends on reviewed newer teammate revisions via their ordinary-history integration; merge requires separate approval. Week 2 remains incomplete while native acceptance and complete-pricing target remain unresolved.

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

