# Week 3 Day 1 — Off-Heap Tick Layout, Capacity & Arena Ownership Contract

**Owner:** Yash (Member 2 — Off-Heap Ingestion & Lifecycle, `Member-C-Yash`)  
**Pinned Baseline:** `08a142a` (`origin/testing-integration`, Week 2 integration PR #10)  
**Target Package:** `com.panamamatrix.ingestion` (reusing `com.panamamatrix.memory` & `com.panamamatrix.OptionParameters`)  
**Reviewed Against:**
- `docs/week3/WEEK3_DAY1_INTEGRATION_CONTRACT.md` (`Member-A-Tharak`, `4bdebd5`)
- `docs/week3/GREEKS-API-CONTRACT.md` (`Member-B-Thilak`, `2dcfd0e`)

---

## 1. Sign-Off on Shared Integration & Greeks Decisions

All five open Yash checklist items from `WEEK3_DAY1_INTEGRATION_CONTRACT.md` (§7) and the handoff in `GREEKS-API-CONTRACT.md` are **confirmed**:

1. **48-Byte `double + long` Tick Struct:** Confirmed `48` bytes per tick (`JAVA_LONG` `sequence_id` + `5 × JAVA_DOUBLE` `S, K, r, sigma, T`) rather than narrowing to `FloatMemoryStore`'s 4-byte `float` elements, preserving full `double` precision for `OptionParameters` and analytical/SIMD Greeks.
2. **8-Byte Alignment & Bounded Slice Validation:** Confirmed `ValueLayout.JAVA_DOUBLE.byteAlignment()` (`8` bytes), `long` byte-offset arithmetic (`slotIndex * 48L`), live-scope checks, and `MemorySegment.asSlice(...)` bounds validation (`byteSize >= batchLength * 48L`).
3. **Fixed Ring Capacity & Backpressure Policy:** Confirmed power-of-2 bounded capacity (`capacity` slots preallocated off-heap) with explicit backpressure (`REJECT_NEW` drop-with-counter default and optional `BOUNDED_WAIT`), enforcing `submittedTicks == acceptedTicks + droppedTicks` and `acceptedTicks == processedTicks` after drain.
4. **Arena Ownership & Pre-Close Drain Barrier:** Confirmed `Arena.ofConfined()` for single-thread `OffHeapTickStore` / staging slices and `Arena.ofShared()` with an ordered shutdown barrier (`stopAccepting()` → drain & join all workers → `Arena.close()`) for multi-thread Disruptor ring ingestion.
5. **Tick-to-Option Field Mapping:** Confirmed mapping raw spot ticks (`sequenceId`, `spot`, `timestampDays`) against option snapshot metadata (`strike`, `rate`, `volatility`, `expiryDays`) using `T = (expiryDays - timestampDays) / 365.0` (with `OptionParameters`-equivalent finite/range validation before writing to native memory).

---

## 2. Fixed Off-Heap Tick Binary Layout (`48` Bytes)

Every tick slot occupies **`48` contiguous bytes**, aligned to **`8` bytes** (`ValueLayout.JAVA_DOUBLE.byteAlignment()`):

| Offset (bytes) | Size (bytes) | FFM Layout | Field | Domain / Validation |
|---:|---:|---|---|---|
| `+0` | `8` | `ValueLayout.JAVA_LONG` | `sequenceId` | Monotonic caller/ingress sequence ID (`>= 0` or deterministic fixture ID e.g. `1001..1024`), preserved 1:1 to output |
| `+8` | `8` | `ValueLayout.JAVA_DOUBLE` | `spot` (`S`) | Finite, strictly positive (`> 0.0`) |
| `+16` | `8` | `ValueLayout.JAVA_DOUBLE` | `strike` (`K`) | Finite, strictly positive (`> 0.0`) |
| `+24` | `8` | `ValueLayout.JAVA_DOUBLE` | `rate` (`r`) | Finite continuously compounded annual decimal (`0.0` and negative rates allowed) |
| `+32` | `8` | `ValueLayout.JAVA_DOUBLE` | `volatility` (`sigma`) | Finite, nonnegative (`>= 0.0`) |
| `+40` | `8` | `ValueLayout.JAVA_DOUBLE` | `timeToMaturityYears` (`T`) | Finite, nonnegative (`>= 0.0`, `calendarDays / 365.0`) |

- **Total Struct Size:** `8 + 5 × 8 = 48` bytes (`TICK_BYTE_STRIDE = 48L`).
- **Alignment & Padding:** Every field offset (`0, 8, 16, 24, 32, 40`) is naturally 8-byte aligned with **zero internal or trailing padding** (`48 % 8 == 0`), so consecutive slots `slotIndex * 48L` remain 8-byte aligned across the entire `MemorySegment`.
- **Canonical Panama `StructLayout`:**

```java
public static final StructLayout TICK_LAYOUT = MemoryLayout.structLayout(
        ValueLayout.JAVA_LONG.withName("sequenceId"),
        ValueLayout.JAVA_DOUBLE.withName("spot"),
        ValueLayout.JAVA_DOUBLE.withName("strike"),
        ValueLayout.JAVA_DOUBLE.withName("rate"),
        ValueLayout.JAVA_DOUBLE.withName("volatility"),
        ValueLayout.JAVA_DOUBLE.withName("timeToMaturityYears")
);
public static final long TICK_BYTE_SIZE = TICK_LAYOUT.byteSize(); // 48L
public static final long TICK_ALIGNMENT = ValueLayout.JAVA_DOUBLE.byteAlignment(); // 8L
```

---

## 3. Capacity, Addressing & Bounds Rules

1. **64-bit Offset Arithmetic:** All slot offsets use `long` multiplication (`Math.multiplyExact(slotIndex, TICK_BYTE_SIZE)`) so large off-heap allocations never suffer 32-bit `int` overflow.
2. **Power-of-2 Ring Capacity:**
   - Ring buffer capacities (`capacitySlots`) must be a positive power of 2 (`capacitySlots >= 1 && (capacitySlots & (capacitySlots - 1)) == 0`).
   - Slot lookup uses mask wraparound (`slotIndex = sequence & (capacitySlots - 1)`), eliminating modulo division on the hot path.
   - Recommended defaults:
     - Unit / smoke tests & deterministic `24`-tick fixture staging: `32` or `64` slots (`1,536` or `3,072` bytes).
     - Default CLI / sustained pipeline ring capacity: `4096` slots (`196,608` bytes ≈ `192 KiB`), configurable up to a validated ceiling (e.g., `1 << 20` = `1,048,576` slots = `48 MiB` off-heap) so tests cannot exhaust host RAM by accident.
3. **Zero-Copy Batch Slice Handoff:**
   - Contiguous batch reads pass a bounded slice `segment.asSlice(startSlot * TICK_BYTE_SIZE, batchLength * TICK_BYTE_SIZE)` to `OffHeapGreeksBridge.evaluateSlice(...)`.
   - When a batch wraps around the end of the ring buffer (`startSlot + batchLength > capacitySlots`), the consumer splits the drain into at most **two contiguous slices**: `[startSlot, capacitySlots)` followed by `[0, remaining)`.
4. **Input Validation Before Write:**
   - Reject null segments/inputs with `NullPointerException`.
   - Reject negative/out-of-range slot indexes or batch lengths with `IndexOutOfBoundsException` / `IllegalArgumentException`.
   - Reject non-finite or out-of-domain financial fields (`S <= 0`, `K <= 0`, `!Double.isFinite(r)`, `sigma < 0`, `T < 0`) **before** writing any byte to the off-heap slot, leaving existing slot contents untouched (`rejectedTicks` / exception as configured).
   - Reject misaligned segments (`segment.address() % 8 != 0`), unaligned byte sizes (`byteSize % 48 != 0`), or read-only segments on write with `IllegalArgumentException`.

---

## 4. Arena Ownership, Threading & Shutdown Lifecycle

| Component | Planned Day | Arena Kind | Ownership & Thread Rule |
|---|---|---|---|
| `OffHeapTickStore` (fixed-width slot/batch reader & writer) | Day 2 | `Arena.ofConfined()` (when self-allocated) or caller-borrowed `MemorySegment` | Single owning thread; cross-thread access throws `WrongThreadException`. |
| `SeededTickSource` (deterministic feed & `deterministic-ticks-v1.csv` adapter) | Day 2 | Heap-free / caller-supplied slot target | Produces deterministic ticks into `OffHeapTickStore` or `OffHeapTickRing`. |
| `OffHeapTickRing` (preallocated Disruptor-style ring buffer) | Day 3 | `Arena.ofShared()` | Producer thread(s) claim/write slots; consumer thread reads/drains slots via volatile sequence barriers without copying to heap objects. |

### Mandatory Shutdown & Arena Release Order

Closing an `Arena` while a worker still reads a slot causes `IllegalStateException` or unsafe access races. Every pipeline lifecycle must enforce:

1. **Close Ingress Gate (`stopAccepting()`):** Subsequent `offer` / `submit` calls return `false` (no new slots claimed).
2. **Drain & Join Consumers (`awaitDrain` / `close()`):** Signal consumer worker(s) to drain all published/accepted sequences (`consumerSeq < producerSeq`), then `join()` / `awaitTermination` until every worker thread has exited.
3. **Close `Arena` Once (`Arena.close()`):** Guarded by an atomic `closed` flag so `close()` is idempotent on the coordinator thread, releases off-heap memory only after `activeWorkers == 0`, and guarantees any subsequent read/write throws `IllegalStateException`.

---

## 5. Backpressure & Tick Accounting Invariant

Every tick entering the pipeline is accounted for with monotonic counters (`AtomicLong` or `long` fields):

- `submittedTicks`: total ingress attempts while accepting.
- `acceptedTicks`: ticks successfully written into a preallocated off-heap slot.
- `droppedTicks`: ticks rejected due to full ring under `REJECT_NEW` (or bounded wait timeout under `BOUNDED_WAIT`).
- `processedTicks`: ticks completely drained and successfully evaluated by the consumer / Greeks callback.
- `failedTicks`: ticks belonging to batches that threw `ArithmeticException` during evaluation.
- `failedBatches`: count of batch evaluations that threw `ArithmeticException` (each increments `failedBatches` by `1` and `failedTicks` by the affected batch length).

**Required Invariants at Quiescent Drain & Shutdown:**
- `submittedTicks == acceptedTicks + droppedTicks`
- `acceptedTicks == processedTicks + failedTicks` (`inFlight == 0`)
- No unbounded JVM heap queue fallback under ring saturation.

---

## 6. Planned Week 3–4 Deliverables (`com.panamamatrix.ingestion`)

| Day | Planned Deliverable |
|---|---|
| **Day 1 (Today)** | Finalize `OFFHEAP-INGESTION-CONTRACT.md` and confirm integration checklist with Tharak & Thilak. |
| **Day 2** | Implement `TickRecord` / `OffHeapTickLayout`, `OffHeapTickStore` (fixed 48-byte `MemorySegment` read/write), and `SeededTickSource` + unit tests. |
| **Day 3** | Implement `OffHeapTickRing` (preallocated Disruptor-style ring with sequence barriers, wraparound, and `REJECT_NEW` / `BOUNDED_WAIT` backpressure). |
| **Day 4** | Add wraparound, producer-pressure, invalid-input, segment-lifetime, and ordered-shutdown tests (`OffHeapTickRingTest`). |
| **Day 5** | Verify exact accounting (`submitted == accepted + dropped`, `accepted == processed`), hand off runnable feed demo, and prepare Week 3 PR to `testing-integration`. |
| **Days 6–10 (Week 4)** | Add CLI feed settings (`--ticks`, `--seed`, `--capacity`), pipeline counters/timestamps, peak-memory/sustained-load lifecycle & saturation rehearsal, and final native/ingestion sign-off. |
