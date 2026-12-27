# Week 3 Day 1 — Integration & Batch API Contract

- **Document Role:** Integration Contract, Memory Slice Handoff, Backpressure Rules & Shared Deterministic Test Fixture
- **Author:** Tharak (Member 3 — Integration, Benchmarking & CLI) on branch `Member-A-Tharak`
- **Target Branches / Team:** Yash (Off-Heap Ingestion, `Member-C-Yash`), Thilak (Greeks & Vector SIMD Engine, `Member-B-Thilak`), Tharak (Integration & CLI/Benchmarks, `Member-A-Tharak`)
- **Date:** 2026-12-27 (IST)

---

## 1. Pinned Integration Baseline & Protected Artifacts

- **Pinned Starting Commit (`Member-A-Tharak` fast-forwarded to `origin/testing-integration`):**
  `08a142ace22fb7c18c3838a9e5338da11a7f7e82` (`testing-integration`, Week 2 combined integration baseline PR #10, 26 Dec 2026).
- **Protected Upstream Evidence & Immutable Baselines:**
  - Verified `v3` core Java implementation (`v3-first-demo-pass` / `v3-8gb-lowmem-pass`) remains untouched (`VectorOperations.java`, `VectorMonteCarloPricer.java`, `OptionParameters.java`, `ScalarMonteCarloPricer.java`).
  - Week 1 baseline CSVs ([`reports/week1-baseline.csv`](../../reports/week1-baseline.csv), [`reports/week1-baseline-trials.csv`](../../reports/week1-baseline-trials.csv)) and reports remain unchanged.
  - Week 2 and cross-device `8 GB` validation evidence ([`validation/member-a-i5-10210u-8gb-2026-12-24/`](../../validation/member-a-i5-10210u-8gb-2026-12-24/README.md), [`reports/CROSS-DEVICE-HARDWARE-VALIDATION.md`](../../reports/CROSS-DEVICE-HARDWARE-VALIDATION.md)) remain untouched.
- **Cross-Branch Context Check:** Reviewed Thilak's Week 3 Day 1 Greeks API proposal on `origin/Member-B-Thilak` (`2dcfd0e`, `docs/week3/GREEKS-API-CONTRACT.md`). This integration contract bridges that analytical Greeks proposal with Yash's off-heap `MemorySegment` ingestion pipeline and downstream sequence-preserving CLI/benchmark consumers.

---

## 2. Architecture Alignment with Existing Packages

Week 3 reuses existing domain validation and Panama memory lifecycle patterns in `com.panamamatrix`:

- [`OptionParameters`](../../src/main/java/com/panamamatrix/OptionParameters.java): validates finite `double` inputs (`currentStockPrice > 0`, `strikePrice > 0`, finite `annualRiskFreeRate`, `annualVolatility >= 0`, `timeToMaturityYears >= 0`) and throws `IllegalArgumentException` on invalid values.
- [`OffHeapMemoryManager`](../../src/main/java/com/panamamatrix/memory/OffHeapMemoryManager.java): owns a deterministic Project Panama `Arena` and `MemorySegment`, exposing `segment()`, `byteSize()`, `isOpen()`, and `close()`.
- [`FloatMemoryStore`](../../src/main/java/com/panamamatrix/memory/FloatMemoryStore.java): demonstrates `long`-based byte-offset arithmetic and liveness checks (`segment.scope().isAlive()`).
- **Precision Note on Off-Heap Ticks:** Week 1's `FloatMemoryStore` stores 4-byte `float` elements (`JAVA_FLOAT`). Analytical Black-Scholes Greeks (`GreeksResult`, near-expiry curvature, and boundary checks `S == K`, `S == K * exp(-rT)`) require `double` (`JAVA_DOUBLE`, 8-byte aligned) inputs so spot, strike, rate, volatility, and maturity do not suffer pre-evaluation `float` rounding loss before entering the engine.

---

## 3. Proposed Week 3 Batch API Contract

```text
[Yash: Off-Heap Tick Ingestion]
    writes fixed-size ticks into bounded Arena-owned MemorySegment ring/staging slice
        │
        ▼ (bounded MemorySegment slice + batchLength + sequenceIds)
[Tharak: Integration Batch Bridge & Backpressure Coordinator]
    checks scope/alignment/bounds -> unpacks SoA double[] columns -> tracks accounting counters
        │
        ▼ (double[] S, K, r, sigma, T + length -> reusable double[] outputs)
[Thilak: Analytical & SIMD Greeks Engine (com.panamamatrix.greeks)]
    ScalarGreeks.calculate(OptionParameters) / VectorGreeks.calculateBatch(...)
        │
        ▼ (1:1 sequence_id correlation + explicit undefined / ArithmeticException rules)
[Tharak: CLI Formatter, Benchmark Runner & CSV Reporter]
```

### 3.1 Batch Input Contract (Logical Fields & Off-Heap Slice Layout)

Each tick submitted through the ingestion pipeline carries:

| Field | Java Type | Symbol | Binary Size / Offset | Domain & Validation Rule |
|---|---|---|---|---|
| Sequence ID | `long` | `sequenceId` | `8` bytes (`0..7`) | Monotonic tick correlation ID assigned at ingress; preserved 1:1 on output |
| Stock Spot Price | `double` | `S` (`spot`) | `8` bytes (`8..15`) | Strictly positive (`> 0.0`), finite |
| Strike Price | `double` | `K` (`strike`) | `8` bytes (`16..23`) | Strictly positive (`> 0.0`), finite |
| Risk-Free Rate | `double` | `r` (`rate`) | `8` bytes (`24..31`) | Finite continuously compounded annual decimal (negative and `0.0` allowed) |
| Annual Volatility | `double` | `sigma` (`volatility`) | `8` bytes (`32..39`) | Nonnegative (`>= 0.0`), finite (`0.20` = `20%`) |
| Time to Maturity | `double` | `T` (`timeToMaturityYears`) | `8` bytes (`40..47`) | Nonnegative (`>= 0.0`), finite, in years (`calendarDays / 365.0`) |

- **Fixed Binary Tick Stride:** **`48` bytes per tick**, aligned to `8` bytes (`ValueLayout.JAVA_DOUBLE.byteAlignment()` == `ValueLayout.JAVA_LONG.byteAlignment()` == `8`).
- **Off-Heap `MemorySegment` Slice Handoff Rules:**
  1. Calling `processSlice(MemorySegment batchSlice, int batchLength, ...)` validates `Objects.requireNonNull(batchSlice)`, `batchSlice.scope().isAlive()`, `batchLength >= 0`, 8-byte address/layout alignment, and `batchSlice.byteSize() >= Math.multiplyExact((long) batchLength, 48L)` (rejecting violations with `IllegalArgumentException` or `IllegalStateException` before reading).
  2. When reading from a `confined` `Arena`, slice extraction runs strictly on the segment-owning thread (or copies bounded slices synchronously on that owner thread into reusable worker-owned primitive `double[]` and `long[]` arrays); `OffHeapMemoryManager`/`Arena` ownership remains outside `VectorGreeks`.
  3. Empty slice (`batchLength == 0`) returns `0` processed rows with no array writes.

### 3.2 Batch Output Contract (1:1 Sequence ID Mapping)

Every processed tick `i` in `[0, batchLength)` maps strictly 1:1 to `sequenceIds[i]` in submission order:

- **Canonical Core Output Fields (Day 1 Contract):**
  - `long sequenceId` — exact `sequence_id` copied from input tick `i`
  - `double delta` — call Delta (`∂C/∂S`)
  - `double vegaPerPoint` — call Vega per 1 volatility point (`0.01 * ∂C/∂σ`)
  - `double thetaPerDay` — call Theta per calendar day (`(-∂C/∂T) / 365.0`)
- **Gamma Extension (`double gamma`):**
  - Supported directly alongside `{delta, vegaPerPoint, thetaPerDay}` so the integration DTO (`GreeksResult(double delta, double gamma, double vegaPerPoint, double thetaPerDay)` proposed in `2dcfd0e`) satisfies both the project brief's Delta/Gamma trading-desk use case and Week 3's Delta/Vega/Theta deliverables without breaking schema compatibility. Minimal Week 3 views that request only `{delta, vegaPerPoint, thetaPerDay}` project cleanly from the same record/arrays.
- **Boundary & Failure Encoding:**
  - Undefined classical derivatives at boundary kinks (`T = 0, S = K` or `sigma = 0, S = K * exp(-rT)`) return canonical `Double.NaN` in binary output slots (formatted as explicit `undefined` in CLI/CSV output), preserving any defined Greek in the same row (e.g., `vegaPerPoint = 0.0` at `T = 0, S = K`).
  - Overflow/underflow arithmetic failures must **never** be encoded as `Double.NaN`; they fail explicitly via `ArithmeticException` (leaving batch destination untouched on validation/arithmetic error).

### 3.3 Proposed Bridge Signatures (`com.panamamatrix.greeks`)

Matches `2dcfd0e` for Thilak's engine and adds the integration slice/sequence-ID contract for Yash & Tharak:

```java
// Engine contract (Thilak — com.panamamatrix.greeks)
public record GreeksResult(double delta, double gamma, double vegaPerPoint, double thetaPerDay) {}

// Scalar single-tick evaluation reusing OptionParameters
ScalarGreeks.calculate(OptionParameters parameters) -> GreeksResult

// Zero-allocation primitive SoA batch kernel
VectorGreeks.calculateBatch(
    double[] spot, double[] strike, double[] rate,
    double[] volatility, double[] maturityYears, int length,
    double[] delta, double[] gamma, double[] vegaPerPoint, double[] thetaPerDay) -> int // SIMD-evaluated row count

// Bounded off-heap slice adapter (Yash/Tharak bridge — preserves sequence_id 1:1)
OffHeapGreeksBridge.evaluateSlice(
    MemorySegment tickSlice, int length,
    long[] outSequenceIds,
    double[] outDelta, double[] outGamma, double[] outVegaPerPoint, double[] outThetaPerDay) -> int
```

---

## 4. Unit Conventions (CLI Display vs. Reference Tests)

| Greek | Analytical Definition | CLI / Batch Output Field & Unit | Reference Test Unit (Unscaled / Annualized) | Conversion Relation |
|---|---|---|---|---|
| **Delta** | `∂C/∂S = N(d1)` | `delta`: price change per `+1.0` spot unit (`[0, 1]`) | `∂C/∂S` (identical) | `1:1` |
| **Vega** | `∂C/∂σ = S * φ(d1) * √T` | `vegaPerPoint`: price change per `+1` volatility point (`0.01` absolute vol, e.g., `20% -> 21%`) | `rawVega = ∂C/∂σ` per `1.0` (`100%`) annualized vol | `vegaPerPoint = 0.01 * rawVega` |
| **Theta** | `-∂C/∂T = -S*φ(d1)*σ/(2√T) - r*K*exp(-rT)*N(d2)` | `thetaPerDay`: price decay per `+1` calendar day elapsed (`365`-day year basis) | `rawTheta = -∂C/∂T` annualized per `1.0` year (`1/365` scaling kept explicit) | `thetaPerDay = rawTheta / 365.0` |
| **Gamma** *(ext.)* | `∂²C/∂S² = φ(d1) / (S * σ * √T)` | `gamma`: Delta change per `+1.0` spot unit | `∂²C/∂S²` (identical, unscaled) | `1:1` |

- **Sign Note on Theta:** `-∂C/∂T` represents sensitivity to elapsed time (holding `S, K, r, sigma` fixed as remaining maturity `T` decreases by 1 day: negative for standard long calls, zero at `T = 0, S < K`, and potentially positive for deep ITM calls when `r < 0`). Unit tests verify **both** unscaled annualized derivatives (`∂C/∂σ`, `-∂C/∂T`) and reported CLI units (`vegaPerPoint`, `thetaPerDay`).

---

## 5. Backpressure & Arena Lifecycle Rules

1. **Exact Tick Accounting Invariant:**
   - Every submitted tick must increment deterministic counters (`submittedTicks`, `acceptedTicks`, `processedTicks`, `droppedTicks`, `failedBatches`).
   - At every quiescent drain point and clean shutdown:
     - `submittedTicks == acceptedTicks + droppedTicks`
     - `acceptedTicks == processedTicks` (`inFlightTicks == 0`)
     - Output sequence IDs remain strictly ordered relative to accepted input ticks without duplication or silent loss.
2. **Bounded Backpressure Policy (No Unbounded Heap Queues):**
   - The off-heap ingestion ring/staging buffer has fixed byte capacity configured at initialization.
   - When the buffer is full (`offer` fails or watermark reached), the ingress path must either reject/drop the incoming tick with explicit `droppedTicks++` accounting or apply bounded wait/backpressure — **never** spill unboundedly onto JVM heap.
3. **Worker Shutdown Before `Arena` Closure:**
   - Required shutdown sequence:
     1. Signal ingress gate closed (`stopAccepting()` — rejects subsequent `submit` calls with `false` / `IllegalStateException`).
     2. Drain already-accepted ticks (or explicitly fail/account pending work) and wait until **all** worker threads exit (`awaitTermination` / `join`).
     3. Verify zero active workers remain, then close `OffHeapMemoryManager` / `Arena` on its owning thread (respecting `Arena.ofConfined()` confinement, or explicitly documenting `Arena.ofShared()` + synchronized close barrier if producer/consumer span threads).
   - Any post-close read/write on the off-heap `MemorySegment` must deterministically throw `IllegalStateException` without crashing the JVM.

---

## 6. Deterministic Test Fixture Spec (`v1`)

- **Resource File:** [`src/test/resources/week3/deterministic-ticks-v1.csv`](../../src/test/resources/week3/deterministic-ticks-v1.csv)
- **Format:** UTF-8 CSV with header `sequence_id,spot,strike,rate,volatility,time_to_maturity_years,case_label` (`24` deterministic rows: exact `3 × 8` AVX2 lane count, also sliceable for tail tests at lengths `7, 8, 9, 15, 16, 17, 24`).
- **Validation Guarantee:** Every row satisfies `OptionParameters` construction (`S > 0`, `K > 0`, finite `r`, `sigma >= 0`, `T >= 0`). Analytical & finite-difference reference outputs for all `24` rows will be cross-verified in Day 2–4 once `ScalarGreeks` is implemented.

| `sequence_id` | `spot` | `strike` | `rate` | `volatility` | `time_to_maturity_years` | `case_label` | Category |
|---:|---:|---:|---:|---:|---:|---|---|
| `1001` | `100.0` | `100.0` | `0.05` | `0.20` | `1.0` | `atm_baseline_canonical` | ATM baseline (Week 1/2 inputs) |
| `1002` | `100.0` | `100.0` | `0.0` | `0.20` | `0.5` | `atm_zero_rate_half_year` | ATM (`r = 0`) |
| `1003` | `100.0` | `100.0` | `-0.01` | `0.25` | `2.0` | `atm_negative_rate_long_dated` | ATM (`r < 0`, multi-year) |
| `1004` | `105.0` | `100.0` | `0.04` | `0.18` | `0.25` | `itm_mild_quarter_year` | ITM (mild) |
| `1005` | `125.0` | `100.0` | `0.05` | `0.20` | `1.0` | `itm_moderate` | ITM (moderate) |
| `1006` | `160.0` | `100.0` | `0.03` | `0.22` | `0.5` | `itm_deep` | ITM (deep) |
| `1007` | `250.0` | `100.0` | `0.05` | `0.15` | `1.0` | `itm_extreme_tail` | ITM (extreme tail CDF) |
| `1008` | `95.0` | `100.0` | `0.04` | `0.18` | `0.25` | `otm_mild_quarter_year` | OTM (mild) |
| `1009` | `75.0` | `100.0` | `0.05` | `0.20` | `1.0` | `otm_moderate` | OTM (moderate) |
| `1010` | `55.0` | `100.0` | `0.03` | `0.22` | `0.5` | `otm_deep` | OTM (deep) |
| `1011` | `40.0` | `100.0` | `0.05` | `0.15` | `1.0` | `otm_extreme_tail` | OTM (extreme tail CDF) |
| `1012` | `100.0` | `100.0` | `0.05` | `0.05` | `1.0` | `low_vol_5pct_atm` | Low volatility (`5%`) |
| `1013` | `102.0` | `100.0` | `0.05` | `0.01` | `0.5` | `low_vol_1pct_itm` | Low volatility (`1%`) |
| `1014` | `98.0` | `100.0` | `0.02` | `0.005` | `0.25` | `ultra_low_vol_50bps_otm` | Ultra-low volatility (`0.5%`) |
| `1015` | `100.0` | `100.0` | `0.05` | `0.60` | `1.0` | `high_vol_60pct_atm` | High volatility (`60%`) |
| `1016` | `110.0` | `100.0` | `0.05` | `1.20` | `1.0` | `high_vol_120pct_itm` | Very high volatility (`120%`) |
| `1017` | `85.0` | `100.0` | `0.03` | `2.00` | `2.0` | `extreme_high_vol_200pct_otm` | Extreme volatility (`200%`) |
| `1018` | `100.0` | `100.0` | `0.05` | `0.20` | `0.0027397260273972603` | `near_expiry_1d_atm` | Near-expiry (`1/365` yr ATM spike) |
| `1019` | `101.0` | `100.0` | `0.05` | `0.20` | `0.0027397260273972603` | `near_expiry_1d_itm` | Near-expiry (`1/365` yr ITM) |
| `1020` | `99.0` | `100.0` | `0.05` | `0.20` | `0.0027397260273972603` | `near_expiry_1d_otm` | Near-expiry (`1/365` yr OTM) |
| `1021` | `100.0` | `100.0` | `0.05` | `0.20` | `0.0001` | `near_expiry_tiny_positive_t` | Tiny positive maturity (`0.0001` yr) |
| `1022` | `105.0` | `100.0` | `0.05` | `0.20` | `0.0` | `expiry_boundary_t0_itm` | Boundary (`T = 0, S > K`) |
| `1023` | `100.0` | `100.0` | `0.05` | `0.20` | `0.0` | `expiry_boundary_t0_atm_kink` | Boundary kink (`T = 0, S = K -> Delta/Gamma/Theta=NaN, Vega=0`) |
| `1024` | `110.0` | `100.0` | `0.05` | `0.0` | `1.0` | `zero_vol_boundary_sigma0_itm` | Boundary (`sigma = 0, S > K*exp(-rT)`) |

---

## 7. Open Sign-Off Checklist (Week 3 Day 1 -> Day 2 Readiness)

### For Thilak (`Member-B-Thilak` — Analytical & SIMD Greeks Engine)
- [ ] Confirm package/signatures `com.panamamatrix.greeks.{GreeksResult, ScalarGreeks, VectorGreeks}` match `docs/week3/GREEKS-API-CONTRACT.md` (`2dcfd0e`) and require zero changes from our integration side.
- [ ] Confirm `Gamma` (`gamma` per spot unit) is returned as a first-class field in `GreeksResult` and `VectorGreeks.calculateBatch(...)` alongside `{delta, vegaPerPoint, thetaPerDay}`.
- [ ] Confirm unit scaling (`vegaPerPoint = 0.01 * ∂C/∂σ`, `thetaPerDay = (-∂C/∂T) / 365.0`) and `365.0` calendar-day convention vs. trading-day convention (`252`).
- [ ] Confirm canonical `Double.NaN` for mathematical boundary kinks (`U` on rows like `1023`) vs. `ArithmeticException` for overflow/underflow loss, plus precision budgets (`1e-12`/`1e-11` scalar, `FloatVector.SPECIES_256` tolerances).
- [ ] Confirm ticks `1001..1024` in `src/test/resources/week3/deterministic-ticks-v1.csv` cover every Day 2 scalar edge class needed (and flag any extra extreme cases to append as `v2`).

### For Yash (`Member-C-Yash` — Off-Heap Ingestion & Ring Buffer)
- [ ] Confirm fixed **`48`-byte** tick struct layout (`JAVA_LONG` `sequence_id` at `+0`, followed by `5 × JAVA_DOUBLE` `S, K, r, sigma, T` at `+8..+40`) vs. widening from `FloatMemoryStore` (confirming zero silent precision truncation for `OptionParameters` / Greeks).
- [ ] Confirm `8`-byte segment alignment (`ValueLayout.JAVA_DOUBLE.byteAlignment()`) and bounded slice validation (`segment.scope().isAlive()`, `byteSize >= batchLength * 48L`).
- [ ] Confirm fixed ring capacity and backpressure mode (`REJECT_NEW` / drop-with-counter vs. bounded wait) ensuring `submitted == processed + dropped`.
- [ ] Confirm `Arena` ownership model (`Arena.ofConfined()` owner-thread slice copy vs. `Arena.ofShared()` across producer/consumer threads) and pre-close worker drain barrier so `Arena.close()` never races active readers.
- [ ] Confirm field mapping rules when ingesting raw ticks (`S`, `sequence_id`) with option snapshot metadata (`K`, `r`, `sigma`, expiry -> `T = calendarDays / 365.0`).

### For Tharak (`Member-A-Tharak` — Integration, CLI & Benchmark Suite)
- [x] Sync `Member-A-Tharak` cleanly to `testing-integration` baseline `08a142a` without touching frozen `v3`, Week 1 CSVs, or Week 2 validation bundles.
- [x] Publish `docs/week3/WEEK3_DAY1_INTEGRATION_CONTRACT.md` and `src/test/resources/week3/deterministic-ticks-v1.csv`.
- [ ] After Thilak & Yash sign off on Day 1 items, add Week 3 integration contracts/fixture loader tests and wire Day 3/4/5 scalar vs. SIMD Greeks benchmarks cleanly into Week 3 CLI/CSV tooling.
