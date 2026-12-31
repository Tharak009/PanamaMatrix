# Week 3 — Qualified C34 Greeks Engine Report, Verification & Team Handoff

**Developer:** Thilak (Member 1 — Java Vector API & Quantitative Engine)  
**Branch:** `Member-B-Thilak` (base committed HEAD: `912f5968b0f164a2696a56a8a0508a3a336c6dd8`, C32)  
**Qualified Candidate:** `C34` (`c34_fz`) — **FIRST fully qualified Week 3 performance demonstration**  
**Date:** December 31, 2026 (IST)  
**Status:** Developer-side formal manual qualification **PASS** (both Mathematical SIMD ≥6× and Complete Batch Greeks Engine ≥4× across all four sizes, 40/40 passing pairs, 80/80 eligible JVM arms). Official independent benchmarking, integration, and acceptance remain Member 3's responsibility.

---

## 1. Performance Scope Distinction

Three distinct layers are tracked separately to prevent mislabeling:

1. **Mathematical SIMD (`scalarMath` vs `vectorMath`):** Screened regular-domain Float8 transcendental & Greek arithmetic kernel (`calculateFastChunk` / `MatchedFloat32Scalar`, 40 × 500 ms warmup, 10 × 500 ms measurement).
2. **Complete Batch Greeks Engine (`scalarBatch` vs `vectorBatch`):** End-to-end `VectorGreeks.calculateBatch` vs strict fair `FairScalarBatch` including validation, preload/narrowing, Float8 SIMD, dirty-group fallback, `DoubleVector` `K4` compaction, recovery (`GreekRecovery` / `ScalarGreeks`), cancellation handling, and scalar tails (20 × 500 ms warmup, 10 × 500 ms measurement).
3. **Integrated Off-Heap Pipeline:** Member 2's 48-byte `MemorySegment`/ring ingestion + Member 3's bridge/CLI/benchmarks. **Not measured by this report.** Member 3's preliminary integration on `Member-A-Tharak` (`285b1f1`) used **C32** (`912f596`) and `Member-C-Yash` (`3e8af4e`), not C34.

---

## 2. Executive Summary — C33-R3 vs Qualified C34

Both formal C34 campaigns were executed manually by Thilak on December 31, 2026 using the **same frozen kit** (`C:\panamatrix-week3-c34\c34-manual-qualification`, `73/73` verified, `frozen.sha256` = `7ae91461425bb8967bbe9ce607b7f8c67ddc332bfe470de49c34569b691f138e`) under Microsoft OpenJDK `25.0.5.1+2-LTS`, JMH `1.37`, `AverageTime` (`ms/op`), 1 worker, fresh external JVM per arm, `256 MiB` G1 heap, unrestricted affinity `[0..11]`, normal priority `32`, AC power, and the existing `Balanced` power plan.

### Mathematical SIMD (Mandatory ≥6.0× per eligible pair)

| Workload | C33-R3 `[min, med, max]` | C34 `[min, med, max]` | Median Δ | C34 Status |
|---:|---|---|---:|---|
| `100,003` | `[6.1498, 6.6581, 6.9843]` | **`[6.3667, 6.5335, 7.0983]`** | `-1.87%` | **PASS (5/5)** |
| `1,000,000` | `[6.3560, 6.8472, 6.8682]` | **`[6.0573, 6.6631, 6.9715]`** | `-2.69%` | **PASS (5/5)** |
| `10,000,000` | `[6.0429, 6.2929, 7.1872]` | **`[6.5475, 6.6894, 6.9263]`** | `+6.30%` | **PASS (5/5)** |
| `100,000,000` | `[6.5946, 6.7537, 7.0461]` | **`[6.0579, 6.5996, 7.0029]`** | `-2.28%` | **PASS (5/5)** |

- **Overall:** **PASS** — `20/20` eligible passing pairs, `40/40` eligible arms, `20/20` output parity, `0` measured GC (`0.0 ms`), active-kernel share `0.9935–1.0000`, `aff_ok=40/40`, `prio_ok=40/40`, `proof_ok=40/40`.

### Complete Batch Greeks Engine (Mandatory ≥4.0× per eligible pair)

| Workload | C33-R3 `[min, med, max]` (status) | C34 `[min, med, max]` | Median Δ | C34 Status |
|---:|---|---|---:|---|
| `100,003` | `[4.2362, 4.3993, 4.6922]` (PASS) | **`[4.0942, 4.8784, 4.9445]`** | **`+10.89%`** | **PASS (5/5)** |
| `1,000,000` | `[3.9561, 4.3349, 4.3829]` (FAIL) | **`[4.4405, 4.5237, 4.6261]`** | **`+4.36%`** | **PASS (5/5)** |
| `10,000,000` | `[3.9056, 4.1491, 4.2455]` (FAIL) | **`[4.2387, 4.5781, 4.7348]`** | **`+10.34%`** | **PASS (5/5)** |
| `100,000,000` | `[3.9387, 4.1756, 4.2948]` (FAIL) | **`[4.3979, 4.4743, 4.6012]`** | **`+7.16%`** | **PASS (5/5)** |

- **Overall:** **PASS** — `20/20` eligible passing pairs, `40/40` eligible arms, `20/20` output parity, `0` measured GC (`0.0 ms`), active-kernel share `0.9957–1.0000`, `aff_ok=40/40`, `prio_ok=40/40`, `proof_ok=40/40`.
- Every `100M` invocation genuinely evaluates `100,000,000` independent options and produces all `400,000,000` Greek outputs (`Delta`, `Gamma`, `Vega/point`, `Theta/day`).

---

## 3. Root-Cause Profile & C34 Optimization Summary

Pooling all 20 full-speed `C33-R3` `vectorBatch` JFR profiles (`35,093` samples) showed Float8 transcendental math (`expHornerOne` + `millsOne`) was only `10.75%` of total engine time, while non-math work dominated ~84%:
- `prepareMaskedCore`: `29.84%` (3 `vdivps`/group + `cmin` on `96.16%` of groups)
- `finishMasked`: `17.15%` (11 loads, `vdivps`, `F2D×8`, stores, cancellation check)
- `validateAndPreload`: `17.13%` (`320 KB` double read → `224 KB` float write across 7 arrays)
- `GreekRecovery`: `~12.5–13.7%` (`compensated` `4.22%`, `FdLibm$Log1p` `1.54%`)
- `VectorGreeksKernel` (`K4`): `~5.70%` (`c34_k4v` rejected after `SameJvmAB` showed only `-1.22%` vs `-29.81%`)

### Exact C34 (`c34_fz`) Changes vs C32 (`912f5968`)
(Includes preserved C33-final improvements plus C34 changes:)

1. **`VectorGreeks.java`** (`d599afbb9289db6ba2d25c7a8839cd539fbc9dcfe5056ba4e31eb342aa24c1b9`)
   - 4-wide streaming `validateAndPreload` with embedded `sc.ksc` (drops `ThreadLocal.get()`).
   - Fuses `double (S - K) / (S + K)` directly into `sc.pdiff`, eliminating `sc.psum` (`32 KB` L2 traffic per 8,192-row tile).
2. **`VectorGreeksFloat8.java`** (`fddef2dd55276457ce88f2f618dcf485b9061789b3de89042ad47727f47b69d4`)
   - Branch-free per-lane cancellation check + single `reduceLanes(OR)`.
   - Zero-`vdivps` exact cancellation numerator `cminW` using globally dominating constant `C_EC3 = 7.720232e-7f` (`totAbs * w >= maxT * cminW`), eliminating 1 `vdivps` and 9 vector ops on `96.16%` of groups.
   - `prepareMaskedCoreZ` / `prepareDirtyGroupsZ` consume precomputed `z`, eliminating `sum` load, `sum * 0.25`, and `diff / sum` `vdivps`.
   - `finishMasked` reuses `sv` in `sv * root`, reorders `sv * 0.5 * sv * gv` to overlap with `vdivps`, and hoists `thresh = maxT.mul(cminW)`. `finishAll` remains bit-for-bit identical for `math` parity.
3. **`GreekRecovery.java`** (`1cc8dc866df1ad89553cde19c6f27dfbb1b342533e0a9e453d603f49069581df`)
   - `FastTwoSum` in `compensated()` (exact on `a ∈ [0, 1)`, retains all 24 double-double terms, removes inner branch).
   - `fastLog1p(x)` extended across `|x| <= 0.5` (deg-4 for `<= 1e-4`, deg-13 for `<= 0.125`, deg-31 for `<= 0.5`; max rel error `4.564e-16`, `<= 3 ulp`; avoids software `FdLibm$Log1p`).
4. **`VectorGreeksKernel.java`** (`912b542c5110be67261d08823cb48acd8651c227c17cba3d89de265d3473a9c8`)
   - Compact 64-bit IEEE-754 bit-OR `screen()` (unchanged from C33-final).

*Unchanged files:* `ScalarGreeks.java`, `GreekPrecision.java`, `GreeksResult.java`, `GreekBlocks.java`, `GreekFastPath.java`, `VectorNormal.java`, and `pom.xml`.

---

## 4. Complete Qualified Results — All 40 Pairs

### 4.1 Mathematical SIMD (`02-phaseB-math-qual-20261231-195453`)

| Workload | Pair | Order | Scalar (ms) | Vector (ms) | Speedup | Parity | Eligible | Pass |
|---:|---:|---|---:|---:|---:|---|---|---|
| `100,003` | 1 | S→V | 2.7692 | 0.4313 | `6.4203×` | True | True | True |
| `100,003` | 2 | V→S | 2.7644 | 0.4101 | `6.7412×` | True | True | True |
| `100,003` | 3 | S→V | 2.7651 | 0.4343 | `6.3667×` | True | True | True |
| `100,003` | 4 | V→S | 2.7701 | 0.3903 | `7.0983×` | True | True | True |
| `100,003` | 5 | S→V | 2.7730 | 0.4244 | `6.5335×` | True | True | True |
| `1,000,000` | 1 | S→V | 28.4142 | 4.0815 | `6.9617×` | True | True | True |
| `1,000,000` | 2 | V→S | 28.2974 | 4.2469 | `6.6631×` | True | True | True |
| `1,000,000` | 3 | S→V | 28.2558 | 4.3222 | `6.5373×` | True | True | True |
| `1,000,000` | 4 | V→S | 28.2403 | 4.6622 | `6.0573×` | True | True | True |
| `1,000,000` | 5 | S→V | 28.2381 | 4.0505 | `6.9715×` | True | True | True |
| `10,000,000` | 1 | S→V | 281.5459 | 43.0004 | `6.5475×` | True | True | True |
| `10,000,000` | 2 | V→S | 283.0431 | 41.4905 | `6.8219×` | True | True | True |
| `10,000,000` | 3 | S→V | 283.4288 | 42.3697 | `6.6894×` | True | True | True |
| `10,000,000` | 4 | V→S | 282.4821 | 40.7839 | `6.9263×` | True | True | True |
| `10,000,000` | 5 | S→V | 285.5198 | 42.9307 | `6.6507×` | True | True | True |
| `100,000,000` | 1 | S→V | 2826.8729 | 428.3403 | `6.5996×` | True | True | True |
| `100,000,000` | 2 | V→S | 2834.2488 | 467.8633 | `6.0579×` | True | True | True |
| `100,000,000` | 3 | S→V | 2839.5867 | 408.1004 | `6.9581×` | True | True | True |
| `100,000,000` | 4 | V→S | 2828.4057 | 433.6481 | `6.5224×` | True | True | True |
| `100,000,000` | 5 | S→V | 2827.8325 | 403.8068 | `7.0029×` | True | True | True |

### 4.2 Complete Batch Greeks Engine (`03-phaseB-eng-qual-20261231-203449`)

| Workload | Pair | Order | Scalar (ms) | Vector (ms) | Speedup | Parity | Eligible | Pass |
|---:|---:|---|---:|---:|---:|---|---|---|
| `100,003` | 1 | S→V | 4.0235 | 0.8192 | `4.9116×` | True | True | True |
| `100,003` | 2 | V→S | 4.0197 | 0.9818 | `4.0942×` | True | True | True |
| `100,003` | 3 | S→V | 4.0194 | 0.8239 | `4.8784×` | True | True | True |
| `100,003` | 4 | V→S | 3.9904 | 0.8282 | `4.8182×` | True | True | True |
| `100,003` | 5 | S→V | 3.9983 | 0.8086 | `4.9445×` | True | True | True |
| `1,000,000` | 1 | S→V | 40.2628 | 8.7034 | `4.6261×` | True | True | True |
| `1,000,000` | 2 | V→S | 40.2445 | 9.0630 | `4.4405×` | True | True | True |
| `1,000,000` | 3 | S→V | 40.0441 | 8.8521 | `4.5237×` | True | True | True |
| `1,000,000` | 4 | V→S | 40.1701 | 8.9915 | `4.4676×` | True | True | True |
| `1,000,000` | 5 | S→V | 40.3227 | 8.8117 | `4.5761×` | True | True | True |
| `10,000,000` | 1 | S→V | 398.0664 | 85.6409 | `4.6481×` | True | True | True |
| `10,000,000` | 2 | V→S | 398.2418 | 86.9888 | `4.5781×` | True | True | True |
| `10,000,000` | 3 | S→V | 398.2770 | 93.9631 | `4.2387×` | True | True | True |
| `10,000,000` | 4 | V→S | 399.4841 | 84.3720 | `4.7348×` | True | True | True |
| `10,000,000` | 5 | S→V | 400.7026 | 89.8231 | `4.4610×` | True | True | True |
| `100,000,000` | 1 | S→V | 4017.9160 | 906.4298 | `4.4327×` | True | True | True |
| `100,000,000` | 2 | V→S | 4031.0452 | 916.5894 | `4.3979×` | True | True | True |
| `100,000,000` | 3 | S→V | 4036.2479 | 902.0911 | `4.4743×` | True | True | True |
| `100,000,000` | 4 | V→S | 4001.1993 | 869.5962 | `4.6012×` | True | True | True |
| `100,000,000` | 5 | S→V | 4015.0687 | 880.2616 | `4.5612×` | True | True | True |

---

## 5. Allocation, Memory, Stability & Host Telemetry (80 Arms)

Reported `meas_alloc_bytes` values are **nonzero** and disclosed accurately (zero measured GC does **not** mean zero allocation):

| Campaign | Workload | Method | `meas_alloc_bytes` (min / med / max) |
|---|---:|---|---:|
| Math | `100,003` | `scalarMath` / `vectorMath` | `140,088 / 140,120 / 140,128` · `140,088 / 140,088 / 140,120` |
| Math | `1,000,000` | `scalarMath` / `vectorMath` | `140,088 / 140,120 / 140,120` · `140,232 / 140,232 / 140,264` |
| Math | `10,000,000` | `scalarMath` / `vectorMath` | `140,088 / 140,088 / 140,120` · `140,088 / 140,088 / 140,120` |
| Math | `100,000,000` | `scalarMath` / `vectorMath` | `140,088 / 140,088 / 140,120` · `140,088 / 140,088 / 140,120` |
| Engine | `100,003` | `scalarBatch` / `vectorBatch` | `526,032 / 529,496 / 532,928` · `1,729,448 / 2,027,720 / 2,073,240` |
| Engine | `1,000,000` | `scalarBatch` / `vectorBatch` | `140,088 / 140,088 / 140,120` · `140,088 / 140,120 / 140,120` |
| Engine | `10,000,000` | `scalarBatch` / `vectorBatch` | `140,088 / 140,088 / 140,120` · `140,088 / 140,120 / 140,120` |
| Engine | `100,000,000` | `scalarBatch` / `vectorBatch` | `5,687,768 / 5,687,800 / 5,687,800` · `5,687,768 / 5,687,800 / 5,687,800` |

- **Math memory & stability:** `gc_count=0`, `gc_ms=0.0`, `peak_ws=246.4–250.2 MB`, `peak_priv=400.6–401.9 MB`, `gc_peak_heap=155.0–156.0 MB`, `warm_cv_last5=0.30%–4.93%`, `drift=0.00%–3.12%`, `meas_cv=0.28%–5.76%`, `host_perf=55.5%–101.5%` (med `58.9%`).
- **Engine memory & stability:** `gc_count=0`, `gc_ms=0.0`, `peak_ws=293.6–305.2 MB`, `peak_priv=411.4–417.1 MB`, `gc_peak_heap=196.0–204.0 MB`, `warm_cv_last5=0.19%–4.20%`, `drift=0.04%–3.41%`, `meas_cv=0.36%–6.56%`, `host_perf=51.1%–148.6%` (med `58.7%`).
- Note: bounded 8,192-row tiling (`256 KiB` reusable output tile) keeps heap well under `256 MiB` even at `100M` (`400M` outputs). The `~5.42 MiB` measurement-window allocation at `100M` (identical between scalar and vector arms) reflects per-tile/recovery/tail object creation (e.g. `OptionParameters`/`GreeksResult` in tail/fallback paths and harness bookkeeping), not unbounded batch buffering.

---

## 6. Day 4 Numerical Verification Summary

- **Repository Maven Suite (exact C34 working tree):** **`114/114` PASS** (`0` failures, `0` errors, `0` skipped, `13.942 s`), including:
  - `107` existing Week 1–3 tests
  - `C33NumericalAuditTest` (`3` tests)
  - `Day4VerificationTest` (`4` tests): lengths `0, 1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 4096, 4097, 100000`, inactive sentinels, bit-for-bit repeatability, centered finite-difference cross-checks (Delta, Gamma, Vega/point, Theta/day), adjacent-rate cancellation, `fastLog1p([-0.5, 0.5])`, validation-before-mutation, aliasing, null, signed zero, and unrepresentable `ArithmeticException`.
- **Reused Validated C34 Numerical Proofs & Checks:**
  - `ProveC34.java`: `PROVE_C34=PASS` (`CMINW_AUDIT maxUnderRel=1.676e-7`, `FASTLOG1P_HALF_AUDIT maxRel=5.090e-16 / 3 ulp`, `FASTTWOSUM_PRECOND violations=0`).
  - `ProveC34Full.java`: `PROVE_C34_FULL=PASS` (`C_EC3=7.720232e-7 >= ec3 >= edMax(2.8)`, `cminW(C_EC3) viol=0 maxUnderRel=1.065e-7`, `pz` corner safety, `fastLog1p([-0.5, 0.5]) maxRel=4.564e-16 / 3 ulp`, `finishMasked` max `sv=5e10, 0.5*sv^2=1.25e21 << 3.4e38`).
  - `VerifyKit`: `VERIFY_KIT_PASS` (`math 100k/1M bitDiffs=0`, `engine 100k/1M bad=[0,0,0,0]`, `maxFrac <= 0.2416`, `simd=98,790 / 987,943`).
- **Tolerances preserved unchanged:** SIMD `(D: 2e-7/2e-6, G: 1e-10/1e-5, V: 1e-8/5e-6, T: 1e-9/1e-5)`, scalar `(1e-12/1e-11)`.

---

## 7. Day 5 Contract, Fixture Verification & Team Handoff

### 7.1 Cross-Branch Contracts & 24-Tick Fixture (Verified from Local Git Objects)
- **`4bdebd5`** (`Member-A-Tharak`, Tharak, 27 Dec 2026) — exists locally:
  - `docs/week3/WEEK3_DAY1_INTEGRATION_CONTRACT.md` (198 lines)
  - `src/test/resources/week3/deterministic-ticks-v1.csv` (**24 ticks, sequence IDs `1001..1024`**)
- **`08f235c`** (`Member-C-Yash`, Yash, 27 Dec 2026) — exists locally:
  - `docs/week3/OFFHEAP-INGESTION-CONTRACT.md` (119 lines)
- **Live remote heads (`git ls-remote --heads origin`, non-mutating):**
  - `Member-A-Tharak`: `bccd88c51129737d2757f4e8d475a8e4c35e685b` (newer than local tracking ref `25f3cee`; commit `285b1f1` not present in local object store)
  - `Member-C-Yash`: `3e8af4e86f68d31bea97a5a55f467033419ab789` (newer than local tracking ref `561fa1a`; not present in local object store)
  - `Member-B-Thilak`: `912f5968b0f164a2696a56a8a0508a3a336c6dd8`
- **48-Byte Layout Alignment:** `JAVA_LONG sequenceId` (`+0`), `JAVA_DOUBLE spot` (`+8`), `strike` (`+16`), `rate` (`+24`), `volatility` (`+32`), `timeToMaturityYears` (`+40`), 8-byte aligned, zero padding.
- **24-Tick Fixture Verification against C34 (`Verify24Ticks`):** **`VERIFY_24_TICKS rows=24 bad=0`** across slices `7, 8, 9, 15, 16, 17, 24` (`simd=0, 7, 7, 7, 13, 13, 18`), including exact expiry kink `1023` → `(NaN, NaN, 0.0, NaN)` and zero-vol `1024` → `(1.0, 0.0, 0.0, -0.013030540061653616)`.
- **Accounting & Failure Policy:** `submittedTicks == acceptedTicks + droppedTicks`, `acceptedTicks == processedTicks`; `calculateBatch` validates completely before writing any output, returns exact SIMD row count (excluding recovery & scalar tails), and throws `ArithmeticException` for unrepresentable failures (caller discards failed batch).

### 7.2 Handoff for C32 → C34 Reintegration
- **Note:** Member 3's reported integration at `285b1f1` used **C32 (`912f596`)**, NOT C34. **C34 team integration has NOT yet been executed or verified.**
- **Required reintegration checks for Tharak (Member 3) & Yash (Member 2):**
  1. Re-pin `Member-B-Thilak` after C34 commits are approved and pushed.
  2. Re-run `deterministic-ticks-v1.csv` through the full `OffHeapTickRing` → `VectorGreeks.calculateBatch` → CLI pipeline verifying exact 1:1 `sequenceId` order, `undefined` display for `NaN`, and exact `submitted == accepted + dropped`, `accepted == processed` counters.
  3. Confirm bounded-slice reads (`<= 8,192` ticks) and unchanged `Arena` ordered shutdown (`stopAccepting()` → drain/join workers → `Arena.close()`).
  4. Independently re-benchmark the integrated pipeline (off-heap ingestion + bridge + C34 Greeks) rather than substituting batch-engine numbers.

---

## 8. Evidence Locations, Integrity & Backups

| Artifact | Location | Entries / Status | SHA-256 |
|---|---|---|---|
| Frozen C34 kit | `C:\panamatrix-week3-c34\c34-manual-qualification\` | `73/73 ok, bad=0` | `7ae91461425bb8967bbe9ce607b7f8c67ddc332bfe470de49c34569b691f138e` |
| C34 Math PASS | `...\runs\02-phaseB-math-qual-20261231-195453\` | `366/366 ok, bad=0` | `119a0ede4c584bb0625253ee0b4c3e2176377f587b6c1218a7c35bd370e8f796` |
| C34 Engine PASS | `...\runs\03-phaseB-eng-qual-20261231-203449\` | `366/366 ok, bad=0` | `5f90394f70333f86fe383a5237dd51d2649e5fc887fd45c086325441e20cfd5f` |
| Interrupted (battery) | `...\runs\03-phaseB-eng-qual-20261231-194826\` | `25/25 ok, bad=0` | `72106387da7f06763a8d371fa04017eb06753740ea81b4b0dc12071d3d0f7e4b` |
| Local C34 backup | `C:\panamatrix-backups-w3-c34-qualified-20261231\` | `851 files, 3.86 GiB` | `93091002fa30c0332df5f4c329b23a559b4fef4b28fd26a936c26091226227e4` |
| Protected C33-R3 kit | `D:\panamatrix-week3-local-benchmark\c33-manual-qualification-r3\` | `73/73 ok, bad=0` | `1d5936b15988f66cb83124c4df35fd220490f3fc12b2f084be652ca2bc18b496` |
| Protected C33-R3 math | `...\runs\02-phaseB-math-qual-20261231-172124\` | `366/366 ok, bad=0` | `b9cba4bdec89bae6b78356c6b27e7379f8d935ddead9ce947c7ddb06ee1261d1` |
| Protected C33-R3 eng | `...\runs\03-phaseB-eng-qual-20261231-180438\` | `366/366 ok, bad=0` | `27a9efb9dcd5b494c3362b58910ed6b65c8844e63532a292a14be47a9e903382` |

> **Backup limitation:** `C:\panamatrix-backups-w3-c34-qualified-20261231\` is an independent **local** copy on the same physical `C:` volume (`12.53 GiB` free after copy), **not** an off-device backup. An interrupted infra run (`03-phaseB-eng-qual-20261231-194736`, missing `-proc:full` before kit rebuild) and the battery-aborted run (`194826`, `power_plugged=False`) are preserved separately and not counted as performance evidence.

Protected Git tags remain intact:
- `v3-first-demo-pass` → `2ed467f7c7b788514f29df76940612b155724ddc`
- `v3-8gb-lowmem-pass` → `6299c62c5b192e48ccb6312181d15666b71ce8b2`
