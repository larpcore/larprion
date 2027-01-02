package com.orion.emu.hud

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File

/**
 * What an app is allowed to know about the phone while a game runs. A value the phone does not give is null; nothing is
 * estimated in its place, and one that was read once stays until it is read anew. Not thread-safe: use from one thread,
 * and [close] it there.
 */
class DeviceReadings(private val context: Context) {

    data class Reading(
        /** The share of all cores used by this app's processes, the game among them. */
        val cpuLoad: Int?,
        /** The highest current clock of any processor core, in MHz, and the mean highest clock. */
        val cpuMhz: Int?,
        val cpuMaxMhz: Int?,
        /** GPU busy percent and clock: from Mali's hardware counters, or a sysfs node where the phone allows one. */
        val gpuLoad: Int?,
        val gpuMhz: Int?,
        val gpuMaxMhz: Int?,
        val ramUsed: Long,
        val ramTotal: Long,
        val batteryPercent: Int?,
        val batteryCelsius: Float?,
        /** The processor's and the GPU's own temperature, where the phone lets an app read a sensor of them. */
        val cpuCelsius: Int? = null,
        val gpuCelsius: Int? = null,
        /** What leaves the battery, in watts; null while charging. */
        val watts: Float?,
        val charging: Boolean,
        /** Android's thermal status, 0 (none) to 6 (shutdown). */
        val thermal: Int,
        /** Whether this phone tells the GPU's load and clock at all, even while a value is still to come. */
        val gpuReadable: Boolean,
        val gpuClockReadable: Boolean,
    )

    private val activities = context.getSystemService(ActivityManager::class.java)
    private val batteryPower = BatteryPower(context)
    private val power = context.getSystemService(PowerManager::class.java)
    private val cores = Runtime.getRuntime().availableProcessors()
    private val cpuMax: Int? = mean((0 until cores).mapNotNull { number("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq") })
    private val sensors = SysfsSensors()
    private val mali = MaliGpuCounters()
    private val kgsl = KgslBusy()
    private val processes = ProcessCpu()

    private var lastGpuLoad: Int? = null
    private var lastCpuLoad: Int? = null
    private var lastCpuMhz: Int? = null
    private var lastCelsius: Float? = null
    private var lastGpuMhz: Int? = null
    private var lastCpuTemp: Int? = null
    private var lastGpuTemp: Int? = null
    private var lastPercent: Int? = null
    private var lastWatts: Float? = null

    fun read(): Reading {
        val memory = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
        val battery = batteryPower.read()
        val counters = mali.read()
        // a read that fails now and then keeps the value before it, so that nothing blinks in and out of the HUD
        // Mali's counters, then the kernel's nodes, then (Adreno phones that hide those) the GPU's own work stamps
        val nodeLoad = if (counters == null) sensors.gpuLoad() else null
        val stampLoad = if (counters == null && nodeLoad == null) kgsl.read() else null
        lastGpuLoad = (if (counters != null) counters.load else nodeLoad ?: stampLoad) ?: lastGpuLoad
        val nodeMhz = if (counters?.mhz == null) sensors.gpuMhz() else null
        lastGpuMhz = counters?.mhz ?: nodeMhz ?: lastGpuMhz
        lastCpuLoad = processes.read() ?: lastCpuLoad
        lastCpuMhz = peak((0 until cores).mapNotNull { number("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq") }) ?: lastCpuMhz
        lastCelsius = battery.celsius ?: lastCelsius
        lastCpuTemp = sensors.cpuCelsius() ?: lastCpuTemp
        lastGpuTemp = sensors.gpuCelsius() ?: lastGpuTemp
        lastPercent = battery.percent ?: lastPercent
        lastWatts = battery.watts
        return Reading(
            cpuLoad = lastCpuLoad,
            cpuMhz = lastCpuMhz,
            cpuMaxMhz = cpuMax,
            gpuLoad = lastGpuLoad,
            gpuMhz = lastGpuMhz,
            gpuMaxMhz = counters?.maxMhz,
            ramUsed = memory.totalMem - memory.availMem,
            ramTotal = memory.totalMem,
            batteryPercent = lastPercent,
            batteryCelsius = lastCelsius,
            cpuCelsius = lastCpuTemp,
            gpuCelsius = lastGpuTemp,
            watts = lastWatts,
            charging = battery.charging,
            thermal = if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else 0,
            gpuReadable = counters != null || sensors.hasLoad || kgsl.usable,
            gpuClockReadable = counters != null || sensors.hasClock,
        )
    }

    /** Between two reads, about ten times a second: the GPU's load has to be sampled that often. */
    fun slice() = mali.slice()

    fun close() {
        mali.close()
        kgsl.close()
    }

    private fun number(path: String): Long? = try {
        File(path).bufferedReader().use { it.readLine() }?.trim()?.toLongOrNull()
    } catch (_: Exception) {
        null
    }

    private fun mean(kilohertz: List<Long>): Int? = if (kilohertz.isEmpty()) null else (kilohertz.sum() / kilohertz.size / 1000).toInt()

    private fun peak(kilohertz: List<Long>): Int? = kilohertz.maxOrNull()?.let { (it / 1000).toInt() }

    companion object {
        /** The highest clock of each processor core in MHz, in the order Linux numbers them; null where it is hidden. */
        fun coreCeilings(): List<Int?> = (0 until Runtime.getRuntime().availableProcessors()).map { core ->
            runCatching { File("/sys/devices/system/cpu/cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toInt() / 1000 }.getOrNull()
        }
    }
}
