#!/usr/bin/env python3
"""Runs Orion FG scenarios on the attached phone with the made-up game (FgBenchActivity, lab build) and measures what the display really got.

    python -I bench.py <out.json> [--serial S] [--secs 25] [--warm 8] [--only substr] [--list]

Per scenario: the game's frame rate (renderer log), the frames the display really showed (SurfaceFlinger's present times: rate, judder, p99/max
gap, 1/2/3-refresh shares), the GPU time of a generated frame, cost guard events and the battery temperature. Needs the lab app installed
(`./gradlew :app:assembleDebug -PlabSuffix=1`). Scenario lists are at the bottom; add to them freely.
"""
import json, re, statistics, subprocess, sys, time

ADB = ["D:/Tools/android-sdk/platform-tools/adb.exe"]
PKG = "com.larprion.emu.lab"
ENV = {"MSYS_NO_PATHCONV": "1"}

def adb(*args, check=False):
    import os
    r = subprocess.run(ADB + list(args), capture_output=True, text=True, env={**os.environ, **ENV}, errors="replace")
    return r.stdout

def bench(**extras):
    a = ["shell", "am", "broadcast", "-a", "com.larprion.emu.BENCH"]
    for k, v in extras.items():
        a += ["--es" if isinstance(v, str) else "--ei", k, str(v)]
    adb(*a)

def layer_name():
    m = re.search(r"SurfaceView\[[^\]]*FgBenchActivity\]\(BLAST\)#\d+", adb("shell", "dumpsys", "SurfaceFlinger", "--list"))
    return m.group(0) if m else None

def present_times(layer):
    out = adb("shell", "dumpsys SurfaceFlinger --latency '%s'" % layer).splitlines()
    if not out:
        return 0, []
    period = int(out[0].strip() or 0)
    times = []
    for l in out[1:]:
        p = l.split()
        if len(p) == 3:
            t = int(p[1])
            if 0 < t < 2**62:
                times.append(t)
    return period, times

def battery_temp():
    m = re.search(r"temperature: (\d+)", adb("shell", "dumpsys", "battery"))
    return int(m.group(1)) / 10 if m else None

def run(sc, secs, warm):
    adb("logcat", "-c")
    bench(**sc["set"])
    time.sleep(warm)
    adb("logcat", "-c")
    layer = layer_name()
    seen, t0, temp0 = set(), time.time(), battery_temp()
    period = 0
    while time.time() - t0 < secs:
        period, ts = present_times(layer) if layer else (0, [])
        seen.update(ts)
        time.sleep(0.9)
    log = adb("logcat", "-d", "-v", "time", "-s", "FrameGen:I", "TestSource:I")
    res = {"name": sc["name"], "set": sc["set"], "refresh_ms": period / 1e6, "temp_c": [temp0, battery_temp()]}
    ts = sorted(seen)
    if len(ts) > 10:
        gaps = [(b - a) / 1e6 for a, b in zip(ts, ts[1:])]
        med = statistics.median(gaps)
        res["shown_fps"] = round(1000 / statistics.mean(gaps), 1)
        res["gap_ms"] = {"median": round(med, 2), "p95": round(sorted(gaps)[int(0.95 * (len(gaps) - 1))], 2), "p99": round(sorted(gaps)[int(0.99 * (len(gaps) - 1))], 2), "max": round(max(gaps), 2)}
        res["judder_rms_ms"] = round(statistics.pstdev(gaps), 2)
        if period:
            n = [round(g / (period / 1e6)) for g in gaps]
            res["refreshes_per_frame"] = {k: round(100 * n.count(k) / len(n), 1) for k in sorted(set(n)) if n.count(k) * 100 / len(n) >= 0.5}
    rows = [tuple(map(float, m.groups())) for m in re.finditer(r"game ([\d.]+) fps -> shown ([\d.]+) fps \(([\d.]+)x\), ([\d.]+) ms of GPU", log)]
    if rows:
        res["game_fps"] = round(statistics.median(r[0] for r in rows), 1)
        res["ratio"] = round(statistics.median(r[2] for r in rows), 2)
        gen = [r[3] for r in rows if r[2] >= 1.1]
        if gen:
            res["gen_gpu_ms"] = round(statistics.median(gen), 2)
    else:
        m = [float(x) for x in re.findall(r"scene frames drawn: ([\d.]+)", log)]
        if m:
            res["game_fps"] = round(statistics.median(m), 1)
    res["engine"] = (re.findall(r"engine[^\n]*", log) or [""])[-1][:120]
    res["guard_events"] = [l.split("FrameGen")[-1].strip(": ")[:150] for l in log.splitlines() if "cost guard" in l][:8]
    return res

def scenarios():
    S = []
    def add(name, fps, gpu, fg, cpu=(0, 50)):
        S.append({"name": name, "set": {"fps": fps, "gpu": gpu, "cpu_threads": cpu[0], "cpu_pct": cpu[1], "fg": fg}})
    off, auto2, auto4, x2 = "0:0:2:60:0", "1:0:2:60:0", "1:0:4:60:0", "1:1:2:60:0"
    for g, label in ((0, "light"), (15, "mid"), (40, "heavy")):
        for fps in (30, 60):
            add("%s game %d fps, FG off" % (label, fps), fps, g, off)
            add("%s game %d fps, FG auto 2x" % (label, fps), fps, g, auto2)
            add("%s game %d fps, FG auto 4x" % (label, fps), fps, g, auto4)
    add("light 30 fps, FG fixed x2", 30, 0, x2)
    add("light 30 fps, FG target 60", 30, 0, "1:2:4:60:0")
    add("light 45 fps, FG target 90", 45, 0, "1:2:4:90:0")
    add("light 30 fps, FG quality engine", 30, 0, "1:0:2:60:1")
    add("cpu-bound 30 fps (6 threads 90%), FG auto 2x", 30, 0, auto2, (6, 90))
    add("cpu-bound 30 fps (6 threads 90%), FG off", 30, 0, off, (6, 90))
    return S

if __name__ == "__main__":
    a = sys.argv[1:]
    if "--serial" in a:
        i = a.index("--serial"); ADB += ["-s", a[i + 1]]; del a[i:i + 2]
    secs = int(a[a.index("--secs") + 1]) if "--secs" in a else 25
    warm = int(a[a.index("--warm") + 1]) if "--warm" in a else 8
    only = a[a.index("--only") + 1] if "--only" in a else ""
    sc = [s for s in scenarios() if only in s["name"]]
    if "--list" in a:
        print("\n".join(s["name"] for s in sc)); sys.exit(0)
    out = a[0]
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-n", PKG + "/com.orion.emu.debug.FgBenchActivity", "--ei", "fps", "0")
    time.sleep(4)
    results = []
    for s in sc:
        r = run(s, secs, warm)
        results.append(r)
        print("%-46s game %5s fps  shown %5s  ratio %4s  gen %5s ms  judder %5s  p99 %6s ms  %s" % (r["name"], r.get("game_fps"), r.get("shown_fps"), r.get("ratio"), r.get("gen_gpu_ms"), r.get("judder_rms_ms"), r.get("gap_ms", {}).get("p99"), "; ".join(r["guard_events"][:2])[:90]), flush=True)
        json.dump(results, open(out, "w"), indent=1)
    bench(fps=0)
