# Mathematical workload coverage — Stage 3

| Paths | Completed pairs | Eligible pairs | Descriptive median × | Official ≥4× | Personal ≥6× | Eligible mean ratio CI |
|---|---|---|---|---|---|---|
| 100003 | 5 | 5 | 6.980 | PASS | PASS | [6.739045, 7.290244] |
| 1000000 | 5 | 5 | 7.018 | PASS | PASS | [6.731880, 7.235140] |
| 10000000 | 5 | 5 | 6.876 | PASS | PASS | [6.792883, 7.112647] |
| 100000000 | 5 | 5 | 6.827 | PASS | PASS | [6.665819, 6.951314] |

| Paths | Block | Scalar ms | Vector ms | Ratio | Eligible | Reasons |
|---|---|---|---|---|---|---|
| 100003 | 1 | 0.486 | 0.070 | 6.973 | True |  |
| 100003 | 2 | 0.489 | 0.073 | 6.721 | True |  |
| 100003 | 3 | 0.492 | 0.070 | 7.060 | True |  |
| 100003 | 4 | 0.491 | 0.070 | 6.980 | True |  |
| 100003 | 5 | 0.490 | 0.067 | 7.340 | True |  |
| 1000000 | 1 | 4.867 | 0.687 | 7.080 | True |  |
| 1000000 | 2 | 4.902 | 0.714 | 6.869 | True |  |
| 1000000 | 3 | 4.865 | 0.725 | 6.710 | True |  |
| 1000000 | 4 | 4.915 | 0.679 | 7.240 | True |  |
| 1000000 | 5 | 4.937 | 0.703 | 7.018 | True |  |
| 10000000 | 1 | 49.973 | 7.032 | 7.107 | True |  |
| 10000000 | 2 | 50.404 | 7.331 | 6.876 | True |  |
| 10000000 | 3 | 49.866 | 7.293 | 6.838 | True |  |
| 10000000 | 4 | 49.468 | 7.205 | 6.865 | True |  |
| 10000000 | 5 | 49.918 | 7.052 | 7.078 | True |  |
| 100000000 | 1 | 494.481 | 71.651 | 6.901 | True |  |
| 100000000 | 2 | 492.434 | 71.346 | 6.902 | True |  |
| 100000000 | 3 | 493.755 | 72.709 | 6.791 | True |  |
| 100000000 | 4 | 493.188 | 74.479 | 6.622 | True |  |
| 100000000 | 5 | 495.481 | 72.578 | 6.827 | True |  |

| Paths | Block | Method | Hot C2 | Timed samples | Confirmed % | Warm CV % | Drift % | Exact | Eligible |
|---|---|---|---|---|---|---|---|---|---|
| 100003 | 1 | scalarFloat | True | 467 | 100.000 | 0.682 | 0.825 | True | True |
| 100003 | 1 | vectorMath | True | 462 | 100.000 | 1.615 | 1.408 | True | True |
| 100003 | 2 | scalarFloat | True | 467 | 100.000 | 0.565 | 0.000 | True | True |
| 100003 | 2 | vectorMath | True | 467 | 100.000 | 1.549 | 1.351 | True | True |
| 100003 | 3 | scalarFloat | True | 467 | 100.000 | 1.661 | 1.006 | True | True |
| 100003 | 3 | vectorMath | True | 465 | 100.000 | 1.429 | 0.000 | True | True |
| 100003 | 4 | scalarFloat | True | 467 | 100.000 | 0.443 | 0.204 | True | True |
| 100003 | 4 | vectorMath | True | 467 | 100.000 | 1.620 | 0.000 | True | True |
| 100003 | 5 | scalarFloat | True | 463 | 100.000 | 0.966 | 1.224 | True | True |
| 100003 | 5 | vectorMath | True | 463 | 100.000 | 0.000 | 0.000 | True | True |
| 1000000 | 1 | scalarFloat | True | 465 | 100.000 | 1.100 | 1.342 | True | True |
| 1000000 | 1 | vectorMath | True | 467 | 100.000 | 1.629 | 0.146 | True | True |
| 1000000 | 2 | scalarFloat | True | 464 | 100.000 | 0.366 | 0.369 | True | True |
| 1000000 | 2 | vectorMath | True | 463 | 99.784 | 1.227 | 0.140 | True | True |
| 1000000 | 3 | scalarFloat | True | 467 | 100.000 | 1.204 | 0.413 | True | True |
| 1000000 | 3 | vectorMath | True | 466 | 100.000 | 0.739 | 3.022 | True | True |
| 1000000 | 4 | scalarFloat | True | 463 | 100.000 | 0.828 | 0.143 | True | True |
| 1000000 | 4 | vectorMath | True | 465 | 100.000 | 1.316 | 0.590 | True | True |
| 1000000 | 5 | scalarFloat | True | 464 | 100.000 | 1.092 | 0.990 | True | True |
| 1000000 | 5 | vectorMath | True | 462 | 99.784 | 0.924 | 0.000 | True | True |
| 10000000 | 1 | scalarFloat | True | 492 | 100.000 | 2.167 | 0.994 | True | True |
| 10000000 | 1 | vectorMath | True | 469 | 100.000 | 0.571 | 1.851 | True | True |
| 10000000 | 2 | scalarFloat | True | 486 | 100.000 | 7.180 | 0.413 | True | True |
| 10000000 | 2 | vectorMath | True | 469 | 99.787 | 1.105 | 0.838 | True | True |
| 10000000 | 3 | scalarFloat | True | 493 | 100.000 | 2.674 | 2.294 | True | True |
| 10000000 | 3 | vectorMath | True | 470 | 100.000 | 2.614 | 0.503 | True | True |
| 10000000 | 4 | scalarFloat | True | 493 | 100.000 | 1.280 | 1.472 | True | True |
| 10000000 | 4 | vectorMath | True | 470 | 100.000 | 2.084 | 1.866 | True | True |
| 10000000 | 5 | scalarFloat | True | 491 | 100.000 | 1.016 | 1.495 | True | True |
| 10000000 | 5 | vectorMath | True | 469 | 100.000 | 1.379 | 0.399 | True | True |
| 100000000 | 1 | scalarFloat | True | 917 | 100.000 | 0.790 | 0.726 | True | True |
| 100000000 | 1 | vectorMath | True | 492 | 100.000 | 2.509 | 3.744 | True | True |
| 100000000 | 2 | scalarFloat | True | 868 | 100.000 | 0.573 | 0.331 | True | True |
| 100000000 | 2 | vectorMath | True | 504 | 100.000 | 3.729 | 3.940 | True | True |
| 100000000 | 3 | scalarFloat | True | 914 | 100.000 | 1.520 | 1.041 | True | True |
| 100000000 | 3 | vectorMath | True | 471 | 100.000 | 3.369 | 3.491 | True | True |
| 100000000 | 4 | scalarFloat | True | 919 | 100.000 | 0.551 | 1.212 | True | True |
| 100000000 | 4 | vectorMath | True | 486 | 100.000 | 1.386 | 3.913 | True | True |
| 100000000 | 5 | scalarFloat | True | 870 | 100.000 | 1.233 | 1.228 | True | True |
| 100000000 | 5 | vectorMath | True | 494 | 100.000 | 0.836 | 1.449 | True | True |


40/40 JVMs completed; 40/40 exact pre/post and tail gates passed; 2000 raw observations. Frozen hashes intact True. Large admission `{'admitted': True, 'available': 5739732992, 'required': 2147483648}`. Unrestricted inherited full logical CPU set, normal SuperWord ON, JDK25, JMH 1.37 external fresh JVM per method, same v002 eligibility and evidence rules. No repeats. 1 GiB common heap for 100M mathematical prepared-only workload, 256 MiB otherwise. Full public pricing and streaming memory checks are distinct. Prospective client qualification; prior Stage 1 10M official INCONCLUSIVE (3/5 eligible), personal FAIL (eligible 5.068×), preserved without repeat or pooling.
