# Integrate reviewed Week 2 candidates and benchmark evidence

Base branch is testing-integration. Compare branch is Member-A-Tharak. Prepare as a draft pending native pricing and performance acceptance.

Preserves Thilak's vector and Yash's native loader history using ordinary merges. Adds Java 25 module configuration, persisted tolerance assessments, prepared-draw comparisons and complete pricing measurements. Three JVM runs retain summary and raw-trial CSV evidence. The combined build passes 179 tests with three intentional or dependency-related skips.

The minimum mathematical speedup was missed. Native pricing downcall, 64-bit build and underflow parity are pending Yash's handoff. See WEEK_2_REPORT.md for methods, ratios, pending acceptance and evidence.

Validation used mvn clean verify, startup JAR, sample benchmark, 1 MiB memory demo and a scalar benchmark reproduction. Original Week 1 CSV hashes match. No large allocation was run.

Day 6 update: reviewed vector 7ca65d6 and native a7f83f0 on isolated combined candidate 4f1045b. Combined verification: 183 passed, 0 failures/errors, 7 skipped (four bridge tests require missing x64 DLL). Independent 3-JVM probe: all 30 warmed samples/count exactly match cold bits at 100003 and 1000000; errors < .0001, stochastic SIMD path confirmed. Focused million-path math 8.42–9.05x (includes fusion/aggregation/allocation differences), complete pricing 1.49–1.67x. New raw evidence under reports/week2-day6-20261216; old preliminary CSVs unchanged. Native downcall is published but unverified locally: no usable x64 compiler; C underflow and Makefile header dependency still unresolved. Requires teammate revision integration and separate merge approval. Week 2 remains open.
