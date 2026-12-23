# PROSPECTIVE v3 8GB LOW-MEMORY QUALIFICATION — 100M Pricing

**100M pricing >=4x verdict: PASS.** Heap: `-Xms256m -Xmx1280m` (both arms). Admission: `2.50 GiB` (`2560 MiB`). Normal all-core 0xfff on i5-12450HX, Java 25 SuperWord ON, full JFR/JIT/GC checks preserved (NO NMT/jcmd inside timing arms). Byte-identical `v3-first-demo-pass` Java sources. NOT a replacement for FIRST demonstration.

| Paths | Completed pairs | Eligible pairs | Descriptive median Ã— | â‰¥4Ã— | Eligible mean ratio 95% CI |
|---|---|---|---|---|---|
| 100000000 | 5 | 5 | 6.388 | PASS | [6.287, 6.457] |

| Paths | Block | Scalar ms | SIMD public ms | Ratio | Eligible | Reasons |
|---|---|---|---|---|---|---|
| 100000000 | 1 | 7564.920 | 1175.510 | 6.435 | True |  /  |
| 100000000 | 2 | 7580.186 | 1177.768 | 6.436 | True |  /  |
| 100000000 | 3 | 7557.868 | 1183.174 | 6.388 | True |  /  |
| 100000000 | 4 | 7570.206 | 1201.538 | 6.300 | True |  /  |
| 100000000 | 5 | 7565.296 | 1201.030 | 6.299 | True |  /  |

Large workload admission record `{'admitted': True, 'available': 3124641792, 'required': 2684354560}`. Completed JVMs 10/10 planned; financial/exact gates 10; pricing JIT gates 10. Raw observations 300. Frozen files intact True. No replacement.

No production changes. Protected baseline: v3-first-demo-pass (2ed467f7c7b788514f29df76940612b155724ddc).
