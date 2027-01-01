# Week 3 — C34 Supplementary P-Core Qualification & Memory-Layout Investigation

**Developer:** Thilak (Member 1 — Java Vector API & Quantitative Engine)  
**Branch:** `Member-B-Thilak` (base committed HEAD: `beb204a85a6b9b75e9dfc9d79b945536db86feb3`)  
**Candidate Tested:** Published `C34` (unchanged across all 10 production `.java` files)  
**Date:** January 1, 2027 (IST)  
**Status:** Supplementary P-core-only (`0xFF`, CPUs `[0..7]`) qualification: Math **PASS (`20/20`)**, Engine **FAIL (`18/20`)**. Memory-layout investigation complete (`116` fresh JVMs). **Decision: retain `C34` unchanged and close supplementary P-core optimization.**  
**Original Baseline Validity:** The original unrestricted `C34` qualification (`2026-12-31`, CPUs `[0..11]`, `40/40 PASS`) remains valid and unchanged; see [WEEK3-C34-QUALIFICATION-AND-HANDOFF.md](WEEK3-C34-QUALIFICATION-AND-HANDOFF.md).

---

## 1. P-Core Qualification Configuration & Integrity

- **Hardware topology (Intel Core i5-12450HX, verified via `GetLogicalProcessorInformationEx`):**
  - 4 P-cores (`EfficiencyClass=1`, SMT 2-way): logical CPUs `[0..7]`, affinity mask **`0xFF`**
  - 4 E-cores (`EfficiencyClass=0`, no SMT): logical CPUs `[8..11]`, mask `0xF00`
- **Kit:** `C:\panamatrix-week3-c34-pcore\` (`FROZEN_CHECK: total=75 bad=0`).
- **Source parity:** All 10 production `.java` files match bit-for-bit against the repository (`VectorGreeks.java`, `VectorGreeksFloat8.java`, `VectorGreeksKernel.java`, `GreekRecovery.java`, `ScalarGreeks.java`, `GreekPrecision.java`, `GreeksResult.java`, `GreekBlocks.java`, `GreekFastPath.java`, `VectorNormal.java`).
- **Runtime & pinning (80 completed JVM arms across both campaigns):**
  - `aff_ok=40/40`, `prio_ok=40/40`, `aff_mismatches=0`, `prio_mismatches=0`, `proof_ok=40/40`, `val_ok=40/40`, `parity=20/20`, `meas_gc_count=0`, `meas_gc_ms=0`.
  - Fixed `256 MiB` G1 heap, Microsoft OpenJDK `25.0.5.1+2-LTS`, JMH `1.37`, identical workload, tolerances, warmup/measurement protocol, and acceptance thresholds as unrestricted `C34`.
- **Aborted launch artifact (not counted):** `02-phaseB-math-qual-pcore-20270101-211455` (`4/4 ok, bad=0`, manifest SHA-256 `d7665a0b7caa675bb7763eda0e7bbe0eae16370e43f78045449de39805b5489e`) exited immediately because the output directory was non-empty (`run_qual.py:286`).

---

## 2. Qualification Results — P-Core `[0..7]` vs Unrestricted `[0..11]`

### 2.1 Mathematical SIMD (`02-phaseB-math-qual-pcore-20270101-212305`) — **PASS (`20/20`)**

| Workload | Unrestricted `[min, med, max]` | P-Core `[min, med, max]` | Median Δ | Status |
|---:|---|---|---:|---|
| `100,003` | `[6.3667, 6.5335, 7.0983]` | **`[6.3892, 6.7337, 7.0685]`** | `+3.06%` | **PASS (5/5)** |
| `1,000,000` | `[6.0573, 6.6631, 6.9715]` | **`[6.5854, 6.7516, 7.0817]`** | `+1.33%` | **PASS (5/5)** |
| `10,000,000` | `[6.5475, 6.6894, 6.9263]` | **`[6.2212, 6.6361, 7.1089]`** | `-0.80%` | **PASS (5/5)** |
| `100,000,000` | `[6.0579, 6.5996, 7.0029]` | **`[6.6560, 6.8547, 6.8994]`** | `+3.86%` | **PASS (5/5)** |

- Results manifest: `362/362 ok, bad=0`, SHA-256 `91f3a55a9db8644ed53359e647caa52b627723290f3b2a2df3dfd7db0f223a09`.

### 2.2 Complete Batch Greeks Engine (`03-phaseB-eng-qual-pcore-20270101-220140`) — **FAIL (`18/20`)**

| Workload | Unrestricted `[min, med, max]` | P-Core `[min, med, max]` | Median Δ | Status |
|---:|---|---|---:|---|
| `100,003` | `[4.0942, 4.8784, 4.9445]` | **`[4.5344, 4.7419, 5.0857]`** | `-2.80%` | **PASS (5/5)** |
| `1,000,000` | `[4.4405, 4.5237, 4.6261]` | `[3.8278, 4.5427, 4.7062]` | `+0.42%` | **FAIL (4/5)** |
| `10,000,000` | `[4.2387, 4.5781, 4.7348]` | `[3.8745, 4.4930, 4.6697]` | `-1.86%` | **FAIL (4/5)** |
| `100,000,000` | `[4.3979, 4.4743, 4.6012]` | **`[4.4857, 4.6804, 4.8199]`** | `+4.61%` | **PASS (5/5)** |

- Results manifest: `362/362 ok, bad=0`, SHA-256 `7a7d71ab68a8b5d17e831a7aab45dd8d532193b106afe12b27b5c7e437194d89`.

---

## 3. Diagnostic Findings for the Two Failed Engine Pairs

Both failed pairs are preserved unchanged. In both cases, `scalarBatch` ran normally and only `vectorBatch` slowed down.

| Workload | Pair | Order | Scalar (ms) | Vector (ms) | Speedup | Vector `meas_cv` | Vector `warm_cv_last5` | Failure Mode |
|---:|---:|---|---:|---:|---:|---:|---:|---|
| `1,000,000` | 2 | `vectorBatch→scalarBatch` | `40.0558` | `10.4645` | `3.827769×` | **`19.24%`** | `1.69%` | Transient measurement spikes |
| `10,000,000` | 3 | `scalarBatch→vectorBatch` | `397.7271` | `102.6525` | `3.874498×` | `1.12%` | `1.45%` | Persistent `prepareMaskedCoreZ` slowdown |

1. **`n = 1,000,000`, pair 2 — Transient contention/jitter:**
   - Warmups were `8.98–9.68 ms`; measurement iterations 4 and 9 ran at `8.978 ms` and `9.086 ms`, while iterations 2, 6, 7, and 8 spiked to `15.256, 13.088, 13.712, 13.470 ms`.
   - Host CPU rose from `0.0%` before to `22.9%` after. JFR shares remained normal (`prepareMaskedCoreZ`: `27.3%`).
   - Because no eligibility gate rejects high `meas_cv`, this arm remained `eligible=true`.

2. **`n = 10,000,000`, pair 3 — Persistent slowdown isolated to `prepareMaskedCoreZ`:**
   - Slow from Warmup 1 (`101.67 ms`) through Measurement 10 (`100.21–104.24 ms`, median `102.65 ms`, CV `1.12%`) vs `86.57–93.20 ms` on the other four 10M pairs.
   - **Not a JIT/deopt/GC difference:** `compilation.xml` and `jit.log` match all passing 10M arms identically (`prepareMaskedCoreZ` `compile_id=3212`, `nmsize=3408`, `inline_ok=1666`, `inline_fail=1`, `entry mod 64 == 32`, `panama_deopts=50`, `gc_pauses_total=14`, `meas_gc_count=0`).
   - **JFR vector-phase share (`prepareMaskedCoreZ`):** jumped from **`23.0%–27.9%` (`514–646` samples)** on `p1, p2, p4, p5` to **`34.1%` (`812` samples)** on `p3`, consistently across all three thirds of the run (`35.9% / 30.7% / 35.6%`), while `finishMasked`, `validateAndPreload`, `millsOne`, `expHornerOne`, `GreekRecovery.calculateInto`, and `compensated` stayed flat.
   - Unrestricted `10M p5` (`89.82 ms`) showed the same phenomenon to a milder degree (`28.5%` vs `23.9%–24.8%` on `p1, p2, p4`), confirming P-core pinning alone does not eliminate run-to-run `prepareMaskedCoreZ` variance.

---

## 4. Controlled Memory-Layout Investigation (`116` Fresh JVMs)

All experiments were performed in an isolated workspace outside the repository (`scratch/c34-memdiag`), preserving identical active tile size (`8192`), math, validation, fallback, `256 MiB` G1 heap, and output consumption.

### 4.1 Confirmed JVM & Array Geometry
- JDK 25 flags (`-Xms256m -Xmx256m -XX:+UseG1GC`): `G1HeapRegionSize=1048576` (`1 MiB`), `ObjectAlignmentInBytes=8`, `UseCompressedOops=true`, `UseCompactObjectHeaders=false` (`float[]` header = `16 B`), `UseAVX=2`, `MaxVectorSize=32`, `UseTLAB=true`, `ResizeTLAB=true`.
- **`BASE` (`PRELOAD_CAP = 8192`):** `8192 × 4 + 16 = 32,784 B` (`mod 4096 = 16`, `mod 64 = 16`). Back-to-back allocation places `ps, pk, pr, pv, pt, pdiff` at relative offsets `(0, 16, 32, 48, 0, 16) mod 64`, splitting 3 of 6 columns across 64-byte cache-line boundaries every 2nd 8-float AVX2 load.
- **`PAD16` (`+16` floats):** `32,848 B` (`mod 4096 = 80`, `mod 64 = 16`) — does not fix `mod 64` drift.
- **`PAD12` (`+12` floats):** `32,832 B = 513 × 64 B` (`mod 4096 = 64`, `mod 64 = 0`) — uniform relative 64 B alignment (`+288 B/thread`).
- **`PAD44` (`+44` floats):** `32,960 B = 515 × 64 B` (`mod 4096 = 192`, `mod 64 = 0`) — uniform relative 64 B alignment + 3-line stagger.

### 4.2 Stage 1 — 4-Candidate Screen (`56` Fresh JVMs, Balanced Orders)
Host throttling affected `eng10m_pcore` blocks `b5–b6` (`134–152 ms` across all candidates) and `eng10m_unres` blocks `b1–b2` (`392–438 ms` across all candidates). Clean-block diagnostic view (all raw rows preserved):
- `eng10m_pcore` (`b1–b4`): `BASE` med `94.54 ms` (`SD=5.98`), `PAD16` `91.52 ms` (spike `123.57 ms`, `SD=16.66`), `PAD12` `89.22 ms` (`-5.62%`, `SD=1.15`, `4/4` wins), `PAD44` `90.16 ms` (`-4.63%`, `4/4` wins).
- `eng10m_unres` (`b3–b4`): `BASE` `90.77 ms`, `PAD16` `92.15 ms` (`+1.52%`), `PAD12` `92.20 ms` (`+1.58%`), `PAD44` `100.89 ms` (`+11.15%`, `prep=30.1%`).
- `eng1m_pcore` (`b1–b4`): `BASE` `9.13 ms`, `PAD16` `9.09 ms` (`-0.45%`), `PAD12` `9.30 ms` (`+1.83%`), `PAD44` `9.72 ms` (`+6.40%`).
- **`PAD16` rejected:** worst spike (`123.57 ms`), does not eliminate `mod 64` drift.
- **`PAD44` rejected:** `+11.15%` worse on clean unrestricted `10M` and `+6.40%` worse on `1M` P-core.

### 4.3 Stage 2 — `BASE` vs `PAD12` Head-to-Head (`36` Fresh JVMs, Zero Dropped Runs)

| Config | `BASE` `[min, med, max]` (SD) | `PAD12` `[min, med, max]` (SD) | Raw Med Δ | Paired Wins | Paired Med Δ | `prepZ` JFR Med |
|---|---|---|---:|---:|---:|---|
| `eng10m_pcore` (6 pairs) | `[90.24, 92.41, 100.12]` (`3.71`) | `[87.81, 92.39, 94.54]` (`2.95`) | `-0.02%` | `5/6` | `-2.25 ms` | `24.8%` → `22.4%` |
| `eng10m_unres` (6 pairs) | `[88.33, 92.14, 116.61]` (`10.67`) | `[88.62, 90.51, 92.40]` (`1.39`) | `-1.77%` | `4/6` | `-0.93 ms` | `24.2%` → `22.7%` |
| `eng1m_pcore` (6 pairs) | `[8.59, 8.97, 9.93]` (`0.53`) | `[8.33, 8.64, 9.00]` (`0.24`) | `-3.59%` | `5/6` | `-0.27 ms` | — |

- Exact one-sided sign test: **`14/18` (`p = 0.0154`)** in Stage 2; **`20/28` (`p = 0.0179`)** combined with clean Stage 1 blocks.
- `BASE` hit `prep >= 30%` three times across S1+S2 (up to **`40.2%` / `116.61 ms`** on S2 `eng10m_unres p4`); `PAD12` stayed `<= 28.5%` across all 18 clean `10M` runs in S1+S2.

### 4.4 Stage 3 — Regression Checks (`24` Fresh JVMs) & Correctness

| Config | `BASE` `[min, med, max]` (SD) | `PAD12` `[min, med, max]` (SD) | Raw Med Δ | Wins |
|---|---|---|---:|---:|
| `eng100k_pcore` (4 pairs) | `[0.816, 0.866, 0.917]` (`0.04`) | `[0.839, 1.000, 1.224]` (`0.20`) | `+15.41%` | `2/4` |
| `eng100m_pcore` (4 pairs) | `[870.558, 876.623, 1217.823]` (`171.69`) | `[861.214, 872.806, 931.886]` (`31.98`) | `-0.44%` | `3/4` |
| `math10m_pcore` (4 pairs, control) | `[41.490, 42.842, 45.818]` (`1.86`) | `[41.264, 42.635, 44.411]` (`1.44`) | `-0.48%` | `2/4` |

- Parity, SIMD coverage, and GC across all `116` diagnostic JVMs: `100%` identical hashes (`100k: 98,790 / 8e756835ab1ff280`, `1M: 987,943 / 8a9a479fe6bee9c9`, `10M: 9,879,369 / c6b81c3ecbe38c27`, `100M: 98,793,857 / de5adbaed59e29fa`, `math 10M: 10,000,000 / 08d4a9cf00000000`), `gc_c=0`.
- `PAD12` passed standalone `VerifyKit` (`VERIFY_KIT_PASS`, `bitDiffs=0`, `bad=[0,0,0,0]`, steady-state `alloc=0.000 MB/1M`). The 114-test Maven suite was not re-run because `PAD12` is not being promoted.
- **Why `PAD12` is NOT promoted:** raw `eng10m_pcore` median was essentially tied (`-0.02%`), host bursts confounded Stage 3 (`eng100k_pcore p3–p4`, `eng100m_pcore p3`) and `math10m_pcore` (`±5%` on code that never touches `ps..pdiff`), and `PAD12` still exhibited a steady `931.89 ms` arm at `100M p2`.

---

## 5. Confirmed Evidence vs Unproven Hypotheses

| Statement | Classification |
|---|---|
| P-core pinning (`0xFF`, `[0..7]`) succeeded on `80/80` arms (`0` mismatches); Math `20/20 PASS`, Engine `18/20 FAIL` | **Confirmed** |
| Both failed engine pairs were `vectorBatch` slowdowns (`1M p2`: transient spikes, CV `19.24%`; `10M p3`: steady `prepareMaskedCoreZ` `34.1%` vs `23.0%–27.9%`) | **Confirmed** |
| `PRELOAD_CAP = 8192` produces `32,784 B` arrays (`mod 64 = 16`); `PAD16` fails to remove drift; `PAD44` regresses clean unrestricted `10M` and `1M` P-core | **Confirmed** |
| `PAD12` (`32,832 B = 513 × 64 B`) won `14/18` Stage 2 pairs (`p = 0.0154`) and `20/28` combined clean S1+S2 pairs (`p = 0.0179`), without clearing the median bar cleanly | **Confirmed observation** |
| Host background/power throttling confounded S1 (`b5–b6`, unres `b1–b2`), S3 (`100k p3–p4`, `100M p3`), and `math10m` (`±5%`) | **Confirmed** |
| Hardware root cause is specifically L1D 4K aliasing / cache-line splits (`LD_BLOCKS_PARTIAL.ADDRESS_ALIAS`) | **Hypothesis (unproven — non-elevated session; WPR architectural PMCs not collected)** |

---

## 6. Evidence Backup & Final Decision

- **Checksum-verified P-core backup:** `C:\panamatrix-backups-w3-c34-pcore-20270101\` (`891` files, `4,058,576,789` bytes / `3.78 GiB`, manifest `SHA256SUMS-backup.txt` SHA-256 `354598489f4f78bc307009b2681943c73435df2bb37967de082f07cc0dce4c09`). *Limitation: local copy on `C:`, not an off-device backup (`D:` had `1.69 GiB` free).*
- **Protected unrestricted C34 evidence & backup** (`2026-12-31`) remain unchanged.
- **Final decision:** **Retain published `C34` (`beb204a85a6b9b75e9dfc9d79b945536db86feb3`) unchanged and close supplementary P-core optimization.** Original unrestricted `C34` qualification (`40/40 PASS`) remains valid. `PAD12` remains documented as an unpromoted candidate should a quiet-host A/B confirmation ever be desired later.
