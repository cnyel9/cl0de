package com.cl0de.app.data

import com.cl0de.app.Graph
import com.cl0de.app.api.obj
import com.cl0de.app.api.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Undo and redo for one agent task, without touching the chat or the project's own git.
 *
 * Before a task runs in a project folder, the folder is snapshotted into a shadow git repository
 * under /root/.cl0de/checkpoints (never pushed, left out of backups); after the task, a second
 * snapshot says exactly which files changed. "Put back" restores only those files from the first
 * snapshot, after checking each one still matches the post-task version, so a manual edit made
 * since is never silently overwritten. Secret-looking files and files over 10 MB are never
 * snapshotted, and the turn says so when that makes it partial. The chat itself is never deleted.
 */
object Checkpoints {
    class FileChange(val path: String, val status: String, val adds: Int, val dels: Int)

    class Turn(
        val id: String,
        val sessionId: String,
        val anchor: String,
        val dir: String,
        val pre: String,
        val post: String,
        val at: Long,
        var state: String, // applied | undone
        val partial: Boolean,
        val shared: Boolean,
        val files: List<FileChange>,
        val outside: List<String>,
    ) {
        val adds get() = files.sumOf { it.adds }
        val dels get() = files.sumOf { it.dels }
    }

    private class Pending(val dir: String, val pre: String, val at: Long, val partial: Boolean, val shared: Boolean)

    val turns = MutableStateFlow<List<Turn>>(emptyList())
    private val pending = java.util.concurrent.ConcurrentHashMap<String, Pending>()
    private val snapshotLock = Mutex()
    @Volatile private var loaded = false

    private const val ROOT = "/root/.cl0de/checkpoints"
    private const val BIG_FILE = 10L * 1024 * 1024
    private const val MAX_TOTAL = 200L * 1024 * 1024
    private const val KEEP_PER_SESSION = 20
    private const val KEEP_MS = 7L * 24 * 3600 * 1000

    private fun hashOf(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    private fun shadow(dir: String) = "$ROOT/${hashOf(dir)}.git"
    private fun indexFile(dir: String) = "$ROOT/index-${hashOf(dir)}"

    // ---------- persistence ----------

    fun load() {
        if (loaded) return
        loaded = true
        Graph.scope.launch(Dispatchers.IO) {
            val f = Graph.paths.host("$ROOT/index.json")
            if (!f.isFile) return@launch
            val list = runCatching {
                val arr = JSONArray(f.readText())
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    val files = o.optJSONArray("files") ?: JSONArray()
                    Turn(
                        o.getString("id"), o.getString("session"), o.optString("anchor"), o.getString("dir"),
                        o.getString("pre"), o.getString("post"), o.optLong("at"), o.optString("state", "applied"),
                        o.optBoolean("partial"), o.optBoolean("shared"),
                        (0 until files.length()).map { j ->
                            val fo = files.getJSONObject(j)
                            FileChange(fo.getString("path"), fo.optString("status", "M"), fo.optInt("adds"), fo.optInt("dels"))
                        },
                        (o.optJSONArray("outside")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()),
                    )
                }
            }.getOrDefault(emptyList())
            turns.value = prune(list)
        }
    }

    private fun prune(list: List<Turn>): List<Turn> {
        val now = System.currentTimeMillis()
        val bySession = list.filter { now - it.at < KEEP_MS }.groupBy { it.sessionId }
        return bySession.values.flatMap { it.sortedByDescending { t -> t.at }.take(KEEP_PER_SESSION) }
            .sortedByDescending { it.at }.take(200)
    }

    private suspend fun persist() = withContext(Dispatchers.IO) {
        runCatching {
            val arr = JSONArray()
            turns.value.forEach { t ->
                arr.put(JSONObject()
                    .put("id", t.id).put("session", t.sessionId).put("anchor", t.anchor).put("dir", t.dir)
                    .put("pre", t.pre).put("post", t.post).put("at", t.at).put("state", t.state)
                    .put("partial", t.partial).put("shared", t.shared)
                    .put("files", JSONArray().also { fa ->
                        t.files.forEach { f -> fa.put(JSONObject().put("path", f.path).put("status", f.status).put("adds", f.adds).put("dels", f.dels)) }
                    })
                    .put("outside", JSONArray(t.outside)))
            }
            val f = Graph.paths.host("$ROOT/index.json").apply { parentFile?.mkdirs() }
            val tmp = File(f.parentFile, "index.json.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    // ---------- shadow git ----------

    private suspend fun git(dir: String, vararg args: String, timeoutSec: Long = 120): Pair<Int, String> {
        val out = StringBuilder()
        val argv = listOf(
            "git", "--git-dir=" + shadow(dir), "--work-tree=" + dir,
            "-c", "core.quotepath=off", "-c", "user.name=Cl0de", "-c", "user.email=cl0de@localhost",
        ) + args
        val code = runCatching {
            Graph.runtime.runGuest(argv, cwd = dir, timeoutSec = timeoutSec, extraEnv = mapOf(
                "GIT_INDEX_FILE" to indexFile(dir), "GIT_TERMINAL_PROMPT" to "0",
            )) { out.appendLine(it) }
        }.getOrElse { out.append(it.message); -1 }
        return code to out.toString()
    }

    private val SECRET_EXCLUDE = listOf(
        ".env", ".env.*", "!.env.example", "!.env.sample", "!.env.template",
        "*.pem", "*.key", "*.p12", "*.pfx", "id_rsa*", "id_ed25519*", "id_ecdsa*",
        "hosts.yml", ".npmrc", ".netrc", ".git-credentials", "auth.json", "credentials.json",
        ".ssh/", ".config/gh/", ".local/share/opencode/auth.json",
    )

    /** Big files and the folder's rough size, from the host side, skipping the usual heavy folders. */
    private fun scan(dir: String): Pair<List<String>, Long> {
        val root = Graph.paths.host(dir)
        val big = mutableListOf<String>()
        var total = 0L
        var seen = 0
        val skip = setOf(".git", "node_modules", ".gradle", "build", "dist", "target", ".next", ".cache")
        fun walk(f: File, rel: String) {
            if (seen > 30_000 || total > MAX_TOTAL) return
            val kids = f.listFiles() ?: return
            for (k in kids) {
                seen++
                val r = if (rel.isEmpty()) k.name else "$rel/${k.name}"
                when {
                    k.isDirectory && !java.nio.file.Files.isSymbolicLink(k.toPath()) -> if (k.name !in skip) walk(k, r)
                    k.isFile -> {
                        total += k.length()
                        if (k.length() > BIG_FILE) big += r
                    }
                }
            }
        }
        if (root.isDirectory) walk(root, "")
        return big to total
    }

    /** One snapshot commit of [dir], or null when it cannot be taken (too big, no git, too slow). */
    private suspend fun snapshot(dir: String): Pair<String, Boolean>? = snapshotLock.withLock {
        withContext(Dispatchers.IO) {
            val (big, total) = scan(dir)
            if (total > MAX_TOTAL) return@withContext null
            val shadowFile = Graph.paths.host(shadow(dir))
            if (!File(shadowFile, "HEAD").exists()) {
                shadowFile.parentFile?.mkdirs()
                val out = StringBuilder()
                val code = runCatching {
                    Graph.runtime.runGuest(listOf("git", "init", "--bare", shadow(dir)), cwd = "/root", timeoutSec = 60) { out.appendLine(it) }
                }.getOrDefault(-1)
                if (code != 0) return@withContext null
            }
            // exclusions live in the shadow, never in the project's own .gitignore
            val exclude = File(shadowFile, "info/exclude").apply { parentFile?.mkdirs() }
            exclude.writeText((SECRET_EXCLUDE + big.map { "/" + it }).joinToString("\n") + "\n")
            Graph.paths.host(indexFile(dir)).delete()
            val add = git(dir, "add", "-A", "--", ".")
            if (add.first != 0) return@withContext null
            val tree = git(dir, "write-tree")
            if (tree.first != 0) return@withContext null
            val commit = git(dir, "commit-tree", tree.second.trim(), "-m", "cl0de checkpoint")
            if (commit.first != 0) return@withContext null
            commit.second.trim() to big.isNotEmpty()
        }
    }

    // ---------- task boundaries ----------

    /** Before a task: remember where the folder stood. A failure never blocks the task itself. */
    suspend fun begin(sessionId: String, dir: String?) {
        load()
        if (dir.isNullOrBlank() || Graph.devices.isRemote) return
        if (pending.containsKey(sessionId)) return // the same task continuing, keep the first snapshot
        val shared = pending.values.any { it.dir == dir }
        val snap = withTimeoutOrNull(15_000) { runCatching { snapshot(dir) }.getOrNull() } ?: return
        pending[sessionId] = Pending(dir, snap.first, System.currentTimeMillis(), snap.second, shared)
    }

    /** After a task: diff the two snapshots and keep the turn when files really changed. */
    suspend fun finish(sessionId: String) {
        val p = pending.remove(sessionId) ?: return
        val snap = withTimeoutOrNull(20_000) { runCatching { snapshot(p.dir) }.getOrNull() } ?: return
        val post = snap.first
        if (post == p.pre) return
        val names = git(p.dir, "diff", "--name-status", p.pre, post).second.lines().filter { it.isNotBlank() }
        if (names.isEmpty()) return
        val nums = git(p.dir, "diff", "--numstat", p.pre, post).second.lines().filter { it.isNotBlank() }
            .associate { line ->
                val parts = line.split('\t')
                (parts.getOrNull(2)?.substringAfter(" => ") ?: "") to
                    ((parts.getOrNull(0)?.toIntOrNull() ?: 0) to (parts.getOrNull(1)?.toIntOrNull() ?: 0))
            }
        val files = names.mapNotNull { line ->
            val parts = line.split('\t')
            val path = parts.lastOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val (a, d) = nums[path] ?: (0 to 0)
            FileChange(path, parts[0].take(1), a, d)
        }
        if (files.isEmpty()) return
        val chat = runCatching { Graph.chats.chat(sessionId) }.getOrNull()
        val anchor = chat?.messages?.lastOrNull { !it.info.isUser }?.id.orEmpty()
        // files the agent touched outside the project folder cannot be put back from here; say so
        val outside = runCatching {
            chat?.messages?.filter { it.info.time.created >= p.at - 5_000 }
                ?.flatMap { it.parts }
                ?.flatMap { part ->
                    val out = mutableListOf<String>()
                    if (part.type == "tool") {
                        val st = part.raw.obj("state")
                        if (part.raw.str("tool") in setOf("edit", "write", "patch", "multiedit", "apply_patch") && st?.str("status") == "completed")
                            st.obj("input")?.let { inp -> (inp.str("filePath") ?: inp.str("path"))?.let { out += it } }
                    }
                    out
                }
                ?.filter { it.startsWith("/") && !it.startsWith(p.dir.trimEnd('/') + "/") }
                ?.distinct().orEmpty()
        }.getOrDefault(emptyList())
        val turn = Turn(
            id = "$sessionId-${p.at}", sessionId = sessionId, anchor = anchor, dir = p.dir,
            pre = p.pre, post = post, at = System.currentTimeMillis(), state = "applied",
            partial = p.partial || snap.second, shared = p.shared, files = files, outside = outside,
        )
        turns.value = prune(listOf(turn) + turns.value.filter { it.id != turn.id })
        persist()
        gc(p.dir)
    }

    /** Drop a pending snapshot without a turn (the message never went out). */
    fun cancel(sessionId: String) { pending.remove(sessionId) }

    private fun gc(dir: String) {
        // unreachable snapshot objects from pruned turns go away; cheap enough after a task
        Graph.scope.launch(Dispatchers.IO) { runCatching { git(dir, "gc", "--prune=now", "-q", timeoutSec = 60) } }
    }

    // ---------- undo / redo ----------

    /** The git blob id of the file as it is on disk now, or null when it is not there. */
    private fun currentBlob(dir: String, path: String): String? {
        val f = Graph.paths.host(dir.trimEnd('/') + "/" + path)
        if (!f.isFile) return null
        val bytes = runCatching { f.readBytes() }.getOrNull() ?: return null
        val md = MessageDigest.getInstance("SHA-1")
        md.update("blob ${bytes.size}\u0000".toByteArray())
        md.update(bytes)
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun blobAt(dir: String, commit: String, path: String): String? {
        val (code, out) = git(dir, "rev-parse", "-q", "--verify", "$commit:$path")
        return if (code == 0) out.trim().takeIf { it.isNotBlank() } else null
    }

    /**
     * Put the turn's files back ([undo] true) or bring them forward again. Files whose current
     * content is not what the task left (or not what the undo left) are returned as conflicts and
     * left alone, unless their path is in [force]. Returns the conflicting paths.
     */
    suspend fun apply(turn: Turn, undo: Boolean, force: Set<String> = emptySet()): List<String> {
        val from = if (undo) turn.post else turn.pre
        val to = if (undo) turn.pre else turn.post
        val conflicts = mutableListOf<String>()
        for (f in turn.files) {
            if (f.path in force) continue
            val expected = blobAt(turn.dir, from, f.path)
            if (currentBlob(turn.dir, f.path) != expected) conflicts += f.path
        }
        if (conflicts.isNotEmpty() && force.isEmpty()) return conflicts
        for (f in turn.files) {
            if (f.path in conflicts) continue
            val target = blobAt(turn.dir, to, f.path)
            if (target == null) {
                // the task created it (undo) or deleted it (redo): it goes, and the other snapshot keeps it for the way back
                withContext(Dispatchers.IO) { Graph.paths.host(turn.dir.trimEnd('/') + "/" + f.path).delete() }
            } else {
                git(turn.dir, "restore", "--source=$to", "--worktree", "--", f.path)
            }
        }
        if (conflicts.isEmpty()) {
            turn.state = if (undo) "undone" else "applied"
            turns.value = turns.value.toList()
            persist()
        }
        return conflicts
    }

    suspend fun diff(turn: Turn, path: String): String {
        val out = git(turn.dir, "diff", "--no-color", turn.pre, turn.post, "--", path).second.trim()
        return if (out.length > 256_000) out.take(256_000) + "\n… (diff cut here)" else out // i18n-ignore
    }

    fun forAnchor(sessionId: String, messageId: String): Turn? =
        turns.value.firstOrNull { it.sessionId == sessionId && it.anchor == messageId && messageId.isNotBlank() }
}
