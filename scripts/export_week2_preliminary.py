import csv
import math
import statistics
from pathlib import Path

ROOT = Path("reports/week2-review")
SUMMARY = Path("reports/week2-preliminary-benchmark.csv")
TRIALS = Path("reports/week2-preliminary-trials.csv")
VECTOR = "29fb8004f558896bb87dea0da0ef425396ed56ff"
CPU = "Intel Core i5-10210U CPU @ 1.60GHz"

def read(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        return list(csv.DictReader(stream))

def write(path, rows):
    with path.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)

def main():
    summaries, samples = [], []
    for source in sorted(ROOT.rglob("week2-comparison.csv")):
        raw = read(source.with_name("week2-comparison-trials.csv"))
        relative = source.relative_to(ROOT).parts
        jvm, workload = relative[:2]
        kind = "complete pricing engine" if workload == "pricing" else "mathematical kernel"
        control = "scalar float" if workload.startswith("math-float-") else "scalar double"
        for row in read(source):
            run = row["run_id"]
            count = int(row["simulation_count"])
            selected = [t for t in raw if t["run_id"] == run and int(t["simulation_count"]) == count]
            times = {}
            common = dict(run_id=run, jvm_run=jvm, benchmark_type=kind, scalar_control=control,
                          simulation_paths=count, member1_commit_hash=VECTOR,
                          benchmark_timestamp=row["timestamp"])
            for role in ("reference", "candidate"):
                trials = sorted((t for t in selected if t["role"] == role),
                                key=lambda t: int(t["measured_trial"]))
                assert len(trials) == int(row["measured_rounds"])
                assert [int(t["measured_trial"]) for t in trials] == list(range(1, len(trials)+1))
                times[role] = [int(t["elapsed_nanoseconds"]) for t in trials]
                assert min(times[role]) > 0
                for t in trials:
                    samples.append(dict(**common, role=role, implementation_name=t["implementation_name"],
                                        measured_trial=t["measured_trial"],
                                        elapsed_nanoseconds=t["elapsed_nanoseconds"]))
            scalar = statistics.mean(times["reference"]) / 1e6
            vector = statistics.mean(times["candidate"]) / 1e6
            assert math.isclose(scalar, float(row["reference_mean_time_ms"]), rel_tol=1e-12)
            assert math.isclose(vector, float(row["candidate_mean_time_ms"]), rel_tol=1e-12)
            sp, vp = float(row["reference_estimated_premium"]), float(row["candidate_estimated_premium"])
            error = abs(sp-vp)
            assert math.isclose(error, float(row["absolute_premium_difference"]), rel_tol=1e-12, abs_tol=1e-15)
            ratio = scalar/vector
            assert math.isclose(ratio, float(row["mean_speedup_ratio"]), rel_tol=1e-12)
            summaries.append(dict(**common, timing_statistic="arithmetic mean", scalar_time_ms=scalar,
                                  vector_time_ms=vector, speedup_ratio=ratio, scalar_premium=sp,
                                  vector_premium=vp, absolute_pricing_error=error,
                                  relative_pricing_error="undefined" if sp == 0 else error/abs(sp),
                                  warmup_iterations=row["warmup_rounds"], measured_iterations=row["measured_rounds"],
                                  cpu_model=CPU, jdk_version=row["java_version"],
                                  random_seed=row["random_seed"],
                                  math_4x_status=("passed" if ratio >= 4 else "missed")
                                  if kind == "mathematical kernel" else "not applicable"))
    assert len(summaries) == 36 and len(samples) == 720
    write(SUMMARY, summaries)
    write(TRIALS, samples)
    assert len(read(SUMMARY)) == 36 and len(read(TRIALS)) == 720
    print(f"{len(summaries)} summaries, {len(samples)} trials")
    for kind in ("mathematical kernel", "complete pricing engine"):
        print(next(r for r in summaries if r["benchmark_type"] == kind))

if __name__ == "__main__":
    main()

