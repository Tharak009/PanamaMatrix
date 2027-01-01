# Week 4 Day 6 — CLI Feed Settings, Limits & Safe Defaults

**Owner:** Yash (Member 2 / `Member-C-Yash`, `com.panamamatrix.ingestion`)  
**Deliverable:** Validated CLI feed settings for tick count, seed, and ring capacity with reusable argument parsing for both `TickFeedDemo` and the Week 4 CLI entry point.

## 1. CLI Options, Safe Defaults & Validation Limits

Implemented in `com.panamamatrix.ingestion.TickFeedSettings`:

| Setting | CLI Flags | Safe Default | Enforced Limits | Notes |
| --- | --- | --- | --- | --- |
| Tick Count | `--ticks`, `--tick-count` | `1,000` | `[1, 10,000,000]` | Prevents runaway CLI execution on extreme or non-positive counts. |
| PRNG Seed | `--seed` | `42` | Valid signed `64-bit long` | Matches deterministic Week 1–3 benchmark baseline. |
| Ring Capacity | `--capacity`, `--ring-capacity` | `4,096` (`192 KiB` off-heap) | Power of two in `[1, 1,048,576]` (`48 MiB` off-heap) | Matches `OffHeapTickRing.MAX_CAPACITY`. |
| Batch Size | `--batch`, `--batch-size` | `64` | `[1, 65,536]` | Maximum ticks drained per batch callback. |
| Backpressure | `--policy` | `reject` (`REJECT_NEW`) | `reject\|reject_new\|block\|block_with_timeout` | Case-insensitive policy parsing. |
| Wait Timeout | `--backpressure-timeout-ms` | `500 ms` | `[0, 60,000] ms` | Used when `--policy=block` is selected. |

*Note:* `TickFeedDemo` keeps its Week 3 Day 5 baseline defaults (`capacity=256`, `batch=32`, `mode=paced`) while delegating all feed flag parsing, limits, ring allocation, and seeded source creation to `TickFeedSettings`.

## 2. Integration API for Unified Week 4 CLI (`Member-A-Tharak`)

Both `--flag=value` and `--flag value` syntaxes are supported, and alias collisions (e.g., passing both `--ticks` and `--tick-count`) or missing/blank values throw `IllegalArgumentException`:

```java
TickFeedSettings.ParseResult parsed = TickFeedSettings.parseKnown(args);
if (parsed.helpRequested()) {
    System.out.println(TickFeedSettings.helpText());
}
TickFeedSettings feed = parsed.settings();
List<String> cliAndCollectorArgs = parsed.unrecognizedArgs();
```

Use `feed.allocateRing()` and `feed.newSeededSource()` to instantiate the bounded off-heap ring and deterministic market feed directly from validated settings.
