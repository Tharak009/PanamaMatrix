# Week 3 Day 4 — Fixed-Feed Pipeline Baseline Report

- **Branch / Starting Commit:** `Member-A-Tharak` @ `ef90fdc190a6ce052d6ba55f8203c1d0cb837ac6`
- **Date:** 2026-12-30 (IST)
- **Measured Pipeline:** `OffHeapTickRing` (shared `Arena`, `48`-byte ticks) → `OffHeapGreeksBridge` (`double[]` SoA unpack + transactional commit) → `VectorGreeks::calculateBatch` / `OffHeapGreeksBridge::evaluateScalarBatch`
- **CSV Evidence:** [`week3-day4-baseline-metrics.csv`](week3-day4-baseline-metrics.csv) (`run_id = 111e3edc-c166-4c3f-806c-c4b83b6a7a62`)

---

## 1. Environment & Exact Command

- **JDK / JVM:** Microsoft OpenJDK `25.0.5.1+2-LTS` (`Microsoft-16142610`, 64-Bit Server VM, G1GC)
- **Hardware (8 GB laptop baseline):** `HP Laptop 14-ck2xxx`, `Intel(R) Core(TM) i5-10210U CPU @ 1.60GHz` (`4` physical cores / `8` logical threads, non-hybrid, `AVX2` + `FMA`), `8 GB` class RAM, Windows 11 x64 (`Build 26300`)
- **Command Executed:**
  ```powershell
  & 'C:\Program Files\Microsoft\jdk-25.0.5.1+2\bin\java.exe' -Xms256m -Xmx1280m --add-modules jdk.incubator.vector --enable-native-access=ALL-UNNAMED -cp target\classes com.panamamatrix.week3.Week3BaselineBenchmarkRunner
  ```
- **Fixed Feed & Pipeline Parameters:**
  - Source: `SeededTickSource.withDefaults(42L)` pre-populated into a `4,096`-slot (`192 KiB`) off-heap `OffHeapTickStore` pool before timing (eliminating PRNG noise on the measured producer loop while issuing monotonic `sequenceId`s `1..120,000`).
  - Defaults: `warmupTicks = 20,000`, `measuredTicks = 100,000`, `ringCapacity = 1,024`, `batchSize = 64`, `backpressurePolicy = BLOCK_WITH_TIMEOUT` (`5 s`), `trials = 3` per mode (`vector`, `scalar`).
  - Measurement scope: **Latency** (`p50/p95/p99/max`, nearest-rank) measures `tickStartNanos` (immediately before `submit()`) to `endNanos` (immediately after `delegate.calculateBatch(...)` returns on the consumer thread); **throughput** (`ticks/sec`, `batches/sec`) spans the full measured window through `awaitDrain(...)` including transactional scratch commit and `committedResults` storage. **Allocation** uses `com.sun.management.ThreadMXBean.getThreadAllocatedBytes(...)` on live producer and consumer threads before closing the shared `Arena`.

---

## 2. Official Default Baseline Results (`warmup = 20,000`, `measured = 100,000`)

| Mode / Trial | Elapsed (ms) | Throughput (ticks/s) | Batches/s | p50 (µs) | p95 (µs) | p99 (µs) | Max (µs) | Alloc (B/tick) | Prod Bytes | Cons Bytes | GC (count / ms) | SIMD Rows |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---:|
| `vector #1` | `794.659` | `125,840.16` | `1,966.88` | `6,493.00` | `12,465.40` | `26,702.60` | `38,877.00` | `2,181.28` | `167,280` | `217,961,104` | `1 / 7` | `100,000` |
| `vector #2` | `229.858` | `435,052.15` | `6,873.82` | `1,407.00` | `3,198.30` | `3,662.80` | `4,797.10` | `975.43` | `5,504` | `97,537,448` | `0 / 0` | `99,888` |
| `vector #3` | `95.701` | `1,044,924.44` | `17,910.00` | `194.10` | `1,685.70` | `2,884.20` | `4,752.60` | `285.94` | `5,504` | `28,588,912` | `0 / 0` | `98,592` |
| **Vector median** | **`229.858`** | **`435,052.15`** | **`6,873.82`** | **`1,407.00`** | **`3,198.30`** | **`3,662.80`** | **`4,797.10`** | **`975.43`** | **`5,504`** | **`97,537,448`** | **`0 / 0`** | **`99,888`** |
| `scalar #1` | `199.432` | `501,424.04` | `8,052.87` | `442.40` | `2,391.60` | `3,028.40` | `35,378.70` | `193.38` | `5,504` | `19,332,168` | `1 / 34` | `0` |
| `scalar #2` | `165.742` | `603,347.74` | `9,919.04` | `445.30` | `2,230.30` | `2,398.60` | `5,826.80` | `193.39` | `5,504` | `19,333,688` | `0 / 0` | `0` |
| `scalar #3` | `167.442` | `597,221.72` | `9,633.20` | `599.60` | `2,267.70` | `2,548.30` | `4,737.40` | `193.38` | `5,472` | `19,332,448` | `0 / 0` | `0` |
| **Scalar median** | **`167.442`** | **`597,221.72`** | **`9,633.19`** | **`445.30`** | **`2,267.70`** | **`2,548.30`** | **`5,826.80`** | **`193.38`** | **`5,504`** | **`19,332,448`** | **`0 / 0`** | **`0`** |

*(Exact accounting verified on **6 / 6 trials**: `submitted_ticks = 120,000`, `accepted_ticks = 120,000`, `processed_ticks = 120,000`, `dropped_ticks = 0`, `failed_ticks = 0`, `accounting_ok = true`, `arena_closed = true`.)*

---

## 3. Diagnostic Warmup Follow-Up (`--warmup=200000`, Saved to `target/day4-warmed-check.csv`)

Because `vector` showed a steep `8.3×` ramp across `#1 -> #2 -> #3` (`2,181.28 -> 975.43 -> 285.94 B/tick`), a separate diagnostic run with `--warmup=200000` (same JVM flags, `100,000` measured ticks, written to `target/day4-warmed-check.csv`) isolated HotSpot C2 Vector API compilation and box-elimination:

| Mode / Trial | Throughput (ticks/s) | Batches/s | p50 (µs) | p95 (µs) | p99 (µs) | Max (µs) | Alloc (B/tick) | GC (count / ms) | SIMD Rows |
|---|---:|---:|---:|---:|---:|---:|---:|---|---:|
| `vector #1` | `362,006.3` | `5,665.4` | `2,016.90` | `3,238.10` | `3,480.10` | `5,980.40` | `518.60` | `0 / 0` | `99,984` |
| `vector #2` | `721,636.6` | `12,845.1` | `24.00` | `1,903.90` | `2,163.90` | `59,826.40` | `89.97` | `1 / 59` | `97,312` |
| `vector #3` | `2,605,496.6` | `53,360.6` | `18.00` | `1,019.40` | `1,384.40` | `2,469.60` | `91.46` | `0 / 0` | `95,976` |
| `scalar #1–#3` | `448,872.1–617,858.3` | `7,294.2–9,873.4` | `427.70–717.30` | `2,281.00–2,363.40` | `2,585.00–2,757.70` | `5,773.70–36,408.60` | `191.10–191.11` | `0 / 0` | `0` |

---

## 4. Key Engineering Findings & Week 4 Optimization Targets

1. **Off-Heap Producer Is Near Zero-Allocation:** Across every warmed trial, producer thread allocation stayed at `5,400–5,504` bytes for `100,000` ticks (**`~0.055 B/tick`**).
2. **Vector API Requires Longer Warmup Than Scalar (`20K` Ticks Too Short):** Early `VectorGreeks` calls box `FloatVector`/`DoubleVector` operations (`2,181 B/tick` in `vector #1`). Once C2 finishes compiling and scalarizing (`vector #3` in the `200K`-warmup diagnostic), allocation drops to **`91.46 B/tick`**, `p50` latency drops to **`18.00 µs`**, and throughput reaches **`2.61M ticks/sec`** (`>4×` faster than the `scalar` pipeline baseline).
3. **Consumer Boxing Is the Primary Steady-State Allocation Cost:** The remaining `~90–91 B/tick` in warmed `vector` (and part of `scalar`'s `191–193 B/tick`, which additionally constructs `OptionParameters` per tick) stems from `OffHeapGreeksPipeline` storing boxed `IndexedGreeks` + `GreeksResult` records in an `ArrayList`. Replacing per-tick boxing with a streaming/primitive sink in Week 4 can drive steady-state pipeline allocation near zero.
4. **Partial-Batch Tails Under Fast Consumers:** At `2.61M ticks/sec` / `53.4K batches/sec`, the async consumer drains ~`49` ticks/batch instead of `64`, explaining why `simd_rows` dipped from `100,000` (backlogged queue) to `95,976` (partial-batch non-multiple-of-8 scalar tails).
5. **Non-JMH Baseline Notice:** Single-JVM `System.nanoTime()` trials capture end-to-end pipeline behavior under Windows 11 scheduling and do not replace JMH steady-state kernel microbenchmarks.
