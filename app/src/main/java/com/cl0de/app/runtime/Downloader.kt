package com.cl0de.app.runtime

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Download with progress and a sha256 check. Writes to .part and renames when done. A connection that drops goes on
 * from the byte it stopped at, a few times by itself and also on the next try: on a weak network the hundred
 * megabytes of Ubuntu and OpenCode started over each time and never arrived.
 */
object Downloader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** Pause before a retry, times its number. */
    internal var pause = 1_500L

    /** "Stop" on the setup screen: the current connection is cut and the piece on disk stays for later. */
    class Cancelled : IOException("Download stopped") // i18n-ignore

    @Volatile private var cancelled = false
    @Volatile private var current: okhttp3.Call? = null

    fun cancel() { cancelled = true; current?.cancel() }
    fun resetCancel() { cancelled = false }

    /** The biggest saved piece in [dir], for "64 MB is saved" and the Continue button. */
    fun savedBytes(dir: File): Long = dir.listFiles()?.filter { it.name.endsWith(".part") }?.maxOfOrNull { it.length() } ?: 0L

    fun fetch(url: String, dest: File, sha256: String?, onProgress: (done: Long, total: Long) -> Unit) = fetch(url, dest, sha256, 0L, onProgress)

    private fun fetch(url: String, dest: File, sha256: String?, minSpeed: Long, onProgress: (done: Long, total: Long) -> Unit) {
        dest.parentFile?.mkdirs()
        if (dest.exists() && (sha256 == null || sumOf(dest, sha256) == sha256)) {
            onProgress(dest.length(), dest.length()); return
        }
        val part = File(dest.path + ".part")
        // what the piece on the disk was cut from: another version under the same name must not be glued
        // to it. The .from file holds url, then total and ETag when the server gave them.
        val from = File(dest.path + ".from")
        if (part.exists() && metaOf(from)?.first != url) { part.delete(); from.delete() }
        if (!from.exists()) from.writeText(url)
        // a resumed piece shows its real progress at once, not 0% until the first new bytes land
        if (part.length() > 0) onProgress(part.length(), metaOf(from)?.second ?: -1L)
        var tries = 0
        while (true) {
            if (cancelled) throw Cancelled()
            val had = part.length()
            try { pull(url, part, from, minSpeed, onProgress); break } catch (e: IOException) {
                if (cancelled) throw Cancelled()
                if (e is Slow) throw e
                if (part.length() > had) tries = 0
                if (++tries > (if (minSpeed > 0) 2 else 4)) throw e
                Thread.sleep(pause * tries)
            }
        }
        val got = if (sha256 != null) sumOf(part, sha256) else null
        if (got != sha256) {
            part.delete(); from.delete()
            error("Checksum mismatch for ${dest.name}: $got")
        }
        dest.delete()
        if (!part.renameTo(dest)) error("Could not rename ${part.name}")
        from.delete()
        onProgress(dest.length(), dest.length())
    }

    /** (url, total or -1, etag) from a .from file; an old one holds only the url. */
    private fun metaOf(from: File): Triple<String, Long, String>? = runCatching {
        val lines = from.readText().lines()
        Triple(lines[0], lines.getOrNull(1)?.toLongOrNull() ?: -1L, lines.getOrNull(2).orEmpty())
    }.getOrNull()

    /** Where a file can come from; [sum] is a sha256 in hex or npm's "sha512-…". */
    class Source(val url: String, val sum: String?)

    private class Slow : IOException("The download crawls") // i18n-ignore

    /**
     * The first source that works. One that crawls (under [slow] bytes a second) is left for the next, and when
     * all of them crawl the first is taken as it is; what already came stays on the disk for it.
     * [onSource] hears each source tried, so the screen can say it is trying another server.
     */
    fun fetchAny(sources: List<Source>, dest: File, onSource: (Int) -> Unit = {}, onProgress: (done: Long, total: Long) -> Unit) {
        var last: Exception? = null
        var lastReal: Exception? = null
        for (hurry in listOf(true, false)) for ((i, s) in sources.withIndex()) {
            if (cancelled) throw Cancelled()
            onSource(i)
            // each source keeps its own piece: their archives differ byte by byte
            val f = if (i == 0) dest else File(dest.path + ".$i")
            try {
                fetch(s.url, f, s.sum, if (hurry && sources.size > 1) slow else 0L, onProgress)
                if (f != dest) { dest.delete(); if (!f.renameTo(dest)) error("Could not rename ${f.name}") }
                sources.indices.forEach { n -> val o = dest.path + (if (n == 0) "" else ".$n"); File("$o.part").delete(); File("$o.from").delete() }
                return
            } catch (e: Exception) {
                if (e is Cancelled || Thread.interrupted()) throw e
                last = e
                // "it crawls" must not hide the network dying on the next source: the last real failure is told
                if (e !is Slow) lastReal = e
            }
        }
        throw lastReal ?: last ?: IOException("Nothing to download") // i18n-ignore
    }

    internal var slow = 40_000L
    internal var slowAfter = 20_000L

    /** One connection: adds to [part] what it doesn't have yet. */
    private fun pull(url: String, part: File, from: File, minSpeed: Long, onProgress: (done: Long, total: Long) -> Unit) {
        val have = part.length()
        val meta = metaOf(from)
        val req = Request.Builder().url(url).header("User-Agent", "opencode-mobile").apply { // i18n-ignore
            if (have > 0) {
                header("Range", "bytes=$have-")
                // the file changed under the same url: the server answers 200 and we start clean
                meta?.third?.takeIf { it.isNotBlank() }?.let { header("If-Range", it) }
            }
        }.build()
        val call = client.newCall(req)
        current = call
        try {
            call.execute().use { r ->
                // nothing left to send: the piece is the whole file already, the checksum tells
                if (r.code == 416 && have > 0 && r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() == have) return
                if (r.code == 416) { part.delete(); from.writeText(url); throw IOException("Download $url: starting over") } // i18n-ignore
                if (r.code >= 500) throw IOException("Download $url: HTTP ${r.code}") // i18n-ignore
                if (!r.isSuccessful) error("Download $url: HTTP ${r.code}")
                var start = 0L
                var rangeTotal = -1L
                if (r.code == 206) {
                    // a buggy mirror or proxy can answer 206 from another offset: gluing that on would
                    // only be found by the checksum after the whole file, and then all of it is thrown away
                    val cr = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)").find(r.header("Content-Range").orEmpty()) // i18n-ignore
                    val fromByte = cr?.groupValues?.get(1)?.toLongOrNull()
                    rangeTotal = cr?.groupValues?.get(3)?.toLongOrNull() ?: -1L
                    if (fromByte != have || (meta != null && meta.second > 0 && rangeTotal > 0 && rangeTotal != meta.second)) {
                        part.delete(); from.writeText(url)
                        throw IOException("Download $url: starting over") // i18n-ignore
                    }
                    start = have
                }
                val body = r.body
                val total = when {
                    rangeTotal > 0 -> rangeTotal
                    body.contentLength() >= 0 -> start + body.contentLength()
                    else -> -1L
                }
                from.writeText(url + "\n" + total + "\n" + r.header("ETag").orEmpty()) // i18n-ignore
                var done = start
                var last = start
                var synced = start
                var mark = System.currentTimeMillis()
                var markDone = start
                val fos = FileOutputStream(part, start > 0)
                try {
                    val out = fos.buffered(1 shl 16)
                    val buf = ByteArray(1 shl 16)
                    val src = body.byteStream()
                    while (true) {
                        if (cancelled) throw Cancelled()
                        val n = src.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        // power cut mid-write must not leave the piece longer than what really landed:
                        // a resumed tail of zeroes would fail the checksum and throw the whole piece away
                        if (done - synced > 8 * 1024 * 1024) { out.flush(); fos.fd.sync(); synced = done }
                        if (minSpeed > 0) {
                            val ms = System.currentTimeMillis() - mark
                            if (ms > slowAfter) {
                                if ((done - markDone) * 1000 / ms < minSpeed) throw Slow()
                                mark += ms; markDone = done
                            }
                        }
                        if (done - last > 128 * 1024) { last = done; onProgress(done, total) }
                    }
                    out.flush(); fos.fd.sync()
                } finally { runCatching { fos.close() } }
                // a cleanly cut body is the classic resume case: keep the piece and ask for the rest,
                // instead of failing the checksum and throwing it all away
                if (total > 0 && done < total) throw IOException("Download $url: connection closed at $done of $total") // i18n-ignore
                if (total > 0 && done > total) { part.delete(); from.writeText(url); throw IOException("Download $url: starting over") } // i18n-ignore
            }
        } finally { if (current === call) current = null }
    }

    /** The sum of [f] written the way [like] is. */
    private fun sumOf(f: File, like: String): String =
        if (like.startsWith("sha512-")) "sha512-" + java.util.Base64.getEncoder().encodeToString(digest(f, "SHA-512")) else sha256Of(f)

    fun sha256Of(f: File): String = digest(f, "SHA-256").joinToString("") { "%02x".format(it) }

    private fun digest(f: File, algorithm: String): ByteArray {
        val md = MessageDigest.getInstance(algorithm)
        f.inputStream().buffered(1 shl 16).use { i ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest()
    }

    fun getText(url: String): String =
        client.newCall(Request.Builder().url(url).header("User-Agent", "opencode-mobile").build()).execute().use {
            if (!it.isSuccessful) error("GET $url: HTTP ${it.code}")
            it.body.string()
        }
}
