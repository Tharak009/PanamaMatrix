# Week 3 Day 5 — Off-Heap Ingestion Feed Demo & Handoff

**Owner:** Yash (Member 2 / `Member-C-Yash`, `com.panamamatrix.ingestion`)  
**Pinned Baseline:** `08a142a` (`origin/testing-integration`) + Week 3 ingestion Days 1–5

## 1. Delivered Off-Heap Ingestion Components

| Class | Role |
| --- | --- |
| `OffHeapTickLayout` | Fixed `48`-byte, `8`-byte-aligned Panama `StructLayout` (`sequenceId` + `S, K, r, sigma, T`), `long` offset math, `365.0` day-count helper, and allocation-free input validation. |
| `MarketTick` | Validated immutable DTO with `OptionParameters` conversions. |
| `OffHeapTickStore` | Fixed-width `MemorySegment` read/write store (`Arena.ofConfined()` owned or `wrap(...)` borrowed), zero-copy `slice(...)`, and zero-allocation `unpackBatch(...)`. |
| `SeededTickSource` | Reproducible seeded mock market-data feed streaming directly into `OffHeapTickStore` (`writeNext`, `writeBatch`) or `MarketTick`. |
| `OffHeapTickRing` | Preallocated `Arena.ofShared()` Disruptor-style ring with release/acquire slot publishing, contiguous wraparound batch splitting, `REJECT_NEW` / `BLOCK_WITH_TIMEOUT`, and ordered worker-before-`Arena` shutdown. |
| `BackpressurePolicy`, `IngestionMetrics`, `TickBatchHandler` | Policy enum, invariant counters (`submitted == accepted + dropped`, `accepted == processed + failed`), and contiguous slice callback. |
| `TickFeedDemo` | Runnable CLI feed demonstration supporting `--ticks`, `--seed`, `--capacity`, `--batch`, `--policy=reject|block`, and `--mode=paced|saturate`. |

## 2. How to Run the Feed Demo

Run from the repository root (`PanamaMatrix/`):

```powershell
# Default paced feed (1,000 ticks, seed 42, capacity 256, batch 32, zero drops)
java --enable-native-access=ALL-UNNAMED -cp target/classes com.panamamatrix.ingestion.TickFeedDemo

# Burst saturation demo (64 ticks into 16-slot ring under REJECT_NEW -> 16 accepted, 48 dropped)
java --enable-native-access=ALL-UNNAMED -cp target/classes com.panamamatrix.ingestion.TickFeedDemo --mode=saturate --ticks=64 --capacity=16 --batch=8
```

## 3. Observed Demo Output

```text
PanamaMatrix Week 3 Off-Heap Tick Feed Demo (paced, policy=REJECT_NEW, seed=42, capacity=256, batch=32)
Submitted: 1000 | Accepted: 1000 | Dropped: 0 | Processed: 1000 | Failed: 0 (0 batches) | InFlight: 0
First tick: seq=1 spot=100.5710 strike=90.0000 rate=0.0500 vol=0.2088 T=1.2077
Last tick:  seq=1000 spot=102.3304 strike=100.0000 rate=0.0500 vol=0.1981 T=0.9223
Accounting invariants: PASSED
Arena closed: SUCCESS

PanamaMatrix Week 3 Off-Heap Tick Feed Demo (saturate, policy=REJECT_NEW, seed=42, capacity=16, batch=8)
Submitted: 64 | Accepted: 16 | Dropped: 48 | Processed: 16 | Failed: 0 (0 batches) | InFlight: 0
First tick: seq=1 spot=100.5710 strike=90.0000 rate=0.0500 vol=0.2088 T=1.2077
Last tick:  seq=16 spot=98.5509 strike=110.0000 rate=0.0500 vol=0.2074 T=1.3057
Accounting invariants: PASSED
Arena closed: SUCCESS
```

## 4. Automated Test Summary

Executed `mvn clean verify` (JDK `25.0.1`, Maven `3.9.16`, Windows 11 `amd64`):

| Test Suite | Run | Failures | Errors | Skipped | Elapsed |
| --- | ---: | ---: | ---: | ---: | ---: |
| `OffHeapTickStoreTest` | 4 | 0 | 0 | 0 | `0.009 s` |
| `SeededTickSourceTest` | 3 | 0 | 0 | 0 | `0.005 s` |
| `OffHeapTickRingTest` | 5 | 0 | 0 | 0 | `0.021 s` |
| `OffHeapTickRingStressAndLifecycleTest` | 4 | 0 | 0 | 0 | `0.153 s` |
| `TickFeedDemoTest` | 3 | 0 | 0 | 0 | `0.059 s` |
| **Ingestion Package Subtotal** | **19** | **0** | **0** | **0** | **`0.247 s`** |
| **Full Repository (`mvn clean verify`)** | **221** | **0** | **0** | **2** | **`10.546 s` (`BUILD SUCCESS`)** |

*(The 2 skipped tests are the opt-in Week 1 large-memory tests in `FloatMemoryStoreUnitTest` and `MemoryAllocationDemoTest`.)*
