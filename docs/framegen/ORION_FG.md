# Orion FG (frame generation on Orion's own terms)

Orion FG is Orion's frame generation: the renderer hook in `cpp/orion/renderer/frame_gen.*` and `fg_pacing.hpp`, over the dense-flow
engine vendored from ZeroFG 1.3.0 (credit stays in `ATTRIBUTION.md`, `NOTICE.md` and Settings > credits; the licence is Apache-2.0 or
GPL-2.0-or-later, used under Apache-2.0). In the app it is called **Orion FG** (in-game menu > Display > Orion FG).

This file records what was changed for Orion, how each change was checked, and **what has and has not been run on a phone**.
Written 2026-12-17; the phone (OPPO CPH2763, Mali-G615 MC2) was not attached while this work was done.

**Updated 2026-12-30 to ZeroFG 1.3.0** (HUD S.H.I.E.L.D., Motion R.A.N.G.E., Clean S.C.O.U.T., F0 blend by phase). Orion's
Vulkan 1.1/sync2 shim, SPIR-V 1.3 shader build, half-precision final pass, pipeline cache and cost tiers are carried forward;
`df_final_lite` now blends by phase/time like 1.3 and applies the HUD rule at its store. The measurements below predate this update
unless noted; the 1.3.0 shaders compile and the engine builds for Android, but the updated engine has not been re-timed on a phone.

## The lab (`tools/fgrig`, all on the PC)
| Tool | What it does |
|---|---|
| `fgrig.cpp` + `build.sh` | A Vulkan program that links the phone's own engine sources (`zerofg.cc`, `df_context.cc`, `rc7_context.cc`, `hud_layer.cc`) and scores the generated frames against the really rendered in-between frame (PSNR, moving-pixel PSNR, mean error, GPU ms, per-pass ms with `--passes`). Inputs: raw RGB clips (`--raw`) or procedural scenes (`--scene`, `scene.comp`). Flags: `--k 2/3/4`, `--mode quality/economy`, `--half`, `--df <DfOption bits>`, `--ref` (bit-compare with an earlier run). |
| `suite.py` | 12 lab configurations in one table; `--ref` compares every made frame with an earlier build's. |
| `regs.py` | malioc over a production shader variant (specialisation constants as the engine sets them) on Mali-G615/G57/G52/G710/G720: work registers, occupancy, spills, cycles per pipe. |
| `pacesim.cpp` | Drives `fg_pacing.hpp` (the code the renderer runs) in virtual time against a model of the game, the shared GPU and the display; `--grid` runs 360 cases (3 cost classes x 60/90/120 Hz x 24..60 fps x auto/x2/x3/x4/target 60/90/120). |

Real footage for the lab: Big Buck Bunny 720p (Blender Foundation, CC-BY 3.0), 24 fps, two 3-second clips. Procedural scenes cover the HUD,
thin lines, fast spin. No gameplay of commercial games is used.

## 1. Half precision in the final pass (Mali registers)
The sharp sampling of the final pass (`real_sharp5`, two samples a pixel) pushed `df_final` from 32 work registers (100 % occupancy on Mali)
to 64 (50 %). Tried first and found useless on the Mali compiler: `mediump`, running min/max, rolled loops, `dont_unroll`. What works is
explicit `float16_t` (`ZFG_F16` in `df_common.glsl`; prebuilt `df_final_h`, `df_final_phase_h`):

| `df_final` production variant | before | after (half) |
|---|---|---|
| Mali-G615 / G720, opts 15363 | 64 regs, 50 % | **32 regs, 100 %**, no spill |
| Mali-G615, opts 15427 | 64 regs, 12 B spill | **32 regs, 100 %**, no spill |
| Mali-G57 / G52 | 64 / 63 | 64 / 64 (no change) |

Output against the float form over the whole lab suite: **at most 2 of 1023 levels, mean 0.02 to 0.10 levels, identical PSNR**.
The device enables `shaderFloat16` only on Arm GPUs (`framegen_device.cpp`), and a driver that refuses the half pipeline gets the float one.

Honest limit: malioc says `df_final` is **load/store bound** (9.1 cycles) in every form. The register change fixes occupancy and spills, not that
bound, so the gain on the phone is expected to be latency hiding, not fewer cycles. **Not measured on a phone.**
Arm's errata notice (SDEN-3735689 v5, `D:\Project NOName\Mali`) was read for anything touching this: its `mediump`/RelaxedPrecision entry
(4021113) is about integer wrap-around, and 3843108 about 16-bit coordinates of image atomics; neither applies to float16 colour maths.

## 2. Cost tiers (`DfOption`, `CreateInfo::df_options`)
Real footage, 720p, x2, Balanced engine, half precision (lab, RTX 3050; the first clip contains a cut):

| steps | clip 1 | clip 2 | GPU ms (clip 1 / 2) |
|---|---|---|---|
| none (tier 0) | 27.54 dB | 34.41 dB | 0.87 / 0.82 |
| coarse flow + two steps (tier 1) | about -0.02 dB | about -0.14 dB | about -35 % |
| plus plain colour (tier 2) | 27.52 dB | 34.15 dB | 0.41 / 0.44 (-50 %) |

The Quality engine (rc7) gets no change from these steps (its own flow does not use them; checked at x4: identical output), so the guard does not step tiers there and holds the ratio instead. The cost guard (below) walks the tiers on its own in Balanced. On the procedural lab scenes the cheaper steps even scored equal or better (two steps
raised scene 2 from 35.47 to 35.72 dB).

## 3. Pacing and the cost guard (`fg_pacing.hpp`)
The ratio, phase, cadence and guard decisions moved out of `egl.cpp` into one header so the simulator runs the same code. Findings from
the simulator on the old behaviour: the guard never engaged although the game lost 30 to 55 % of its frame rate (it only checked that each
generated frame fit one display slot), and a game near the display rate was given frames that slowed it, which asked for more of them.

New: (a) a GPU budget (a pair may take at most 35 % of the game's own frame time, measured on the pace *before* generation); (b) a loss
check (the game may not run more than 15 % slower than before generation started; if holding the ratio does not bring it back the slowdown
is the game's own and the reference moves); (c) cost tiers before ratio holds; (d) below 1.5x held generation is switched off and retried
after 30 s, doubling to 5 min; (e) the ratio follows the game's unburdened pace; (f) each frame's due time uses its real cumulative GPU cost.

Simulator matrix (360 cases), flagged cases: game loses more than 12 %: **214 -> 18**; display under-delivery: 72 -> 70 (mostly generation
correctly off or held); stalls: 4 -> 0. Judder flags (59 -> 70) are fixed ratios whose shown rate does not divide the refresh rate (60 on a
90 Hz panel, 72 or 90 on 120 Hz): the display repeats frames unevenly whatever the engine does; auto mode fills the display where it can.

## 4. Low- and mid-range Mali audit (`tools/fgrig/audit.py`, `audit_gl.py`; malioc 2026.5, PC only)
Work registers per pass for the Balanced engine's production variants (64 = half occupancy, `s` = bytes spilled); `final` is 74 % of the GPU time of a generated frame.

| pass | G31 / G51 / G52 | G57 / G68 | G610 / G615 / G710 / G720 |
|---|---|---|---|
| final, float | 64 | 64 | 64 |
| final, half (shipped on Arm GPUs with shaderFloat16) | 64 | 64 | **32** |
| final, plain colour (tier 2) | 61 | **32** | 32 |
| patch_q8 | 64 (G52: 62) | 64 | 64 |
| halo | 64 | 64 | 64 |
| clean_t | 47 | 64 s144 | 64 s28 (G720: s144) |
| crop, down, up, dense, cam, cut, clist | 10 to 39 | 19 to 32 | 18 to 32 |

Final-pass cycles (busiest pipe, per warp): G31 59, G51 39, G52 20.5, G57/G68 14, G610/G710 10.5, G615/G720 9.1. Tier 2 takes 35 to 40 % off on G31/G51/G52 and
30 % off on G57/G68. A gather-based clamp range for the sharp colour was tried and is worse (half form back to 64 registers on G615, float form spills): not used.
So on the older cores the register limit of the final pass is **not solved**; the cheaper tiers are the answer there.

`startTier()` (`fg_pacing.hpp`): the engine comes up at tier 2 on Mali-G31/G51/G52/G71/G72 and tier 1 on G57/G68/G76/G77/G78, so a slow GPU does not spend its first
seconds slowing the game. The guard still measures and moves the tier (back up when there is room). Simulated weak GPU (flow 7 ms, final 6 ms, 30 fps game, 60 Hz):
game fps lost over the first minute 7.9 % at tier 0, 1.8 % at tier 2. On such a GPU the guard still has to hold the ratio below 1.5, i.e. generation switches off and is
retried (30 s, doubling to 5 min): a visible dip at each probe. Adreno 610/612/613/615/702 start at tier 2 and 616/618/619/620/710/720 at tier 1 (a guess, see section 5).

The renderer's own GL shaders (`audit_gl.py`): the screen draw, GSR upscaler and RCAS sharpener, with and without the colour grade, are all at **32 registers or
fewer on G31, G52, G57, G610, G615 and G720** (full occupancy); GSR + grade costs 22 arithmetic cycles a pixel on G31, 7.4 on G52, 2.0 on G615.

## 5. Adreno audit (`tools/fgrig/audit_adreno.py`, `audit_gl.py`; Qualcomm Adreno Offline Compiler 7.1.0, PC only)
AOC 7.1.0 rejects every `-vk-specialization-constant` value (its parser takes the value as ":1023"), so the engine's constants are baked into the SPIR-V with
`spirv-opt --set-spec-const-default-value` and AOC compiles the result (file names must end `.comp.spv`). Targets: A608, A640, A650, A660, A730, A740, A750, A830.

* **No register cliff on Adreno**: every Balanced pass is 2 to 25 full-precision registers; `final` 19 (A6xx) and 13 to 14 (A7xx/A8xx), `halo` 22 to 25, no scratch (spill) on any pass. So the Mali work (32/64 registers) has no Adreno counterpart.
* **Half precision does not pay on Adreno**: the final pass compiles to 1182 instructions in the half form against 1110 in float (A608); the engine keeps half Arm-only. Right as is.
* **Plain colour (tier 2) on Adreno**: 788 instructions against 1110 (-29 %) and 12 registers against 19, but more cycles with exposed long-latency waits (45 % against 36 %).
* Biggest passes: `halo` 1.5k to 2.3k, `clean_t` 1.4k to 1.9k, `patch_q8` 1.3k to 1.6k instructions; none needs fixing for registers.
* The GL shaders (draw, GSR, RCAS; with and without the grade) use 1 to 4 full-precision registers on A608, A650, A740 and A830: nothing to fix.
* Tools installed on this PC: `D:\Tools\AdrenoOfflineCompiler\aoc.exe`, `D:\Tools\SnapdragonProfilerApp\SnapdragonProfiler.exe` (needs a Snapdragon phone over adb; not used yet).

## 6. Pipeline cache and tier changes without a hitch
The engine made all its pipelines from SPIR-V every time it started: when generation first came on, on every launch, on every cost-tier change and on every switch
between Balanced and Quality. Now one `VkPipelineCache` serves the dense-flow engine, the Quality engine and the HUD layer (`VulkanContext::pipeline_cache`), kept in
`<app cache folder>/orion-fg/pipelines.bin` (the package name comes from `/proc/self/cmdline`; if the folder is not writable the cache is simply off; the driver
checks the file against its own build, so another driver's file is ignored; written through a temporary file and a rename, at most 16 MB).
It is saved after the engine is made, after 240 prepared frames (the x3/x4 phase pipelines are made on first use) and when the renderer closes.
Lab (RTX 3050, 720p, Balanced): engine + resize **484 ms with no cache, 6.6 ms with the saved cache**, picture identical (34.41 dB on the same clip). A phone driver's
compile cost was never measured; the desktop number is the lower bound for the effect.

A change of tier or engine also no longer rebuilds the shared AHardwareBuffer frames (they do not depend on the engine): only the engine's own `Resize` runs and the pair in
flight is dropped (`FrameGen::resetPairs`). Before, a tier step recreated every shared buffer and GL/Vulkan import. **Not run on a phone.**

Pacing checks added in the simulator this round (no change needed): CPU-bound games (GPU share 0.4) at 30/45/60 fps on 60 and 120 Hz lose at most 1.8 % game fps; a game that
slows itself down by 1.6x at 20 s is not blamed (the guard moves its baseline); 2 % heavy hitches cost 7.8 % game fps with p99 gap 75 ms. A display-headroom factor on the auto
ratio (0.94 to 0.98 of the refresh rate) to avoid vsync collisions when fps x ratio = refresh was tried: it lowered the shown rate and raised judder (rms 0.12 to 0.15 to 0.19)
for almost no fewer collisions, so it was not kept.

## 7. Ready for the phone
See `PHONE_CHECKLIST.md`: a side-by-side lab app with an extended self-test (cost tiers x float/half, per-pass GPU times, picture score), a locally signed release build for real games,
and scripts that record and summarise an FG session. The PC now also has PyTorch 2.14.1 (CUDA 13), torchvision (RAFT-small as a possible teacher), onnx, onnxruntime, onnxsim, scipy for a learned-flow
experiment; nothing of that is started, and the gate in `PHASE1_FINDINGS.md` still applies.

## 8. First phone measurements (Mali-G615 MC2, OPPO CPH2763, 2026-12-17)
Phone-tested, not in a game yet. The lab rig cross-built for Android ran real footage (BBB clip, 1280x720, x2) on the phone's GPU; `tools/fgrig/phone/` holds the self-test and log scripts.
* Cost a generated frame is 12 to 22 ms at tier 0 in float, 11 to 16 ms in half precision. The PC's 0.83 ms is a different class of GPU, so every PC number in this file is relative, not absolute.
* Half precision: final pass 5.2-8.2 -> 3.9-4.6 ms, whole frame about -20 %, picture the same (35.62 dB both).
* Tier 1 (coarse flow, two steps): patch pass 8-11 -> 1.2-2.8 ms; whole frame 6 to 12 ms (float) and 6 to 10 ms (half), about half of tier 0, for -0.09 dB on this clip.
* Tier 2 (plain colour) is no cheaper than tier 1 on this GPU once half precision is on (final pass already 32 registers), and costs -0.35 dB: on G615 tier 1 is the working point.
* The GPU clock moves a lot between runs (the same setting measured 11 to 22 ms), so single numbers mean little; the guard measuring live is the right design.
* Changes made from it: `startTier` G610/G615 -> 1 (was 0), `kTierCost[1]` 0.65 -> 0.55.
* Still open: x2 at 720p is 6 to 10 ms even at tier 1, so a 60 fps game cannot be doubled on this GPU (the guard holds the ratio); 30 fps games can. A real game run is the next check.
* The in-app self-test uses a pure-translation scene where the flow converges at once, so it does not show the tier 1 saving; use the rig for tier numbers.

## 9. The fast tier (tier 2 of the ladder), 2026-12-18
Target set by the owner: a generated frame at 1.5 to 3 ms of GPU, never over 5 ms, on the Mali-G615 MC2, with the picture still good. Tier 1 measured 6.1 to 6.7 ms at 720p x2.
* New `kDfFast` (zerofg.h): `shaders/df/df_final_lite.comp` replaces the final pass (two flow reads, two bilinear samples blended by
  phase/time as in 1.3's F0, the HUD rule at the store; no halo disguise, no clean-up: `LITE_CLEAN` is off), the camera search
  reaches +-8 instead of +-12 (`df_cam_fast`, `df_patch_q8_fast`), one patch iteration, coarse flow and two steps implied.
* **Measured on the phone (rig, real footage, 720p x2, Mali-G615 MC2, `fgrig --trace`, runs 12 s apart because back-to-back runs push the phone into a slower clock state, 9 ms instead of 3):**
  tier 1 half precision 6.1-6.7 ms; fast with clean-up 3.3 ms; **fast as shipped 2.66-2.76 ms** (downB 0.47-0.51, patch 0.96-0.98, final 0.87-0.92, cam 0.13, dense/up/cut 0.25).
  Without the clean-up stores the final pass fell 1.15 -> 0.85 ms (-0.12 dB); one iteration instead of two saves 0.2 ms (-0.08 dB).
* **In the app (lab build, synthetic heavy scene, game 30 fps, generation on):** x2 1.7 to 2.6 ms a generated frame, game stays at 30, shown 60; x4/x3 (target 120, display 90 Hz) 1.2 to 1.3 ms.
* Picture (PC, same footage, against tier 1): -0.03, -0.48, -0.86 dB on three clips; a side-by-side crop of full / tier 1 / fast looked identical. Four synthetic scenes: about -0.1 to -0.9 dB.
  Left out because they cost 2-3x the pass for at most 0.2 dB: guided flow reads and the sharp colour. A one-sided pick cost 0.6 dB. Flow one level coarser (finest 4) saves 0.9 ms but loses 0.05-0.46 dB on footage and 1.3-1.6 dB on sharp synthetic scenes: not used.
* malioc, G615: lite final 26 registers, load/store bound (each store, the atomic and the cut flag's read cost about a cycle); the patch search stays at 64 registers (half-precision arrays and 16 lanes did not change that).
* The ladder is 0 full, 1 coarse flow + two steps, 2 fast; G610/G615 start at tier 2 (`startTier`), `kTierCost[2]` = 0.25. The guard still moves between tiers by its own measure.
* **Player's choice (in-game menu, Display > Frame generation, Balanced engine only):** "GPU cost of a generated frame": Auto (default; the starting tier and the guard's moves as above), Full, Mid, Fast. A fixed choice holds that tier (the guard no longer moves it and the GPU-name start tier is skipped; it still lowers the multiplier if the choice does not fit) and is saved with the game (`orionFg` field 6). Auto shows "now: <tier>". Verified on the phone with the lab bench: Full 7-10 ms, Balanced 6.5, Fast 2.4, Auto -> Fast on the G615. The Quality engine has no tiers.
* **Force the setting (menu toggle, saved as `orionFg` field 7):** the ratio ignores the cost guard's cap, the "too heavy, generation off" hold AND the display's refresh rate; only the engine's 4 frames per game frame remains. The guard's "Held to" notes are silent. Lab bench on the G615 (90 Hz screen, game 45 fps, target 120): off 1.51x, 66 fps shown; on 2.66x (asks 120), 87-90 fps shown (the screen's 90 Hz is the hard limit; frames beyond it are dropped by the display). The price is late frames or a slower game when the GPU cannot keep up.
* **Refresh rate (2026-12-18):** the renderer took the screen's rate once at start from `Display.getRefreshRate()` (the rate the system gives the window, not the panel's best): on the 120 Hz OPPO a window gets 60 or 90 unless it asks. Now `XServerDisplayActivity` asks for the fastest mode of the current size while frame generation is on (`askForFastestMode`, `preferredDisplayModeId`), and a `DisplayListener` passes every change to the renderer (`nativeSetRefreshRate`). Lab bench (game 45, target 120, no force): not asking 60 Hz, 1.33x, 60 shown; asking 120 Hz, 2.67x, 120 shown. Other screens: the same calls, nothing else is assumed; LTPO panels that move by themselves are followed by the listener. Not tested on another phone.
* Not done: Adreno and other Mali have no timing for this tier (malioc only); the Quality engine has no cheap tier; present-time judder was not measured (SurfaceFlinger latency is empty on this phone); a long hot session not run.
* Further levers if 2.7 ms is not enough: flow on the APU (flow passes are about 1.5 ms of it, see PLAN.md), a cheaper first pyramid pass (downB 0.5 ms), a patch search under 64 registers.

## What was NOT done / not verified
* Nothing here was run on a phone: no on-phone timing, no thermal behaviour, no Adreno check. The renderer and engine were compiled for
  Android (NDK, arm64) and the lab runs the same engine sources on a desktop GPU.
* The simulator's cost classes (light 1.2+0.9 ms, mid 2.4+1.8, heavy 4.5+3.4 ms for the flow and a generated frame) are assumptions; real
  Mali numbers must come from `logcat -s FrameGen` (`cost guard:` and `game x fps -> shown y fps` lines).
* Adreno: compiler statistics only (below), no timing: AOC gives instruction and register counts, not milliseconds. The Adreno starting tiers are a guess from the
  smallest GPUs' unit counts, not a measurement.
* NPU/APU: nothing shipped. See `PHASE1_FINDINGS.md`; the measurement gate (a flow net that beats the GPU flow on quality and costs the
  game nothing) has not been run, and no engine hook for an external flow seed exists yet.

## Checking it on a phone
`adb logcat -s FrameGen AutoFilter`: look for `engine: Balanced, tier 0, ... half precision` (half precision on Mali), then per second
`game A fps -> shown B fps (Cx), D ms of GPU a generated frame`, and `cost guard:` lines when it holds, changes tier or switches off.
