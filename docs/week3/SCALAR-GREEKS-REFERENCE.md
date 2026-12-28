# Week 3 Day 2 — Scalar European call Greeks

`ScalarGreeks.calculate(OptionParameters)` returns `GreeksResult(delta, gamma, vegaPerPoint, thetaPerDay)` in `com.panamamatrix.greeks`. The calculation is deterministic and uses the five double inputs from the [Day 1 contract](GREEKS-API-CONTRACT.md). It requires no seed or path count.

## Model and units

For a European call without dividends, let S be spot, K strike, r the continuously compounded annual rate, σ annual volatility and T years remaining. N is the standard normal CDF and φ(x) = exp(−x²/2)/√(2π). For σ > 0 and T > 0, define

```text
D = K exp(−rT)                 w = σ√T
m = ln(S/K) + rT               d1 = m/w + w/2       d2 = m/w − w/2
C = S N(d1) − D N(d2)

delta        = N(d1)
gamma        = φ(d1) / (S w)
vegaPerPoint = S φ(d1) √T / 100
thetaPerDay  = −[S φ(d1) σ / (2√T) + r D N(d2)] / 365
```

Delta measures premium change per spot unit. Gamma measures Delta change per spot unit and has no percentage scaling. Vega measures a one-point volatility move such as 20% to 21%. Theta measures elapsed time, so increasing remaining maturity reverses its sign. A negative rate can make Theta positive. See [Black–Scholes, chapter 9, §9.4](https://book.derivative-securities.org/Chapter_BlackScholes.html) with dividend yield zero.

## Exact boundaries

Expiry takes precedence, including signed zero. The table uses reported units. U is canonical `Double.NaN` for an undefined derivative. A numerical failure raises `ArithmeticException`.

| Condition | Delta | Gamma | Vega per point | Theta per day |
|---|---:|---:|---:|---:|
| T = 0, S > K | 1 | 0 | 0 | −rK/365 |
| T = 0, S < K | 0 | 0 | 0 | 0 |
| T = 0, S = K | U | U | 0 | U |
| σ = 0, T > 0, S > D | 1 | 0 | 0 | −rD/365 |
| σ = 0, T > 0, S < D | 0 | 0 | 0 | 0 |
| σ = 0, T > 0, S = D | U | U | S√T/(100√(2π)) | 0 if r = 0, otherwise U |

The last row uses the right derivative in volatility. For zero volatility, compare S and K directly when r = 0. Otherwise use the sign of m at extended precision. A rounded discount factor or a tolerance band could introduce a false kink. If the sign is unresolved, fail explicitly. Null inputs raise `NullPointerException` and the record rejects invalid financial inputs.

## Numerical method

- For ordinary inputs use double arithmetic, `StrictMath`, `log1p((S−K)/K)` near equality and log differences elsewhere. A fused multiply-add forms m. Computing both d values from the common center avoids subtracting w from an already rounded d1.
- For |x| < 2, use N(x) = 1/2 + φ(x) times the signed series x + x³/3 + x⁵/15 + …, where only the series is multiplied by φ. For larger |x|, evaluate the small tail directly as φ(a) times the Mills ratio 1/(a + 1/(a + 2/(a + …))) for a = |x|. Use 128 backward steps in double. Only the large probability uses the complement. Sources: [NIST DLMF 7.6.2](https://dlmf.nist.gov/7.6.E2) and [7.9.1](https://dlmf.nist.gov/7.9.E1) with z = a/√2.
- Retry from the exact binary inputs with 90-digit `BigDecimal` arithmetic for sensitive moneyness, wide tails, exceptional intermediate ranges, subnormal outputs and near-cancelling Theta terms. This also handles deterministic boundaries. The recovery path uses the same normal identities with a switch at 6 and 400 fraction steps. It reduces the log ratio by repeated square roots before the [odd log series](https://dlmf.nist.gov/4.6.E4) and uses a reduced exponential series followed by squaring.
- For d2 < −6, use D φ(d2) = S φ(d1) to evaluate D N(d2) from the Mills ratio. This avoids separately forming a huge discount and tiny probability. Keep the density in extended range until final scaling. Convert each result once, preserving representable subnormals. Reject nonzero values rounded to zero, overflow and unresolved cancellation.

The screening thresholds and finite series lengths are engineering choices. They do not prove correct rounding for every input. Extremely close cancellations may require more precision than the recovery path provides. The decimal path allocates temporary objects and is intended for correctness. No timing results are inferred from Monte Carlo measurements.

## Independent checks

The audit read `src/test/resources/week3/deterministic-ticks-v1.csv` directly from Member 3 commit `4bdebd5` using `git show`. It checked all 24 sequence IDs 1001–1024 and 25 additional inputs. The CSV stays with its owner. For reproduction, parse each value as a binary64 double, then use Python `Decimal.from_float` with 900 significant digits. Compute π using 16 atan(1/5) − 4 atan(1/239), using odd powers through 1999. Evaluate the textbook d1 and d2 directly using Decimal ln, sqrt and exp. Use the independent [alternating erf expansion](https://dlmf.nist.gov/7.6.E1) for N(x), summing

```text
N(x) = 1/2 + (1/√(2π)) Σ [x (−x²/2)^n / (n! (2n+1))]
```

Stop once the term magnitude falls below 1e-850. For positive x above 40 the probability rounds to 1 for these cases. Round the final reference fields to binary64 before comparison. Compare zeros and undefined fields separately and compute relative error only for nonzero finite references.

| Field | Maximum absolute error, shared ticks | Maximum absolute error, extra inputs | Maximum relative error, all 49 |
|---|---:|---:|---:|
| Delta | 2.221e-16 | 0 | 1.743e-14 |
| Gamma | 2.221e-16 | 7.436e283 | 1.684e-14 |
| Vega per point | 1.111e-16 | 7.099e131 | 1.686e-14 |
| Theta per day | 2.221e-16 | 6.098e141 | 1.743e-14 |

The large absolute errors arise from very large values. For example, Gamma near 3.99e299 differs by one binary64 step. Ordinary comparisons use 1e-12 + 1e-11 × |reference|. Tiny nonzero values receive relative checks or exact subnormal bit checks. Tick 1023 retains zero Vega with the other three derivatives undefined.

The isolated Java 25 Maven run passed 16 focused tests and 74 total tests, with zero failures, errors or skips. The tests cover both tails, negative rates, near-expiry curvature, exact exercise boundaries, representability failures, cancellation, validation and repeated raw bits.

## Day 3 reference use

Evaluate each original double input with `ScalarGreeks.calculate` before comparing future batch outputs in record order. Compare defined fields in their reported units and check undefined fields separately. Use the original inputs for scalar fallback. Keep the integration bridge responsible for sequence IDs and batch failure handling.
