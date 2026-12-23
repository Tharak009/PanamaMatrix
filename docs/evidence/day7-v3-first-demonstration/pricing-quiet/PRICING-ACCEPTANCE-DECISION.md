# Stage 2 â€” complete pricing acceptance

**Personal â‰¥4Ã— overall PASS.** Normal all-core 0xfff on i5-12450HX, Java 25 SuperWord ON, 1 harness worker and unchanged public vector pool concurrency. Original Week 1 and verified final public methods include all RNG/allocation/guard/fallback and scheduling overhead. No prepared arrays. Fixed common heap 256 MiB through 10M; separate 2 GiB 100M admission.

| Paths | Completed pairs | Eligible pairs | Descriptive median Ã— | â‰¥4Ã— | Eligible mean ratio 95% CI |
|---|---|---|---|---|---|
| 100003 | 5 | 5 | 8.943 | PASS | [8.836, 8.981] |
| 1000000 | 5 | 5 | 10.991 | PASS | [10.893, 11.054] |
| 10000000 | 5 | 5 | 11.474 | PASS | [11.325, 11.557] |
| 100000000 | 5 | 5 | 11.441 | PASS | [11.311, 11.720] |

| Paths | Block | Scalar ms | SIMD public ms | Ratio | Eligible | Reasons |
|---|---|---|---|---|---|---|
| 100003 | 1 | 5.303 | 0.597 | 8.875 | True |  /  |
| 100003 | 2 | 5.367 | 0.600 | 8.951 | True |  /  |
| 100003 | 3 | 5.373 | 0.600 | 8.953 | True |  /  |
| 100003 | 4 | 5.353 | 0.599 | 8.943 | True |  /  |
| 100003 | 5 | 5.333 | 0.605 | 8.820 | True |  /  |
| 1000000 | 1 | 53.518 | 4.848 | 11.040 | True |  /  |
| 1000000 | 2 | 53.800 | 4.880 | 11.024 | True |  /  |
| 1000000 | 3 | 53.312 | 4.850 | 10.991 | True |  /  |
| 1000000 | 4 | 53.402 | 4.901 | 10.896 | True |  /  |
| 1000000 | 5 | 53.231 | 4.877 | 10.915 | True |  /  |
| 10000000 | 1 | 532.360 | 47.067 | 11.311 | True |  /  |
| 10000000 | 2 | 535.397 | 46.662 | 11.474 | True |  /  |
| 10000000 | 3 | 531.934 | 46.757 | 11.377 | True |  /  |
| 10000000 | 4 | 540.498 | 46.912 | 11.521 | True |  /  |
| 10000000 | 5 | 540.393 | 46.906 | 11.521 | True |  /  |
| 100000000 | 1 | 5340.613 | 471.585 | 11.325 | True |  /  |
| 100000000 | 2 | 5379.183 | 459.217 | 11.714 | True |  /  |
| 100000000 | 3 | 5373.214 | 469.648 | 11.441 | True |  /  |
| 100000000 | 4 | 5374.502 | 469.896 | 11.438 | True |  /  |
| 100000000 | 5 | 5384.031 | 461.699 | 11.661 | True |  /  |

Large workload initial/matrix admission record `{'admitted': True, 'available': 6727610368, 'required': 3221225472}`. Completed JVMs 40/40 planned; financial/exact gates 40; pricing JIT gates 40. Raw observations 1200. Frozen files intact True. No replacement.

Timing and JIT evidence apply to the instrumented normal all-core configuration; host counters do not prove residency, thermal or frequency behavior. No specific operation-level bottleneck established by these measurements alone. Remaining mathematical workloads/cross-hardware evidence and signoff still pending.

Stage 3 requires separate CONTINUE. No production changes.
