# PanamaMatrix v3 — Independent Mathematical SIMD Validation Report

**Target Hardware:** `HP Laptop 14-ck2xxx` — `Intel(R) Core(TM) i5-10210U CPU @ 1.60GHz` (`4C / 8T`, non-hybrid, `AVX2` / `FMA`), 8 GB RAM (`7.83 GiB` OS-visible), Windows 11 Build `26300`, Microsoft OpenJDK `25.0.5.1+2-LTS`  
**Protected Implementation:** `v3-first-demo-pass` (`2ed467f7c7b788514f29df76940612b155724ddc`) — byte-identical Java sources  
**Benchmark Harness:** `CorrectedMath.scalarFloat` vs. `CorrectedMath.vectorMath` (`JMH 1.37`, `40` warmup iterations × `500 ms`, `10` measurement iterations × `500 ms`, external fresh JVM per method)  
**Completed At:** `2026-12-24T00:11:46.185176+05:30` ([math-simd/CAMPAIGN-STATUS.json](math-simd/CAMPAIGN-STATUS.json))

> **Scope Note:** These results validate the **mathematical SIMD kernels** (`CorrectedMath.scalarFloat` vs. `CorrectedMath.vectorMath`), which are separate from the previously completed **6.388×** complete-pricing (`PublicPricing`) low-memory qualification documented in [PRICING-VALIDATION-REPORT.md](PRICING-VALIDATION-REPORT.md).

---

## A. Mathematical SIMD Speedup Table (All Four Workloads)

Source: [math-simd/REMAINING-MATH-SUMMARY.csv](math-simd/REMAINING-MATH-SUMMARY.csv), [math-simd/MATHEMATICAL-WORKLOAD-COVERAGE.md](math-simd/MATHEMATICAL-WORKLOAD-COVERAGE.md)

| Workload (Paths) | Completed Pairs | Eligible Pairs | Descriptive Median Speedup | Mean Ratio 95% CI | Official `≥4×` Verdict | Personal `≥6×` Verdict |
|---|---|---|---|---|---|---|
| `100,003` | `5 / 5` | `5 / 5` | **6.926×** (`6.926127`) | `[6.726746, 7.355040]` | **PASS** | **PASS** |
| `1,000,000` | `5 / 5` | `5 / 5` | **6.893×** (`6.893021`) | `[6.844322, 6.930257]` | **PASS** | **PASS** |
| `10,000,000` | `5 / 5` | `5 / 5` | **6.882×** (`6.881782`) | `[6.791122, 6.955961]` | **PASS** | **PASS** |
| `100,000,000` | `5 / 5` | `5 / 5` | **6.916×** (`6.916002`) | `[6.826922, 6.960685]` | **PASS** | **PASS** |

---

## B. Scalar and SIMD Median Execution Times

Summary across the 5 paired blocks per workload ([math-simd/REMAINING-MATH-FORK-STATISTICS.csv](math-simd/REMAINING-MATH-FORK-STATISTICS.csv), [math-simd/REMAINING-MATH-PROCESS-OUTCOMES.csv](math-simd/REMAINING-MATH-PROCESS-OUTCOMES.csv)):

| Workload (Paths) | Scalar Median Range (ms) | Median of Block Scalar Medians (ms) | SIMD Median Range (ms) | Median of Block SIMD Medians (ms) | SIMD Throughput Range (`paths/s`) |
|---|---|---|---|---|---|
| `100,003` | `0.951 – 0.962` | `0.954` (`0.953623`) | `0.127 – 0.138` | `0.138` (`0.137750`) | `725.26M – 785.06M` |
| `1,000,000` | `9.732 – 9.776` | `9.745` (`9.745014`) | `1.405 – 1.427` | `1.412` (`1.411807`) | `700.55M – 711.73M` |
| `10,000,000` | `97.460 – 98.132` | `97.733` (`97.733208`) | `14.073 – 14.351` | `14.260` (`14.259728`) | `696.80M – 710.57M` |
| `100,000,000` | `974.666 – 977.931` | `975.258` (`975.257800`) | `140.389 – 143.294` | `140.929` (`140.929038`) | `697.86M – 712.31M` |

---

## C. Five Paired Speedup Ratios per Workload

Source: [math-simd/REMAINING-MATH-FORK-STATISTICS.csv](math-simd/REMAINING-MATH-FORK-STATISTICS.csv)

| Paths | Block | `scalarFloat` (ms) | `vectorMath` (ms) | Paired Ratio | Eligible | Status |
|---|---|---|---|---|---|---|
| `100,003` | 1 | `0.962046` | `0.137750` | **6.984×** (`6.983998`) | `True` | `completed / completed` |
| `100,003` | 2 | `0.954041` | `0.127383` | **7.490×** (`7.489527`) | `True` | `completed / completed` |
| `100,003` | 3 | `0.951479` | `0.137886` | **6.900×** (`6.900486`) | `True` | `completed / completed` |
| `100,003` | 4 | `0.951486` | `0.137810` | **6.904×** (`6.904328`) | `True` | `completed / completed` |
| `100,003` | 5 | `0.953623` | `0.137685` | **6.926×** (`6.926127`) | `True` | `completed / completed` |
| `1,000,000` | 1 | `9.753269` | `1.422074` | **6.858×** (`6.858480`) | `True` | `completed / completed` |
| `1,000,000` | 2 | `9.742392` | `1.405026` | **6.934×** (`6.933957`) | `True` | `completed / completed` |
| `1,000,000` | 3 | `9.731615` | `1.411807` | **6.893×** (`6.893021`) | `True` | `completed / completed` |
| `1,000,000` | 4 | `9.775745` | `1.427455` | **6.848×** (`6.848374`) | `True` | `completed / completed` |
| `1,000,000` | 5 | `9.745014` | `1.411786` | **6.903×** (`6.902615`) | `True` | `completed / completed` |
| `10,000,000` | 1 | `98.132333` | `14.259728` | **6.882×** (`6.881782`) | `True` | `completed / completed` |
| `10,000,000` | 2 | `97.460275` | `14.343542` | **6.795×** (`6.794715`) | `True` | `completed / completed` |
| `10,000,000` | 3 | `97.733208` | `14.077886` | **6.942×** (`6.942321`) | `True` | `completed / completed` |
| `10,000,000` | 4 | `97.832717` | `14.351381` | **6.817×** (`6.816955`) | `True` | `completed / completed` |
| `10,000,000` | 5 | `97.555192` | `14.073294` | **6.932×** (`6.931937`) | `True` | `completed / completed` |
| `100,000,000` | 1 | `977.783950` | `143.294225` | **6.824×** (`6.823610`) | `True` | `completed / completed` |
| `100,000,000` | 2 | `974.977850` | `140.643038` | **6.932×** (`6.932287`) | `True` | `completed / completed` |
| `100,000,000` | 3 | `977.931150` | `142.757563` | **6.850×** (`6.850293`) | `True` | `completed / completed` |
| `100,000,000` | 4 | `974.665500` | `140.929038` | **6.916×** (`6.916002`) | `True` | `completed / completed` |
| `100,000,000` | 5 | `975.257800` | `140.388963` | **6.947×** (`6.946827`) | `True` | `completed / completed` |

---

## D. Completed and Eligible Pairs

- **Total JVMs Executed:** `40 / 40` planned isolated fresh JVMs (`status = completed`, `exit = 0`, `correctness_stop = false`).
- **Completed & Eligible Pairs:** `20 / 20` (`5 / 5` on `100,003`, `5 / 5` on `1,000,000`, `5 / 5` on `10,000,000`, and `5 / 5` on `100,000,000`).
- **Raw Observations:** `2,000` trial records (`40` warmup + `10` measurement iterations per JVM across all 40 JVMs in `REMAINING-MATH-RAW-TRIALS.csv`).
- **Retries / Selective Replacements:** `0` (`attempts: 40`, zero failed or excluded pairs).

---

## E. Warmup CV and Drift Eligibility

Thresholds: `Warmup CV ≤ 20.0%` and `Warmup Drift ≤ 10.0%` ([math-simd/REMAINING-MATH-PROCESS-OUTCOMES.csv](math-simd/REMAINING-MATH-PROCESS-OUTCOMES.csv)):

| Workload (Paths) | `scalarFloat` Warm CV Range (%) | `vectorMath` Warm CV Range (%) | `scalarFloat` Drift Range (%) | `vectorMath` Drift Range (%) | Eligible JVMs |
|---|---|---|---|---|---|
| `100,003` | `0.241 – 12.726` | `0.326 – 7.297` | `0.000 – 7.476` | `0.000 – 4.828` | `10 / 10` |
| `1,000,000` | `0.141 – 1.007` | `0.512 – 2.245` | `0.348 – 0.857` | `0.000 – 2.646` | `10 / 10` |
| `10,000,000` | `0.166 – 0.460` | `0.149 – 0.435` | `0.148 – 0.613` | `0.007 – 0.177` | `10 / 10` |
| `100,000,000` | `0.103 – 1.971` | `0.165 – 0.255` | `0.021 – 0.223` | `0.023 – 0.244` | `10 / 10` |

Every individual JVM satisfied both warmup stability thresholds on the first attempt. Maximum observed values were `12.726%` Warmup CV (`100,003` Block 1 `scalarFloat`) and `7.476%` Drift (`100,003` Block 5 `scalarFloat`).

---

## F. Exact Numerical Correctness Results

Verified across all `40 / 40` raw JVM `stderr.log` outputs and `REMAINING-MATH-FORK-STATISTICS.csv` (`exact=True` for `20 / 20` pairs; `numerical_integrity=True` for `40 / 40` JVMs):

- **EQUIV PRE / EQUIV POST Bit Checks:** `40 / 40` JVMs matched IEEE-754 double bit patterns identically pre- and post-benchmark:
  - `100,003`: `0x4130c14b677a0000 == 0x4130c14b677a0000` (`10 / 10` JVMs `PRE` & `POST`)
  - `1,000,000`: `0x4164f1472e95d000 == 0x4164f1472e95d000` (`10 / 10` JVMs `PRE` & `POST`)
  - `10,000,000`: `0x419a30ed159af400 == 0x419a30ed159af400` (`10 / 10` JVMs `PRE` & `POST`)
  - `100,000,000`: `0x41d05f970bdd2fe0 == 0x41d05f970bdd2fe0` (`10 / 10` JVMs `PRE` & `POST`)
- **Tail Boundary Checks (`TAIL` indices `7, 8, 9, 15, 16, 17, 4095, 4096, 4097`):** `40 / 40` JVMs matched all `9 / 9` boundary tail bit patterns cleanly (`360 / 360` individual `TAIL` checks `true`).

---

## G. JIT / JFR Verification

Source: [math-simd/JFR-EXTRACTION-STATUS.json](math-simd/JFR-EXTRACTION-STATUS.json), [math-simd/MATHEMATICAL-WORKLOAD-COVERAGE.md](math-simd/MATHEMATICAL-WORKLOAD-COVERAGE.md), [math-simd/REMAINING-MATH-PROCESS-OUTCOMES.csv](math-simd/REMAINING-MATH-PROCESS-OUTCOMES.csv)

- **JFR Recording Extraction:** `{"exit": 0, "recordings": 40}` (`40 / 40` `worker.jfr` files captured and extracted).
- **C2 Compilation (`hot_c2`):** `40 / 40` JVMs compiled target kernels cleanly at C2 Level 4 (`-XX:+UseSuperWord`, `-Xbatch`).
- **JFR Screen Gate (`jfr_screen`):** `40 / 40` PASS. Across all 40 JVMs:
  - Timed sample counts: `352 – 693` samples per JVM.
  - Confirmed sample share (`confirmed_share`): `99.718% – 100.000%` (at most 1 non-primary sample out of `353–693`).

---

## H. Memory Safety and Admission Results

Source: [math-simd/LARGE-ADMISSION.json](math-simd/LARGE-ADMISSION.json), per-JVM `status.json`, and `gc.log` across all 40 run folders:

- **100M Admission Check:** Admitted with **`3,363,704,832` bytes (`3,207.9 MiB` / `3.13 GiB`)** available system RAM vs. **`2,147,483,648` bytes (`2.00 GiB`)** required.
- **JVM Heap Configuration:**
  - `100,003`, `1,000,000`, `10,000,000`: `-Xms256m -Xmx256m -XX:+UseG1GC -XX:+UseSuperWord -Xbatch --add-modules jdk.incubator.vector`
  - `100,000,000`: `-Xms1g -Xmx1g -XX:+UseG1GC -XX:+UseSuperWord -Xbatch --add-modules jdk.incubator.vector`

| Workload (Paths) | Min Start Free RAM (MiB) | Min Free RAM During Run (MiB) | Max Available-RAM Drop (MiB) | Full GC Events | Non-Full GC Pauses | Max GC Pause (ms) | Total Wall Time (10 JVMs, s) |
|---|---|---|---|---|---|---|---|
| `100,003` | `2,754.1` | `2,531.5` (`2.47 GiB`) | `325.1` | `0` | `30` | `9.46` | `298.2` |
| `1,000,000` | `2,872.3` | `2,642.9` (`2.58 GiB`) | `388.6` | `0` | `60` | `4.77` | `306.0` |
| `10,000,000` | `3,190.7` | `2,938.6` (`2.87 GiB`) | `301.6` | `0` | `180` | `5.37` | `341.4` |
| `100,000,000` | `3,139.6` | `1,980.9` (`1.93 GiB`) | `1,231.2` | `0` | `310` | `8.96` | `566.2` |

- **Campaign Totals:** `0` G1 Full GC events across all 40 JVMs (`580` minor/young GC pauses total, max pause `9.46 ms`, max post-GC heap `387M` under `-Xmx1g` at `100M`), `0` emergency RAM/disk stops, `0` timeouts (`1,511.8 s` cumulative JVM wall time).

---

## I. CPU Scheduling, Hardware Stability & Analyzer Notes

- **Affinity & Priority Consistency:** `ENVIRONMENT.json` and `4,000 / 4,000` `phase-affinity.csv` samples (`100` markers per JVM × `40` JVMs) confirm unrestricted **`[0, 1, 2, 3, 4, 5, 6, 7]`** logical affinity on the non-hybrid 4C/8T `i5-10210U` CPU at `NORMAL_PRIORITY_CLASS` (`32`), `HP Recommended` power plan, and AC power connected. No core pinning or priority inflation occurred.
- **Thermal / Execution Stability:** Measurement CVs remained low across every workload (`0.204%–1.511%` at `100K`, `0.376%–2.212%` at `1M`, `0.170%–2.521%` at `10M`, `0.115%–1.364%` at `100M`), with zero degradation across the 10-JVM `100M` phase (`6.824×`, `6.932×`, `6.850×`, `6.916×`, `6.947×`).
- **Comparison to Member 1 Reference (`i5-12450HX`):** Member 1 reported `6.980×` (`100K`), `7.018×` (`1M`), `6.876×` (`10M`), and `6.827×` (`100M`). Member A's `i5-10210U` results (`6.926×`, `6.893×`, `6.882×`, `6.916×`) reproduce the ~`6.88×–6.93×` AVX2 single-thread SIMD mathematical kernel speedup consistently across all four problem sizes.
- **Footer Note on [math-simd/MATHEMATICAL-WORKLOAD-COVERAGE.md](math-simd/MATHEMATICAL-WORKLOAD-COVERAGE.md):** Line 77 contains a static footnote inherited from `math/analyze.py` referencing Member 1's earlier `"Stage 1 10M official INCONCLUSIVE (3/5 eligible), personal FAIL (eligible 5.068x)"` historical run; that footnote is template context only and does **not** reflect any failure on this machine, where all `4` workloads achieved strict `5 / 5` eligibility and `6.882×–6.926×` speedups.

---

## J. Final Mathematical Verdict

- **`MATHEMATICAL SIMD >=4x`: PASS**
- **`PERSONAL MATHEMATICAL 6x TARGET`: PASS**
- **`ALL FOUR WORKLOADS STRICT 5/5`: PASS**
