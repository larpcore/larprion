#pragma once

#include <stdint.h>
#include <android/hardware_buffer.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * CPU access to the buffers of X windows and pixmaps. A buffer that only the CPU writes (made by createHardwareBuffer) is registered here and stays mapped between the
 * drawing operations of a frame; the mapping is closed, which publishes the writes to the GPU, by cpuFlush() just before the renderer samples the buffer. Other buffers
 * (the ones a Vulkan or GL client shares) are locked and unlocked at each use as ever.
 *
 * cpuLock returns 0 on success. For a registered buffer a lock is then held until the matching cpuUnlock, and it is one lock for all of them, so that nothing can be
 * flushed while an operation uses its pixels and operations on two buffers cannot wait for each other. A failure holds nothing.
 */
void cpuMapRegister(AHardwareBuffer *buffer);
void cpuMapUnregister(AHardwareBuffer *buffer);
int cpuLock(AHardwareBuffer *buffer, uint64_t usage, void **address);
void cpuUnlock(AHardwareBuffer *buffer);
void cpuFlush(AHardwareBuffer *buffer);
// Unlocks a registered CPU-written buffer and returns the sync fence from AHardwareBuffer_unlock(), or -1 when no
// flush was needed. Ownership of a non-negative fence is passed to the caller.
int cpuFlushFence(AHardwareBuffer *buffer);

#ifdef __cplusplus
}
#endif
