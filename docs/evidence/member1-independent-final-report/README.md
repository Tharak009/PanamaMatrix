# Member 1 Independent Final Report — Compact Evidence Package

This directory contains the single consolidated **Member 1 Independent Final Report** covering Day 6 onward, including Day 6 SIMD optimization, numerical correctness, the FIRST unrestricted demonstration, the `100M` low-memory qualification, Member 3's independently attributed cross-device 8 GB validation, the SECOND P-core-only (`0xFF`) demonstration, independent audit verification, and FIRST-vs-SECOND comparison.

> **Do not duplicate or split:** There is intentionally **no** separate SECOND demonstration report. Historical Day 7 and `100M` low-memory evidence remain untouched in their original directories.

## Contents

- [`MEMBER1-INDEPENDENT-FINAL-REPORT.md`](MEMBER1-INDEPENDENT-FINAL-REPORT.md) — Consolidated final report (Sections 1–10).
- [`SECOND-DEMO-SUMMARY.csv`](SECOND-DEMO-SUMMARY.csv) — Verified summary of all 8 SECOND P-core-only (`0xFF`) workloads across `math`, `pricing-standard`, and `pricing-100m-lowmem`.
- [`FIRST-VS-SECOND-COMPARISON.csv`](FIRST-VS-SECOND-COMPARISON.csv) — Apples-to-apples FIRST unrestricted vs. SECOND P-core-only comparison table (with Member 3 cross-device reference where applicable).
- [`SECOND-DEMO-AUDIT-SUMMARY.json`](SECOND-DEMO-AUDIT-SUMMARY.json) — Machine-readable summary of the independent read-only audit across all 80 D-drive JVMs (`D:\panamatrix-v3-second-demo-pcore`), including `gc.log` worker-count verification, affinity sampling, manifest checks, `host.csv` header mismatch, memory/paging metrics, and GC pause details.
- [`SHA256-MANIFEST.txt`](SHA256-MANIFEST.txt) — SHA-256 checksums for files in this directory plus verified `v3` source hashes and external archive pointers.

## Linked Repository Evidence (Unmodified)

- Historical Day 7 & FIRST demo: [`../day7-v3-first-demonstration/DAY7-V3-VALIDATION-REPORT.md`](../day7-v3-first-demonstration/DAY7-V3-VALIDATION-REPORT.md) (`v3-first-demo-pass`, `2ed467f`)
- `100M` low-memory qualification: [`../v3-8gb-lowmem-100m/README.md`](../v3-8gb-lowmem-100m/README.md) (`v3-8gb-lowmem-pass`, `6299c62`)
- Member 3 cross-device 8 GB validation (attributed to Palanki Tharakesh): branch `origin/Member-A-Tharak`, commit `25f3cee7b039e7884f143aec81fcfc962f42325e`, `reports/CROSS-DEVICE-HARDWARE-VALIDATION.md`

## External Raw Archives (Retained Outside Git)

- `D:\panamatrix-qual-v3-math-r2\math`
- `D:\panamatrix-qual-v3-quiet\pricing`
- `D:\panamatrix-v3-8gb-lowmem-qualification\pricing`
- `D:\panamatrix-v3-second-demo-pcore\{math,pricing-standard,pricing-100m-lowmem}`
