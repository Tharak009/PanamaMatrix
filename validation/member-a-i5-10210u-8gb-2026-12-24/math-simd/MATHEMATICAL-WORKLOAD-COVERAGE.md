# Mathematical workload coverage — Stage 3

| Paths | Completed pairs | Eligible pairs | Descriptive median × | Official ≥4× | Personal ≥6× | Eligible mean ratio CI |
|---|---|---|---|---|---|---|
| 100003 | 5 | 5 | 6.926 | PASS | PASS | [6.726746, 7.355040] |
| 1000000 | 5 | 5 | 6.893 | PASS | PASS | [6.844322, 6.930257] |
| 10000000 | 5 | 5 | 6.882 | PASS | PASS | [6.791122, 6.955961] |
| 100000000 | 5 | 5 | 6.916 | PASS | PASS | [6.826922, 6.960685] |

| Paths | Block | Scalar ms | Vector ms | Ratio | Eligible | Reasons |
|---|---|---|---|---|---|---|
| 100003 | 1 | 0.962 | 0.138 | 6.984 | True |  |
| 100003 | 2 | 0.954 | 0.127 | 7.490 | True |  |
| 100003 | 3 | 0.951 | 0.138 | 6.900 | True |  |
| 100003 | 4 | 0.951 | 0.138 | 6.904 | True |  |
| 100003 | 5 | 0.954 | 0.138 | 6.926 | True |  |
| 1000000 | 1 | 9.753 | 1.422 | 6.858 | True |  |
| 1000000 | 2 | 9.742 | 1.405 | 6.934 | True |  |
| 1000000 | 3 | 9.732 | 1.412 | 6.893 | True |  |
| 1000000 | 4 | 9.776 | 1.427 | 6.848 | True |  |
| 1000000 | 5 | 9.745 | 1.412 | 6.903 | True |  |
| 10000000 | 1 | 98.132 | 14.260 | 6.882 | True |  |
| 10000000 | 2 | 97.460 | 14.344 | 6.795 | True |  |
| 10000000 | 3 | 97.733 | 14.078 | 6.942 | True |  |
| 10000000 | 4 | 97.833 | 14.351 | 6.817 | True |  |
| 10000000 | 5 | 97.555 | 14.073 | 6.932 | True |  |
| 100000000 | 1 | 977.784 | 143.294 | 6.824 | True |  |
| 100000000 | 2 | 974.978 | 140.643 | 6.932 | True |  |
| 100000000 | 3 | 977.931 | 142.758 | 6.850 | True |  |
| 100000000 | 4 | 974.666 | 140.929 | 6.916 | True |  |
| 100000000 | 5 | 975.258 | 140.389 | 6.947 | True |  |

| Paths | Block | Method | Hot C2 | Timed samples | Confirmed % | Warm CV % | Drift % | Exact | Eligible |
|---|---|---|---|---|---|---|---|---|---|
| 100003 | 1 | scalarFloat | True | 356 | 99.719 | 12.726 | 0.519 | True | True |
| 100003 | 1 | vectorMath | True | 353 | 100.000 | 1.102 | 1.460 | True | True |
| 100003 | 2 | scalarFloat | True | 352 | 100.000 | 0.241 | 0.314 | True | True |
| 100003 | 2 | vectorMath | True | 354 | 100.000 | 4.074 | 0.781 | True | True |
| 100003 | 3 | scalarFloat | True | 354 | 100.000 | 0.390 | 0.000 | True | True |
| 100003 | 3 | vectorMath | True | 355 | 99.719 | 7.297 | 4.828 | True | True |
| 100003 | 4 | scalarFloat | True | 356 | 100.000 | 0.375 | 0.105 | True | True |
| 100003 | 4 | vectorMath | True | 357 | 99.720 | 0.326 | 0.000 | True | True |
| 100003 | 5 | scalarFloat | True | 353 | 100.000 | 6.359 | 7.476 | True | True |
| 100003 | 5 | vectorMath | True | 356 | 100.000 | 0.793 | 0.719 | True | True |
| 1000000 | 1 | scalarFloat | True | 358 | 100.000 | 0.141 | 0.348 | True | True |
| 1000000 | 1 | vectorMath | True | 355 | 100.000 | 1.969 | 2.350 | True | True |
| 1000000 | 2 | scalarFloat | True | 357 | 100.000 | 1.007 | 0.857 | True | True |
| 1000000 | 2 | vectorMath | True | 354 | 100.000 | 0.666 | 0.641 | True | True |
| 1000000 | 3 | scalarFloat | True | 357 | 100.000 | 0.511 | 0.546 | True | True |
| 1000000 | 3 | vectorMath | True | 354 | 99.718 | 0.512 | 0.071 | True | True |
| 1000000 | 4 | scalarFloat | True | 359 | 100.000 | 0.481 | 0.349 | True | True |
| 1000000 | 4 | vectorMath | True | 352 | 100.000 | 2.245 | 2.646 | True | True |
| 1000000 | 5 | scalarFloat | True | 361 | 100.000 | 0.804 | 0.817 | True | True |
| 1000000 | 5 | vectorMath | True | 354 | 100.000 | 0.543 | 0.000 | True | True |
| 10000000 | 1 | scalarFloat | True | 415 | 100.000 | 0.166 | 0.473 | True | True |
| 10000000 | 1 | vectorMath | True | 359 | 99.721 | 0.178 | 0.021 | True | True |
| 10000000 | 2 | scalarFloat | True | 411 | 100.000 | 0.460 | 0.613 | True | True |
| 10000000 | 2 | vectorMath | True | 355 | 100.000 | 0.149 | 0.007 | True | True |
| 10000000 | 3 | scalarFloat | True | 410 | 100.000 | 0.345 | 0.148 | True | True |
| 10000000 | 3 | vectorMath | True | 360 | 100.000 | 0.156 | 0.085 | True | True |
| 10000000 | 4 | scalarFloat | True | 416 | 100.000 | 0.288 | 0.255 | True | True |
| 10000000 | 4 | vectorMath | True | 356 | 100.000 | 0.435 | 0.098 | True | True |
| 10000000 | 5 | scalarFloat | True | 415 | 100.000 | 0.413 | 0.273 | True | True |
| 10000000 | 5 | vectorMath | True | 355 | 99.718 | 0.265 | 0.177 | True | True |
| 100000000 | 1 | scalarFloat | True | 693 | 100.000 | 0.260 | 0.197 | True | True |
| 100000000 | 1 | vectorMath | True | 404 | 100.000 | 0.241 | 0.122 | True | True |
| 100000000 | 2 | scalarFloat | True | 691 | 100.000 | 0.224 | 0.223 | True | True |
| 100000000 | 2 | vectorMath | True | 396 | 100.000 | 0.215 | 0.023 | True | True |
| 100000000 | 3 | scalarFloat | True | 690 | 100.000 | 1.971 | 0.112 | True | True |
| 100000000 | 3 | vectorMath | True | 401 | 100.000 | 0.209 | 0.080 | True | True |
| 100000000 | 4 | scalarFloat | True | 690 | 100.000 | 0.103 | 0.021 | True | True |
| 100000000 | 4 | vectorMath | True | 398 | 100.000 | 0.255 | 0.238 | True | True |
| 100000000 | 5 | scalarFloat | True | 690 | 100.000 | 0.217 | 0.034 | True | True |
| 100000000 | 5 | vectorMath | True | 398 | 100.000 | 0.165 | 0.244 | True | True |


40/40 JVMs completed; 40/40 exact pre/post and tail gates passed; 2000 raw observations. Frozen hashes intact True. Large admission `{'admitted': True, 'available': 3363704832, 'required': 2147483648}`. Unrestricted inherited full logical CPU set, normal SuperWord ON, JDK25, JMH 1.37 external fresh JVM per method, same v002 eligibility and evidence rules. No repeats. 1 GiB common heap for 100M mathematical prepared-only workload, 256 MiB otherwise. Full public pricing and streaming memory checks are distinct. Prospective client qualification; prior Stage 1 10M official INCONCLUSIVE (3/5 eligible), personal FAIL (eligible 5.068×), preserved without repeat or pooling.
