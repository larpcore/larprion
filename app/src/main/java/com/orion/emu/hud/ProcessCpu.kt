package com.orion.emu.hud

import android.system.Os
import android.system.OsConstants
import java.io.File

/**
 * The share of the processor that this app's own processes use: Wine, the emulator, the game and the app. The system-wide
 * figure is closed to apps, but a process may read the times of every process of its own user.
 */
class ProcessCpu {

    private val ticksPerSecond = Os.sysconf(OsConstants._SC_CLK_TCK)
    private val cores = Os.sysconf(OsConstants._SC_NPROCESSORS_ONLN).let { if (it > 0) it else Os.sysconf(OsConstants._SC_NPROCESSORS_CONF) }
    private val uid = android.os.Process.myUid()
    private var before = emptyMap<Int, Long>()
    private var sampledAt = 0L

    /** Percent of all online cores since the previous call; null on the first one. */
    fun read(now: Long = System.nanoTime()): Int? {
        if (ticksPerSecond <= 0 || cores <= 0) return null
        val current = HashMap<Int, Long>()
        for (pid in ownPids()) ticks(pid)?.let { current[pid] = it }
        if (current.isEmpty()) return null
        val used = current.entries.sumOf { (pid, value) ->
            val previous = before[pid]
            // A new process starts with no ticks, so everything it has used was used during this interval.
            if (previous == null) value else (value - previous).coerceAtLeast(0)
        }
        val seconds = (now - sampledAt) / 1e9
        val first = sampledAt == 0L
        before = current
        sampledAt = now
        if (first || seconds <= 0) return null
        return Math.round(used * 100.0 / (seconds * ticksPerSecond * cores)).toInt().coerceIn(0, 100)
    }

    private fun ownPids(): List<Int> = File("/proc").list().orEmpty()
        .mapNotNull(String::toIntOrNull)
        .filter(::own)

    private fun own(pid: Int): Boolean = try {
        File("/proc/$pid/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("Uid:") }
                ?.substringAfter("Uid:")?.trim()?.split(' ', '\t')?.firstOrNull()?.toIntOrNull() == uid
        }
    } catch (_: Exception) {
        false
    }

    private fun ticks(pid: Int): Long? = try {
        File("/proc/$pid/stat").bufferedReader().use { it.readLine() }?.let(::parseTicks)
    } catch (_: Exception) {
        null
    }

    companion object {
        /** utime, stime and the waited-for children's times of a /proc/pid/stat line; the name may hold spaces and brackets. */
        fun parseTicks(line: String): Long? {
            val fields = line.substring(line.lastIndexOf(')') + 1).trim().split(' ')
            val user = fields.getOrNull(11)?.toLongOrNull() ?: return null
            val system = fields.getOrNull(12)?.toLongOrNull() ?: return null
            val childrenUser = fields.getOrNull(13)?.toLongOrNull() ?: 0L
            val childrenSystem = fields.getOrNull(14)?.toLongOrNull() ?: 0L
            return user + system + childrenUser + childrenSystem
        }
    }
}
