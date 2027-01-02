package com.cl0de.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.cl0de.app.BuildConfig
import com.cl0de.app.Graph
import com.cl0de.app.MainActivity
import com.cl0de.app.ui.theme.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Moving everything to another build or phone: the Ubuntu home folder (chats, provider sign-ins, memory,
 * skills, projects, git and gh) plus the app settings and pictures, as one archive in "Downloads/OpenCode".
 *
 * Two kinds, chosen in the dialog before anything is packed: full (with keys: sign-ins, API keys and
 * tokens ride along, the file is not encrypted and anyone holding it can use those accounts) and without
 * keys (auth, ssh, gh and the keys inside the config and settings are left out; signing in again is the
 * price). A manifest inside names the format version, whether keys are in, and hashes of the critical
 * files. Restore validates every entry before touching anything (nothing outside root/ and app/, no
 * escaping links, no devices), unpacks to a staging folder, then swaps the whole home folder, so
 * "replace" really replaces and a stale database -wal cannot resurrect old chats. The old folder is
 * only deleted once the new one is in place; a failure before that puts it back.
 */
object Backup {
    private const val PREFS_FILE = "/root/.ocmobile-prefs.json"
    private const val MANIFEST_FILE = "/root/.cl0de-backup.json"
    private const val CONFIG_STAGE = "/root/.cl0de-backup-config.jsonc"
    private const val APP_STAGE = "/root/.cl0de-backup-app"
    private const val TMP = "/tmp/ocmobile-backup.tgz"
    private const val STAGE = "/tmp/cl0de-restore-stage"
    private const val FORMAT = 1
    /** Heavy and recoverable things are left out: caches, undo snapshots, offline models, the Deep runtime. */
    private val EXCLUDE = listOf("root/.cache", "root/.npm", "root/.bun/install/cache", "root/.gradle", "root/.m2", "root/.cargo/registry", "root/.local/share/opencode/log", "root/.local/share/opencode/bin", "root/.local/share/opencode/snapshot", "root/outbox/opencode-backup-*", "*/node_modules", "opt/deep", "root/models", "root/.cl0de/checkpoints")
    /** Left out of a backup without keys, on top of the keys stripped from the config and settings. */
    private val SECRET_EXCLUDE = listOf(
        "root/.local/share/opencode/auth.json", "root/.config/opencode/opencode.jsonc",
        "root/.config/gh/hosts.yml", "root/.ssh", "root/.git-credentials",
        "root/.npmrc", "root/.netrc", "*/.env", "*/.env.*",
    )
    private val CRITICAL = setOf(
        "root/.local/share/opencode/opencode.db", "root/.config/opencode/opencode.jsonc", "root/.ocmobile-prefs.json",
    )

    sealed interface State {
        data object Idle : State
        data class Working(val step: String) : State
        data class Saved(val where: String, val bytes: Long) : State
        data object Restored : State
        data class Failed(val message: String) : State
    }

    val state = MutableStateFlow<State>(State.Idle)

    // ---------- settings, typed so a string that starts with "i:" stays a string ----------

    private fun prefsJson(ctx: Context, includeSecrets: Boolean): String {
        val values = JSONObject()
        ctx.getSharedPreferences("oc", Context.MODE_PRIVATE).all.forEach { (k, v) ->
            if (!includeSecrets && k in setOf("server_password", "phone_token", "signed_in", "github_login", "github_name", "github_avatar")) return@forEach
            val value: Any = (if (!includeSecrets && k == "devices" && v is String) stripDevicePasswords(v) else v) ?: return@forEach
            val entry = when (value) {
                is String -> JSONObject().put("t", "string").put("v", value)
                is Boolean -> JSONObject().put("t", "bool").put("v", value)
                is Int -> JSONObject().put("t", "int").put("v", value)
                is Long -> JSONObject().put("t", "long").put("v", value)
                is Float -> JSONObject().put("t", "float").put("v", value.toDouble())
                is Set<*> -> JSONObject().put("t", "stringset").put("v", JSONArray(value.map { it.toString() }))
                else -> return@forEach
            }
            values.put(k, entry)
        }
        return JSONObject().put("format", 2).put("values", values).toString()
    }

    private fun stripDevicePasswords(json: String): String = runCatching {
        val arr = JSONArray(json)
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.remove("password")
        arr.toString()
    }.getOrDefault("[]")

    /**
     * The config with every secret emptied, recursively: apiKey and Authorization, every value under
     * an MCP entry's `environment` and `headers` (that is where catalog tokens live), and any key
     * that names a token, secret, password or key. A backup without keys must not carry them.
     */
    private fun strippedConfig(text: String): String {
        val secretKey = Regex("(?i)(api[_-]?key|token|secret|password|passwd|credential|private[_-]?key)")
        fun walk(o: Any?, underSecretMap: Boolean = false): Any? = when (o) {
            is JSONObject -> JSONObject().also { out ->
                o.keys().forEach { k ->
                    val v = o.opt(k)
                    out.put(k, when {
                        underSecretMap && v is String -> ""
                        k == "apiKey" || k.equals("authorization", true) -> ""
                        secretKey.containsMatchIn(k) && v is String -> ""
                        else -> walk(v, k == "environment" || k == "headers")
                    })
                }
            }
            is JSONArray -> JSONArray().also { out -> for (i in 0 until o.length()) out.put(walk(o.opt(i), underSecretMap)) }
            else -> o
        }
        return (walk(JSONObject(text)) as JSONObject).toString(2)
    }

    private fun sha256(f: File): String? = if (!f.isFile) null else runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 16).use { i ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** The server is stopped while archiving: the chat database is SQLite and can't be copied live. */
    private suspend fun <T> withServerStopped(block: suspend () -> T): T {
        val rt = Graph.runtime
        // from the stop on: cancelled while it waited here, the server stayed off
        try {
            rt.stopServer()
            // the old server loop must finish completely, otherwise it writes "stopped" over the new start
            kotlinx.coroutines.withTimeoutOrNull(20_000) { while (rt.serverAlive) delay(200) }
            delay(800)
            return block()
        } finally { rt.startServer() }
    }

    private var exportJob: kotlinx.coroutines.Job? = null

    /** "Cancel" while it packs: tar is killed, the half-made archive goes and the server starts again. */
    fun cancelExport() { exportJob?.cancel() }

    private fun cleanStaging() {
        runCatching { Graph.paths.host(PREFS_FILE).delete() }
        runCatching { Graph.paths.host(MANIFEST_FILE).delete() }
        runCatching { Graph.paths.host(CONFIG_STAGE).delete() }
        runCatching { Graph.paths.host(APP_STAGE).deleteRecursively() }
    }

    suspend fun export(ctx: Context, includeSecrets: Boolean) = withContext(Dispatchers.IO) {
        exportJob = coroutineContext[kotlinx.coroutines.Job]
        try {
            state.value = State.Working("Stopping the server")
            val out = withServerStopped {
                val prefsFile = Graph.paths.host(PREFS_FILE).apply { parentFile?.mkdirs(); writeText(prefsJson(ctx, includeSecrets)) }
                // avatar, chat background, widgets and made languages live outside the home folder:
                // they ride in an app/ section and their paths are rewritten on the other phone.
                // Voice packs and offline models do not ride; they are downloaded again there.
                val appStage = Graph.paths.host(APP_STAGE).apply { deleteRecursively(); mkdirs() }
                val appFiles = mutableListOf<String>()
                Graph.prefs.avatarPath.takeIf { it.isNotBlank() }?.let { p ->
                    File(p).takeIf { it.isFile }?.let { it.copyTo(File(appStage, it.name), overwrite = true); appFiles += it.name }
                }
                Graph.prefs.chatBackground.takeIf { it.isNotBlank() }?.let { name ->
                    File(ctx.filesDir, File(name).name).takeIf { it.isFile }?.let { it.copyTo(File(appStage, it.name), overwrite = true); appFiles += it.name }
                }
                for (dir in listOf("widgets", "i18n")) {
                    val src = File(ctx.filesDir, dir)
                    if (src.isDirectory) { src.copyRecursively(File(appStage, dir), overwrite = true); appFiles += dir }
                }
                val configStage = if (includeSecrets) null else Graph.paths.host("/root/.config/opencode/opencode.jsonc")
                    .takeIf { it.isFile }?.let { src ->
                        Graph.paths.host(CONFIG_STAGE).apply { writeText(runCatching { strippedConfig(src.readText()) }.getOrDefault("{}")) }
                    }
                val hashes = JSONObject()
                sha256(Graph.paths.host("/root/.local/share/opencode/opencode.db"))?.let { hashes.put("root/.local/share/opencode/opencode.db", it) }
                sha256(configStage ?: Graph.paths.host("/root/.config/opencode/opencode.jsonc"))?.let { hashes.put("root/.config/opencode/opencode.jsonc", it) }
                sha256(prefsFile)?.let { hashes.put("root/.ocmobile-prefs.json", it) }
                Graph.paths.host(MANIFEST_FILE).writeText(
                    JSONObject()
                        .put("formatVersion", FORMAT)
                        .put("appVersion", BuildConfig.VERSION_NAME)
                        .put("opencodeVersion", Graph.prefs.opencodeVersion)
                        .put("createdAt", System.currentTimeMillis())
                        .put("includesSecrets", includeSecrets)
                        .put("sections", JSONArray(listOf("root", "app")))
                        .put("appFiles", JSONArray(appFiles))
                        .put("sha256", hashes)
                        .toString(),
                )
                state.value = State.Working("Packing chats, memory, skills and projects")
                val ex = (EXCLUDE + if (includeSecrets) emptyList() else SECRET_EXCLUDE).joinToString(" ") { "--exclude='$it'" }
                val transforms = "--transform 's,^root/\\.cl0de-backup-app,app,'" + // i18n-ignore
                    if (configStage != null) " --transform 's,^root/\\.cl0de-backup-config\\.jsonc$,root/.config/opencode/opencode.jsonc,'" else "" // i18n-ignore
                val log = StringBuilder()
                val rc = Graph.runtime.runGuest(listOf("/bin/bash", "-lc", "rm -f $TMP; tar -czf $TMP $ex $transforms -C / root"), timeoutSec = 1800) { log.appendLine(it) }
                // tar returns 1 if a file changed on the fly; the archive is still fine
                if (rc != 0 && rc != 1) error("tar failed: " + log.lines().takeLast(3).joinToString(" ")) // i18n-ignore
                Graph.paths.host(TMP)
            }
            state.value = State.Working("Saving to Downloads")
            val name = "cl0de-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".tar.gz"
            val size = out.length()
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "application/gzip")
                    put(MediaStore.Downloads.RELATIVE_PATH, "Download/OpenCode")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("Android refused to create the file")
                ctx.contentResolver.openOutputStream(uri)!!.use { o -> out.inputStream().use { it.copyTo(o) } }
            } else {
                @Suppress("DEPRECATION")
                val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "OpenCode").apply { mkdirs() }
                out.copyTo(File(dir, name), overwrite = true)
            }
            out.delete()
            cleanStaging()
            state.value = State.Saved("Downloads/OpenCode/$name", size) // i18n-ignore
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { Graph.paths.host(TMP).delete() }
            cleanStaging()
            state.value = State.Idle
        } catch (e: Exception) {
            // a half-made archive and the staging files hold the same secrets as a finished one: they go
            runCatching { Graph.paths.host(TMP).delete() }
            cleanStaging()
            state.value = State.Failed(e.message ?: "Backup failed")
        } finally { exportJob = null }
    }

    // ---------- restore: validate first, touch nothing until the archive is proven ----------

    private class Archive(
        val manifest: JSONObject?,
        val totalBytes: Long,
        val hasWal: Boolean,
    )

    /**
     * Reads the whole archive without unpacking it: every entry must stay under root/ or app/, links
     * must resolve inside there, devices and fifos are refused, and the manifest and the hashes of the
     * critical files are checked. An archive from before the manifest (format 0) is accepted as a full
     * backup; a newer format than this app knows is refused before anything is touched.
     */
    private fun validate(f: File): Archive {
        var manifest: JSONObject? = null
        var total = 0L
        var count = 0
        var hasWal = false
        val hashes = mutableMapOf<String, String>()
        var longName: String? = null
        var longLink: String? = null
        var paxPath: String? = null
        var paxLink: String? = null
        GZIPInputStream(f.inputStream().buffered(1 shl 16)).use { gz ->
            val header = ByteArray(512)
            while (true) {
                var read = 0
                while (read < 512) { val n = gz.read(header, read, 512 - read); if (n < 0) break; read += n }
                if (read < 512 || header.all { it == 0.toByte() }) break
                fun text(off: Int, len: Int) = String(header, off, len, Charsets.UTF_8).trimEnd('\u0000', ' ')
                val sizeField = header.copyOfRange(124, 136)
                val size = if (sizeField[0].toInt() and 0x80 != 0) {
                    sizeField.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) } and ((1L shl 56) - 1)
                } else text(124, 12).trim().toLongOrNull(8) ?: error("This file is not a Cl0de backup.")
                val type = header[156].toInt().toChar()
                val prefix = if (text(257, 6).startsWith("ustar")) text(345, 155) else ""
                var name = paxPath ?: longName ?: if (prefix.isNotBlank()) "$prefix/${text(0, 100)}" else text(0, 100)
                var link = paxLink ?: longLink ?: text(157, 100)
                longName = null; longLink = null; paxPath = null; paxLink = null
                name = name.removePrefix("./")
                // the data of this entry, kept only when it is the manifest or a critical file to hash
                // metadata entries carry the real name or link of the next entry: they must be read,
                // or a long or pax path could walk out of root/ while its header looks harmless
                val keep = (name == "root/.cl0de-backup.json" && size < 1_000_000) || (type in charArrayOf('L', 'K', 'x') && size < 1_000_000)
                val md = if (name in CRITICAL) MessageDigest.getInstance("SHA-256") else null
                val kept = if (keep) java.io.ByteArrayOutputStream() else null
                var left = size
                val buf = ByteArray(1 shl 16)
                while (left > 0) {
                    val n = gz.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) error("This backup file is cut short. Nothing was changed.")
                    md?.update(buf, 0, n); kept?.write(buf, 0, n); left -= n
                }
                val pad = (512 - size % 512) % 512
                if (pad > 0) gz.skip(pad)
                when (type) {
                    'L' -> { longName = kept?.toString(Charsets.UTF_8)?.trimEnd('\u0000'); continue }
                    'K' -> { longLink = kept?.toString(Charsets.UTF_8)?.trimEnd('\u0000'); continue }
                    'x' -> {
                        // pax records: "<length> key=value\n", path and linkpath override the next header
                        val data = kept?.toString(Charsets.UTF_8).orEmpty()
                        var i = 0
                        while (i < data.length) {
                            val sp = data.indexOf(' ', i); if (sp < 0) break
                            val len = data.substring(i, sp).toIntOrNull() ?: break
                            if (len <= 0 || i + len > data.length) break
                            val rec = data.substring(sp + 1, i + len).trimEnd('\n')
                            when {
                                rec.startsWith("path=") -> paxPath = rec.drop(5)
                                rec.startsWith("linkpath=") -> paxLink = rec.drop(9)
                            }
                            i += len
                        }
                        continue
                    }
                    'g' -> continue
                }
                if (++count > 2_000_000) error("This backup has too many files. Nothing was changed.")
                total += size
                if (name.isBlank()) continue
                val parts = name.split('/').filter { it.isNotBlank() && it != "." }
                require(parts.firstOrNull() in setOf("root", "app") && ".." !in parts && !name.startsWith("/")) {
                    "This backup holds a file outside its folder ($name). Nothing was changed."
                }
                when (type) {
                    '0', '\u0000', '5' -> Unit
                    '2' -> { // symlink: relative only, and it must resolve inside root/ or app/
                        require(!link.startsWith("/")) { "This backup holds a link pointing outside ($name). Nothing was changed." }
                        val resolved = mutableListOf<String>()
                        (parts.dropLast(1) + link.split('/')).forEach { seg ->
                            when (seg) { "", "." -> Unit; ".." -> { require(resolved.isNotEmpty()) { "This backup holds a link pointing outside ($name). Nothing was changed." }; resolved.removeLast() }; else -> resolved += seg }
                        }
                        require(resolved.firstOrNull() in setOf("root", "app")) { "This backup holds a link pointing outside ($name). Nothing was changed." }
                    }
                    '1' -> require(link.removePrefix("./").let { it.startsWith("root/") || it.startsWith("app/") } && ".." !in link.split('/')) {
                        "This backup holds a link pointing outside ($name). Nothing was changed."
                    }
                    else -> error("This backup holds a special file ($name). Nothing was changed.")
                }
                if (name == "root/.local/share/opencode/opencode.db-wal") hasWal = true
                if (name == "root/.cl0de-backup.json" && kept != null) manifest = runCatching { JSONObject(kept.toString(Charsets.UTF_8)) }.getOrNull()
                md?.let { hashes[name] = it.digest().joinToString("") { b -> "%02x".format(b) } }
            }
        }
        val version = manifest?.optInt("formatVersion", 0) ?: 0
        require(version <= FORMAT) { "This backup was made by a newer Cl0de. Update the app first, nothing was changed." }
        manifest?.optJSONObject("sha256")?.let { want ->
            want.keys().forEach { k ->
                val got = hashes[k]
                if (got != null && got != want.optString(k)) error("This backup is damaged ($k does not match). Nothing was changed.")
            }
        }
        return Archive(manifest, total, hasWal)
    }

    /**
     * Restore replaces everything: the archive is validated first and nothing is touched until it is
     * proven, then it unpacks to a staging folder and the whole home folder is swapped, so a stale
     * database -wal cannot resurrect old chats. The old folder is only deleted once the new one is in
     * place; a failure before that puts it back. Settings and the app/ pictures are applied last,
     * then the app restarts into the restored state.
     */
    suspend fun restore(ctx: Context, uri: Uri) = withContext(Dispatchers.IO) {
        try {
            state.value = State.Working("Checking the backup file")
            val tmp = Graph.paths.host(TMP).apply { parentFile?.mkdirs() }
            ctx.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                ?: error("Android could not open that file. Nothing was changed.")
            val archive = validate(tmp)
            state.value = State.Working("Restoring chats, memory, skills and projects")
            withServerStopped {
                val log = StringBuilder()
                val rc = Graph.runtime.runGuest(
                    listOf("/bin/bash", "-lc", "rm -rf $STAGE && mkdir -p $STAGE && tar -xzf $TMP -C $STAGE"),
                    timeoutSec = 1800,
                ) { log.appendLine(it) }
                if (rc != 0) error("This backup could not be unpacked. Nothing was changed. " + log.lines().takeLast(2).joinToString(" ")) // i18n-ignore
                val stageRoot = Graph.paths.host("$STAGE/root")
                if (!stageRoot.isDirectory) error("This file is not a Cl0de backup. Nothing was changed.")
                // settings ride inside the archive; read them before the swap deletes the staging copy
                val prefsText = File(stageRoot, ".ocmobile-prefs.json").takeIf { it.isFile }?.readText()
                val appStage = Graph.paths.host("$STAGE/app")
                val swapLog = StringBuilder()
                val swapRc = Graph.runtime.runGuest(
                    listOf(
                        "/bin/bash", "-lc",
                        "rm -rf /root.cl0de-old && mv /root /root.cl0de-old && mv $STAGE/root /root" +
                            " && rm -f /root/.cl0de-backup.json /root/.ocmobile-prefs.json" +
                            " && rm -rf /root.cl0de-old $STAGE",
                    ),
                    timeoutSec = 600,
                ) { swapLog.appendLine(it) }
                if (swapRc != 0) {
                    // put the old home back if the swap stopped halfway
                    runCatching {
                        Graph.runtime.runGuest(
                            listOf("/bin/bash", "-lc", "if [ -d /root.cl0de-old ]; then rm -rf /root; mv /root.cl0de-old /root; fi"),
                            timeoutSec = 600,
                        ) {}
                    }
                    error("Restore stopped halfway and the old data was put back. " + swapLog.lines().takeLast(2).joinToString(" ")) // i18n-ignore
                }
                // pictures, widgets and made languages live outside the home folder
                if (appStage.isDirectory) {
                    appStage.listFiles()?.forEach { f ->
                        val dest = File(ctx.filesDir, f.name)
                        if (f.isDirectory) { dest.deleteRecursively(); f.copyRecursively(dest, overwrite = true) }
                        else f.copyTo(dest, overwrite = true)
                    }
                }
                prefsText?.let { applyPrefs(ctx, it) }
                if (!archive.hasWal) {
                    // the swap already guarantees this; belt and braces against a stray -wal
                    runCatching { Graph.paths.host("/root/.local/share/opencode/opencode.db-wal").delete() }
                }
            }
            runCatching { Graph.paths.host(TMP).delete() }
            state.value = State.Restored
            restart(ctx)
        } catch (e: Exception) {
            runCatching { Graph.paths.host(TMP).delete() }
            runCatching { Graph.paths.host(STAGE).deleteRecursively() }
            state.value = State.Failed(e.message ?: "Restore failed")
        }
    }

    /** Typed settings written by prefsJson, applied whole: the file replaces what is here. */
    private fun applyPrefs(ctx: Context, text: String) {
        val values = runCatching { JSONObject(text).optJSONObject("values") }.getOrNull() ?: return
        val editor = ctx.getSharedPreferences("oc", Context.MODE_PRIVATE).edit().clear()
        val keys = values.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val entry = values.optJSONObject(k) ?: continue
            when (entry.optString("t")) {
                "string" -> editor.putString(k, entry.optString("v"))
                "bool" -> editor.putBoolean(k, entry.optBoolean("v"))
                "int" -> editor.putInt(k, entry.optInt("v"))
                "long" -> editor.putLong(k, entry.optLong("v"))
                "float" -> editor.putFloat(k, entry.optDouble("v").toFloat())
                "stringset" -> {
                    val arr = entry.optJSONArray("v") ?: JSONArray()
                    editor.putStringSet(k, (0 until arr.length()).map { arr.optString(it) }.toSet())
                }
            }
        }
        // the avatar path points at the old phone; the picture itself rode in app/
        val avatar = values.optJSONObject("avatar_path")?.optString("v").orEmpty()
        if (avatar.isNotBlank()) {
            val restored = File(ctx.filesDir, File(avatar).name)
            if (restored.isFile) editor.putString("avatar_path", restored.absolutePath)
        }
        editor.commit()
    }

    /** A new process with clean settings: reopen the app and end this one. */
    private suspend fun restart(ctx: Context) {
        Graph.runtime.stopServer()
        withContext(Dispatchers.Main) {
            ctx.startActivity(android.content.Intent.makeRestartActivityTask(android.content.ComponentName(ctx, MainActivity::class.java)))
        }
        delay(300)
        Runtime.getRuntime().exit(0)
    }
}
