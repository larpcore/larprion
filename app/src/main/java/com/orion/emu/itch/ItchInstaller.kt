package com.orion.emu.itch

import com.orion.emu.library.StoreQueue
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipFile

class ItchCancelled : IOException("cancelled")

/**
 * Resumable HTTP downloader, archive extractor (.zip, .7z, .tar.gz, .tar.xz, .exe),
 * and Windows executable picker for itch.io games.
 */
object ItchInstaller {

    fun safePath(root: File, relative: String): File {
        val clean = relative.replace('\\', '/').trim('/')
        require(clean.isNotEmpty() && !clean.startsWith("/") && !clean.contains('\u0000')) { "Invalid archive path" }
        val parts = clean.split('/')
        require(parts.none { it == "." || it == ".." || it.isEmpty() }) { "Archive path escapes game directory" }
        val target = File(root, clean)
        val rootCanon = root.canonicalPath
        val targetCanon = target.canonicalPath
        require(targetCanon == rootCanon || targetCanon.startsWith(rootCanon + File.separator)) {
            "Archive path escapes game directory"
        }
        return target
    }

    /** Downloads [url] to [destination] with HTTP Range resume support. */
    fun download(
        session: ItchSession,
        url: String,
        destination: File,
        expectedSize: Long = -1L,
        cancelled: () -> Boolean,
        onLength: (total: Long, offset: Long) -> Unit,
        onProgress: (done: Long) -> Unit,
    ): Long {
        val validatorFile = File(destination.parentFile, ".validator")
        val token = session.apiKey() ?: throw ItchSignedOut()

        val validator = validatorFile.takeIf { it.isFile && !Files.isSymbolicLink(it.toPath()) }?.readText()?.trim().orEmpty()
        val offset = if (validator.isNotBlank() && destination.isFile) destination.length() else 0L

        return openAndStream(
            initialUrl = url,
            token = token,
            offset = offset,
            validator = validator,
            destination = destination,
            validatorFile = validatorFile,
            expectedSize = expectedSize,
            cancelled = cancelled,
            onLength = onLength,
            onProgress = onProgress,
        )
    }

    private fun openAndStream(
        initialUrl: String,
        token: String,
        offset: Long,
        validator: String,
        destination: File,
        validatorFile: File,
        expectedSize: Long,
        cancelled: () -> Boolean,
        onLength: (total: Long, offset: Long) -> Unit,
        onProgress: (done: Long) -> Unit,
    ): Long {
        var currentUrl = initialUrl
        var sendAuth = true
        repeat(10) {
            if (cancelled()) throw ItchCancelled()
            val parsed = URL(currentUrl)
            require(parsed.protocol == "https") { "itch.io downloads require HTTPS" }
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 60_000
                setRequestProperty("Accept-Encoding", "identity")
                if (sendAuth && parsed.host == "api.itch.io") {
                    setRequestProperty("Authorization", "Bearer $token")
                }
                if (offset > 0 && validator.isNotBlank()) {
                    setRequestProperty("Range", "bytes=$offset-")
                    setRequestProperty("If-Range", validator)
                }
            }
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location") ?: throw IOException("Invalid download redirect")
                    val next = URL(parsed, loc)
                    require(next.protocol == "https") { "Download redirect requires HTTPS" }
                    if (next.host != parsed.host) sendAuth = false
                    currentUrl = next.toString()
                    return@repeat
                }
                if (code == 416) {
                    // Range not satisfiable: restart from 0
                    destination.delete()
                    validatorFile.delete()
                    if (offset > 0) {
                        return openAndStream(initialUrl, token, 0L, "", destination, validatorFile, expectedSize, cancelled, onLength, onProgress)
                    }
                    throw ItchHttpException(code)
                }
                if (code == 401 || code == 403) {
                    if (sendAuth) throw ItchSignedOut()
                    throw ItchHttpException(code)
                }
                if (code !in 200..299) throw ItchHttpException(code)

                val resumed = code == 206
                val contentLength = conn.contentLengthLong
                val total = if (resumed) {
                    val range = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(conn.getHeaderField("Content-Range").orEmpty())
                        ?: throw IOException("Invalid download range")
                    val (start, end, size) = range.destructured
                    if (!(offset > 0 && start.toLong() == offset && end.toLong() == size.toLong() - 1)) {
                        throw IOException("Invalid download range")
                    }
                    size.toLong()
                } else if (expectedSize > 0) {
                    expectedSize
                } else {
                    contentLength
                }

                destination.parentFile?.mkdirs()
                if (!resumed) {
                    destination.delete()
                    validatorFile.delete()
                    val etag = conn.getHeaderField("ETag")?.takeUnless { it.startsWith("W/") }
                        ?: conn.getHeaderField("Last-Modified")
                    if (!etag.isNullOrBlank()) validatorFile.writeText(etag)
                }

                var done = if (resumed) offset else 0L
                onLength(total, done)
                onProgress(done)

                val buffer = ByteArray(256 * 1024)
                conn.inputStream.use { input ->
                    FileOutputStream(destination, resumed).use { output ->
                        while (true) {
                            if (cancelled()) throw ItchCancelled()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            onProgress(done)
                        }
                        output.fd.sync()
                    }
                }
                if (total > 0 && done != total) throw IOException("Incomplete download ($done of $total bytes)")
                return done
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects during download")
    }

    /** Extracts [archive] into [destination]. */
    fun extract(archive: File, destination: File, cancelled: () -> Boolean, onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }) {
        destination.mkdirs()
        val lower = archive.name.lowercase()
        when {
            lower.endsWith(".zip") -> extractZip(archive, destination, cancelled, onProgress)
            lower.endsWith(".7z") -> extract7z(archive, destination, cancelled, onProgress)
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") ->
                extractTar(GzipCompressorInputStream(BufferedInputStream(FileInputStream(archive))), destination, cancelled)
            lower.endsWith(".tar.xz") || lower.endsWith(".txz") ->
                extractTar(XZCompressorInputStream(BufferedInputStream(FileInputStream(archive))), destination, cancelled)
            lower.endsWith(".exe") -> {
                val ok = archive.inputStream().use { it.read() == 'M'.code && it.read() == 'Z'.code }
                if (!ok) throw StoreQueue.Hopeless("The download was not a Windows executable")
                val target = safePath(destination, archive.name)
                archive.inputStream().use { input ->
                    target.outputStream().use { output -> copyBounded(input, output, cancelled) }
                }
            }
            else -> {
                // Force download can bring any file, so go by what it starts with rather than by its name.
                val head = archive.inputStream().use { input -> ByteArray(6).also { input.read(it) } }
                    .joinToString("") { "%02x".format(it) }
                when {
                    head.startsWith("504b") -> extractZip(archive, destination, cancelled, onProgress)
                    head.startsWith("377abcaf271c") -> extract7z(archive, destination, cancelled, onProgress)
                    head.startsWith("1f8b") ->
                        extractTar(GzipCompressorInputStream(BufferedInputStream(FileInputStream(archive))), destination, cancelled)
                    head.startsWith("fd377a585a00") ->
                        extractTar(XZCompressorInputStream(BufferedInputStream(FileInputStream(archive))), destination, cancelled)
                    head.startsWith("4d5a") -> {
                        val target = safePath(destination, archive.name + ".exe")
                        archive.inputStream().use { input ->
                            target.outputStream().use { output -> copyBounded(input, output, cancelled) }
                        }
                    }
                    else -> extractOther(archive, destination, cancelled)
                }
            }
        }
        destination.walkTopDown().forEach {
            if (cancelled()) throw ItchCancelled()
            if (Files.isSymbolicLink(it.toPath())) throw StoreQueue.Hopeless("Game archive contains symbolic links")
        }
    }

    private val ARCHIVE_SUFFIXES = listOf(
        ".zip", ".7z", ".rar", ".tar.gz", ".tgz", ".tar.xz", ".txz",
        ".tar.bz2", ".tbz2", ".tar", ".cab", ".iso",
    )

    private fun isArchive(name: String): Boolean {
        val lower = name.lowercase()
        return ARCHIVE_SUFFIXES.any { lower.endsWith(it) }
    }

    /** Opens archives packed inside the download, two levels at most, until an `.exe` turns up. */
    fun unpackNested(root: File, cancelled: () -> Boolean) {
        repeat(2) {
            if (findExecutables(root).isNotEmpty()) return
            val inner = root.walkTopDown()
                .filter { it.isFile && isArchive(it.name) }
                .toList()
            if (inner.isEmpty()) return
            for (archive in inner) {
                var target = File(archive.parentFile, archive.nameWithoutExtension)
                if (target.exists()) target = File(archive.parentFile, archive.name + "_unpacked")
                extract(archive, target, cancelled)
                archive.delete()
            }
        }
    }

    /** Everything libarchive reads that the branches above do not: .rar (4 and 5), .cab, .iso, .tar.bz2 and more. */
    private fun extractOther(archive: File, destination: File, cancelled: () -> Boolean) {
        val unsupported = "Unsupported package format: ${archive.name}"
        try {
            val handle = Archive.readNew()
            try {
                Archive.readSupportFilterAll(handle)
                Archive.readSupportFormatAll(handle)
                Archive.readOpenFileName(handle, archive.path.toByteArray(), 256L * 1024)
                val buffer = ByteBuffer.allocateDirect(256 * 1024)
                var files = 0
                while (true) {
                    if (cancelled()) throw ItchCancelled()
                    val entry = Archive.readNextHeader(handle)
                    if (entry == 0L) break
                    val name = ArchiveEntry.pathnameUtf8(entry)
                        ?: ArchiveEntry.pathname(entry)?.toString(Charsets.UTF_8)
                        ?: throw StoreQueue.Hopeless(unsupported)
                    val relative = name.replace('\\', '/').trimEnd('/').removePrefix("./")
                    if (relative.isEmpty() || relative == ".") continue
                    val type = ArchiveEntry.filetype(entry)
                    if (type == ArchiveEntry.AE_IFLNK || ArchiveEntry.hardlink(entry) != null) {
                        throw StoreQueue.Hopeless("Game archive contains links")
                    }
                    val target = safePath(destination, relative)
                    if (type == ArchiveEntry.AE_IFDIR) {
                        target.mkdirs()
                        continue
                    }
                    target.parentFile?.mkdirs()
                    target.outputStream().use { output ->
                        while (true) {
                            if (cancelled()) throw ItchCancelled()
                            buffer.clear()
                            Archive.readData(handle, buffer)
                            buffer.flip()
                            if (!buffer.hasRemaining()) break
                            if ((target.parentFile?.usableSpace ?: Long.MAX_VALUE) <= buffer.remaining() + 1024 * 1024L) {
                                throw IOException("Not enough space for this game")
                            }
                            output.channel.write(buffer)
                        }
                    }
                    files++
                }
                if (files == 0) throw StoreQueue.Hopeless(unsupported)
            } finally {
                Archive.readFree(handle)
            }
        } catch (e: ArchiveException) {
            // damaged, password-protected, one part of a split set, or not an archive at all
            throw StoreQueue.Hopeless("Could not open ${archive.name}: ${e.message}")
        } catch (_: LinkageError) {
            // the native library did not load on this phone: say so rather than close the app
            throw StoreQueue.Hopeless("This phone cannot open ${archive.name}.")
        }
    }

    private fun extractZip(archive: File, destination: File, cancelled: () -> Boolean, onProgress: (Long, Long) -> Unit) {
        ZipFile(archive).use { zip ->
            if (zip.size() == 0) throw StoreQueue.Hopeless("Empty game archive")
            val total = zip.entries().asSequence().sumOf { it.size.coerceAtLeast(0) }
            var unpacked = 0L
            val seen = mutableSetOf<String>()
            val buffer = ByteArray(256 * 1024)
            for (entry in zip.entries()) {
                if (cancelled()) throw ItchCancelled()
                val normalized = entry.name.replace('\\', '/')
                val relative = normalized.trimEnd('/')
                if (relative.isEmpty()) continue
                val target = safePath(destination, relative)
                if (!seen.add(relative.lowercase())) throw StoreQueue.Hopeless("Archive has duplicate file paths")
                if (normalized.endsWith('/')) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output ->
                            val crc = CRC32()
                            var bytes = 0L
                            while (true) {
                                if (cancelled()) throw ItchCancelled()
                                val n = input.read(buffer)
                                if (n < 0) break
                                if ((target.parentFile?.usableSpace ?: Long.MAX_VALUE) <= n + 1024 * 1024L) {
                                    throw IOException("Not enough space for this game")
                                }
                                output.write(buffer, 0, n)
                                crc.update(buffer, 0, n)
                                bytes += n
                                unpacked += n
                                onProgress(unpacked, total)
                            }
                            if (entry.size >= 0 && (bytes != entry.size || (entry.crc >= 0 && crc.value != entry.crc))) {
                                throw IOException("Incomplete or damaged ZIP entry")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun extract7z(archive: File, destination: File, cancelled: () -> Boolean, onProgress: (Long, Long) -> Unit) {
        SevenZFile(archive).use { sevenZ ->
            val total = sevenZ.entries.sumOf { it.size }
            var unpacked = 0L
            val buffer = ByteArray(256 * 1024)
            while (true) {
                if (cancelled()) throw ItchCancelled()
                val entry = sevenZ.nextEntry ?: break
                val normalized = entry.name.replace('\\', '/').trimEnd('/')
                if (normalized.isEmpty()) continue
                val target = safePath(destination, normalized)
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { output ->
                        var remaining = entry.size
                        while (remaining > 0) {
                            if (cancelled()) throw ItchCancelled()
                            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                            val n = sevenZ.read(buffer, 0, toRead)
                            if (n < 0) throw IOException("Unexpected end of 7z archive")
                            if ((target.parentFile?.usableSpace ?: Long.MAX_VALUE) <= n + 1024 * 1024L) {
                                throw IOException("Not enough space for this game")
                            }
                            output.write(buffer, 0, n)
                            remaining -= n
                            unpacked += n
                            onProgress(unpacked, total)
                        }
                    }
                }
            }
        }
    }

    private fun extractTar(stream: InputStream, destination: File, cancelled: () -> Boolean) {
        TarArchiveInputStream(stream).use { tar ->
            var entry: TarArchiveEntry? = tar.nextTarEntry
            while (entry != null) {
                if (cancelled()) throw ItchCancelled()
                if (entry.isSymbolicLink || entry.isLink) {
                    throw StoreQueue.Hopeless("Game archive contains links")
                }
                val normalized = entry.name.replace('\\', '/').trimEnd('/')
                if (normalized.isNotEmpty()) {
                    val target = safePath(destination, normalized)
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else if (entry.isFile) {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { output -> copyBounded(tar, output, cancelled) }
                    }
                }
                entry = tar.nextTarEntry
            }
        }
    }

    private fun copyBounded(input: InputStream, output: FileOutputStream, cancelled: () -> Boolean) {
        val buffer = ByteArray(256 * 1024)
        while (true) {
            if (cancelled()) throw ItchCancelled()
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
        }
    }

    /** Finds every Windows `.exe` file inside [root]; the person picks which one is the game. */
    fun findExecutables(root: File): List<File> =
        root.walkTopDown()
            .onEnter { !Files.isSymbolicLink(it.toPath()) }
            .filter { it.isFile && it.extension.equals("exe", ignoreCase = true) }
            .toList()

    /** Picks the most likely main game executable from [executables] relative to [root]. */
    fun pickDefaultExecutable(root: File, executables: List<File>, title: String): File? {
        if (executables.isEmpty()) return null
        val titleTokens = title.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim().split(' ').filter { it.length > 2 }.toSet()
        return executables.minByOrNull { exe ->
            val rel = exe.relativeTo(root).invariantSeparatorsPath
            val name = exe.nameWithoutExtension.lowercase()
            val depth = rel.count { it == '/' }
            val penalty = when {
                name.contains("launcher") || name.contains("config") || name.contains("setup") || name.contains("unitycrashhandler") ||
                    name.startsWith("unins") || name.startsWith("crashreport") || name.startsWith("vc_redist") || name.startsWith("vcredist") -> 20
                else -> 0
            }
            val tokenMatch = if (titleTokens.any { it in name }) -5 else 0
            (penalty + tokenMatch) * 1000 + depth * 100 - (exe.length() / (1024 * 1024)).toInt().coerceAtMost(99)
        }
    }
}
