# Week 3 Day 3 — Mathematical SIMD 4× Intermediate Milestone Report

**Date:** 2026-12-29
**Branch / Base HEAD:** `Member-B-Thilak` @ `55db7b535519463708bf032ec35eb1fa903980c7`
**Status:** **Intermediate milestone achieved (`≥ 4×` mathematical SIMD across all four workloads, independently reproduced). Final Week 3 performance targets remain OPEN.**

This report documents the intermediate mathematical SIMD qualification of `VectorGreeksFloat8` (`FloatVector.SPECIES_256`, 8-lane binary32 with exact double `S - K` / `S + K` narrowing via `DoubleVector.SPECIES_256` -> `FloatVector.SPECIES_128`) against a matched scalar baseline (`MatchedFloat32Scalar`) across `100,003`, `1,000,000`, `10,000,000`, and `100,000,000` European call option evaluations (400 million Greek outputs at 100M).

> **Scope & team responsibility note:** This document reports **Member 1 developer-side mathematical SIMD kernel qualification** only. Official independent benchmarking, integration, and consolidated performance acceptance remain **Member 3's responsibility**. This is **not** a complete batch-engine qualification and does **not** claim final Week 3 Day 3 performance acceptance.
>
> **Final mandatory goals remaining open:**
> - Consistent **`6×–8×` mathematical SIMD speedup** across all four workload sizes.
> - Consistent **`≥ 4×` complete Greeks batch-engine speedup** across all four workload sizes (most recent eligible r2 engine diagnostic: `3.2714×` at `100,003`, `3.1843×` / `3.0982×` at `1M`).
> - Full Day 3 completion remains deferred until both mandatory objectives are satisfied with zero compromise in financial accuracy or repeatability.

---

## 1. Executive Summary (Both Campaigns)

Both an AI-assisted campaign (`week3-stage7-milestone-4x`) and an independently user-executed manual PowerShell campaign (`week3-stage7-manual-4x`) achieved **20/20 passing pairs** and **40/40 eligible JVM arms** under unmodified Week 2 `gate.py` checks, with `100%` unrestricted affinity `[0..11]`, priority `32`, bit-exact scalar/SIMD output parity, and zero steady-state kernel allocation.

| Workload | AI-Assisted Min / Med / Max | Manual Min / Med / Max | AI S / V Median (ms) | Manual S / V Median (ms) | Output Hash (all 20 arms) |
|---:|---|---|---:|---:|---|
| `100,003` | `5.5610×` / **`5.8521×`** / `6.1254×` | `5.3808×` / **`5.8572×`** / `6.0143×` | `2.9646` / `0.5039` | `2.8441` / `0.4855` | `165c6b7500000000` |
| `1,000,000` | `5.0009×` / **`5.6391×`** / `5.7549×` | `5.2610×` / **`5.5668×`** / `5.6903×` | `30.0890` / `5.3213` | `29.3100` / `5.3247` | `0f88a67020000000` |
| `10,000,000` | `5.2133×` / **`5.4073×`** / `5.6406×` | `5.0486×` / **`5.6807×`** / `5.9672×` | `297.4976` / `55.0176` | `291.7767` / `51.9089` | `08d4a9cf00000000` |
| `100,000,000` | `5.5264×` / **`5.6739×`** / `19.8691×`* | `5.1608×` / **`5.2572×`** / `5.6585×` | `2983.9830` / `527.7586` | `2910.0095` / `552.8166` | `063ea15e40000000` |

*\*Anomalous AI-assisted `100M p5 scalarMath` disclosure:* Pair 5 `scalarMath` experienced a temporary ~3.8× CPU frequency/power/E-core slowdown (`11,492.4903 ms` median, `mCV=34.84%`, `elapsed=328.9 s`; `M3=3,713.8 ms`, `M4=3,044.4 ms`, `M1–M2/M5–M10=10,880–11,927 ms`), passing the unmodified warmup-based `gate.py` checks (`wCV=4.25%`, `drift=0.22%`, `share=1.0000`, `gc=0`). **The raw `19.8691×` ratio is retained intact for transparency and is NOT representative SIMD performance.** Across the four unthrottled AI `100M` pairs (`p1..p4`), speedup is **`5.5264×–5.8669×` (`median 5.6629×`)**; cross-comparing AI `p5` vector (`578.4114 ms`) against the unthrottled AI `p1..p4` scalar median (`2,983.3746 ms`) yields `5.1579×`. The independent manual campaign exhibited no throttling anomaly (`100M`: `5.1608×–5.6585×`, median `5.2572×`).

---

## 2. Environment, Harness, & Protocol Configuration

- **Hardware / OS:** Windows, Intel Core i5-12450HX (8 cores / 12 logical CPUs), 15.71 GiB RAM, AC power (`BatteryStatus=2`).
- **Scheduling:** Unrestricted affinity `[0..11]` verified on all 80 JVM processes (40 AI + 40 manual), normal priority `32`, sequential execution, zero competing JVMs, power plan unchanged.
- **JVM:** Microsoft OpenJDK `25.0.5.1+2-LTS`.
- **Flags (`JVM-FLAGS.json`):** `-Xms256m -Xmx256m -XX:+UseG1GC -XX:+UseSuperWord -Xbatch --add-modules jdk.incubator.vector`, diagnostic compilation logging (`-XX:+LogCompilation`, `compilation.xml`, `jit.log`, `gc.log`), JFR (`settings=profile`, `10ms` execution sampling, compilation, deoptimization, and data-loss events).
- **JMH:** `1.37`, `AverageTime` (`ms/op`), `1` worker thread, fresh external JVM per arm, `40 × 500 ms` warmup, `10 × 500 ms` measurement, alternating `S→V` (odd pairs) and `V→S` (even pairs).
- **Eligibility gates (`gate.py`, unmodified from Week 2):** Warmup last-5 CV `<= 20%`, median drift `<= 10%`, regular non-OSR Tier 4 C2 installed before `M1`, zero measured C2 transitions/deoptimizations across hot owners, JFR timed samples `>= 300` (`>= 10/iter`), confirmed active kernel coverage `>= 99%`, zero disqualifying data loss, bit-exact `EQUIV PRE/POST` and scalar/vector hash parity.

### Differences from the Week 2 Protocol & Symmetric Pre-Exercise

1. **Bounded 256 KB reusable output tile:** Instead of retaining all output arrays in memory (which would exceed the 256 MiB heap at `10M`/`100M`), `GreekJmh` evaluates into a single reusable `double[4][8192]` tile (256 KB) and publishes the reference via a volatile sink (`volatileSink = out`) on every tile so C2 cannot dead-store-eliminate any tile calculation.
2. **Symmetric trial-setup wrapper pre-exercise:** In `@Setup(Level.Trial)` (matching the earlier `week3-stage7/pilot/GreekJmh.java` pattern), `GreekJmh` calls **both** `scalarMath()` and `vectorMath()` symmetrically (`pre = 20` for `10,000,000`, `pre = 1` for `100,003`, `1,000,000`, and `100,000,000`). This resolves the prior `10M` scalar blocker where ~80 calls in `40 × 500 ms` warmup fell ~2 calls (`0.92 s`) short of Tier 4 non-OSR C2 entry before `M1`, without altering any JVM flag, warmup duration, or gate threshold.
3. **Minor guard-branch note (`okTight`):** `VectorGreeksFloat8` includes an extra `okTight` guard (`r >= 0`, `w ∈ [0.12, 2.0]`, `|d1|,|d2| <= 2.5`, `|log|+|rT| <= 2.5w`) not duplicated in `MatchedFloat32Scalar`. On `Workload(true)` (`v >= 0.21`, `t >= 0.6` ⇒ `w >= 0.1627 >= 0.15`), `100.00%` of rows pass `okMain`, so `okTight` never triggers in either math campaign. Both implementations execute the identical arithmetic and produce bit-exact outputs.

### Workload Characteristics & Input Reuse

- **Generator (`Workload.java`, seed `3044`, `math = true`):** `BANK = 128` tiles × `TILE = 8,192` rows, generating `K ∈ [60, 160)`, `S = K·exp(u)` with `u ∈ [-0.39, 0.39)`, `r = |u_r|` with `u_r ∈ (-0.035, 0.07)`, `σ ∈ [0.21, 0.55)`, `T ∈ [0.6, 2.0)`.
- **Input reuse disclosure:** `bind(tile)` pairs `price = tile % 128` with `market = (tile / 128 + price) % 128`, reusing the 128 price/market banks across larger workloads (12,208 distinct tile pairs at 100M). Every option row is still evaluated and all four Greek outputs are calculated and written; no result caching occurs.
- **Canonical input SHA-256 (`inputs.sha256`):**
  - `100,003`: `35a630f212bac9451b475da381b66bc70f52a522c5206d871790c333379d0add`
  - `1,000,000`: `90b86a61d69e7b487d924e13c09dd4753afc1f6063b1a2300df5c79195634e5d`
  - `10,000,000`: `21365151215b8f001fd791888ccb0c1e046b0e5bf7161e00bd692e8b7891ddad`
  - `100,000,000`: `41ca4d2425ea416e55fed2da90e25060169b0812af1b84e0983ed60d33cf31fa`

---

## 3. Complete Pair-by-Pair Results

### 3.1 AI-Assisted Campaign (`week3-stage7-milestone-4x`)

All 40 arms: `affinity=[0..11]`, `priority=32`, `parity=True`, `eligible=True`, `gc=0/0`, measured allocation `140,056–140,152 B` over 10 iterations (`~14 KB/iter` JMH overhead; `0.00 B/option` kernel allocation).

| Size | Pair | Order | Scalar (ms) | Vector (ms) | Speedup | mCV % (S/V) | wCV % (S/V) | Drift % (S/V) | Samp (S/V) | Cov (S/V) |
|---:|---:|---|---:|---:|---:|---|---|---|---|---|
| `100,003` | p1 | S→V | `2.9633` | `0.4838` | `6.1254×` | 3.00 / 3.06 | 2.43 / 1.81 | 2.82 / 0.84 | 467 / 468 | 1.0000 / 0.9957 |
| `100,003` | p2 | V→S | `2.9666` | `0.4945` | `5.9988×` | 1.08 / 0.75 | 2.34 / 1.57 | 0.44 / 0.41 | 467 / 468 | 1.0000 / 0.9979 |
| `100,003` | p3 | S→V | `2.9491` | `0.5039` | `5.8521×` | 2.45 / 4.41 | 0.72 / 1.70 | 0.17 / 1.80 | 469 / 467 | 1.0000 / 1.0000 |
| `100,003` | p4 | V→S | `2.9646` | `0.5331` | `5.5610×` | 1.27 / 1.60 | 0.92 / 1.29 | 0.00 / 0.75 | 473 / 465 | 1.0000 / 1.0000 |
| `100,003` | p5 | S→V | `2.9971` | `0.5189` | `5.7757×` | 1.72 / 2.10 | 0.76 / 0.53 | 0.74 / 0.39 | 467 / 465 | 0.9979 / 1.0000 |
| `1,000,000` | p1 | S→V | `30.1657` | `6.0321` | `5.0009×` | 0.54 / 1.54 | 0.49 / 1.65 | 0.57 / 1.62 | 476 / 467 | 1.0000 / 1.0000 |
| `1,000,000` | p2 | V→S | `29.9224` | `5.2409` | `5.7094×` | 1.00 / 1.42 | 1.67 / 1.47 | 0.62 / 1.28 | 477 / 469 | 1.0000 / 1.0000 |
| `1,000,000` | p3 | S→V | `30.0073` | `5.3213` | `5.6391×` | 1.24 / 1.28 | 0.95 / 1.44 | 0.86 / 1.13 | 480 / 465 | 1.0000 / 1.0000 |
| `1,000,000` | p4 | V→S | `30.4705` | `5.5854` | `5.4553×` | 2.57 / 1.39 | 2.50 / 1.42 | 0.12 / 0.20 | 484 / 468 | 1.0000 / 1.0000 |
| `1,000,000` | p5 | S→V | `30.0890` | `5.2285` | `5.7549×` | 2.42 / 1.80 | 2.14 / 0.43 | 1.05 / 1.76 | 478 / 471 | 1.0000 / 1.0000 |
| `10,000,000` | p1 | S→V | `297.4976` | `55.0176` | `5.4073×` | 6.55 / 2.80 | 6.82 / 1.06 | 6.85 / 0.61 | 569 / 503 | 1.0000 / 1.0000 |
| `10,000,000` | p2 | V→S | `297.8307` | `56.8982` | `5.2344×` | 1.01 / 1.54 | 0.99 / 2.21 | 0.76 / 0.51 | 556 / 475 | 1.0000 / 1.0000 |
| `10,000,000` | p3 | S→V | `297.0070` | `52.6550` | `5.6406×` | 1.12 / 5.30 | 0.58 / 0.80 | 0.19 / 0.54 | 552 / 495 | 1.0000 / 1.0000 |
| `10,000,000` | p4 | V→S | `300.5294` | `57.6466` | `5.2133×` | 0.79 / 1.15 | 1.76 / 1.29 | 0.78 / 0.10 | 555 / 479 | 1.0000 / 1.0000 |
| `10,000,000` | p5 | S→V | `295.8260` | `54.6417` | `5.4139×` | 0.82 / 1.63 | 1.26 / 2.41 | 1.72 / 1.95 | 553 / 501 | 1.0000 / 1.0000 |
| `100,000,000` | p1 | S→V | `2978.1137` | `507.6088` | `5.8669×` | 0.60 / 1.26 | 1.26 / 1.09 | 0.05 / 1.21 | 2764 / 608 | 1.0000 / 1.0000 |
| `100,000,000` | p2 | V→S | `3005.3648` | `543.8149` | `5.5264×` | 2.53 / 3.39 | 0.22 / 1.65 | 0.43 / 0.32 | 2806 / 512 | 1.0000 / 1.0000 |
| `100,000,000` | p3 | S→V | `2982.7661` | `527.7586` | `5.6518×` | 0.48 / 2.08 | 0.84 / 1.09 | 0.79 / 2.16 | 2775 / 489 | 1.0000 / 1.0000 |
| `100,000,000` | p4 | V→S | `2983.9830` | `525.9115` | `5.6739×` | 0.69 / 4.19 | 0.34 / 2.10 | 0.17 / 0.60 | 2762 / 496 | 1.0000 / 1.0000 |
| `100,000,000` | p5 | S→V | `11492.4903`* | `578.4114` | `19.8691×`* | 34.84 / 11.18 | 4.25 / 1.59 | 0.22 / 0.04 | 6437 / 560 | 1.0000 / 1.0000 |

### 3.2 User-Executed Manual Campaign (`week3-stage7-manual-4x`)

All 40 arms: `affinity=[0..11]`, `priority=32`, `parity=True`, `eligible=True`, `gc=0/0`, measured allocation `140,088–140,128 B` over 10 iterations (`~14 KB/iter` JMH overhead; `0.00 B/option` kernel allocation).

| Size | Pair | Order | Scalar (ms) | Vector (ms) | Speedup | mCV % (S/V) | wCV % (S/V) | Drift % (S/V) | Samp (S/V) | Cov (S/V) |
|---:|---:|---|---:|---:|---:|---|---|---|---|---|
| `100,003` | p1 | S→V | `2.8577` | `0.5311` | `5.3808×` | 0.77 / 1.63 | 0.48 / 2.00 | 2.97 / 0.00 | 464 / 467 | 1.0000 / 1.0000 |
| `100,003` | p2 | V→S | `2.8441` | `0.4917` | `5.7840×` | 0.83 / 1.27 | 0.79 / 4.70 | 1.64 / 4.45 | 466 / 464 | 1.0000 / 1.0000 |
| `100,003` | p3 | S→V | `2.8333` | `0.4789` | `5.9164×` | 1.33 / 1.47 | 0.79 / 1.63 | 3.42 / 1.46 | 464 / 463 | 1.0000 / 1.0000 |
| `100,003` | p4 | V→S | `2.8437` | `0.4855` | `5.8572×` | 0.87 / 0.92 | 0.67 / 1.02 | 0.07 / 2.89 | 464 / 462 | 1.0000 / 1.0000 |
| `100,003` | p5 | S→V | `2.8696` | `0.4771` | `6.0143×` | 1.50 / 1.66 | 0.68 / 1.01 | 1.11 / 0.85 | 471 / 468 | 1.0000 / 0.9936 |
| `1,000,000` | p1 | S→V | `29.8796` | `5.3937` | `5.5397×` | 1.63 / 1.65 | 1.77 / 1.13 | 1.05 / 1.47 | 474 / 468 | 0.9979 / 0.9979 |
| `1,000,000` | p2 | V→S | `29.1654` | `5.1254` | `5.6903×` | 1.08 / 1.67 | 0.60 / 1.22 | 1.70 / 1.30 | 480 / 466 | 1.0000 / 1.0000 |
| `1,000,000` | p3 | S→V | `29.6416` | `5.3247` | `5.5668×` | 1.34 / 1.21 | 2.00 / 1.30 | 1.94 / 0.06 | 478 / 466 | 1.0000 / 0.9957 |
| `1,000,000` | p4 | V→S | `29.3100` | `5.5712` | `5.2610×` | 0.65 / 0.96 | 0.69 / 1.14 | 0.25 / 0.48 | 484 / 467 | 1.0000 / 1.0000 |
| `1,000,000` | p5 | S→V | `29.2440` | `5.2073` | `5.6160×` | 0.68 / 1.17 | 0.25 / 2.27 | 0.71 / 0.69 | 481 / 471 | 1.0000 / 1.0000 |
| `10,000,000` | p1 | S→V | `302.4451` | `51.9089` | `5.8265×` | 2.31 / 1.81 | 1.65 / 1.11 | 0.78 / 0.01 | 565 / 488 | 1.0000 / 1.0000 |
| `10,000,000` | p2 | V→S | `293.4191` | `49.1721` | `5.9672×` | 0.72 / 1.36 | 1.00 / 1.11 | 0.86 / 0.02 | 544 / 496 | 1.0000 / 1.0000 |
| `10,000,000` | p3 | S→V | `291.7767` | `51.3627` | `5.6807×` | 0.58 / 1.37 | 0.92 / 4.07 | 0.75 / 0.61 | 543 / 478 | 1.0000 / 1.0000 |
| `10,000,000` | p4 | V→S | `291.3685` | `53.9654` | `5.3992×` | 1.38 / 0.90 | 1.40 / 0.38 | 1.47 / 0.30 | 542 / 503 | 1.0000 / 1.0000 |
| `10,000,000` | p5 | S→V | `287.3838` | `56.9239` | `5.0486×` | 0.48 / 1.31 | 0.60 / 0.44 | 1.00 / 0.17 | 530 / 474 | 1.0000 / 1.0000 |
| `100,000,000` | p1 | S→V | `2913.0718` | `514.8139` | `5.6585×` | 1.49 / 1.67 | 0.31 / 1.21 | 1.41 / 0.48 | 2718 / 526 | 1.0000 / 1.0000 |
| `100,000,000` | p2 | V→S | `2910.0095` | `563.8726` | `5.1608×` | 0.71 / 3.00 | 0.33 / 1.47 | 1.40 / 0.70 | 2702 / 526 | 1.0000 / 1.0000 |
| `100,000,000` | p3 | S→V | `2929.8160` | `558.8041` | `5.2430×` | 0.95 / 2.64 | 0.85 / 1.23 | 0.52 / 0.02 | 2719 / 522 | 1.0000 / 0.9981 |
| `100,000,000` | p4 | V→S | `2906.2589` | `552.8166` | `5.2572×` | 0.93 / 1.64 | 0.48 / 1.20 | 0.31 / 3.60 | 2706 / 511 | 1.0000 / 1.0000 |
| `100,000,000` | p5 | S→V | `2901.4097` | `538.5485` | `5.3875×` | 0.94 / 1.88 | 0.65 / 1.53 | 0.83 / 0.17 | 2696 / 496 | 1.0000 / 1.0000 |

---

## 4. Source-to-Binary, Numerical, & Test Verification

- **Source-to-binary bytecode audit:** Recompiled all 15 main sources (`OptionParameters`, `ScalarMonteCarloPricer`, `greeks/*.java`) + `Workload.java`, `MatchedFloat32Scalar.java`, `GreekJmh.java`, and `JfrEvidence.java` into an isolated temp directory with `--add-modules jdk.incubator.vector -proc:full` (JDK 25.0.5.1). All **24/24 `.class` files** (including `$Scratch` nested classes, JMH generated stubs, and transitive dependencies) plus `META-INF/BenchmarkList` and `META-INF/CompilerHints` matched the frozen campaign classpath **byte-for-byte**.
- **Day 2 scalar reference:** `ScalarGreeks.java`, `GreekPrecision.java`, `GreeksResult.java`, and `ScalarGreeksTest.java` remain untouched (`git diff --name-only` is empty).
- **Exact-FMA error-envelope audit (`audit_report.txt`):** Extracted implemented coefficients and all 11 guard tokens directly from `VectorGreeksFloat8.java` and checked with exact `Fraction` binary32 FMA (`exp <= 8.321e-8`, `log9 <= 9.830e-8`, `M11 <= 2.424e-7`, `log9_env` dominance `0.8883 <= 1.0`). Non-double-counted worst-case budget fractions remain strictly `< 1.0`:
  - Main `r >= 0` (`w ∈ [0.15, 2.0]`, `|d| <= 3.0`, `c <= 3.0`): `D=0.6683 G=0.4879 V=0.9743 T=0.5111`
  - Main `r < 0` (`w ∈ [0.15, 1.5]`, `|d| <= 2.8`, `c <= 3.0`, `|tot| >= 0.65·max`): `D=0.6851 G=0.4653 V=0.9292 T=0.7458`
  - Tight `r >= 0` (`w ∈ [0.12, 2.0]`, `|d| <= 2.5`, `c <= 2.5`): `D=0.6180 G=0.3612 V=0.7209 T=0.3883`
- **Accuracy vs unchanged Day 2 `ScalarGreeks.calculate` (`verify-results.txt`):** Zero failures (`bad=[0,0,0,0]`) and `bitDiffs=0` vs `MatchedFloat32Scalar` across `math-100003` (`maxFrac=[0.2054,0.1295,0.2489,0.1197]`), `math-1M` (`[0.2329,0.1628,0.3341,0.1301]`), `engine-100003` (`[0.1946,0.1458,0.2533,0.1233]`), `engine-1M` (`[0.2355,0.1726,0.3373,0.1761]`), `engine-10M` (`1/10` sampled + edge: `[0.2371,0.1922,0.3422,0.1463]`), and `8,192` adversarial boundary corners (`[0.0361,0.2034,0.4293,0.0685]`).
- **Isolated Maven test suite:** **104/104 passed** (0 failures, 0 errors, 0 skipped) in `15.157 s`, covering `GreekBlocksTest` (6), `GreekRecoveryTest` (3), `GreekTailRegressionTest` (1), `ScalarGreeksTest` (16), `VectorGreeksKernelTest` (6), `VectorGreeksTest` (7), `VectorNormalTest` (7), `ScalarMonteCarloPricerTest` (6), `VectorMathEngineTest` (17), `VectorMonteCarloPricerTest` (16), and `VectorOperationsTest` (19).

---

## 5. Evidence Manifests, Backups, & Reproducibility

### Manifest Digests (Local Evidence, Excluded from Git)

| Evidence Directory | Entries | Status | Manifest SHA-256 |
|---|---:|---|---|
| `week3-stage7` | 738 | INTACT | `b04c1f3d8150bbfb2c3c3f48a962670126e2770f37c61baf7cabba414e22bc2b` |
| `week3-stage7-antigravity` | 238 | INTACT | `5c7ef7659092bc93ee92f05b9644323a2754e9a5d685a68de63711bacbee2651` |
| `week3-stage7-antigravity-r2` | 406 | INTACT | `2d09763835921e0d0cd7d683d536ff2f36ad8a6c84777686dffbc313e9bc8cca` |
| `week3-stage7-milestone-4x` (AI) | 436 | INTACT | `e99da664c147f4b837c138b6aa052f309607a3fc946a3d21f58bf34f414b629e` |
| `week3-stage7-manual-4x` (Manual) | 363 | INTACT | `12c980107be869120aad804cb928c4bd783a5780a83e312fcd8a366b2b6fcb6f` |

Checksum-verified writable backups (not immutable snapshots) are stored at `D:\panamatrix-backups-w3-milestone-4x-20261229\` (`436/436` and `363/363` verified). Protected tags remain unchanged:
- `v3-first-demo-pass` → `2ed467f7c7b788514f29df76940612b155724ddc`
- `v3-8gb-lowmem-pass` → `6299c62c5b192e48ccb6312181d15666b71ce8b2`

### Local Reproducibility Kit (Stored Outside Git)

Following the Week 2 local benchmark workspace separation, the 18-file minimal text-only reproducibility kit is **not tracked in Git**. It is preserved separately outside the repository at:

`D:\panamatrix-week3-local-benchmark\math-simd-milestone-4x\`

It contains no compiled `.class` files, JARs, JFR recordings, or large raw logs, and is available for independent reproduction by Member 3 or reviewers:
- **Harness & baseline sources:** `GreekJmh.java`, `MatchedFloat32Scalar.java`, `Workload.java`, `JfrEvidence.java`
- **Protocol & gate scripts:** `gate.py`, `week2_checks.py`, `inline_proof.py`, `run_milestone.py`, `JVM-FLAGS.json`, `inputs.sha256`
- **Proof & verification:** `audit_milestone.py`, `audit_report.txt`, `VerifyMilestone.java`, `verify-results.txt`
- **Compact summaries & fingerprints:** `ai-campaign-summary.json`, `manual-campaign-summary.json`, `SHA256SUMS-sources-and-evidence.txt`, `README.md`

### Reproduction Summary

1. Supply OpenJDK 25 (`JAVA_HOME`), Python 3.10+ with `psutil`, and external JMH 1.37 JARs (`BENCH_JARS`: `jmh-core-1.37.jar`, `jmh-generator-annprocess-1.37.jar`, `jopt-simple-5.0.4.jar`, `commons-math3-3.6.1.jar`).
2. Compile `src/main/java/com/panamamatrix/**/*.java` plus `Workload.java`, `MatchedFloat32Scalar.java`, `GreekJmh.java`, and `JfrEvidence.java` from the local kit into `$env:BENCH_CLASSES` with `--add-modules jdk.incubator.vector -proc:full` (verified to reproduce `24/24` `.class` files, `BenchmarkList`, and `CompilerHints` byte-for-byte against the frozen candidate).
3. Set `PANAMAMATRIX_ROOT` to the repository root, then run `python <kit>\audit_milestone.py` and `VerifyMilestone` to re-verify exact-FMA error bounds, Day 2 accuracy, bit parity, and boundary corners.
4. Confirm AC power, zero competing JVMs, unrestricted logical CPUs `[0..11]`, and free RAM `>= 1,536 MB` (`100M`) / `>= 768 MB` (smaller sizes), then run:
   - `python <kit>\run_milestone.py probe <new_out_dir>`
   - `python <kit>\run_milestone.py finish <new_out_dir>`
5. Verify all 20 pairs report `BOTH_ELIG=True`, `parity=True`, bit-exact output hashes listed above, and `>= 4.0×` speedup.

### Evidence Limitations

- Full raw JFR recordings, `compilation.xml`, `jit.log`, and `gc.log` (~3.2 GB across both 40-arm campaigns) are retained locally outside Git and in the writable backups at `D:\panamatrix-backups-w3-milestone-4x-20261229\`.
- Only the **mathematical SIMD kernel** is covered by this intermediate `≥ 4×` milestone. Complete batch-engine qualification (`≥ 4×`), the final `6×–8×` mathematical SIMD target, and the 160-digit global whole-engine proof remain open.
- Earlier historical manifests (`week3-stage2/3/4`) reflect live source files (`VectorGreeksKernel.java`, `GreekBlocks.java`, `VectorGreeks.java`) that evolved legitimately in later stages; all stored evidence files remain intact.
