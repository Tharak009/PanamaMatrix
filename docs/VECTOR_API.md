# Week 2 — Java Vector API (SIMD) Implementation Approach

**Owner:** Member 1 — Vector API Developer (`com.panamamatrix.vector`)  
**Java / API Baseline:** Java 25 LTS (`jdk.incubator.vector.FloatVector`, `VectorSpecies<Float>`, `VectorOperators`)  
**Target Species:** `FloatVector.SPECIES_256` (8 × 32-bit `float` lanes per 256-bit SIMD register)

## 1. Purpose & Environment Readiness

Week 2 optimizes the Week 1 scalar Monte Carlo pricing baseline using CPU SIMD instructions via the Java Vector API (`jdk.incubator.vector`).

Verified on the local Java 25 development environment (`13th Gen Intel(R) Core(TM) i5-13420H`, JDK `25.0.1`):
- `FloatVector.SPECIES_256.length()` = `8` (`vectorBitSize() = 256`)
- `FloatVector.SPECIES_PREFERRED.length()` = `8` (`vectorBitSize() = 256`)
- Required module flag for compilation, unit testing, and runtime starting Day 2: `--add-modules jdk.incubator.vector`

## 2. Week 1 Scalar Baseline Analysis

Inspection of `OptionParameters`, `ScalarMonteCarloPricer`, and `reports/week1-baseline.csv` on `origin/testing-integration` (`1d3a32d`) shows:
- **Package & API:** `com.panamamatrix.OptionParameters` and `com.panamamatrix.ScalarMonteCarloPricer` (note: located directly under `com.panamamatrix`).
- **Scalar GBM & Payoff Pipeline:**
  1. `drift = (r - sigma^2 / 2.0) * T`
  2. `diffusionScale = sigma * Math.sqrt(T)`
  3. Per path `i`: draw `Z = new Random(seed).nextGaussian()`, compute `exponent = (T == 0.0) ? 0.0 : drift + diffusionScale * Z`, `S_T = S_0 * Math.exp(exponent)`, and `payoff = Math.max(S_T - K, 0.0)`.
  4. Compute mean payoff across `simulationCount` paths and discount by `Math.exp(-r * T)`.
- **Reference Benchmark (`reports/week1-baseline.csv`, seed `42`, `S0=100`, `K=100`, `r=0.05`, `sigma=0.20`, `T=1.0`):**
  - `1,000,000` paths: estimated call premium `10.44440146627177`, mean `99.00042 ms`, throughput `10,100,967.25 paths/s`.

## 3. Planned Week 2 Architecture (`com.panamamatrix.vector`)

| Planned File | Day | Responsibility |
| --- | --- | --- |
| `VectorMathEngine.java` | Days 2–3 | Core SIMD kernels over `float[]` (and optional `MemorySegment`) using `FloatVector.SPECIES_256`: vector multiply, add, scale-and-add, exponential (`VectorOperators.EXP`), max-zero payoff clamp, and lane sum reduction. |
| `VectorOperations.java` | Day 3 | Composed financial SIMD operations (GBM exponent vector, terminal price vector `S_0 * exp(...)`, European call payoff vector `max(S_T - K, 0)`). |
| `VectorMonteCarloPricer.java` | Day 4 | Vectorized European call pricer aligned with `OptionParameters`, `simulationCount`, and `seed` so Member 3 can benchmark and compare against `ScalarMonteCarloPricer`. |
| `VectorMathEngineTest.java` | Days 2–5 | Unit tests covering aligned multiples of 8, non-multiple tail lengths (`1`, `3`, `7`, `9`, `17`), boundary inputs, and invalid arguments. |
| `VectorAccuracyTest.java` | Days 5–6 | Numerical equivalence checks comparing vectorized pricing and payoffs against `ScalarMonteCarloPricer` across multiple path counts and edge cases (`sigma == 0`, `T == 0`). |

## 4. SIMD Vectorization & Tail Processing Design

### 4.1 Loop Bound & Tail Strategy

Every vectorized loop processes aligned 8-float chunks up to `SPECIES.loopBound(length)`, then handles remaining `0..7` elements cleanly:

```java
int i = 0;
int upperBound = SPECIES.loopBound(length);
for (; i < upperBound; i += SPECIES.length()) {
    FloatVector va = FloatVector.fromArray(SPECIES, a, i);
    FloatVector vb = FloatVector.fromArray(SPECIES, b, i);
    va.mul(vb).intoArray(result, i);
}
for (; i < length; i++) {
    result[i] = a[i] * b[i];
}
```

Where masked execution is preferred or tested, `VectorMask<Float> mask = SPECIES.indexInRange(i, length)` provides an equivalent single-loop formulation; both scalar-tail and masked variants will be verified for identical results on non-multiple-of-8 lengths.

### 4.2 Numerical Equivalence & Precision Rules

1. **Same RNG Sequence:** Draw Gaussian variates using `new Random(seed).nextGaussian()` (cast to `float` batches) so stochastic noise matches `ScalarMonteCarloPricer` rather than introducing RNG-induced variance.
2. **32-bit `float` Lanes + `double` Reduction:** Individual path exponentiation and payoffs run in `FloatVector.SPECIES_256` (`float`), while batch payoff accumulation sums into a `double` accumulator (or per-chunk `reduceLanes(VectorOperators.ADD)` summed in `double`) to prevent floating-point rounding drift across `1,000,000+` simulations.
3. **Edge-Case Parity:** Preserve `T == 0.0` (returns `max(S_0 - K, 0)`), `sigma == 0.0`, null/non-positive validation, and finite output checks.
4. **Off-Heap Compatibility:** `FloatVector.fromMemorySegment(SPECIES, segment, byteOffset, ByteOrder.nativeOrder())` allows Week 2 vector kernels to operate over Week 1 `OffHeapMemoryManager` / `FloatMemoryStore` allocations without duplicating huge heap arrays when benchmarking chunked workloads.

## 5. Team Coordination & Week 2 Schedule

- **Branch synchronization note:** `OptionParameters` and `ScalarMonteCarloPricer` currently reside on `origin/testing-integration` (`1d3a32d`). Once the Team Lead merges Week 1 into `main` (or approves syncing `testing-integration`), `Member-C-Yash` will merge those Week 1 shared models before Day 4 (`VectorMonteCarloPricer`) integration.
- **Day-by-day plan (Member 1):**
  - **Day 1 (Today):** Learn Vector API, study scalar baseline, verify `SPECIES_256` on JDK 25, and publish `docs/VECTOR_API.md`.
  - **Day 2:** Configure `--add-modules jdk.incubator.vector` in `pom.xml` and implement `VectorMathEngine` multiplication kernel + unit tests.
  - **Day 3:** Add vector addition, FMA/scale-add, `EXP`, and `max` operations in `VectorMathEngine` / `VectorOperations`.
  - **Day 4:** Implement `VectorMonteCarloPricer`.
  - **Day 5:** Implement `VectorAccuracyTest` comparing scalar vs. vector outputs across sizes and edge cases.
  - **Day 6:** Verify/fix tail processing edge cases (`length < 8`, non-multiples of 8) and optimize batching.
  - **Day 7:** Finalize Week 2 vector test evidence and documentation for Member 3's comparison report.
