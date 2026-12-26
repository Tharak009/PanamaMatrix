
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
