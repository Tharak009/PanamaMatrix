# Week 3 Day 1 — European call Greeks API contract

**Proposal for team review · Thilak (Member 1) · Java 25**

Infotact's PROJECT.pdf, Project 2, p. 3 specifies Java Delta and Gamma in the PanamaMatrix use case. Page 4 assigns Delta, Vega and Theta to Week 3. Both requirements apply. Gamma is required in every result, test plan and handoff. Rho is outside scope.

Day 1 defines the contract. Day 2 plans scalar Black–Scholes calculations, Day 3 SIMD batches, Day 4 numerical verification and Day 5 fallback review, unit checks and an accuracy handoff. The qualified v3 measurements concern Monte Carlo pricing only. Greeks performance awaits separate measurement.

## Repository starting point

Member-B-Thilak at `bdc6edf` is 1 commit ahead and 62 behind testing-integration at `08a142a`. The unique commit adds the JShell demo. Both trees have identical `OptionParameters`, `ScalarMonteCarloPricer`, `VectorMathEngine`, `VectorOperations` and `VectorMonteCarloPricer` sources. Neither exposes a Greeks contract. The shared POM and integration tests live on testing-integration. Day 1 needs no synchronization.

The existing pricers estimate a single premium using paths and a seed. The proposed analytical API needs neither. Reuse the validated record and guarded SIMD pattern. Keep Greeks separate from the premium-only benchmark interface and native bridge.

## Model and inputs

One European call per underlying unit, no dividends, constant volatility and continuously compounded risk-free rate. Hold other inputs fixed for each partial derivative. Reuse [OptionParameters](../../src/main/java/com/panamamatrix/OptionParameters.java) in constructor order.

| Symbol | Existing double field | Units and domain |
|---|---|---|
| S | currentStockPrice | Spot in currency per underlying unit, strictly positive |
| K | strikePrice | Strike in the same units, strictly positive |
| r | annualRiskFreeRate | Annual decimal, including negative rates |
| σ | annualVolatility | Annualized decimal, nonnegative, 0.20 means 20% |
| T | timeToMaturityYears | Years remaining, nonnegative, proposed calendar days / 365 |

All five values must be finite. Reject NaN, infinity and invalid ranges with `IllegalArgumentException`, including in primitive batches. Use `NullPointerException` for null records, buffers or required columns, consistent with `Objects.requireNonNull` in the pricers. Treat signed zero in σ or T as zero. Valid inputs that cannot yield a reliable, representable result after scalar recovery raise `ArithmeticException`.

## Regular case (T > 0, σ > 0)

N is the standard normal CDF and φ(x) = exp(−x²/2) / √(2π) its density. Let D = K exp(−rT) and w = σ√T.

```text
d1 = [ln(S/K) + (r + σ²/2)T] / w
d2 = d1 − w
C  = S N(d1) − D N(d2)
```

| Greek | Unscaled derivative | Proposed reported field and unit |
|---|---|---|
| Delta | ∂C/∂S = N(d1) | `delta`, premium sensitivity per spot unit |
| Gamma | ∂²C/∂S² = ∂Delta/∂S = φ(d1)/(S w) | `gamma`, Delta change per spot unit, no percentage scaling |
| Vega | ∂C/∂σ = S φ(d1) √T | `vegaPerPoint`, multiply by 0.01 for one absolute volatility point, e.g. 20% to 21% |
| Theta | −∂C/∂T = −S φ(d1) σ/(2√T) − r D N(d2) | `thetaPerDay`, divide by 365 for one calendar day of elapsed time |

Keep unscaled derivatives for reference checks. These are local sensitivities. Positive Theta means value rises as time passes. Increasing remaining maturity reverses the sign. Negative rates can produce positive Theta.

References with dividend yield set to zero and remaining time expressed as T. [Pricing and Hedging Derivative Securities, chapter 9, especially §9.4](https://book.derivative-securities.org/Chapter_BlackScholes.html) covers the premium and derivatives. [Macroption, Black–Scholes formulas](https://www.macroption.com/black-scholes-formula/) describes the daily sign convention and percentage-point conversion.

## Exact boundaries and reporting

Dispatch T = 0 first, then σ = 0, before dividing by w. The table uses reported units. **U** means undefined. Propose a canonical `Double.NaN` only for U, with explicit `undefined` in CLI output. Preserve every defined field in the same row. Never encode an arithmetic failure as U.

| State | Delta | Gamma | Vega per point | Theta per day |
|---|---:|---:|---:|---:|
| T = 0, S > K | 1 | 0 | 0 | −rK/365 |
| T = 0, S < K | 0 | 0 | 0 | 0 |
| T = 0, S = K | U | U | 0 | U |
| σ = 0, T > 0, S > D | 1 | 0 | 0 | −rD/365 |
| σ = 0, T > 0, S < D | 0 | 0 | 0 | 0 |
| σ = 0, T > 0, S = D | U | U | 0.01 S √T / √(2π) | U if r ≠ 0, otherwise 0 |

At expiry C = max(S − K, 0). Vega is zero even at the strike because the payoff is independent of volatility. There is no further trading time. The proposed off-strike Theta is the negative right derivative in remaining maturity divided by 365. At the strike with fixed σ > 0, as T decreases to zero, Delta tends to 1/2, Gamma to +∞ and Theta to −∞. With σ = 0 at that strike the right-maturity convention gives −max(rK, 0)/365. The proposal reports U at the expiry kink for either volatility.

With zero volatility C = max(S − D, 0). Vega uses the right derivative in σ. At S = D, as σ decreases to zero, Delta tends to 1/2, Gamma to +∞ and daily Theta to −rD/(2·365). For r ≠ 0 the deterministic maturity slopes differ across the kink, hence U. For r = 0 the deterministic price is constant in T. At both kinks the spot slopes jump from 0 to 1. The limiting Delta and divergent Gamma do not define classical derivatives there.

Compare against the mathematical boundary using original doubles. For σ = 0, use the sign of ln(S/K) + rT with a precision check and an exact S = K comparison for r = 0. Escalate ambiguous signs to higher precision or fail explicitly. A rounded discount or an epsilon band must never create a kink. Positive σ and T remain regular however small.

## Precision and safety

- Day 2 uses double inputs, intermediates and outputs with a fixed evaluation order and deterministic normal functions. Use log differences for extreme ratios, `log1p` near equality, and compensated or higher precision evaluation for cancellation. Form d1 and d2 from log moneyness and ±w/2 when subtraction would lose precision.
- Evaluate deep tails directly using a stable normal tail function. Avoid subtracting a rounded CDF from one. Use scaled or log-domain products for discount, density and Gamma when intermediate overflow or underflow could erase a representable result. Check both Theta terms near cancellation, especially at negative rates.
- Never clamp Gamma or impose a minimum σ or T. Near the exercise boundary, small S w can amplify input rounding. Recover with scalar precision before division if the denominator or error estimate is unsafe. Reject unrepresentable overflow or nonzero results lost to underflow after recovery. Accept subnormals only when reliable.
- Day 3 uses `jdk.incubator.vector` and `FloatVector.SPECIES_256` (eight float lanes) for screened intermediates. Keep classification and range checks in double. Share √T, w, d1, d2, φ(d1), N(d1), N(d2) and discount across all four outputs. Widen to double for final scaling and sensitive products or quotients.
- Existing vector arithmetic, FMA and guarded exponential patterns support parts of the calculation. A validated normal CDF and stable log evaluation still need design. Reuse an exponential only inside its verified domain. The Monte Carlo premium screen cannot establish Greek accuracy.
- Route boundary rows, unsafe narrowing, uncertain tails, cancellation, unstable Gamma and unsupported ranges to scalar using original doubles. Recompute all four fields together. Use fixed operations and deterministic lane selection for identical inputs and configuration across cold and warm JVM runs.

## Proposed API and ownership

Package `com.panamamatrix.greeks`. Signatures describe future interfaces only.

```text
record GreeksResult(double delta, double gamma, double vegaPerPoint, double thetaPerDay)
ScalarGreeks.calculate(OptionParameters parameters) -> GreeksResult
VectorGreeks.calculateBatch(double[] spot, double[] strike, double[] rate,
    double[] volatility, double[] maturityYears, int length,
    double[] delta, double[] gamma, double[] vegaPerPoint, double[] thetaPerDay)
    -> int  // rows actually evaluated by SIMD
```

Use the scalar record for individual calls. An `OptionParameters[]` is convenient for fixtures but requires object access and packing. Primitive columns and caller-owned output arrays allow reuse without per-row allocation. A future adapter can read bounded off-heap slices into reusable columns. Keep segment ownership outside the calculator.

Process indices [0, length) in order. Each column must have at least length entries. Reject negative lengths, insufficient capacity and aliased output arrays (including input/output overlap) with `IllegalArgumentException`. Validate active inputs and buffers before writing. An empty batch returns 0 with no writes. Leave inactive entries untouched. Use full eight-lane blocks and scalar tails. Return the actual SIMD row count, including zero for full fallback. If arithmetic fails, discard the batch output. Callers retain buffers and prevent concurrent modification throughout the call.

## Day 4 verification plan

Compare scalar and SIMD separately with independent high-precision analytical references. For each defined field require |actual − reference| ≤ A + R |reference|. Check undefined fields by classification. Proposed starting budgets in reported units follow. They require calibration with evidence.

| Field | A | R | Rationale |
|---|---:|---:|---|
| Delta | 2e-7 | 2e-6 | Bounded CDF, absolute allowance near zero |
| Gamma | 1e-10 per spot unit | 1e-5 | Tight floor for flat tails, relative allowance for curvature amplification |
| Vega per point | 1e-8 currency | 5e-6 | Density and volatility scaling |
| Theta per day | 1e-9 currency | 1e-5 | Opposing terms can cancel |

These are SIMD targets. For ordinary scalar fixtures start with 1e-12 absolute and 1e-11 relative in the same units. Inspect extreme cases separately against high precision, including signs, representability and fallback. Absolute tolerances do not excuse lost nonzero results or incorrect boundary classifications.

- Delta uses centered first differences of C in S. Gamma uses centered second differences of C and centered first differences of Delta. Check nonnegative regular Gamma within tolerance and Delta in [0, 1].
- Vega uses centered differences in σ times 0.01. Theta uses the negative centered difference in T divided by 365. Check raw and scaled units separately.
- Scale steps to the variable and local curvature. Sweep smaller and larger steps for convergence, keeping bumps within the regular domain. Use one-sided limits at boundaries. Cancellation makes finite differences a cross-check only.
- Cover deep in/out of the money, at the money, negative rates, extreme finite values, tiny positive σ and T, both kinks, invalid data and mixed fallback. Check raw bits on repeated calls, cold and warm JVMs, ordering and inactive sentinels.
- Exercise lengths 0, 1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 4096, 4097 and 100000. Verify actual SIMD counts and scalar tails.

## Handoff and pending decisions

**Yash (Member 2)** — Map a tick's spot and sequence ID to an option snapshot using its instrument and timestamp. Resolve K and expiry from contract data, σ and r from the agreed market snapshot, and derive T in years. Retain the sequence ID and option ID alongside each row for Delta, Gamma, Vega and Theta. Confirm field precision, mapping, clock, stale-data handling and ownership. The existing float store limits source precision. Widening cannot restore lost bits. Read confined segments on the owner thread while alive and keep the snapshot valid through the call.

**Tharak (Member 3)** — Use the scalar and batch signatures above with deterministic input fixtures, expected values, undefined flags, exception cases and actual SIMD counts. Preserve sequence and option order. Future CLI columns should show Delta, Gamma per spot unit, Vega per volatility point and Theta per calendar day with explicit undefined values. Confirm fixture format, ordering, error presentation and integration timing.

## Day 1 acceptance

- [x] Reuse existing inputs and document the model, four formulas, units and boundary limits.
- [x] Define scalar and batch contracts, buffer ownership, fallback and verification requirements.
- [x] Draft both handoffs and record the project basis for Gamma.
- [ ] Confirm API names, day count, boundary reporting, precision budgets and ownership with the team.
- [ ] Obtain separate commit and push approvals.
