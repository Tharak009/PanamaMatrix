# PanamaMatrix v3 — 100M Low-Memory Complete-Pricing Validation Report

**Acceptance Verdict:** **PASS (`≥4×` target)** — **6.388×** descriptive median speedup (`95% CI [6.287×, 6.457×]`)  
**Completion:** `5 / 5` eligible pairs | `10 / 10` fresh JVMs completed (`exit=0`) | `correctness_stop=false`  
**Completed At:** `2026-12-23T22:43:00.481340+05:30` ([pricing/CAMPAIGN-STATUS.json](pricing/CAMPAIGN-STATUS.json))

---

## 1. Test Methodology & Environment Configuration

- **Benchmark Scope:** End-to-end European call pricing via JMH `1.37` (`com.panamamatrix.vector.PublicPricing.scalarPrice` vs. `com.panamamatrix.vector.PublicPricing.vectorPrice`), `paths = 100,000,000`, executed as 5 alternating blocks × 2 isolated fresh JVMs (`10` JVMs total).
- **Iteration Protocol:** `20` warmup iterations (`500 ms` each) + `10` measurement iterations (`500 ms` each) per JVM (`30` raw trial observations per JVM; `300` total in `PRICING-RAW-TRIALS.csv`).
- **JVM Flags (Both Arms):**
  `-Xms256m -Xmx1280m -XX:+UseG1GC -XX:+UseSuperWord -Xbatch --add-modules jdk.incubator.vector`  
  Diagnostic instrumentation (`-XX:+UnlockDiagnosticVMOptions`, `-XX:+LogCompilation`, `-Xlog:jit+compilation=debug,jit+inlining=debug`, `-Xlog:gc*`, and JFR `settings=profile`) preserved; **no NMT or `jcmd` probes inside timing arms**.
- **Admission & Safety Guards:** Prospective `2.50 GiB` (`2,560 MiB` = `2,684,354,560` B) available-RAM gate; `600 s` per-JVM timeout; `256 MiB` emergency available-RAM stop; `128 MiB` emergency disk stop.
- **Actual Tested Hardware (`pricing/ENVIRONMENT.json`):**
  - `HP Laptop 14-ck2xxx` (`HP`), `Intel(R) Core(TM) i5-10210U CPU @ 1.60GHz` (`4` cores / `8` logical processors, non-hybrid `efficiency=0`, `AVX2` / `FMA`)
  - `8,403,931,136` bytes (`8,014 MiB` / `7.83 GiB` OS-visible on 8 GB physical RAM host)
  - Windows 11 Build `26300` (`AMD64`), Microsoft OpenJDK `25.0.5.1+2-LTS`
  - Unrestricted CPU affinity `[0, 1, 2, 3, 4, 5, 6, 7]` (`600 / 600` phase-affinity checks matched `[0..7]`), `NORMAL_PRIORITY_CLASS` (`32`), `HP Recommended` power plan, AC power plugged (`99%` battery)

> **Analyzer Template Note:** On line 3 of [pricing/PRICING-ACCEPTANCE-DECISION.md](pricing/PRICING-ACCEPTANCE-DECISION.md) and [pricing/PRICING-FINAL-REPORT.md](pricing/PRICING-FINAL-REPORT.md), the upstream `pricing/analyze.py` script (line 268) prints a hardcoded template string (`"Normal all-core 0xfff on i5-12450HX"`). Actual execution records in [pricing/ENVIRONMENT.json](pricing/ENVIRONMENT.json), `status.json`, and `phase-affinity.csv` verify that all 10 JVMs ran on the `i5-10210U` host with unrestricted `[0, 1, 2, 3, 4, 5, 6, 7]` affinity.

---

## 2. Summary & Per-Pair Performance Results

Source: [pricing/PRICING-ACCEPTANCE-DECISION.md](pricing/PRICING-ACCEPTANCE-DECISION.md), [pricing/PRICING-FORK-STATISTICS.csv](pricing/PRICING-FORK-STATISTICS.csv), [pricing/PRICING-PROCESS-OUTCOMES.csv](pricing/PRICING-PROCESS-OUTCOMES.csv)

| Metric | Value |
|---|---|
| Paths per Iteration | `100,000,000` |
| Completed / Eligible Pairs | `5 / 5` |
| Descriptive Median Speedup | **6.388×** |
| Eligible Mean Ratio 95% CI | `[6.287×, 6.457×]` |
| Official `≥4×` Acceptance Verdict | **PASS** |

| Block | Scalar Median (ms) | Vector Median (ms) | Speedup Ratio | Scalar Warm CV / Drift (%) | Vector Warm CV / Drift (%) | JIT Gates | Financial Correct | Eligible |
|---|---|---|---|---|---|---|---|---|
| 1 | `7,564.920` | `1,175.510` | **6.435×** (`6.435435`) | `0.093%` / `0.083%` | `0.402%` / `0.605%` | `True / True` | `True` | `True` |
| 2 | `7,580.186` | `1,177.768` | **6.436×** (`6.436061`) | `0.080%` / `0.029%` | `0.173%` / `1.606%` | `True / True` | `True` | `True` |
| 3 | `7,557.868` | `1,183.174` | **6.388×** (`6.387791`) | `0.102%` / `0.161%` | `0.439%` / `0.474%` | `True / True` | `True` | `True` |
| 4 | `7,570.206` | `1,201.538` | **6.300×** (`6.300430`) | `0.259%` / `0.020%` | `0.982%` / `0.485%` | `True / True` | `True` | `True` |
| 5 | `7,565.296` | `1,201.030` | **6.299×** (`6.299004`) | `0.080%` / `0.020%` | `0.457%` / `2.035%` | `True / True` | `True` | `True` |

All warmup CV (`≤ 0.982%`, limit `≤ 20%`) and warmup drift (`≤ 2.035%`, limit `≤ 10%`) measurements passed with wide margin. No retries or replacements occurred.

---

## 3. Financial Correctness & JIT / JFR Evidence

- **Financial Correctness (`10 / 10` JVMs PASS)** ([pricing/PRICING-FINANCIAL-CORRECTNESS.md](pricing/PRICING-FINANCIAL-CORRECTNESS.md)):
  - Every `PRE` and `POST` check at `100,000,000` paths returned:
    - Scalar call price: `10.452110512373261` (`0x4024e77b0771a455`)
    - Vector call price: `10.452110585403390` (`0x4024e77b09e4f749`)
    - Absolute difference: `7.3030129499329630e-08` (`PASS`)
  - Fallback / exact bit check: `0x3ee1e39cee3e7d64 == 0x3ee1e39cee3e7d64` (`true`) across all `10 / 10` JVMs.
- **Hot-Path JIT Compilation & JFR Direct Samples (`10 / 10` JVMs PASS):**
  - Every `scalarPrice` JVM verified Level-4 C2 compilation (`xml_complete=True`, `jfr_complete=True`, zero deoptimizations) of `ScalarMonteCarloPricer::priceEuropeanCall` (`5,276–5,299` compiled JFR samples) with `ScalarMonteCarloPricer::simulateTerminalPrices` verified inlined (`4,318–4,341` inlined JFR samples).
  - Every `vectorPrice` JVM verified Level-4 C2 compilation (`xml_complete=True`, `jfr_complete=True`, zero deoptimizations) of `VectorMonteCarloPricer::tryVectorPrice` (`523–570` compiled samples), `VectorOperations::sumCallPayoffs` (`56–76` compiled samples), and `VectorMonteCarloPricer$PolarBlock::compute` (`0–7` standalone + `465–520` verified inline-chain samples across ForkJoin worker threads; `1,982–2,094` total inlined frame events).

---

## 4. Memory, Paging, GC, and Safety Telemetry (Raw Per-JVM Verification)

Admission gate ([pricing/LARGE-ADMISSION.json](pricing/LARGE-ADMISSION.json)): **admitted** with `3,124,641,792` bytes (`2,980.0 MiB` / `2.91 GiB`) available vs. `2,684,354,560` bytes (`2.50 GiB`) required. Because the controller spawns sequential single JVMs, process memory metrics below reflect individual sequential runs without double-counting:

| Run (100M Block / Method) | Wall (s) | JVM Peak WS (MiB) | JVM Peak Private (MiB) | Simultaneous Peak WS / Priv (MiB) | Free Start → Min Free (MiB) | Max RAM Drop (MiB) | Full GC / Other GC Events | Max Paging (`Pages/s`, `Reads/s`) |
|---|---|---|---|---|---|---|---|---|
| Block 1 `scalarPrice` | `251.97` | `1,107.8` | `1,458.9` | `1,129.3` / `1,471.9` | `2,979.9` → `1,951.6` | `1,028.3` | `30` / `66` | `1,052.2` / `196.1` |
| Block 1 `vectorPrice` | `57.94` | `1,080.3` | `1,169.8` | `1,102.2` / `1,182.9` | `3,352.8` → `2,296.2` | `1,056.6` | `0` / `7` | `311.5` / `19.5` |
| Block 2 `scalarPrice` | `252.00` | `1,108.0` | `1,458.1` | `1,127.4` / `1,471.6` | `3,437.1` → `2,297.2` | `1,139.9` | `30` / `66` | `470.1` / `78.5` |
| Block 2 `vectorPrice` | `59.95` | `1,075.7` | `1,170.9` | `1,099.0` / `1,183.8` | `3,341.1` → `2,236.5` | `1,104.6` | `0` / `7` | `731.2` / `182.5` |
| Block 3 `scalarPrice` | `251.02` | `1,105.6` | `1,458.7` | `1,125.3` / `1,472.9` | `3,376.0` → `2,314.6` | `1,061.4` | `30` / `66` | `1,039.8` / `19.8` |
| Block 3 `vectorPrice` | `58.44` | `1,080.9` | `1,170.2` | `1,099.8` / `1,182.5` | `3,451.4` → `2,232.7` | `1,218.7` | `0` / `7` | `2,322.1` / `274.9` |
| Block 4 `scalarPrice` | `251.73` | `1,108.0` | `1,463.1` | `1,128.1` / `1,476.8` | `3,368.2` → `2,200.7` | `1,167.5` | `30` / `66` | `1,904.4` / `405.0` |
| Block 4 `vectorPrice` | `60.30` | `1,080.3` | `1,171.3` | `1,099.5` / `1,186.4` | `3,333.1` → `2,307.6` | `1,025.6` | `0` / `7` | `2,166.4` / `327.6` |
| Block 5 `scalarPrice` | `251.52` | `1,105.6` | `1,458.7` | `1,123.9` / `1,473.7` | `3,292.8` → `2,205.8` | `1,086.9` | `30` / `66` | `3,300.2` / `469.5` |
| Block 5 `vectorPrice` | `59.17` | `1,079.7` | `1,169.3` | `1,099.2` / `1,183.0` | `3,272.0` → `2,223.6` | `1,048.4` | `0` / `7` | `316.2` / `106.7` |

### Exact Campaign Aggregate Extremes (Raw `status.json`, `paging.csv`, & `gc.log` Audit)

- **Peak JVM Working Set:** `1,108.0 MiB` (`1,161,867,264` B in blocks 2 & 4 `scalarPrice`; `1,107.8 MiB` in block 1 `scalarPrice`; vector runs `1,075.7–1,080.9 MiB`).
- **Peak JVM Private Bytes:** `1,463.1 MiB` (`1,534,222,336` B in block 4 `scalarPrice`; other `scalarPrice` runs `1,458.1–1,458.9 MiB`; vector runs `1,169.3–1,171.3 MiB`).
- **Peak Python Controller Footprint:** `23.3 MiB` Working Set / `15.1 MiB` Private Bytes.
- **Peak Simultaneous Footprint (JVM + Python):** `1,129.3 MiB` Working Set (block 1 `scalarPrice`) / `1,476.8 MiB` Private Bytes (block 4 `scalarPrice`).
- **Minimum Available System RAM:** `1,951.6 MiB` (`1.91 GiB`, observed during block 1 `scalarPrice` starting from `2,979.9 MiB`). Across the other 9 JVMs, minimum available RAM remained `2,200.7–2,314.6 MiB`.
- **Maximum Available-RAM Drop:** `1,218.7 MiB` (observed in block 3 `vectorPrice`, starting at `3,451.4 MiB` and dipping to `2,232.7 MiB`; block 4 `scalarPrice` saw `1,167.5 MiB`).
- **System Paging (`paging.csv`, `1,514` valid 1 s PDH samples):**
  - `Memory\Pages/sec`: median **0.00**, max **3,300.22** (`block-5-scalarPrice`).
  - `Memory\Page Reads/sec`: median **0.00**, max **469.55** (`block-5-scalarPrice`).
- **G1 Garbage Collection (`gc.log` across all 10 JVMs):**
  - **150 unique G1 Full Compaction GC events** (`30` events per `scalarPrice` JVM, `0` in `vectorPrice`), emitted as **300 `Pause Full` log lines** (`150` `[gc,start]` + `150` completion lines). Full GC pauses were short and consistent (`min = 13.62 ms`, `median = 14.89 ms`, `max = 16.42 ms`, max post-GC heap `771M` under `-Xmx1280m`) due to `scalarPrice` allocating an ~800 MB (`double[100_000_000]`) terminal array per iteration whereas `vectorPrice` streams batches in zero-Full-GC fashion.
  - **365 non-Full GC pauses** (`66` per `scalarPrice` JVM = `330`; `7` per `vectorPrice` JVM = `35`), overall max pause `24.95 ms`.
- **Timeouts / Safety Stops:** None (`10 / 10` normal completion, `exit = 0`).

---

## 5. Reference Comparison & Low-Spec Hardware Assessment

- **Comparison with Member 1 Reference (`i5-12450HX`, 16 GB):** Member 1's reference run (`v3-8gb-lowmem-pass` / `6299c62`) measured `11.618×` median speedup under approximately `1,155 MiB` available-RAM drop. On this 4-core / 8-thread `i5-10210U` (AVX2, non-hybrid, 8 GB RAM), complete pricing achieves **6.388×** (`6.299×–6.436×`, `1,175.5–1,201.5 ms` vector vs. `7,557.9–7,580.2 ms` scalar), clearing the `≥4×` acceptance requirement across all 5 pairs under 4 physical cores and mobile memory bandwidth constraints.
- **8 GB Client Suitability Conclusion:** The unmodified `v3-first-demo-pass` pricing engine completes `100,000,000` Monte Carlo paths reliably within `-Xms256m -Xmx1280m` on `HP Laptop 14-ck2xxx` (`8 GB` RAM) when background desktop processes are closed to satisfy the `2.50 GiB` preflight admission (`2.91 GiB` free at launch, `1.91 GiB` minimum headroom during execution).
