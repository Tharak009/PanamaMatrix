# Day 7 Evidence Bundle — PanamaMatrix `v3` FIRST Demonstration

This directory preserves compact, auditable qualification evidence for the **Member 1 (`Member-B-Thilak`)** Java 25 Vector API `v3` implementation across **two separate completed qualification campaigns** on Intel Core i5-12450HX (Windows 11, unrestricted logical CPU affinity `[0..11]`, `NORMAL_PRIORITY_CLASS`, `Balanced` power plan, Microsoft OpenJDK `25.0.5.1+2-LTS`).

> **Ownership note:** Member 3 owns the assigned team benchmarking and verification deliverables. This directory is supplementary Member 1 implementation validation and does **not** replace or claim ownership of Member 3's work.

## Campaigns (Kept Strictly Separate)

| Subdirectory | Original local path | Scope | Completion | Raw folder size (archived externally) |
|---|---|---|---|---:|
| [`math-r2/`](math-r2/) | `D:\panamatrix-qual-v3-math-r2\math` | Mathematical SIMD (`100,003`–`100M`, 40 JVMs, standalone PowerShell) | **20/20 eligible PASS** (`6.827×–7.018×`) | `1,349.8 MiB` |
| [`pricing-quiet/`](pricing-quiet/) | `D:\panamatrix-qual-v3-quiet\pricing` | Complete public pricing (`100,003`–`100M`, 40 JVMs, standalone PowerShell) | **20/20 eligible PASS** (`8.943×–11.474×`) | `1,431.6 MiB` |

Both campaigns executed byte-identical Member 1 sources:
- `src/main/java/com/panamamatrix/vector/VectorOperations.java`: SHA-256 `17756c8314d4c8827b6de3f966eddc0c8d099d807c8dacd14262896eaad72d28`
- `src/main/java/com/panamamatrix/vector/VectorMonteCarloPricer.java`: SHA-256 `6389f9ced29c0739a917fdd22167edc33bfcfcad6818713fa50f2d8b11b3102d`

Unchanged baseline references matched production commit `241006ef78cb2d43e4d20edc9b163af67f84888c`:
- `src/main/java/com/panamamatrix/OptionParameters.java`: SHA-256 `adec278074d3dac2b8caeb9f91a2f80694c9efbf7ca6a106480cc4af935add9d`
- `src/main/java/com/panamamatrix/ScalarMonteCarloPricer.java`: SHA-256 `3fcb7088857c93d92b07a34dc452126a89e1acbe20149ffed9736fc278645b0c`

## Included Files

- `DAY7-V3-VALIDATION-REPORT.md` — Concise 12-section Day 7 validation report.
- `SHA256-MANIFEST.txt` — SHA-256 checksums for the qualified Java sources and all files in this directory.
- `math-r2/` — Summary CSV, per-pair fork statistics CSV, per-process outcomes CSV, raw trials CSV, protocol files, `ENVIRONMENT.json`, `FROZEN-MANIFEST.json`, `LARGE-ADMISSION.json`, `CAMPAIGN-STATUS.json`, and extraction/execution logs. *(Note: `EXECUTION-OUTCOME.json` was not emitted in `math-r2` because `math/run.py` and `math/analyze.py` were invoked directly from PowerShell; `CAMPAIGN-STATUS.json` and `ANALYSIS.log` confirm completion.)*
- `pricing-quiet/` — Acceptance decision report, final pricing report, financial correctness report, JIT evidence summary, per-pair fork statistics CSV, per-process outcomes CSV, raw trials CSV, protocol files, `ENVIRONMENT.json`, `FROZEN-MANIFEST.json`, `LARGE-ADMISSION.json`, `CAMPAIGN-STATUS.json`, `EXECUTION-OUTCOME.json`, and logs.

## Large Raw Evidence Archival

Per-JVM JFR recordings (`.jfr`), full compilation XML (`compilation.xml`), `jit.log`, `gc.log`, and `host.csv` files (`1.35 GiB` math + `1.43 GiB` pricing) are intentionally **not** committed into ordinary Git history. They remain preserved locally intact and should be attached to a GitHub Release asset (or Git LFS) if full remote raw-log archival is requested.

## Reproducing the Results

1. Ensure Windows 11 x64, AVX2/FMA CPU, Microsoft OpenJDK `25.0.5.1+2-LTS` (`JAVA_HOME`), Python 3 with `psutil`, AC power, normal priority, full inherited CPU affinity, and `≥ 3 GiB` free RAM for `100M` pricing (`≥ 2 GiB` for `100M` math).
2. Run unit and correctness checks on this branch:
   ```powershell
   mvn test
   ```
   Expected: `Tests run: 58, Failures: 0, Errors: 0, Skipped: 0`.
3. To reproduce the frozen qualification campaigns, use the self-contained `candidate-package-v3.zip` (SHA-256 `ca49b69b9f6ea90aa0f3baa8464843cec1e37d016bf61bda73618c387e7eaaf3`), verify with `python run_client.py --verify`, and execute from a standalone PowerShell window outside heavy IDE/browser load:
   ```powershell
   python run_client.py --execute "<new-output-directory>"
   ```
