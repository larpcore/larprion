cmake_minimum_required(VERSION 3.22.1)

project(Orion)

set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O2 -Wno-unused-function -Wimplicit-function-declaration")

add_subdirectory(OpenXR-SDK)
add_subdirectory(adrenotools)

# ZeroFG: the Vulkan compute frame generator (Apache-2.0 OR GPL-2.0-or-later), with Orion's changes for Vulkan 1.1 drivers
# (see zerofg/ATTRIBUTION.md and docs/framegen). Its shaders are the SPIR-V 1.3 set in zerofg/shaders/prebuilt/rc3.
add_library(zerofg STATIC
        zerofg/src/zerofg.cc
        zerofg/src/df/df_context.cc
        zerofg/src/rc7/rc7_context.cc
        zerofg/src/hud/hud_layer.cc
)
target_include_directories(zerofg PUBLIC zerofg/include PRIVATE zerofg/src zerofg/shaders/prebuilt/rc3)
target_compile_features(zerofg PUBLIC cxx_std_20)
target_compile_options(zerofg PRIVATE -O2 -fvisibility=hidden)

# Add Winlator shared library
add_library(orion SHARED
        xr/engine.c
        xr/framebuffer.c
        xr/input.c
        xr/main.c
        xr/math.c
        xr/renderer.c
        orion/cpu_map.c
        orion/drawable.c
        orion/gpu_image.c
        orion/sysvshared_memory.c
        orion/xconnector_epoll.c
        orion/xinput_stream.c
        orion/xoutput_stream.c
        orion/arrays.c
        orion/perfboost.c
        orion/rambooster.cpp
        orion/mali_counters.cpp
        orion/kgsl_busy.cpp
        orion/accel_probe.cpp
        orion/framegen_selftest.cpp
        orion/framegen_device.cpp
        orion/renderer/frame_gen.cpp
        orion/vulkan.c
        orion/renderer/egl.cpp
        orion/pulse_tap.cpp
        orion/renderer/renderer_jni.cpp
        orion/renderer/displayx_server.cpp
        orion/renderer/direct_presenter.cpp
        orion/renderer/shader.cpp
        orion/renderer/window.cpp
        orion/renderer/cursor.cpp
        orion/renderer/xform.cpp
        orion/renderer/view_transformation.cpp
)

target_compile_options(orion PRIVATE -Wall -Wextra)
target_include_directories(orion PRIVATE orion/renderer orion/include zerofg/shaders/prebuilt/rc3)

target_link_libraries(orion
        log
        android
        dl
        jnigraphics
        openxr_loader
        aaudio
        EGL
        GLESv2
        GLESv3
        adrenotools
        vulkan
        zerofg
)

# DisplayX: an Xlib/XCB WSI layer for Android (Pipetto-crypto/DisplayX). Built here and laid into
# the container at launch when the player chose the DisplayX display server; it presents through
# the displayx_server.cpp half of the orion library instead of the EGL compositor.
add_library(displayx_layer SHARED
        displayx/displayx_layer.cpp
        displayx/id.cpp
        displayx/logger.cpp
)
target_include_directories(displayx_layer PRIVATE displayx displayx/stubs)
target_link_libraries(displayx_layer log android dl)

# Fake evdev devices for controller emulation (loaded via LD_PRELOAD into the guest)
add_library(fakeinput SHARED
        orion/fakeinput.cpp
)

target_compile_options(fakeinput PRIVATE -Wall -Wextra -fvisibility=hidden)

target_link_libraries(fakeinput
        log
        dl
)

# A cache for directory reads on Android shared storage (FUSE), loaded with LD_PRELOAD into the guest: a case-insensitive or missing-name lookup of Wine reads the whole directory,
# which costs tens of milliseconds a time through the storage daemon (DIRSHIM_OFF=1 turns it off)
add_library(dirshim SHARED
        orion/dirshim.c
)

target_link_libraries(dirshim
        dl
)

# Force SSBS (CPU speed fix): keeps speculative-store fast path enabled for arm64ec threads via LD_PRELOAD
add_library(force_ssbs SHARED
        orion/force_ssbs.c
)

target_compile_options(force_ssbs PRIVATE -Wall -Wextra -fvisibility=hidden)

target_link_libraries(force_ssbs
        dl
)

# AAudio output tap for in-game recording with DirectAudio (loaded via LD_PRELOAD into the guest)
add_library(audiotap SHARED
        orion/audiotap.cpp
)

target_compile_options(audiotap PRIVATE -Wall -Wextra -fvisibility=hidden)

target_link_libraries(audiotap
        log
        dl
        aaudio
)

# libaaudio.so replacement for the guest (aaudio_fake.cpp): same tap as audiotap plus full AAudio forwarding,
# installed into the guest's usr/lib as libaaudio.so so dlopen/dlsym-based callers (ALSA android_alsa plugin)
# are tapped too. Shipped in the APK under its own name so it cannot shadow the system libaaudio in the app process.
add_library(aaudiofake SHARED
        orion/aaudio_fake.cpp
)
set_target_properties(aaudiofake PROPERTIES OUTPUT_NAME "aaudiotapfake")

target_compile_options(aaudiofake PRIVATE -Wall -Wextra -fvisibility=hidden)

target_link_libraries(aaudiofake
        log
        dl
)

# pasink: lightweight PulseAudio 13.0 client for sink suspend/resume, route recovery, and mic state queries
add_library(pasink SHARED
        pasink/pasink.c
)

target_link_libraries(pasink
        log
        dl
)