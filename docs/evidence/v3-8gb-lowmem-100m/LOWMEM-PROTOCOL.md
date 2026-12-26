# PROSPECTIVE v3 8GB LOW-MEMORY QUALIFICATION PROTOCOL

**Protected baseline (untouched):**
- Git tag: `v3-first-demo-pass` (`2ed467f7c7b788514f29df76940612b155724ddc`)
- Original math campaign: `D:\panamatrix-qual-v3-math-r2` (`20/20` PASS, `6.827x–7.018x`)
- Original pricing campaign: `D:\panamatrix-qual-v3-quiet` (`20/20` PASS, `8.943x–11.474x`, `100M` median `11.441x`)
- Exploratory NMT diagnostic: `D:\panamatrix-v3-8gb-lowmem-diag`

## Exact Protocol Differences from Original FIRST Demonstration

| Setting | Original `v3-first-demo-pass` (`100M` pricing) | This Prospective Low-Memory Qualification |
|---|---|---|
| Workload scope | `100,003`, `1M`, `10M`, `100M` (40 JVMs) | `100,000,000` only (5 alternating pairs = 10 JVMs) |
| JVM heap flags (both arms) | `-Xms2g -Xmx2g` | `-Xms256m -Xmx1280m` |
| `100M` RAM admission | `3.00 GiB` (`3,072 MiB`) | `2.50 GiB` (`2,560 MiB`, prospective — NOT yet validated) |
| Memory / paging telemetry | `host.csv` (`free_bytes`, CPU, affinity) | Adds `memory-samples.csv` (JVM & Python WS/Private, simultaneous peak) + `paging.csv` (`typeperf -si 1`) |
| NMT / `jcmd` inside timing arms | None | **None** (kept out of official timing arms) |
| Java sources & baseline | `v3` byte-identical | **Byte-identical** (`VectorOperations.java` `17756c83...`, `VectorMonteCarloPricer.java` `6389f9ce...`) |
| JFR / JIT / GC / warmup / correctness | Original frozen | **Unchanged** |
| Emergency stops & timeouts | `256 MiB` RAM, `128 MiB` disk, `600 s`/JVM | **Unchanged** |
| Scheduling | `[0..11]`, `NORMAL_PRIORITY_CLASS`, `Balanced`, AC | **Unchanged** |
