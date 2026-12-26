# PanamaMatrix — Week 1 & Week 2 JShell Live Demonstration

A reusable, zero-narration-friendly **JShell** demonstration invoking the real compiled `PanamaMatrix` classes (`OptionParameters`, `ScalarMonteCarloPricer`, and `VectorMonteCarloPricer`). Designed for LinkedIn screen recordings, mentor demos, and technical interviews.

## Quick Run (VS Code / PowerShell)

From the repository root (`C:\Users\CH .THILAK\PanamaMatrix`):

```powershell
jshell --class-path target/classes --add-modules jdk.incubator.vector demos/linkedin-week1-week2.jsh
```

If your default `PATH` points to an older JDK (for example Java 17), invoke Java 25 explicitly via `JAVA_HOME`:

```powershell
& "$env:JAVA_HOME\bin\jshell.exe" --class-path target/classes --add-modules jdk.incubator.vector demos/linkedin-week1-week2.jsh
```

If `target/classes` is missing or stale, compile first:

```powershell
mvn -DskipTests compile
```

*(Note: `pom.xml` in the root workspace is untracked on `Member-B-Thilak`; do not stage or modify it.)*

## Scenarios Demonstrated

| Test | Scenario | Execution Path | Validation |
|---|---|---|---|
| `TEST 01` | Immediate expiry (`T = 0`) | Deterministic shortcut (delegates to scalar) | Exact `15.0` |
| `TEST 02` | Zero volatility (`sigma = 0`) | Deterministic shortcut (delegates to scalar) | Exact `(100 * e^0.05 - 90) * e^-0.05` (`~14.38935179`) |
| `TEST 03` | Irregular SIMD path count (`100,003`) | Guarded Vector API SIMD | Published IEEE-754 bits `0x4024e3b660c51b92` & rel. err `<= 1e-5` |
| `TEST 04` | One million paths (`1,000,000`) | Guarded Vector API SIMD | Published IEEE-754 bits `0x4024e388992f89c7` & rel. err `<= 1e-5` |
| `TEST 05` | Batch boundary + 1 (`4,097`) | Guarded Vector API SIMD (`4096 + 1`) | Finite prices & rel. err `<= 1e-5` |
| `TEST 06` | Precision-sensitive near-strike (`T = 1e-12`) | **Scalar fallback** (not SIMD) | Bit-exact equality with scalar reference |
| `TEST 07` | Extreme range / discounting (`S0=1e200, r=746`) | **Safe scalar fallback** (not SIMD speed) | `~3.0130105444238e-111` & bit-exact equality |
| `TEST 08` | Seeded repeatability (2 live calls) | Guarded Vector API SIMD | Bit-exact match across invocations |
| `TEST 09` | Invalid simulation count (`paths = 0`) | Input validation | Both reject with `IllegalArgumentException` |

## Important Notes

- **Fallback transparency:** `TEST 01` and `TEST 02` use deterministic short-circuits in `VectorMonteCarloPricer`. `TEST 06` and `TEST 07` trigger guarded scalar fallback (verified in `VectorMonteCarloPricerTest`), **not** SIMD execution.
- **No fabricated numbers:** Every displayed scalar and vector price is computed live from the compiled classes. Reference IEEE-754 bit patterns are used solely for validation.
- **JShell exit status caveat:** JShell's own process exit code is **not** necessarily equivalent to the demo's PASS/FAIL summary — JShell can exit `0` even if a snippet prints `FAIL`. Always inspect the printed `FINAL SUMMARY` line.
- **Benchmarking disclaimer:** Do not cite JShell execution time as benchmark evidence. Official, audited multi-fork JMH results are preserved in [`docs/evidence/member1-independent-final-report/MEMBER1-INDEPENDENT-FINAL-REPORT.md`](../docs/evidence/member1-independent-final-report/MEMBER1-INDEPENDENT-FINAL-REPORT.md).
