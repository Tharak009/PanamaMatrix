# PanamaMatrix `v3` Low-Memory `100M` Pricing Qualification

This directory preserves the prospective `100,000,000`-path complete option-pricing qualification for the **`v3`** implementation (`v3-first-demo-pass`, commit `2ed467f7c7b788514f29df76940612b155724ddc`) under a lower-memory JVM heap configuration (`-Xms256m -Xmx1280m`) and a prospective **`2.50 GiB`** (`2,560 MiB`) available-system-RAM admission threshold.

> **Scope note:** This is a separate client-focused memory-efficiency qualification. It does **not** replace the original `v3-first-demo-pass` FIRST demonstration (`-Xms2g -Xmx2g`, `3.00 GiB` admission, `11.441×` at `100M`), nor is it the SECOND demonstration.
>
> **Hardware limitation:** All measurements below were collected on a **16 GB RAM** Intel Core i5-12450HX laptop (Windows 11, unrestricted `[0..11]`, `NORMAL_PRIORITY_CLASS`, `Balanced` power plan, AC power, Microsoft OpenJDK `25.0.5.1+2-LTS`). While measured physical RAM drop (`0.99–1.13 GiB`) and simultaneous private commit (`1.16–1.45 GiB`) support the **`2.50 GiB`** threshold by headroom analysis, **the `2.50 GiB` threshold was evaluated on a 16 GB laptop and still requires independent validation on actual 8 GB hardware** (such as an Intel Core i5-10210U with 8 GB RAM).

## Verified Results Summary (`100,000,000` Paths)

- **JVMs completed:** `10/10` (5 alternating `scalarPrice` / `vectorPrice` pairs)
- **Eligible pairs:** **`5/5` PASS** (last-5 warmup CV `0.46%–2.28%`, drift `0.03%–1.46%`)
- **Median speedup:** **`11.618×`** (95% CI `[11.530, 11.741]`, paired range `11.550×–11.729×`)
- **Financial correctness & seeded repeatability:** **10/10 PASS**
- **JIT / JFR readiness:** **10/10 PASS** (full `worker.jfr`, `compilation.xml`, `jit.log`, `gc.log` preserved locally; no NMT/`jcmd` inside timing arms)
- **Java source identity:** Byte-identical to `v3-first-demo-pass`:
  - `VectorOperations.java`: `17756c8314d4c8827b6de3f966eddc0c8d099d807c8dacd14262896eaad72d28`
  - `VectorMonteCarloPricer.java`: `6389f9ced29c0739a917fdd22167edc33bfcfcad6818713fa50f2d8b11b3102d`

| Block | Scalar ms | SIMD ms | Speedup | Eligible | Scalar sys drop (MiB) | Vector sys drop (MiB) | Simultaneous peak `JVM+Py` Private (MiB) |
|---:|---:|---:|---:|---|---:|---:|---:|
| 1 | 5,296.987 | 451.633 | **11.729×** | True | 1,098.1 | 1,014.2 | 1,476.8 (`S`) / 1,186.3 (`V`) |
| 2 | 5,293.919 | 457.880 | **11.562×** | True | 1,119.1 | 1,066.2 | 1,479.1 (`S`) / 1,192.2 (`V`) |
| 3 | 5,317.728 | 453.714 | **11.720×** | True | 1,089.6 | 1,128.1 | 1,479.9 (`S`) / 1,188.2 (`V`) |
| 4 | 5,311.230 | 457.164 | **11.618×** | True | 1,155.0 | 1,072.1 | 1,458.3 (`S`) / 1,188.1 (`V`) |
| 5 | 5,284.734 | 457.542 | **11.550×** | True | 1,135.6 | 1,080.9 | 1,479.7 (`S`) / 1,191.3 (`V`) |

## GC & Paging Observations

- `scalarPrice` performed `30` quick G1 Full GC compactions per JVM (`242.7–318.9 ms` total pause across `175–210 s`, ~`0.14%` of wall time) due to `ScalarMonteCarloPricer`'s `762.9 MiB` `double[]` humongous allocation under `-Xmx1280m` — identical count to `-Xms2g -Xmx2g` with zero OOMs or instability.
- `vectorPrice` performed **`0` Full GCs** (`947–948 MiB` heap cap, `16.7–23.1 ms` young GC total).
- Paging `Page Reads/sec` averaged `0.5–11.3/s` (`scalarPrice`) and `1.3–2.8/s` (`vectorPrice`), indicating no sustained swap thrashing.

## Included Files & Archival

- `LOWMEM-PROTOCOL.md` — Exact differences from `v3-first-demo-pass`.
- `LOWMEM-MEMORY-SUMMARY.json` — Per-JVM memory, GC, and paging metrics (`WorkingSet`, `PrivateBytes`, simultaneous `JVM+Py` peaks, system free-RAM drop).
- `run_lowmem_qual.py`, `pricing/run.py`, `pricing/analyze.py`, `pricing/inline_proof.py`, `pricing/math_support.py` — Reproducible scripts.
- `pricing/` CSVs, acceptance decision, correctness, JIT/JFR reports, and frozen manifests.
- `SHA256-MANIFEST.txt` — Integrity checksums for all files in this directory.
- Large per-JVM raw logs (`.jfr`, `compilation.xml`, `jit.log`, `gc.log`, `host.csv`, `paging.csv`, `memory-samples.csv`) remain preserved locally in `D:\panamatrix-v3-8gb-lowmem-qualification` and are omitted from Git history.

## Cross-Device 8 GB Transfer Package

- Archive: `candidate-package-v3-8gb-lowmem.zip` (`5,587,632 B`, SHA-256 `b6f40202d88c221452c1af832ecbac25788a0eb8083b5f55722785d3c835c4aa`, `168` verified files).
