# PanamaMatrix v3 — Joint Cross-Device Hardware Validation Report

- **Engine Baseline:** PanamaMatrix `v3` Java 25 Vector API & Off-Heap Quantitative Pricing Engine (`v3-first-demo-pass`, commit `2ed467f7c7b788514f29df76940612b155724ddc`)
- **Contributors:** Member 1 — Thilak (`Member-B-Thilak`, implementation & primary qualification) and Member 3 — Palanki Tharakesh (`Member-A-Tharak`, independent cross-device verification & comparative analysis)
- **Target Branch:** `Member-A-Tharak`
- **Validation Dates:** 2026-12-23 to 2026-12-24 (IST)

---

## 1. Executive Summary

This report documents the independent cross-device validation of the unchanged PanamaMatrix `v3` Java implementation across two markedly different Windows 11 x64 laptops running Microsoft OpenJDK `25.0.5.1+2-LTS`:

- **Device 1 (Member 1 Reference Host):** Hybrid `Intel(R) Core(TM) i5-12450HX` (`8` physical cores = `4` P-cores + `4` E-cores / `12` logical processors), `16 GB` class RAM (`15.71 GiB` Windows-visible).
- **Device 2 (Member 3 Cross-Device Host):** Non-hybrid `Intel(R) Core(TM) i5-10210U` (`HP Laptop 14-ck2xxx`, `4` physical cores / `8` logical processors), `8 GB` class RAM (`7.83 GiB` Windows-visible).

Across **90 independent isolated JVM executions verified on Device 1** (`80` in `v3-first-demo-pass` + `10` in `v3-8gb-lowmem-pass`) and **50 independent isolated JVM executions verified on Device 2** (`40` mathematical SIMD + `10` low-memory `100M` pricing):

1. **Mathematical SIMD Acceleration (`CorrectedMath.scalarFloat` vs. `CorrectedMath.vectorMath`, `20/20` eligible pairs on both devices):**
   - **Device 1 (`i5-12450HX`):** **6.980×** (`100,003`), **7.018×** (`1M`), **6.876×** (`10M`), **6.827×** (`100M`).
   - **Device 2 (`i5-10210U`):** **6.926×** (`100,003`), **6.893×** (`1M`), **6.882×** (`10M`), **6.916×** (`100M`).
   - Both machines pass the **≥4×** official and **≥6×** personal mathematical targets with nearly identical per-core AVX2 SIMD ratios (`|Δ| ≤ 0.125×`).
2. **Low-Memory `100M` Complete Pricing (`PublicPricing.scalarPrice` vs. `PublicPricing.vectorPrice`, `-Xms256m -Xmx1280m`, `2.50 GiB` prospective admission, `5/5` eligible pairs on both devices):**
   - **Device 1 (`i5-12450HX`, 16 GB):** **11.618×** median speedup (`95% CI [11.530×, 11.741×]`).
   - **Device 2 (`i5-10210U`, 8 GB):** **6.388×** median speedup (`95% CI [6.287×, 6.457×]`).
   - Both machines pass the **≥4×** complete-pricing target with `10/10` financial correctness, seeded repeatability, and C2/JIT/JFR readiness checks, without OOMs, timeouts, or emergency stops.
   - On actual 8 GB hardware (`i5-10210U`), starting free RAM at admission was `2.910 GiB` (above the `2.50 GiB` threshold only after closing background desktop applications) and dropped to a campaign minimum of `1.906 GiB` (`1,951.6 MiB`), with `1,108.0 MiB` peak JVM Working Set and `1,476.8 MiB` peak simultaneous `JVM+Python` Private Bytes.

> **Protocol Separation Notice:** Mathematical SIMD benchmarks (`CorrectedMath`) and complete-pricing benchmarks (`PublicPricing`) were executed in strictly separate campaigns with distinct warmup lengths, heap configurations, and acceptance rules. Furthermore, Member 1's four-workload FIRST pricing campaign (`-Xms2g -Xmx2g` at `100M`, `3.00 GiB` admission) is distinguished throughout from the separate `100M` low-memory pricing protocol (`-Xms256m -Xmx1280m`, `2.50 GiB` admission).

---

## 2. Project and Validation Objectives

PanamaMatrix implements an off-heap and vectorized Monte Carlo European call option pricing engine on Java 25 (`jdk.incubator.vector`, `FloatVector.SPECIES_256`). Following Member 1's development and primary qualification of the `v3` SIMD engine on a `16 GB` hybrid laptop (`i5-12450HX`), cross-device validation by Member 3 on an `8 GB` non-hybrid laptop (`i5-10210U`) was designed to test four core engineering questions:

1. **Portability of AVX2 Math Acceleration:** Does the `v3` fused SIMD payoff kernel reproduce `≥4×` (and `≥6×` personal target) speedup across `100,003` to `100,000,000` paths on an older, lower-power, non-hybrid 4-core mobile CPU?
2. **Real-World `8 GB` `100M` Low-Memory Viability:** Can the prospective `-Xms256m -Xmx1280m` heap and `2.50 GiB` available-RAM admission execute `100,000,000` Monte Carlo paths end-to-end safely on physical `8 GB` Windows 11 hardware without swap thrashing or memory exhaustion?
3. **Complete-Pricing Acceptance Under Hardware Constraints:** Does end-to-end parallel pricing (`GaussianBatches` + `VectorOperations`) still meet the `≥4×` acceptance criterion on a `4C / 8T` CPU?
4. **Independent Reproducibility & Exactness:** Do financial outputs, IEEE-754 bit digests, fallback checks, C2 compilations, and JFR execution samples remain bit-exact and verified across independent hardware?

---

## 3. Verified Implementation and Git Provenance

Every benchmark on both laptops executed **byte-identical** PanamaMatrix `v3` core Java source files, verified by SHA-256 across `v3-first-demo-pass` (`2ed467f`), `v3-8gb-lowmem-pass` (`6299c62`), the transfer archive (`candidate-package-v3-8gb-lowmem.zip`), and Member 3's run `archive/` copies:

| Source File | SHA-256 Digest | Role |
|---|---|---|
| `src/main/java/com/panamamatrix/OptionParameters.java` | `adec278074d3dac2b8caeb9f91a2f80694c9efbf7ca6a106480cc4af935add9d` | Validated European option parameter record |
| `src/main/java/com/panamamatrix/ScalarMonteCarloPricer.java` | `3fcb7088857c93d92b07a34dc452126a89e1acbe20149ffed9736fc278645b0c` | Scalar double baseline (Week 1) |
| `src/main/java/com/panamamatrix/vector/VectorMonteCarloPricer.java` | `6389f9ced29c0739a917fdd22167edc33bfcfcad6818713fa50f2d8b11b3102d` | `v3` work-stealing `GaussianBatches`, guarded discount & fallback |
| `src/main/java/com/panamamatrix/vector/VectorOperations.java` | `17756c8314d4c8827b6de3f966eddc0c8d099d807c8dacd14262896eaad72d28` | `v3` fused zero-scratch `SPECIES_256` `sumCallPayoffs` kernel |
| `src/main/java/com/panamamatrix/vector/VectorMathEngine.java` | `24fa06fc6fe6d9a3bf39373a869d27a9b869a41b684827ac6183307c96c2933e` | Vector engine entrypoints & tests |

### Git Provenance & Transfer Package Verification

| Artifact / Ref | Verified Revision / Digest | Notes |
|---|---|---|
| Member 1 `v3` FIRST Demonstration Tag | `v3-first-demo-pass` (`2ed467f7c7b788514f29df76940612b155724ddc`) | Preserves `math-r2` and `pricing-quiet` on `origin` |
| Member 1 Low-Memory `100M` Tag / Branch | `v3-8gb-lowmem-pass` -> `6299c62c5b192e48ccb6312181d15666b71ce8b2` (`origin/Member-B-Thilak`) | Preserves `LOWMEM-MEMORY-SUMMARY.json` and low-memory `100M` pricing evidence |
| Member 3 Transfer Archive | `candidate-package-v3-8gb-lowmem.zip` (`b6f40202d88c221452c1af832ecbac25788a0eb8083b5f55722785d3c835c4aa`, `168/168` files) | Self-contained package derived from `v3` |
| Frozen Protocol SHA-256 (`PROTOCOL-SHA256.txt`) | `06ab766c6a46c43dceaed016c797fe5b23967957cbbe6eda1f7fb4442229ad30` | Identical across Member 1 (`math-r2`, `pricing-quiet`, `v3-8gb-lowmem-100m`) and Member 3 (`math-simd`, `pricing`) |
| Member 3 Validation Evidence Commit | `bad0bab766a9de76dabd26b9263d117a63d03473` on `Member-A-Tharak` | Commits `validation/member-a-i5-10210u-8gb-2026-12-24/` |
| Note on `Member-A-Tharak` `src/main/java` | `VectorOperations.java` (`48b3a17f...`) / `VectorMonteCarloPricer.java` (`e2fa61c6...`) | `Member-A-Tharak` working `src/` still reflects earlier Week 2 integration commit `73fbd95`; cross-device validation ran strictly against the packaged `v3` (`2ed467f`) classes |

---

## 4. Hardware and Environment Comparison

### Table A — Hardware & Environment Comparison

| Attribute | Member 1 Laptop (`i5-12450HX`) | Member 3 Laptop (`i5-10210U`) |
|---|---|---|
| **Chassis / System Model** | Not recorded in repo (`i5-12450HX` system) | `HP Laptop 14-ck2xxx` (`HP`) |
| **Processor** | Intel Core i5-12450HX (hybrid Alder Lake, `family 6 model 151 stepping 2`) | `Intel(R) Core(TM) i5-10210U CPU @ 1.60GHz` (non-hybrid Comet Lake, `family 6 model 142 stepping 12`) |
| **Physical Cores / Topology** | **8 physical cores** (`4` P-cores with SMT `0,2,4,6` [`efficiency=1`] + `4` E-cores `8,9,10,11` [`efficiency=0`]) | **4 physical cores** (`0,2,4,6`, symmetric non-hybrid [`efficiency=0`], 2 threads/core) |
| **Logical Processors** | **12** (`[0..11]`) | **8** (`[0..7]`) |
| **Java Reported Max / Base Clock (`cpu_log`)** | `Max Mhz: 2400` (`P`: `2400`, `E`: `1466` at startup log) | `Max Mhz: 2112` (`Current Mhz: 1609`, `Mhz Limit: 1605` at startup log) |
| **SIMD / ISA Extensions** | `avx`, `avx2`, `fma`, `bmi1`, `bmi2`, `adx`, `sha`, `gfni`, `f16c`, `clwb`, `fsrm` | `avx`, `avx2`, `fma`, `bmi1`, `bmi2`, `adx`, `f16c` |
| **Installed / OS-Visible RAM** | `16 GB` class (`16,873,545,728` B / `15.71 GiB` OS-visible) | `8 GB` class (`8,403,931,136` B / `7.83 GiB` / `8,014 MiB` OS-visible) |
| **Operating System** | Windows 11 x64 (`WPR` core `10.0.26100`) | Windows 11 x64 (`Windows-11-10.0.26300-SP0`, Build `26300`) |
| **Java Version & Runtime** | Microsoft OpenJDK `25.0.5.1+2-LTS` (`Microsoft-16142610`, G1GC, `--add-modules jdk.incubator.vector`, `-XX:+UseSuperWord`, `-Xbatch`) | Microsoft OpenJDK `25.0.5.1+2-LTS` (`Microsoft-16142610`, G1GC, `--add-modules jdk.incubator.vector`, `-XX:+UseSuperWord`, `-Xbatch`) |
| **CPU Scheduling / Affinity** | Unrestricted inherited `[0, 1, 2, ..., 11]` (`0xfff`), no core pinning | Unrestricted inherited `[0, 1, 2, 3, 4, 5, 6, 7]` (`0xff`), `600/600` pricing & `4,000/4,000` math checks match |
| **Process Priority** | `NORMAL_PRIORITY_CLASS` (`32`) | `NORMAL_PRIORITY_CLASS` (`32`) |
| **Power Plan & AC Status** | `Balanced` (`381b4222-f694-41f0-9685-ff5bb260df2e`), AC plugged (`100%`) | `HP Recommended` (`48684d4a-8524-4093-8a63-ea7132b79c1c`), AC plugged (`99%` pricing, `74%` math) |
| **`ForkJoinPool` Common Parallelism** | `11` (`workerCount = 12` active `GaussianBatches` participants) | `7` (`workerCount = 8` active `GaussianBatches` participants) |

### Methodology Matching Verification (18 Controls Across Both Devices)

| Control Item | Protocol A — Mathematical SIMD (`CorrectedMath`) | Protocol B — Complete Pricing (`PublicPricing`, Low-Mem `100M`) | Cross-Device Match Verdict |
|---|---|---|---|
| **1. Java Source Identity** | Identical `v3` (`VectorOperations.java`, `OptionParameters.java`, `Pricing.P`) | Identical `v3` (`VectorOperations`, `VectorMonteCarloPricer`, `ScalarMonteCarloPricer`, `OptionParameters`) | **EXACT MATCH** |
| **2–3. Scalar & Vector Math Baselines** | `MathBench.scalar(float[], C)` vs. `VectorOperations.sumCallPayoffs(...)` (1 JMH thread, pre-narrowed `float[]`) | Included inside public `priceEuropeanCall` (not isolated) | **EXACT MATCH** |
| **4–5. Scalar & Vector Pricing Baselines** | Excluded (`CorrectedMath` tests math kernel only) | `ScalarMonteCarloPricer.priceEuropeanCall` vs. `VectorMonteCarloPricer.priceEuropeanCall` (end-to-end) | **EXACT MATCH** |
| **6. Path Counts** | `100,003`, `1,000,000`, `10,000,000`, `100,000,000` (all 4 workloads on both devices) | `100,000,000` (both low-memory runs); M1 also ran `100,003`–`100M` separately in `pricing-quiet` | **EXACT MATCH** at `100M` |
| **7. Financial Inputs & Seeds** | `OptionParameters(100, 100, 0.05, 0.20, 1)`, `Random(42)` narrowed `(float) nextGaussian()` outside timing | `OptionParameters(100, 100, 0.05, 0.20, 1)`, `seed = 42`; fallback fixture `(100, 99.999999, 0.01, 0.20, 1e-12)`, `seed = 77` | **EXACT MATCH** |
| **8. JVM Flags** | `-Xms256m -Xmx256m` (`≤10M`), `-Xms1g -Xmx1g` (`100M`), `-XX:+UseG1GC -XX:+UseSuperWord -Xbatch --add-modules jdk.incubator.vector` | `-Xms256m -Xmx1280m -XX:+UseG1GC -XX:+UseSuperWord -Xbatch --add-modules jdk.incubator.vector` (no NMT/`jcmd` inside timing) | **EXACT MATCH** (`pricing-quiet` `100M` used `-Xms2g -Xmx2g` separately) |
| **9. Warmup & Measurement** | JMH `1.37` `AverageTime` (`ms/op`): `40 × 500 ms` warmup, `10 × 500 ms` measured (`2,000` raw obs) | JMH `1.37` `AverageTime` (`ms/op`): `20 × 500 ms` warmup, `10 × 500 ms` measured (`300` raw obs) | **EXACT MATCH** |
| **10. Alternating Fresh-JVM Pairs** | 5 paired blocks × 4 sizes = `40` fresh JVMs (`odd`: S/V, `even`: V/S), zero retries | 5 paired blocks × 1 size = `10` fresh JVMs (`odd`: S/V, `even`: V/S), zero retries | **EXACT MATCH** |
| **11–13. Affinity, Priority & Power** | Full logical CPU mask, `NORMAL_PRIORITY_CLASS` (`32`), AC power; OS plan (`Balanced` vs `HP Recommended`) | Full logical CPU mask, `NORMAL_PRIORITY_CLASS` (`32`), AC power; OS plan (`Balanced` vs `HP Recommended`) | **MATCHED** (platform default plan difference noted) |
| **14. JIT / JFR Verification** | Level-4 C2 XML + JFR, `≥300` timed samples, `≥10`/iter, `≥99%` confirmed share, zero transitions/deopts | Level-4 C2 + JFR (`priceEuropeanCall`, `simulateTerminalPrices`, `tryVectorPrice`, `sumCallPayoffs`, `PolarBlock::compute`), no deopts | **EXACT MATCH** |
| **15–16. Numerical Correctness & Repeatability** | Pre/post `EQUIV` & `9` prefix `TAIL` checks (`7..4097`) exact `Double.doubleToRawLongBits` parity | Pre/post `|s - v| ≤ 0.0001`, exact vector bit parity, exact scalar repeatability, `seed 77` fallback `0x3ee1e39cee3e7d64` | **EXACT MATCH** |
| **17. RAM Admission & Emergency Stops** | `≥2.00 GiB` for `100M` (`2,147,483,648` B); emergency `<256 MiB` RAM / `<128 MiB` disk; timeout `120s`/`240s` | Prospective `≥2.50 GiB` (`2,684,354,560` B); emergency `<256 MiB` RAM / `<128 MiB` disk; timeout `600s` | **EXACT MATCH** (`pricing-quiet` required `3.00 GiB`) |
| **18. Eligibility Gates** | Last-5 warmup CV `≤20%`, drift `W31–35` vs `W36–40` `≤10%`, `5/5` eligible for `PASS` | Last-5 warmup CV `≤20%`, drift `W11–15` vs `W16–20` `≤10%`, `5/5` eligible for `PASS` | **EXACT MATCH** |

---

## 5. Mathematical SIMD Benchmark Comparison

Campaigns compared: Member 1 [`math-r2`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/math-r2/REMAINING-MATH-SUMMARY.csv) vs. Member 3 [`math-simd`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/REMAINING-MATH-SUMMARY.csv). All timings below are JMH per-block medians verified directly from [`REMAINING-MATH-FORK-STATISTICS.csv`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/REMAINING-MATH-FORK-STATISTICS.csv) and [`REMAINING-MATH-RAW-TRIALS.csv`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/REMAINING-MATH-RAW-TRIALS.csv) (`ms/op`; reported as median of the 5 block medians alongside the 5-block min–max range).

### Table B — Mathematical SIMD Acceleration Across Both Devices

| Workload (Paths) | M1 Scalar Median / Range (ms) | M1 Vector Median / Range (ms) | M1 Median Speedup (95% CI) | M3 Scalar Median / Range (ms) | M3 Vector Median / Range (ms) | M3 Median Speedup (95% CI) | Abs. Speedup Diff (`M3 − M1`) | Eligibility (`M1` / `M3`) |
|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `100,003` | `0.490` (`0.486–0.492`) | `0.070` (`0.067–0.073`) | **6.980×** (`[6.739, 7.290]`) | `0.954` (`0.951–0.962`) | `0.138` (`0.127–0.138`) | **6.926×** (`[6.727, 7.355]`) | `-0.054×` (`-0.053541`) | `5/5` / `5/5` |
| `1,000,000` | `4.902` (`4.865–4.937`) | `0.703` (`0.679–0.725`) | **7.018×** (`[6.732, 7.235]`) | `9.745` (`9.732–9.776`) | `1.412` (`1.405–1.427`) | **6.893×** (`[6.844, 6.930]`) | `-0.125×` (`-0.124980`) | `5/5` / `5/5` |
| `10,000,000` | `49.918` (`49.468–50.404`) | `7.205` (`7.032–7.331`) | **6.876×** (`[6.793, 7.113]`) | `97.733` (`97.460–98.132`) | `14.260` (`14.073–14.351`) | **6.882×** (`[6.791, 6.956]`) | `+0.006×` (`+0.006081`) | `5/5` / `5/5` |
| `100,000,000` | `493.755` (`492.434–495.481`) | `72.578` (`71.346–74.479`) | **6.827×** (`[6.666, 6.951]`) | `975.258` (`974.666–977.931`) | `140.929` (`140.389–143.294`) | **6.916×** (`[6.827, 6.961]`) | `+0.089×` (`+0.089113`) | `5/5` / `5/5` |

- **Per-Block Stability & JFR Verification:**
  - **Member 1 (`math-r2`):** `40/40` JVMs completed (`total wall = 1,335.8 s`), warmup CV `0.000%–7.180%`, drift `0.000%–3.940%`, JFR `confirmed_share` `99.784%–100.000%`, `40/40` C2 compiled (`@Level 4`).
  - **Member 3 (`math-simd`):** `40/40` JVMs completed (`total wall = 1,511.8 s`), warmup CV `0.103%–12.726%`, drift `0.000%–7.476%`, JFR `confirmed_share` `99.718%–100.000%`, `40/40` C2 compiled (`@Level 4`).

---

## 6. Complete-Pricing Benchmark Comparison

### 6.1 Primary Apples-to-Apples Comparison: `100M` Low-Memory Qualification

### Table C — `100M` Low-Memory Complete Pricing Comparison

Both Member 1 ([`v3-8gb-lowmem-pass`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/pricing/PRICING-ACCEPTANCE-DECISION.md)) and Member 3 ([`Member-A-Tharak`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-ACCEPTANCE-DECISION.md)) ran the identical `100,000,000`-path low-memory qualification (`-Xms256m -Xmx1280m`, `2.50 GiB` admission, `20 × 500 ms` warmup / `10 × 500 ms` measurement).

| Metric (`100,000,000` Paths) | Member 1 (`i5-12450HX`, 16 GB) | Member 3 (`i5-10210U`, 8 GB) |
|---|---|---|
| **Scalar Median / Block Range (ms)** | **`5,296.987`** (`5,284.734–5,317.728`) | **`7,565.296`** (`7,557.868–7,580.186`) |
| **Vector Median / Block Range (ms)** | **`457.164`** (`451.633–457.880`) | **`1,183.174`** (`1,175.510–1,201.538`) |
| **Median Paired Speedup (95% CI)** | **`11.618×`** (`[11.530, 11.741]`, range `11.550×–11.729×`) | **`6.388×`** (`[6.287, 6.457]`, range `6.299×–6.436×`) |
| **Five-Pair Eligibility & Warmup Gates** | `5/5` eligible (`warm CV 0.459%–2.283%`, `drift 0.025%–1.458%`) | `5/5` eligible (`warm CV 0.080%–0.982%`, `drift 0.020%–2.035%`) |
| **JVM Heap Configuration** | `-Xms256m -Xmx1280m` (both arms) | `-Xms256m -Xmx1280m` (both arms) |
| **Available-RAM Admission** | `2.50 GiB` required; **`4,284,424,192 B` (`3.990 GiB`)** admitted | `2.50 GiB` required; **`3,124,641,792 B` (`2.910 GiB`)** admitted |
| **Minimum Available System RAM During Run** | **`2.918 GiB`** (`block-1-scalarPrice`) | **`1.906 GiB` (`1,951.6 MiB`)** (`block-1-scalarPrice`) |
| **Max Available-RAM Drop** | **`1,155.0 MiB`** (`block-4-scalarPrice`) | **`1,218.7 MiB`** (`block-3-vectorPrice`; `1,167.5 MiB` `block-4-scalarPrice`) |
| **Peak JVM WorkingSet** | **`1,108.6 MiB`** (`block-4-scalarPrice`) | **`1,108.0 MiB`** (`blocks 2 & 4 scalarPrice`) |
| **Peak JVM PrivateBytes** | **`1,471.2 MiB`** (`block-4-scalarPrice`; vector `1,173.1–1,177.9 MiB`) | **`1,463.1 MiB`** (`block-4-scalarPrice`; vector `1,169.3–1,171.3 MiB`) |
| **Peak Simultaneous `JVM+Python` WS / Private** | **`1,131.4 MiB`** WS / **`1,479.9 MiB`** Private | **`1,129.3 MiB`** WS / **`1,476.8 MiB`** Private |
| **GC Behavior (`scalarPrice` / `vectorPrice`)** | Scalar: `30` Full GCs/JVM (`242.72–318.87 ms`/JVM), `66` young/JVM.<br>Vector: **`0` Full GCs**, `7` young/JVM (`16.70–23.12 ms`/JVM), cap `947–948 MiB` | Scalar: `30` Full GCs/JVM (`442.23–454.21 ms`/JVM), `66` young/JVM.<br>Vector: **`0` Full GCs**, `7` young/JVM (`20.49–21.75 ms`/JVM), cap `949 MiB` |
| **Paging Behavior (`typeperf` `paging.csv`)** | `Pages/sec`: avg `5.6–423.9` (`S`), `20.1–43.1` (`V`), max `27,094.8`.<br>`Page Reads/sec`: avg `0.5–11.3` (`S`), `1.3–2.8` (`V`), max `1,068.7` | `Pages/sec`: avg `7.6–27.6` (`S`), `22.1–104.9` (`V`), median `0.00`, max `3,300.2`.<br>`Page Reads/sec`: avg `0.5–6.4` (`S`), `1.7–10.9` (`V`), median `0.00`, max `469.5` |
| **Correctness & Repeatability** | `10/10` PASS (`abs diff 7.303e-8`, fallback `0x3ee1e39cee3e7d64`) | `10/10` PASS (`abs diff 7.303e-8`, fallback `0x3ee1e39cee3e7d64`) |

> **Per-Pair `100M` Speedups:** Member 1 blocks 1–5: `11.729×`, `11.562×`, `11.720×`, `11.618×`, `11.550×`. Member 3 blocks 1–5: `6.435×`, `6.436×`, `6.388×`, `6.300×`, `6.299×`.

### 6.2 Reference Context: Member 1's Separate Four-Workload FIRST Pricing Campaign (`pricing-quiet`)

Member 1 also published a separate four-workload complete-pricing qualification ([`pricing-quiet`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/pricing-quiet/PRICING-ACCEPTANCE-DECISION.md)) using `-Xms256m -Xmx256m` (`100K–10M`) and `-Xms2g -Xmx2g` (`100M`, `3.00 GiB` admission, `6.27 GiB` actual initial free RAM). Member 3 did **not** run that `3.00 GiB` / `-Xmx2g` campaign on 8 GB hardware, so these figures are reported solely as Member 1's primary FIRST reference baseline:

| Paths (`pricing-quiet`, Member 1 Only) | Heap Flags | Scalar Median (ms) | Vector Median (ms) | Median Speedup (95% CI) | Eligible |
|---:|---|---:|---:|---:|---|
| `100,003` | `-Xms256m -Xmx256m` | `5.353` (`5.303–5.373`) | `0.600` (`0.597–0.605`) | **8.943×** (`[8.836, 8.981]`) | `5/5` |
| `1,000,000` | `-Xms256m -Xmx256m` | `53.402` (`53.231–53.800`) | `4.877` (`4.848–4.901`) | **10.991×** (`[10.893, 11.054]`) | `5/5` |
| `10,000,000` | `-Xms256m -Xmx256m` | `535.397` (`531.934–540.498`) | `46.906` (`46.662–47.067`) | **11.474×** (`[11.325, 11.557]`) | `5/5` |
| `100,000,000` | `-Xms2g -Xmx2g` (`3.00 GiB` gate) | `5,374.502` (`5,340.613–5,384.031`) | `469.648` (`459.217–471.585`) | **11.441×** (`[11.311, 11.720]`) | `5/5` |

---

## 7. Memory, GC and Paging Analysis

The low-memory `100M` measurements across two laptops with half the physical memory (`15.71 GiB` vs. `7.83 GiB`) show tightly conserved process footprints and predictable GC scaling:

1. **Bounded Process Footprint Is Device-Invariant:** Across both laptops, peak JVM Working Set (`1,108.6 MiB` vs. `1,108.0 MiB`), peak JVM Private Bytes (`1,471.2 MiB` vs. `1,463.1 MiB`), and peak simultaneous `JVM+Python` Private Bytes (`1,479.9 MiB` vs. `1,476.8 MiB`) agree within `<1%` (`<9 MiB`). Vector JVMs committed ~`300 MiB` less Private Bytes (`~1,170–1,178 MiB`) than scalar JVMs (`~1,458–1,471 MiB`).
2. **GC Counts & Heap Pressure Are Structural:** `ScalarMonteCarloPricer` allocates a `double[100_000_000]` array (`~762.9 MiB` = `800 MB`) once per JMH iteration (`20` warmups + `10` measured + `PRE`/`POST` validation). Under `-Xmx1280m`, both laptops triggered **30 G1 Full Compaction GCs** and **66 young/other GCs** per `scalarPrice` JVM (`150` Full GCs total across 5 scalar runs), with identical max pre-GC heap `918–919 MiB` and post-GC `770–771 MiB`. Meanwhile, `VectorMonteCarloPricer` streams `4,096`-float batches and triggered **0 Full GCs** and only **7 minor GCs** per JVM, capping G1 committed heap at `947–949 MiB`.
3. **8 GB Host Headroom Margin Is Tighter at Launch (`2.910 GiB` -> `1.906 GiB`):** While system RAM drops during single-JVM execution were similar (`1,155.0 MiB` peak drop on M1 vs. `1,218.7 MiB` on M3), Member 3's 8 GB laptop started with `2.910 GiB` available and dipped to `1.906 GiB` (`1,951.6 MiB`) in Block 1 `scalarPrice` (still comfortably above the `256 MiB` emergency threshold).
4. **Absence of Sustained Swap Thrashing:** Across `1,514` valid `1 s` PDH samples on the 8 GB host, median `Pages/sec` and median `Page Reads/sec` were **`0.00`**, with modest per-run averages (`0.5–10.9` page reads/sec) and brief transient allocation spikes (`469.5` max `Page Reads/sec` vs. `1,068.7` on M1's first block).
5. **Mathematical `100M` Footprint (`-Xms1g -Xmx1g`):** Both `math-r2` (`4.282 GiB` min free) and `math-simd` (`1.934 GiB` min free on 8 GB, `max_drop = 1,231.2 MiB`) completed with **`0` Full GCs** and `0` GC pauses inside measured JMH iterations (`gc_pause_count = 0`).

---

## 8. Correctness and Repeatability

Every single JVM across all campaigns on both devices passed identical deterministic bit-level verification gates prior to and following timing:

- **Mathematical Exactness (`40/40` M1 + `40/40` M3 = `80/80` JVMs PASS):**
  - `EQUIV PRE` and `EQUIV POST` matched IEEE-754 double bit patterns identically on both laptops:
    - `100,003`: `0x4130c14b677a0000`
    - `1,000,000`: `0x4164f1472e95d000`
    - `10,000,000`: `0x419a30ed159af400`
    - `100,000,000`: `0x41d05f970bdd2fe0`
  - All `9` boundary tail/prefix slices (`7, 8, 9, 15, 16, 17, 4095, 4096, 4097`) matched identically (`360/360` checks `true` per device).
- **Complete-Pricing Financial Correctness & Fallback Parity (`10/10` Low-Memory M1 + `10/10` Low-Memory M3 PASS; plus `40/40` M1 `pricing-quiet`):**
  - At `100,000,000` paths (`OptionParameters(100, 100, 0.05, 0.20, 1)`, `seed = 42`):
    - Scalar call price: `10.452110512373261` (`0x4024e77b0771a455`)
    - Vector call price: `10.452110585403390` (`0x4024e77b09e4f749`)
    - Absolute difference: `7.3030129499329630e-08` (well within `0.0001`), exact bit match between direct `tryVectorPrice` and public `priceEuropeanCall`.
  - Fallback guard check (`OptionParameters(100, 99.999999, 0.01, 0.20, 1e-12)`, `seed = 77`): `tryVectorPrice` returned `NaN` and fell back cleanly to bit-exact scalar result `0x3ee1e39cee3e7d64` across all `10/10` JVMs on both devices.
- **JIT/C2 & JFR Verification:** `100%` of JVMs verified live Level-4 C2 compilation (`compilation.xml` + JFR `jdk.Compilation`), zero deoptimizations in measured windows, required inline chains (`simulateTerminalPrices` inlined into `priceEuropeanCall`, `PolarBlock::compute` inlined/compiled across ForkJoin workers), and `≥99.7%` kernel sample confirmation in math campaigns.

---

## 9. Acceptance Results

### Table D — Cross-Device Acceptance Comparison

| Acceptance Criterion | Member 1 (`i5-12450HX`, 16 GB) | Member 3 (`i5-10210U`, 8 GB) |
|---|---|---|
| **Mathematical SIMD `≥4×`** (`100K–100M`) | **PASS** (`6.827×–7.018×`) | **PASS** (`6.882×–6.926×`) |
| **Personal Mathematical `≥6×`** (`100K–100M`) | **PASS** (`6.827×–7.018×`) | **PASS** (`6.882×–6.926×`) |
| **Low-Memory `100M` Complete Pricing `≥4×`** (`-Xmx1280m`) | **PASS** (`11.618×`) | **PASS** (`6.388×`) |
| **FIRST 4-Workload Complete Pricing `≥4×`** (`pricing-quiet`) | **PASS** (`8.943×–11.474×`) | *Not executed on M3 (low-mem `100M` primary)* |
| **Numerical Correctness** (Math bits + Pricing `≤1e-4` & fallback) | **PASS** (`90/90` JVMs total) | **PASS** (`50/50` JVMs total) |
| **Seeded Repeatability** (`PRE` / `POST` bit invariance) | **PASS** (`100%`) | **PASS** (`100%`) |
| **`100M` Completion** (No timeout / OOM / correctness stop) | **PASS** (`10/10` + `10/10` + `10/10`) | **PASS** (`10/10` math + `10/10` pricing) |
| **Memory Safety** (`≥256 MiB` RAM & `≥128 MiB` disk reserves) | **PASS** (min free `2.918 GiB` low-mem pricing) | **PASS** (min free `1.906 GiB` low-mem pricing) |
| **Strict `5/5` Pair Eligibility** | **PASS** (`20/20` math, `20/20` quiet, `5/5` low-mem) | **PASS** (`20/20` math, `5/5` low-mem) |

---

## 10. Cross-Device Findings (Measured Observations vs. Explanations)

### 10.1 Why Mathematical SIMD Speedups Converged (`6.827×–7.018×` vs. `6.882×–6.926×`)
- **Measured Fact:** Even though `i5-10210U` took `1.94×–1.99×` longer per iteration than `i5-12450HX` across all four problem sizes (`0.954 vs. 0.490 ms` scalar at `100K`; `975.258 vs. 493.755 ms` scalar and `140.929 vs. 72.578 ms` SIMD at `100M`), the paired scalar-to-vector speedup ratio differed by at most **0.125×** (`1.8%` relative difference) across all four workloads.
- **Technical Explanation:** `CorrectedMath` executes on **one thread** over a pre-materialized `float[]` buffer (`Random` and `ForkJoinPool` are excluded from the timed kernel). Because both CPUs execute the same C2-compiled `256`-bit `AVX2` + `FMA` `SPECIES_256` vector instructions (`8` floats per vector register) relative to the same `8`-lane unrolled scalar `float` loop (`MathBench.scalar`), single-core clock frequency and cache/memory latency differences scale both the numerator (`scalarFloat`) and denominator (`vectorMath`) nearly proportionally.

### 10.2 Why Complete-Pricing Acceleration Differed (`11.618×` vs. `6.388×`)
- **Measured Fact:** On `100M` low-memory pricing, the scalar baseline slowed from `5,296.987 ms` (`i5-12450HX`) to `7,565.296 ms` (`i5-10210U`, `1.43×` slower), whereas `vectorPrice` slowed from `457.164 ms` (`i5-12450HX`) to `1,183.174 ms` (`i5-10210U`, `2.59×` slower). Full GC pause totals per scalar JVM also differed (`242.7–318.9 ms` on M1 vs. `442.2–454.2 ms` on M3), though Full GC accounts for `<0.3 s` out of `~210–252 s` wall time and cannot explain a `726 ms` per-iteration difference.
- **Measured Architectural Differences:** `VectorMonteCarloPricer.GaussianBatches` spawns `workerCount = ForkJoinPool.getCommonPoolParallelism() + 1` tasks (`12` workers across `8` physical cores `[4P + 4E]` on `i5-12450HX` vs. `8` workers across `4` physical cores on `i5-10210U`). In addition, `vectorPrice` parallelizes polar Gaussian generation across all available threads while keeping the fused `sumCallPayoffs` loop running sequentially after chunk completion.
- **Possible Explanations (Unmeasured Directly):** Because `ENVIRONMENT.json` records `telemetry_limit` (no WPR CPU residency, effective all-core turbo clock frequency, thermal throttling, or DRAM bandwidth counters were recorded), exact microarchitectural attribution between (a) fewer physical cores (`4` vs. `8`), (b) lower `15W` U-series sustained all-core power/frequency limits under `8`-thread `StrictMath.sqrt`/`StrictMath.log` polar loops compared to `45W` HX-series limits, and (c) lower dual-channel memory bandwidth / L3 cache capacity cannot be quantified beyond saying all three factors align directionally with the `2.59×` slower parallel `vectorPrice` time on `i5-10210U`.

### 10.3 Why Math Speedup ≠ Complete-Pricing Speedup
- `CorrectedMath` isolates pure float math over prepared arrays in a single thread (`~6.9×` AVX2 speedup on both CPUs).
- `PublicPricing` includes `48`-bit LCG / Box-Muller polar generation (`Random` / `GaussianBatches`), `ForkJoinPool` multi-core parallelization (`8` or `12` workers), range screening (`guardedDiscount`), chunk buffer copies, and scalar `double[100_000_000]` allocation + G1 Full GCs. Thus complete pricing exceeds the math ratio on higher-core CPUs (`11.618×`) when parallel RNG hides the RNG cost relative to serial `Random.nextGaussian()`, and trails slightly (`6.388×`) on a 4-core low-power laptop when all-core parallel polar generation scales less steeply than single-thread AVX2 payoff math.

### 10.4 What the Measured Memory Evidence Proves
- Bounding the JVM heap to `-Xms256m -Xmx1280m` constrains `100M` pricing peak Resident Working Set to `~1.08 GiB` (`1,108 MiB`) and simultaneous `JVM+Python` commit to `~1.44 GiB` (`1,477–1,480 MiB`) across **two distinct hardware platforms and OS memory capacities**, proving that `v3`'s chunked `VectorMonteCarloPricer` avoids large off-heap/heap accumulation (`0` Full GCs vs. `30`/JVM in scalar).

---

## 11. Hardware Compatibility and Limitations

- **Supported Proven Configuration:** Both laptops running Windows 11 x64 (`AMD64`), AVX2 + FMA, ≥4 physical cores / ≥8 logical processors, Microsoft OpenJDK `25.0.5.1+2-LTS`, AC power, `NORMAL_PRIORITY_CLASS`, and unrestricted core affinity passed all `≥4×` and correctness criteria.
- **No Universal 4 GB / 8 GB Claim:** Passing on one `HP Laptop 14-ck2xxx` (`i5-10210U`, `8 GB` RAM) does **not** prove universal compatibility across all `8 GB` or `4 GB` laptops. On Member 3's `8 GB` laptop, background Chrome/IDE workloads reduced available RAM to `~0.65–0.79 GiB` before cleanup, requiring nonessential apps to be closed cleanly in standalone PowerShell to clear the `2.50 GiB` admission gate (`2.910 GiB` achieved, dipping to `1.906 GiB`). Hosts with heavier OEM resident software or `4 GB` installed RAM would be refused by the `2.50 GiB` admission gate and require smaller path budgets or external streaming without `ScalarMonteCarloPricer`'s `762.9 MiB` baseline array.
- **Scheduler & Power Sensitivity:** Member 1's earlier exploratory campaigns showed Windows 11 Thread Director can place JVM workers onto `E-cores` on hybrid CPUs under heavy background GUI load; clean standalone PowerShell execution eliminated those drift/placement failures on `i5-12450HX`, while the non-hybrid `i5-10210U` had uniform core topology (`efficiency = 0`).
- **Template String Disclosure in Existing Copied Artifacts:** On Member 3's `Member-A-Tharak` branch, the upstream analyzer template text in [`pricing/PRICING-ACCEPTANCE-DECISION.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-ACCEPTANCE-DECISION.md) prints a hardcoded `"Normal all-core 0xfff on i5-12450HX"` line, and [`math-simd/MATHEMATICAL-WORKLOAD-COVERAGE.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/MATHEMATICAL-WORKLOAD-COVERAGE.md) includes a static historical Stage-1 footnote. Member 3's actual `ENVIRONMENT.json`, `phase-affinity.csv`, and `cpu_log` verify `i5-10210U` (`[0..7]`) and strict `20/20` math + `5/5` pricing eligibility.

---

## 12. Member Contributions

### Member 1 — Thilak (`Member-B-Thilak`)
- Java SIMD `v3` implementation and optimization (`VectorOperations.java` and guarded work-stealing `VectorMonteCarloPricer.java`).
- Performance bottleneck and `-Xmx1280m` memory-requirement investigation (GC, paging, WorkingSet, and PrivateBytes profiling).
- Original FIRST four-workload mathematical (`math-r2`) and complete-pricing (`pricing-quiet`) demonstration (`v3-first-demo-pass`).
- Low-memory `100M` benchmark configuration, prospective `2.50 GiB` admission protocol, and self-contained cross-device transfer package (`v3-8gb-lowmem-pass`).
- Verified primary benchmark results on the Intel Core `i5-12450HX` (`16 GB` RAM).

### Member 3 — Palanki Tharakesh (`Member-A-Tharak`)
- Independent benchmark execution of both `v3` qualifications on `HP Laptop 14-ck2xxx` (`Intel Core i5-10210U`, `8 GB` RAM).
- Independent mathematical SIMD (`40` JVMs, `6.882×–6.926×`) and `100M` low-memory complete-pricing (`10` JVMs, `6.388×`) measurements.
- Correctness, seeded repeatability, JIT/C2/JFR, G1 GC, PDH paging, and host memory-headroom verification.
- Original `8 GB` raw trial CSV, JIT evidence, frozen protocol, and SHA-256 manifest preservation on `Member-A-Tharak`.

### Joint Contribution
- Cross-device comparative analysis contrasting hybrid `16 GB` (`i5-12450HX`) and non-hybrid `8 GB` (`i5-10210U`) hardware under matching methodology.
- Independent verification of unchanged `v3` binaries across two distinct hardware configurations.
- Client-focused low-memory portability assessment and admission-headroom analysis.
- Final joint technical reporting maintained in this repository report.

*(Neither contributor claims the other's work: Member 1 designed and implemented the `v3` SIMD optimizations and ran the `i5-12450HX` experiments; Member 3 independently executed the `i5-10210U` verification experiments and preserved the `8 GB` evidence.)*

---

## 13. Reproduction Methodology

To reproduce either device's qualification on a Windows 11 x64 (`AMD64`) system with `AVX2`/`FMA`, ≥4 cores / ≥8 logical threads, Microsoft OpenJDK `25.0.5.1+2-LTS` (`JAVA_HOME`), and Python 3 + `psutil`:

1. **Unit & Regression Tests (on `v3` tree `2ed467f` / `Member-B-Thilak`):**
   ```powershell
   git checkout v3-first-demo-pass
   mvn test
   ```
   *(Expected: `Tests run: 58, Failures: 0, Errors: 0, Skipped: 0`; note that `Member-A-Tharak`'s `src/main/java` currently preserves pre-`v3` Week 2 sources while its `validation/` directory holds `v3` verification results.)*
2. **Pre-Run Host Preparation:** Connect AC power, ensure `NORMAL_PRIORITY_CLASS` (`32`), retain unrestricted CPU affinity, and close browsers/IDEs so available RAM satisfies `≥2.00 GiB` (math `100M`) and `≥2.50 GiB` (`100M` low-memory pricing).
3. **Verify & Execute Self-Contained Transfer Package (`candidate-package-v3-8gb-lowmem.zip`, SHA-256 `b6f40202d88c221452c1af832ecbac25788a0eb8083b5f55722785d3c835c4aa`):**
   ```powershell
   python run_client.py --verify
   # Verify 168/168 package files pass, then run standalone outside heavy IDE load:
   python run_client.py --execute "<new-output-directory>"
   ```

---

## 14. GitHub Evidence References

### Member 1 Published GitHub Evidence (`origin`)
- **FIRST Demonstration Tag (`v3-first-demo-pass`):** [`2ed467f7c7b788514f29df76940612b155724ddc`](https://github.com/Tharak009/PanamaMatrix/tree/2ed467f7c7b788514f29df76940612b155724ddc)
  - Bundle Index & Checksums: [`README.md`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/README.md) | [`SHA256-MANIFEST.txt`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/SHA256-MANIFEST.txt)
  - Math SIMD (`math-r2`): [`REMAINING-MATH-SUMMARY.csv`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/math-r2/REMAINING-MATH-SUMMARY.csv) | [`REMAINING-MATH-FORK-STATISTICS.csv`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/math-r2/REMAINING-MATH-FORK-STATISTICS.csv) | [`REMAINING-MATH-PROCESS-OUTCOMES.csv`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/math-r2/REMAINING-MATH-PROCESS-OUTCOMES.csv) | [`REMAINING-MATH-RAW-TRIALS.csv`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/math-r2/REMAINING-MATH-RAW-TRIALS.csv) | [`ENVIRONMENT.json`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/math-r2/ENVIRONMENT.json)
  - Complete Pricing (`pricing-quiet`): [`PRICING-ACCEPTANCE-DECISION.md`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/pricing-quiet/PRICING-ACCEPTANCE-DECISION.md) | [`PRICING-FORK-STATISTICS.csv`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/pricing-quiet/PRICING-FORK-STATISTICS.csv) | [`PRICING-PROCESS-OUTCOMES.csv`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/pricing-quiet/PRICING-PROCESS-OUTCOMES.csv) | [`PRICING-RAW-TRIALS.csv`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/pricing-quiet/PRICING-RAW-TRIALS.csv) | [`ENVIRONMENT.json`](https://github.com/Tharak009/PanamaMatrix/blob/2ed467f7c7b788514f29df76940612b155724ddc/docs/evidence/day7-v3-first-demonstration/pricing-quiet/ENVIRONMENT.json)
- **Low-Memory `100M` Tag / `Member-B-Thilak` (`v3-8gb-lowmem-pass`):** [`6299c62c5b192e48ccb6312181d15666b71ce8b2`](https://github.com/Tharak009/PanamaMatrix/tree/6299c62c5b192e48ccb6312181d15666b71ce8b2)
  - Bundle Index, Protocol & Memory JSON: [`README.md`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/README.md) | [`LOWMEM-PROTOCOL.md`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/LOWMEM-PROTOCOL.md) | [`LOWMEM-MEMORY-SUMMARY.json`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/LOWMEM-MEMORY-SUMMARY.json) | [`SHA256-MANIFEST.txt`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/SHA256-MANIFEST.txt)
  - Pricing Evidence: [`PRICING-ACCEPTANCE-DECISION.md`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/pricing/PRICING-ACCEPTANCE-DECISION.md) | [`PRICING-FORK-STATISTICS.csv`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/pricing/PRICING-FORK-STATISTICS.csv) | [`PRICING-PROCESS-OUTCOMES.csv`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/pricing/PRICING-PROCESS-OUTCOMES.csv) | [`PRICING-RAW-TRIALS.csv`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/pricing/PRICING-RAW-TRIALS.csv) | [`PRICING-JIT-EVIDENCE.md`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/pricing/PRICING-JIT-EVIDENCE.md) | [`ENVIRONMENT.json`](https://github.com/Tharak009/PanamaMatrix/blob/6299c62c5b192e48ccb6312181d15666b71ce8b2/docs/evidence/v3-8gb-lowmem-100m/pricing/ENVIRONMENT.json)

### Member 3 Published GitHub Evidence (`Member-A-Tharak`) & Local Provenance Note
- **Validation Directory on `Member-A-Tharak`:** [`validation/member-a-i5-10210u-8gb-2026-12-24/`](../validation/member-a-i5-10210u-8gb-2026-12-24/README.md) ([GitHub tree](https://github.com/Tharak009/PanamaMatrix/tree/Member-A-Tharak/validation/member-a-i5-10210u-8gb-2026-12-24), superseding initial validation commit [`bad0bab766a9de76dabd26b9263d117a63d03473`](https://github.com/Tharak009/PanamaMatrix/tree/bad0bab766a9de76dabd26b9263d117a63d03473/validation/member-a-i5-10210u-8gb-2026-12-24))
  - Reports & Checksum Manifest: [`README.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/README.md) | [`PRICING-VALIDATION-REPORT.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/PRICING-VALIDATION-REPORT.md) | [`MATH-SIMD-VALIDATION-REPORT.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/MATH-SIMD-VALIDATION-REPORT.md) | [`SHA256-MANIFEST.txt`](../validation/member-a-i5-10210u-8gb-2026-12-24/SHA256-MANIFEST.txt)
  - Math SIMD Evidence (`14` files in `math-simd/`): [`REMAINING-MATH-SUMMARY.csv`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/REMAINING-MATH-SUMMARY.csv) | [`REMAINING-MATH-FORK-STATISTICS.csv`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/REMAINING-MATH-FORK-STATISTICS.csv) | [`REMAINING-MATH-PROCESS-OUTCOMES.csv`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/REMAINING-MATH-PROCESS-OUTCOMES.csv) | [`REMAINING-MATH-RAW-TRIALS.csv`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/REMAINING-MATH-RAW-TRIALS.csv) | [`MATHEMATICAL-WORKLOAD-COVERAGE.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/MATHEMATICAL-WORKLOAD-COVERAGE.md) | [`ENVIRONMENT.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/ENVIRONMENT.json) | [`LARGE-ADMISSION.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/LARGE-ADMISSION.json) | [`CAMPAIGN-STATUS.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/CAMPAIGN-STATUS.json) | [`JFR-EXTRACTION-STATUS.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/JFR-EXTRACTION-STATUS.json) | [`PROTOCOL-SHA256.txt`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/PROTOCOL-SHA256.txt) | [`CLIENT-FROZEN-PROTOCOL.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/CLIENT-FROZEN-PROTOCOL.md) | [`REMAINING-MATH-FROZEN-PROTOCOL.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/REMAINING-MATH-FROZEN-PROTOCOL.md) | [`FROZEN-MANIFEST.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/FROZEN-MANIFEST.json) | [`validation/JVM-FLAGS.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/math-simd/validation/JVM-FLAGS.json)
  - Pricing Evidence (`15` files in `pricing/`): [`PRICING-ACCEPTANCE-DECISION.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-ACCEPTANCE-DECISION.md) | [`PRICING-FINAL-REPORT.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-FINAL-REPORT.md) | [`PRICING-FINANCIAL-CORRECTNESS.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-FINANCIAL-CORRECTNESS.md) | [`PRICING-JIT-EVIDENCE.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-JIT-EVIDENCE.md) | [`PRICING-FORK-STATISTICS.csv`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-FORK-STATISTICS.csv) | [`PRICING-PROCESS-OUTCOMES.csv`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-PROCESS-OUTCOMES.csv) | [`PRICING-RAW-TRIALS.csv`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-RAW-TRIALS.csv) | [`ENVIRONMENT.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/ENVIRONMENT.json) | [`LARGE-ADMISSION.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/LARGE-ADMISSION.json) | [`CAMPAIGN-STATUS.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/CAMPAIGN-STATUS.json) | [`PROTOCOL-SHA256.txt`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PROTOCOL-SHA256.txt) | [`CLIENT-FROZEN-PROTOCOL.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/CLIENT-FROZEN-PROTOCOL.md) | [`PRICING-FROZEN-PROTOCOL.md`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/PRICING-FROZEN-PROTOCOL.md) | [`FROZEN-MANIFEST.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/FROZEN-MANIFEST.json) | [`validation/JVM-FLAGS.json`](../validation/member-a-i5-10210u-8gb-2026-12-24/pricing/validation/JVM-FLAGS.json)
- **Local-Only Heavy Artifacts Retained Outside Git (`D:\PanamaMatrix-v3-8gb-lowmem-2026-12-23-results\`):** Raw binary `worker.jfr` recordings, per-JVM `compilation.xml`, `jit.log`, `gc.log`, `host.csv`, `memory-samples.csv`, `paging.csv`, `phase-affinity.csv`, JMH `result.json` (`50` runs), `status.json`, `analysis.json`, compiled `.class`/copied `archive/*.java` snapshots, and runner scripts remain stored locally outside Git to avoid repository bloat while raw trial CSVs, JIT evidence, protocols, and frozen manifests are preserved above and reconciled to `< 1e-12` against the summary CSV tables.

---

## 15. Conclusion

The unchanged PanamaMatrix `v3` Java 25 implementation passed all numerical exactness, seeded repeatability, C2/JIT/JFR compilation, eligibility, and acceleration criteria independently across both a `16 GB` hybrid Intel Core `i5-12450HX` laptop (`6.827×–7.018×` math SIMD; `11.618×` low-memory `100M` pricing) and an `8 GB` non-hybrid Intel Core `i5-10210U` laptop (`6.882×–6.926×` math SIMD; `6.388×` low-memory `100M` pricing). Under `-Xms256m -Xmx1280m` and the `2.50 GiB` preflight admission gate, `100,000,000`-path Monte Carlo execution completed reliably with zero Full GCs in the vector pricing path and bounded physical memory usage (`~1.08 GiB` peak JVM Working Set) on both machines.
