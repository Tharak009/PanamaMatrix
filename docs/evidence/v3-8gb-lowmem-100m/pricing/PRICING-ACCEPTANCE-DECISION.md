# PROSPECTIVE v3 8GB LOW-MEMORY QUALIFICATION — 100M Pricing

**100M pricing >=4x verdict: PASS.** Heap: `-Xms256m -Xmx1280m` (both arms). Admission: `2.50 GiB` (`2560 MiB`). Normal all-core 0xfff on i5-12450HX, Java 25 SuperWord ON, full JFR/JIT/GC checks preserved (NO NMT/jcmd inside timing arms). Byte-identical `v3-first-demo-pass` Java sources. NOT a replacement for FIRST demonstration.

| Paths | Completed pairs | Eligible pairs | Descriptive median Ã— | â‰¥4Ã— | Eligible mean ratio 95% CI |
|---|---|---|---|---|---|
| 100000000 | 5 | 5 | 11.618 | PASS | [11.530, 11.741] |

| Paths | Block | Scalar ms | SIMD public ms | Ratio | Eligible | Reasons |
|---|---|---|---|---|---|---|
| 100000000 | 1 | 5296.987 | 451.633 | 11.729 | True |  /  |
| 100000000 | 2 | 5293.919 | 457.880 | 11.562 | True |  /  |
| 100000000 | 3 | 5317.728 | 453.714 | 11.720 | True |  /  |
| 100000000 | 4 | 5311.230 | 457.164 | 11.618 | True |  /  |
| 100000000 | 5 | 5284.734 | 457.542 | 11.550 | True |  /  |

Large workload admission record `{'admitted': True, 'available': 4284424192, 'required': 2684354560}`. Completed JVMs 10/10 planned; financial/exact gates 10; pricing JIT gates 10. Raw observations 300. Frozen files intact True. No replacement.

No production changes. Protected baseline: v3-first-demo-pass (2ed467f7c7b788514f29df76940612b155724ddc).
