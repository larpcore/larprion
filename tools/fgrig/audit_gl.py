#!/usr/bin/env python3
"""malioc audit of the renderer's OpenGL ES fragment shaders (the screen draw, the Snapdragon GSR, NVIDIA NIS and FSR 1 EASU upscalers, the near-1x RCAS sharpener and the full FSR 1 RCAS pass), with and
without the colour grade, on several Mali cores.   python -I audit_gl.py [--cores a,b,c]
The sources are read from shader.hpp the way shader.cpp builds them (withGrade puts '#define GRADED 1' and the grade after #version)."""
import os, re, subprocess, sys, tempfile
here = os.path.dirname(os.path.abspath(__file__))
HPP = os.path.join(here, "..", "..", "app", "src", "main", "cpp", "orion", "renderer", "shader.hpp")
MALIOC = os.environ.get("MALIOC", r"D:/Project NOName/Mali-extracted/PFiles64/Arm/Arm Performance Studio 2026.5/mali_offline_compiler/malioc.exe")
cores = "Mali-G31,Mali-G52,Mali-G57,Mali-G610,Mali-G615,Mali-G720"
if "--cores" in sys.argv: cores = sys.argv[sys.argv.index("--cores") + 1]
src = open(HPP, encoding="utf-8").read()
def raw(name):
    m = re.search(r"%s = R\"GLSL\((.*?)\)GLSL\"" % name, src, re.S)
    return m.group(1)
grade = raw("GRADE_GLSL")
def graded(text):
    t = text.lstrip()
    at = text.index("\n", text.index("#version")) + 1 if t.startswith("#version") else 0
    return text[:at] + "#define GRADED 1\n" + grade + text[at:]
shaders = [("draw", "drawable_frag"), ("gsr", "gsr_frag"), ("nis", "nis_frag"), ("fsr_easu", "fsr_easu_frag"), ("rcas", "rcas_frag"), ("fsr_rcas", "fsr_rcas_frag")]
cl = cores.split(",")
print("%-16s" % "shader" + "".join("%26s" % c for c in cl))
with tempfile.TemporaryDirectory() as tmp:
    for label, name in shaders:
        for g in (False, True):
            text = raw(name)
            if g: text = graded(text)
            f = os.path.join(tmp, "%s%d.frag" % (name, g)); open(f, "w").write(text)
            cells = []
            for c in cl:
                r = subprocess.run([MALIOC, "--opengles", "-c", c, "--fragment", f], capture_output=True, text=True)
                o = r.stdout + r.stderr
                regs = re.search(r"Work registers:\s+(\d+)", o); stack = re.search(r"Stack use:\s+(\w+)", o)
                hdr = re.search(r"^\s+(A\s+.*?Bound)\s*$", o, re.M); cyc = re.search(r"Total instruction cycles:\s+(.*)$", o, re.M)
                if regs and hdr and cyc:
                    names = hdr[1].split()[:-1]; vals = cyc[1].split()[:len(names)]
                    worst = max(range(len(names)), key=lambda i: float(vals[i]))
                    cells.append("%2s regs %5.1f %s%s" % (regs[1], float(vals[worst]), names[worst], " spill" if stack and stack[1] == "true" else ""))
                else:
                    cells.append("? " + (o.strip().splitlines()[-1][:20] if o.strip() else ""))
            print("%-16s" % (label + (" +grade" if g else "")) + "".join("%26s" % x for x in cells))
print("\ncells: work registers, then the busiest pipe's cycles per fragment (A arithmetic, LS load/store, V varying, T texture)")

# ---- Adreno (Qualcomm AOC 7.1.0, OpenGL ES): full-precision register footprint / half footprint, fragment instructions
AOC = os.environ.get("AOC", r"D:/Tools/AdrenoOfflineCompiler/aoc.exe")
if os.path.exists(AOC):
    archs = ["a608", "a650", "a740", "a830"]
    print("\nAdreno (registers full/half, main-shader instructions, ALU instructions at 16 bit)")
    print("%-16s" % "shader" + "".join("%22s" % a for a in archs))
    with tempfile.TemporaryDirectory() as tmp:
        for label, name in shaders:
            for g in (False, True):
                text = raw(name)
                if g: text = graded(text)
                f = os.path.join(tmp, "%s%d.frag" % (name, g)); open(f, "w").write(text)
                cells = []
                for a in archs:
                    o = subprocess.run([AOC, "-api=OpenGLES", "-arch=" + a, "-dump=stats", f], capture_output=True, text=True)
                    t = o.stdout + o.stderr
                    def v(k):
                        m = re.search(k + r"\s*:\s*([\d.]+)", t.split("Main Shader Stats", 1)[-1]); return m[1] if m else "?"
                    cells.append("%s/%s  %s i  %s h" % (v("Full precision register footprint per shader instance"), v("Half precision register footprint per shader instance"),
                                                       v("Total instruction count"), v("ALU instruction count - 16 bit")) if "Compilation succeeded" in t else "? " + t.strip()[-18:])
                print("%-16s" % (label + (" +grade" if g else "")) + "".join("%22s" % x for x in cells))
