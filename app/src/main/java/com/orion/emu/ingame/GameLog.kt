package com.orion.emu.ingame

import android.content.Context
import android.net.Uri
import android.text.format.DateFormat
import androidx.preference.PreferenceManager
import com.orion.emu.core.Callback
import com.orion.emu.core.FileUtils
import com.orion.emu.core.OrionPaths
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.util.Date

class LogLine(val time: String, val text: String)

/**
 * What the game's programs print, kept for the menu's Logs page and written whole to a file in the Orion folder.
 * Lines arrive on whatever thread reads a program's output; the page reads a copy.
 */
class GameLog(context: Context, executable: String) : Callback<String> {
    private val lock = Any()
    private val lines = ArrayDeque<LogLine>()
    private var copy: List<LogLine>? = emptyList()
    val logFile: File = file(context, executable)
    private var writer: BufferedWriter? = try {
        BufferedWriter(FileWriter(logFile))
    } catch (e: IOException) {
        null
    }

    /** While paused the page gets no new lines; the file still does. */
    @Volatile
    var paused = false

    override fun call(line: String) {
        val text = line.replace("\n", "")
        synchronized(lock) {
            writer?.let {
                try {
                    it.write(text)
                    it.newLine()
                    it.flush()
                } catch (e: IOException) {
                    // a full or gone disk must not take the game down; the page still has its lines
                    writer = null
                }
            }
            if (paused) return
            lines.addLast(LogLine(DateFormat.format("HH:mm:ss", System.currentTimeMillis()).toString(), text))
            if (lines.size > KEPT) lines.removeFirst()
            copy = null
        }
    }

    /** The lines so far, oldest first. The same list comes back until a line is added. */
    fun lines(): List<LogLine> = synchronized(lock) { copy ?: lines.toList().also { copy = it } }

    fun clear() = synchronized(lock) {
        lines.clear()
        copy = emptyList()
    }

    companion object {
        private const val KEPT = 2_000

        /** The Orion folder's "logs", where this log and the logs of DXVK, VKD3D, DXML and the wrapper are written. */
        @JvmStatic
        fun folder(context: Context): File {
            val chosen = PreferenceManager.getDefaultSharedPreferences(context).getString("orion_path_uri", null)
            val root = if (chosen != null) File(FileUtils.getFilePathFromUri(context, Uri.parse(chosen))) else File(OrionPaths.DEFAULT_ORION_PATH)
            return File(root, "logs").also { it.mkdirs() }
        }

        private fun file(context: Context, executable: String): File {
            val name = executable.substringBeforeLast('.').replace(Regex("\\s"), "_").lowercase()
            return File(folder(context), name + "_" + DateFormat.format("yyyy-MM-dd_HH-mm-ss", Date()) + ".txt")
        }
    }
}
