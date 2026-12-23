"""Standalone launcher for PROSPECTIVE v3 8GB LOW-MEMORY QUALIFICATION (100M pricing, 10 JVMs)."""
import csv, hashlib, json, os, re, shutil, statistics, subprocess, sys, time
from pathlib import Path
import psutil

ROOT = Path(__file__).resolve().parent
PRICING = ROOT / "pricing"
JAVA_HOME = Path(os.environ["JAVA_HOME"])
MIB = 2**20
GIB = 2**30

EXPECTED_SHAS = {
    "archive/VectorOperations.java": "17756c8314d4c8827b6de3f966eddc0c8d099d807c8dacd14262896eaad72d28",
    "archive/VectorMonteCarloPricer.java": "6389f9ced29c0739a917fdd22167edc33bfcfcad6818713fa50f2d8b11b3102d",
    "archive/OptionParameters.java": "adec278074d3dac2b8caeb9f91a2f80694c9efbf7ca6a106480cc4af935add9d",
    "archive/ScalarMonteCarloPricer.java": "3fcb7088857c93d92b07a34dc452126a89e1acbe20149ffed9736fc278645b0c",
}

def sha(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()

def parse_gc(p: Path):
    if not p.exists(): return {}
    txt = p.read_text(encoding="utf8", errors="replace")
    full, other = [], []
    pb = ma = mc = 0
    for line in txt.splitlines():
        hm = re.search(r"(\d+)M->(\d+)M\((\d+)M\)", line)
        if hm:
            pb = max(pb, int(hm.group(1))); ma = max(ma, int(hm.group(2))); mc = max(mc, int(hm.group(3)))
        pm = re.search(r"Pause (.*?) \d+M->\d+M\(\d+M\) ([0-9.]+)ms", line)
        if pm:
            (full if pm.group(1).startswith("Full") else other).append(float(pm.group(2)))
    return {
        "full_gc_count": len(full), "full_gc_total_ms": round(sum(full), 2),
        "other_gc_count": len(other), "other_gc_total_ms": round(sum(other), 2),
        "heap_peak_before_mib": pb, "heap_max_after_mib": ma, "heap_max_cap_mib": mc,
    }

def parse_paging(p: Path):
    if not p.exists(): return {"status": "missing"}
    ps, rs = [], []
    for row in csv.reader(p.read_text(encoding="utf8", errors="replace").splitlines()):
        if len(row) < 3 or row[0].startswith("(") or "PDH-CSV" in row[0]: continue
        try: ps.append(float(row[1])); rs.append(float(row[2]))
        except ValueError: pass
    if not ps: return {"status": "no_samples"}
    return {
        "samples": len(ps),
        "pages_per_sec_avg": round(statistics.mean(ps), 1), "pages_per_sec_max": round(max(ps), 1),
        "page_reads_per_sec_avg": round(statistics.mean(rs), 1), "page_reads_per_sec_max": round(max(rs), 1),
    }

def main():
    # 1. Verify exact v3 source identity
    for rel, exp in EXPECTED_SHAS.items():
        got = sha(PRICING / rel)
        assert got == exp, f"Source hash mismatch for {rel}: {got} != {exp}"
    print("Verified exact v3 source identities (4/4).")

    # 2. Preflight checks
    assert not [p.pid for p in psutil.process_iter(["name"]) if (p.info["name"] or "").lower() in ("java.exe", "javaw.exe")], "Existing Java process"
    assert psutil.sensors_battery().power_plugged, "AC power required"
    vm = psutil.virtual_memory()
    assert vm.available >= 2560 * MIB, f"Available RAM {vm.available/GIB:.2f} GiB < 2.50 GiB"
    assert psutil.Process().cpu_affinity() == list(range(psutil.cpu_count())), "Full inherited affinity required"
    assert int(psutil.Process().nice()) == 32, "NORMAL_PRIORITY_CLASS required"
    assert shutil.disk_usage(ROOT).free >= 3 * GIB, "Need >=3 GiB free disk on D:"
    print(f"PREFLIGHT PASS: RAM={vm.available/GIB:.2f} GiB, AC=True, aff={psutil.Process().cpu_affinity()}, D_free={shutil.disk_usage(ROOT).free/GIB:.2f} GiB")

    # 3. Freeze, execute, analyze (exact exit codes captured)
    with (PRICING / "FREEZE.log").open("wb") as log:
        rc_f = subprocess.run([sys.executable, str(PRICING / "run.py"), "freeze"], stdout=log, stderr=subprocess.STDOUT).returncode
    print(f"FREEZE_EXIT={rc_f}", flush=True)
    assert rc_f == 0, "freeze failed"

    with (PRICING / "EXECUTION.log").open("wb") as log:
        rc_e = subprocess.run([sys.executable, str(PRICING / "run.py"), "execute"], stdout=log, stderr=subprocess.STDOUT).returncode
    print(f"EXECUTE_EXIT={rc_e}", flush=True)

    with (PRICING / "ANALYSIS.log").open("wb") as log:
        rc_a = subprocess.run([sys.executable, str(PRICING / "analyze.py")], stdout=log, stderr=subprocess.STDOUT).returncode
    print(f"ANALYZE_EXIT={rc_a}", flush=True)

    campaign = PRICING / "CAMPAIGN-STATUS.json"
    stop = bool(json.loads(campaign.read_text())["correctness_stop"]) if campaign.is_file() else True
    (PRICING / "EXECUTION-OUTCOME.json").write_text(json.dumps({"runner_exit": rc_e, "analysis_exit": rc_a, "correctness_stop": stop}, indent=2))

    # 4. Aggregate memory, GC, and paging summary across all 10 JVMs
    rows = []
    for d in sorted(PRICING.glob("100000000-block-*")):
        st = json.loads((d / "status.json").read_text()) if (d / "status.json").exists() else {}
        rows.append({
            "folder": d.name, "method": st.get("method"), "block": st.get("block"),
            "status": st.get("status"), "exit": st.get("exit"),
            "elapsed_s": round(st.get("elapsed_seconds", 0), 2) if st.get("elapsed_seconds") else None,
            "free_start_gib": round(st.get("free_start", 0) / GIB, 3),
            "min_free_gib": round(st.get("min_free", 0) / GIB, 3) if st.get("min_free") else None,
            "sys_free_drop_mib": round(st.get("sys_free_drop", 0) / MIB, 1) if st.get("sys_free_drop") is not None else None,
            "jvm_peak_ws_mib": round(st.get("jvm_peak_ws", 0) / MIB, 1) if st.get("jvm_peak_ws") else None,
            "jvm_peak_private_mib": round(st.get("jvm_peak_private", 0) / MIB, 1) if st.get("jvm_peak_private") else None,
            "py_peak_ws_mib": round(st.get("py_peak_ws", 0) / MIB, 1) if st.get("py_peak_ws") else None,
            "py_peak_private_mib": round(st.get("py_peak_private", 0) / MIB, 1) if st.get("py_peak_private") else None,
            "simultaneous_peak_ws_mib": round(st.get("simultaneous_peak_ws", 0) / MIB, 1) if st.get("simultaneous_peak_ws") else None,
            "simultaneous_peak_private_mib": round(st.get("simultaneous_peak_private", 0) / MIB, 1) if st.get("simultaneous_peak_private") else None,
            "gc": parse_gc(d / "gc.log"),
            "paging": parse_paging(d / "paging.csv"),
        })
    (ROOT / "LOWMEM-MEMORY-SUMMARY.json").write_text(json.dumps({
        "label": "PROSPECTIVE v3 8GB LOW-MEMORY QUALIFICATION",
        "admission_mib": 2560,
        "heap_flags": ["-Xms256m", "-Xmx1280m"],
        "runs": rows,
    }, indent=2), encoding="utf8")
    print("LOWMEM_QUAL_DONE ->", ROOT / "LOWMEM-MEMORY-SUMMARY.json", flush=True)

if __name__ == "__main__":
    main()
