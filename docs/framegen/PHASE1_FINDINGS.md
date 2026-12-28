# Frame generation, phase 1 findings (2026-12-10)

Measured with the debug-only probe in this repo (`app/src/main/cpp/orion/accel_probe.cpp`, started with
`adb shell am start -n com.larprion.emu/.debug.AccelProbeActivity`), run as an ordinary app, no root, on both phones.
GPU coverage is from `D:\DXMali REPORTS\gpuprobe` (97 Vulkan devices reported by users, 98 files).

## 1. What an ordinary app can reach

| | OPPO CPH2763, MT6878 (Dimensity 7300) | Samsung SM-G990B2, Snapdragon 888 |
|---|---|---|
| MediaTek `libneuron_adapter_mgvi.so` | loads; has `NeuronModel_create`, `NeuronCompilation_create`, `NeuronExecution_create`, `NeuronMemory_createFromAHardwareBuffer`, `Neuron_getVersion` | not present |
| `libneuronusdk_adapter.mtk.so`, `libneuron_runtime.7.so` | load | not present |
| Qualcomm `libcdsprpc.so` (FastRPC) | not present | loads; has `remote_handle64_open/invoke`, `rpcmem_alloc`, `fastrpc_mmap`, `remote_session_control` |
| `libQnnHtp.so`, `libQnnSystem.so` | no | no (not shipped; would have to be bundled) |
| Android NNAPI devices | `mtk-mdla_shim` (accelerator), `mtk-neuron_shim` (accelerator), reference CPU | `qti-default`, `qti-dsp` (accelerator), `qti-gpu`, reference CPU |
| Vulkan | Mali-G615 MC2, 1.3.247, sync2, fp16, subgroup 16, A2B10G10R10 storage | Adreno 660, **1.1.128**, no sync2, fp16, cubic filter, A2B10G10R10 storage |

So the MediaTek APU is directly reachable without root through its own library, and Qualcomm's FastRPC entry point is
reachable (QNN itself is not shipped on the phone).

## 2. NPU speed for a flow-network-sized convolution stack

Five 3x3 convolutions, 6 -> 24 -> 24 -> 24 -> 24 -> 4 channels, through NNAPI, 30 timed runs after warm-up. "Median" is one
whole run including the hand-over, input and output copied by the CPU (so it is an upper bound for a zero-copy path).

| device | 160x96 int8 | 160x96 fp16 | 320x180 int8 | 320x180 fp16 |
|---|---|---|---|---|
| OPPO `mtk-neuron_shim` | **1.31 ms** | 2.00 ms | **2.81 ms** | 5.30 ms |
| OPPO `mtk-mdla_shim` | 1.93 ms | 2.30 ms | 3.39 ms | 5.58 ms |
| Samsung `qti-dsp` | 318.6 ms | compile fails | 1228.7 ms | compile fails |
| Samsung `qti-default` | 319.9 ms | 3.06 ms (on the GPU) | 1223.7 ms | 8.67 ms (on the GPU) |
| Samsung `qti-gpu` | int8 refused | 3.03 ms | int8 refused | 8.68 ms |

Reading it:
- **MediaTek: the APU is fast enough.** 1.3 ms for the 160x96 stack is in line with FG-MTK's 1.6 ms RIFE-lite on the
  Dimensity 8300 with the native API. A flow net at 1/8 to 1/4 resolution fits in a few ms and runs beside the GPU.
- **Snapdragon 888: NNAPI is not the way.** The DSP int8 path is 300 times slower (the old `build_lahaina` HAL), and the DSP
  takes no fp16. The "fast" fp16 numbers are the Adreno GPU, which is the resource frame generation is competing for.
  Whether QNN HTP v68 int8 is fast is **still unmeasured** and needs the QNN libraries bundled (licence read first).
  Until then the Samsung is GPU-only.
- **Update (QNN measured, Samsung SM-G990B2, Snapdragon 888, Hexagon v68).** Qualcomm's own runtime (QNN 2.42 through ONNX
  Runtime's QNN backend, CPU fallback forbidden so every number is the named processor), the same conv stack, median of 30 runs
  including the hand-over of input and output through the CPU:

  | backend | 160x96 | 320x180 |
  |---|---|---|
  | **QNN HTP (Hexagon DSP), int8** | **0.74 ms** | **1.63 ms** |
  | QNN GPU (Adreno 660, OpenCL), float | 4.53 ms | 15.62 ms |
  | NNAPI `qti-dsp`, int8 (the row above) | 318.6 ms | 1228.7 ms |
  | QNN HTP, fp16 | not supported on v68 (int8 only) | |

  So the Snapdragon 888 DSP is about **430x / 750x faster through QNN than through NNAPI**, and fast enough for a flow net at
  1/4 resolution in under 2 ms beside the GPU. (A first run of this probe showed 4-30 ms "on the DSP": that was the CPU, because
  ONNX Runtime falls back silently; see tools/qnn_probe/README.md.)
- **But it cannot be shipped.** The QNN libraries are under the Qualcomm AI Hub Model License: use and benchmarking are allowed;
  distribution only "in object code format and as incorporated in Your software application", and "nothing herein grants You a
  license to distribute or sublicense the Software on a standalone basis" (so not as a downloadable pack either); it carries
  field-of-use restrictions, a covenant not to assert patents, and Qualcomm may terminate it without cause. Orion is GPL-3.0, whose
  recipients may not be given further restrictions. Decision (recommended, awaiting the owner): do not bundle or download QNN.
  What remains for Snapdragon: the GPU engine (works), and NNAPI only on SoCs whose driver is fast (the 888's is not).
- **What Winlator NeuralScale does (read from `third_party_src`, 2026-12-10).** NeuralScale is an *upscaler* (an FSR 4 INT8 U-Net on the
  Hexagon NPU, zero-copy through AHardwareBuffer, synchronised with the GPU by Vulkan events), not frame generation. The original
  (michaelisomer-cyber, v6, GPL-3.0) **ships Qualcomm's QNN runtime inside its own APK** (about 100 MB: `libQnnHtp.so`,
  `libQnnHtpPrepare.so` 88 MB, `libQnnSystem.so`, stubs and skels, for HTP v79 and v81 only, i.e. Snapdragon 8 Elite and
  8 Elite Gen 5); it credits "Qualcomm AI Engine Direct SDK" in the README and carries no Qualcomm licence text. On older chips (v68 to v75) it falls
  back to the GPU, as the 888 does. The ports by The412Banner (Bannerlator) and DroidDeck chose **not** to ship it: "Qualcomm's QNN
  runtime is not in this repository or the APK"; they use the phone's own QNN runtime when the vendor lists it in
  `public.libraries.txt`, else a separate NPU pack "under Qualcomm's own licence". Orion should follow the ports, not the original.
- **The phone's own runtime, on our two phones.** OPPO (MediaTek): `libneuron_adapter_mgvi.so` and `libneuron_runtime.7.so` are on
  `/vendor/etc/public.libraries.txt`, so an app may use MediaTek's NPU with nothing shipped (the NNAPI rows above already run through
  it). Samsung (Snapdragon 888): no `libQnn*` is offered (Phase 1 probe; a re-check was not possible, the phone was offline), so QNN
  there would mean shipping Qualcomm's files. Consequence: the Snapdragon NPU is out unless Qualcomm's licence changes or a phone
  offers its own runtime (as the newest OnePlus phones do for NeuralScale); the MediaTek APU path stays open.
- All the NNAPI rows above were NNAPI measurements; MediaTek's own `Neuron*` API (what FG-MTK uses) should be at least this fast.

## 3. GPU coverage (97 devices)

| | count |
|---|---|
| Arm Mali | 95 |
| Qualcomm Adreno (710, 830 only) | 2 |
| SwiftShader (software, OnePlus 8 Pro report) | 1 |
| Vulkan 1.3 or 1.4 with `synchronization2` (ZeroFG's floor today) | **79** |
| Vulkan 1.1 (no sync2) | 17 (16 Mali, SwiftShader) |
| Adreno 710: 1.1.128 **with** the sync2 extension | 1 |
| `A2B10G10R10` storage + blit | 97 of 97 |
| `R8_UNORM` storage, extended storage formats | 97 of 97 |
| half-precision shader maths | 96 of 97 (not SwiftShader) |
| `VK_ANDROID_external_memory_android_hardware_buffer` | 96 of 97 |
| compute workgroup invocations: 1024 / 512 / 384 / 128 | most / G57 G77 G78 G68 / G52 G76 / SwiftShader |
| subgroup size (1.3 drivers) | 8 (G52 r38/r49), 16 (all other Mali), 64 (Adreno 830) |

Which GPUs fall below ZeroFG's floor (Vulkan 1.3 + sync2): Mali-G52 r18/r20, G57 MC2 r32p1, G68 r32p1, G610 MC6 r32p1, G76 r26p0,
G77 MC9 r26p0/r32p1 and the same GPUs on old drivers, plus Adreno 710 (1.1.128) and the Samsung's Adreno 660 (1.1.128). The
same GPU families are above the floor on newer drivers (e.g. G77 r49p1 is 1.3), so it is a **driver** age, not a chip, limit.

## 4. What it takes for the engine to run on all of them

Read from the ZeroFG 1.2.2 sources:
1. **Barriers.** The only Vulkan 1.3 calls in the engine are `vkCmdPipelineBarrier2` (3 places) with the `*_BARRIER_2`
   structures. Replace by a small shim: use `VK_KHR_synchronization2` where present (Adreno 710), else translate to legacy
   `vkCmdPipelineBarrier`. Everything else it calls exists in Vulkan 1.0/1.1.
2. **Shaders.** The prebuilt SPIR-V is compiled with `--target-env vulkan1.3` (SPIR-V 1.6), which a 1.1 driver rejects.
   Build a second set with `vulkan1.1` (SPIR-V 1.3) using the NDK's own `glslc`/`spirv-opt` (present in
   `ndk/29.0.14206865/shader-tools`). 60 shaders, one extension each at most (`GL_KHR_shader_subgroup_*`, only in the 64-wide
   "Modern" forms, not needed by Compat).
3. **Workgroups** are 8x8 and 16x16 (and one of 4x4, one 64-wide for the subgroup form): all within even the G52's 384 limit.
4. **Subgroups:** only the 64-wide forms need them. 8- and 16-wide GPUs use the Compat forms (the WinlatorMali Mali forms
   `rc3_mali_*` are the tuned versions for wave 16).
5. **Optional** speed features stay optional (fp16 colour, cubic filter), chosen by what the device reports.
6. **Capability gate.** Run the probe's checks at start: Vulkan >= 1.1 + `A2B10G10R10` storage/blit + `R8` storage + extended
   formats + AHB sharing. Anything below that (SwiftShader, devices with no AHB sharing) shows frame generation as
   "not available on this GPU" with the reason, and never starts.
7. **Own the Vulkan device.** On the Samsung the system Adreno driver is 1.1.128; Orion already ships Turnip (1.3+) and
   loads it with adrenotools, so the engine may run on whichever device the game's wrapper uses, or on its own device
   created from the same driver. To be decided in phase 2 by measurement.

## 5. What this changes in the plan
- GPU-only frame generation is the product and must run on every device in the table above. The NPU is an extra, per SoC.
- **MediaTek APU path: go.** Proceed to the real NPU work (Neuron API with AHB sharing, a small INT8 flow net).
- **Snapdragon NPU path: undecided.** Needs QNN HTP v68 measured with bundled libraries; the licence must be read first.
- Phase 2 gains a task: "down-level ZeroFG to Vulkan 1.1 (sync2 shim + SPIR-V 1.3 set)", before the renderer hook.
