#!/usr/bin/env python3
"""Compiles every ZeroFG compute shader to SPIR-V 1.3 (valid on any Vulkan 1.1 or newer driver) as C headers.

Orion's change from upstream: upstream targets Vulkan 1.3 (SPIR-V 1.6), which a Vulkan 1.1 driver rejects; the
GLSL is the same and the compiler is the glslc that ships in the Android NDK (shader-tools), so nothing more is installed.

    python -I compile_shaders.py <glslc> <spirv-opt> <out dir>
"""
import concurrent.futures
import os
import struct
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SHADERS = os.path.join(HERE, "..", "shaders")

RC7 = ("half quarter flist soft stats hud hudrule hudgs gain cost seed jump raw block stand ghost morph hole front fsmooth unfold "
       "cons extend alpha render trust mix fine guide tile scell sstart slist shyp sfit srefit sinl secho sdone sorder sgate tblock "
       "tfit tguide out").split()

# (directory, source file, output name, symbol, defines)
# 1.3 Clean S.C.O.U.T.: upstream CMake enables ZEROFG_DF_CLIST_COUNT by default, packing each tile's doubt counts per 8 x 8 quadrant.
DF_CLIST = ["ZFG_DF_CLIST_COUNT=1"]
JOBS = [("rc3", "crop.comp", "rc3_crop", "zerofg_rc3_crop_spv", [])]
for d in "down up patch_sg patch_wg patch_q dense clist cut cam halo".split():
    JOBS.append(("df", "df_%s.comp" % d, "df_" + d, "zerofg_df_%s_spv" % d, DF_CLIST))
JOBS += [
    ("df", "df_final.comp", "df_final", "zerofg_df_final_spv", ["ZFG_DF_IMAGE_OUT=1"] + DF_CLIST),
    ("df", "df_final.comp", "df_final_phase", "zerofg_df_final_phase_spv", ["ZFG_DF_IMAGE_OUT=1", "ZFG_PHASE=1"] + DF_CLIST),
    ("df", "df_clean_t.comp", "df_clean_t", "zerofg_df_clean_t_spv", ["ZFG_DF_IMAGE_OUT=1"]),
    ("df", "df_patch_q.comp", "df_patch_q8", "zerofg_df_patch_q8_spv", ["ZFG_DF_LANES=8"]),
    # Orion: the half-precision forms of the final pass (shaderFloat16 on the device; chosen by the engine, float forms stay as the fallback)
    ("df", "df_final.comp", "df_final_h", "zerofg_df_final_h_spv", ["ZFG_DF_IMAGE_OUT=1", "ZFG_F16=1"] + DF_CLIST),
    ("df", "df_final.comp", "df_final_phase_h", "zerofg_df_final_phase_h_spv", ["ZFG_DF_IMAGE_OUT=1", "ZFG_PHASE=1", "ZFG_F16=1"] + DF_CLIST),
    # Orion: the cheapest tier (DfOption kDfFast): a lite final pass without the cleanup, and the camera search over a smaller reach
    ("df", "df_final_lite.comp", "df_final_lite", "zerofg_df_final_lite_spv", ["ZFG_DF_IMAGE_OUT=1"]),
    ("df", "df_cam.comp", "df_cam_fast", "zerofg_df_cam_fast_spv", ["DF_CAM_R=8"]),
    ("df", "df_patch_q.comp", "df_patch_q8_fast", "zerofg_df_patch_q8_fast_spv", ["ZFG_DF_LANES=8", "DF_CAM_R=8"]),
]
for r in RC7:
    JOBS.append(("rc7", "rc7_%s.comp" % r, "rc7_" + r, "zerofg_rc7_%s_spv" % r, ["ZFG_RC7_CORE=1"]))
for r in ("render", "tile"):
    JOBS.append(("rc7", "rc7_%s.comp" % r, "rc7_%s_phase" % r, "zerofg_rc7_%s_phase_spv" % r, ["ZFG_RC7_CORE=1", "ZFG_PHASE=1"]))
for h in ("occupancy", "prep", "compose"):
    JOBS.append(("hud", "hud_%s.comp" % h, "hud_" + h, "zerofg_hud_%s_spv" % h, []))


def build(job, glslc, opt, out):
    directory, source, name, symbol, defines = job
    path = os.path.join(SHADERS, directory, source)
    raw = os.path.join(out, name + ".spv")
    cmd = [glslc, "-fshader-stage=compute", "--target-env=vulkan1.1", "--target-spv=spv1.3", "-I", os.path.join(SHADERS, directory), path, "-o", raw]
    for d in defines:
        cmd.append("-D" + d)
    done = subprocess.run(cmd, capture_output=True, text=True)
    if done.returncode:
        return name, done.stdout + done.stderr
    optimised = raw + ".opt"
    if os.environ.get("ZEROFG_NO_OPT"):   # for finding a driver that miscompiles optimised SPIR-V
        os.replace(raw, optimised)
    else:
        done = subprocess.run([opt, "--target-env=vulkan1.1", "-O", raw, "-o", optimised], capture_output=True, text=True)
        if done.returncode:
            return name, done.stdout + done.stderr
    checked = subprocess.run([os.path.join(os.path.dirname(opt), "spirv-val" + os.path.splitext(opt)[1]), "--target-env", "vulkan1.1", optimised],
                             capture_output=True, text=True)
    if checked.returncode:
        return name, "spirv-val (Vulkan 1.1): " + checked.stdout + checked.stderr
    data = open(optimised, "rb").read()
    for leftover in (raw, optimised):
        if os.path.exists(leftover):
            os.remove(leftover)
    words = struct.unpack("<%dI" % (len(data) // 4), data)
    with open(os.path.join(out, name + ".h"), "w", newline="\n") as header:
        header.write("// Generated from %s for Vulkan 1.1 (SPIR-V 1.3) by tools/compile_shaders.py; do not edit.\n#pragma once\n#include <cstdint>\n\n" % source)
        header.write("inline constexpr uint32_t %s[] = {\n" % symbol)
        for i in range(0, len(words), 6):
            header.write("    " + ", ".join("0x%08Xu" % w for w in words[i:i + 6]) + ",\n")
        header.write("};\n")
    return name, None


def main():
    glslc, opt, out = sys.argv[1:4]
    os.makedirs(out, exist_ok=True)
    failed = 0
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        for name, error in pool.map(lambda j: build(j, glslc, opt, out), JOBS):
            if error:
                failed += 1
                print("FAILED", name, "\n", error[:1500])
    # one include that brings every shader in with a table of their names: for tests that go through all of them
    with open(os.path.join(out, "all_shaders.inc"), "w", newline="\n") as table:
        table.write("// Generated by tools/compile_shaders.py; do not edit.\n")
        for job in JOBS:
            table.write('#include "%s.h"\n' % job[2])
        table.write("struct ZeroFgShader { const char *name; const uint32_t *words; size_t count; };\n")
        table.write("static const ZeroFgShader kZeroFgShaders[] = {\n")
        for job in JOBS:
            table.write('    {"%s", %s, sizeof(%s) / 4},\n' % (job[2], job[3], job[3]))
        table.write("};\n")
    print("%d shaders, %d failed" % (len(JOBS), failed))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
