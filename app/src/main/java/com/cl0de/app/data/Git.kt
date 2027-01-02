package com.cl0de.app.data

import java.io.File

/**
 * Git for the chat's folder without a terminal: the branch, what changed (staged and unstaged apart),
 * the diff of one file, stage and commit only what was picked, pull, push, fetch and the last commits.
 * Commands run where the agent works (on the phone inside Ubuntu), with no prompts: a push that needs
 * a password fails with git's own message instead of hanging. Secret-looking files (.env, keys) are
 * never swept into a commit-all; committing one on purpose asks first in the sheet.
 */
object Git {
    /** One changed path: [x] is the index side of porcelain, [y] the working-tree side. */
    class Entry(val path: String, val x: Char, val y: Char) {
        val untracked get() = x == '?' && y == '?'
        val conflict get() = x == 'U' || y == 'U' || (x == 'A' && y == 'A') || (x == 'D' && y == 'D')
        val staged get() = !untracked && x != ' ' && x != '!'
        val unstaged get() = untracked || (y != ' ' && y != '!')
        val deleted get() = x == 'D' || y == 'D'
        val secret get() = isSecret(path)
        val kind: String get() = when {
            conflict -> "conflict"
            untracked -> "new"
            deleted -> "deleted"
            x == 'A' -> "added"
            x == 'R' || y == 'R' -> "renamed"
            else -> "changed"
        }
    }

    class Status(
        val repo: Boolean, val branch: String, val ahead: Int, val behind: Int,
        val files: List<Pair<String, String>>, val error: String? = null,
        val entries: List<Entry> = emptyList(), val upstream: Boolean = false,
    )

    /** Files that must not ride into a commit by accident. `.env.example` and friends are fine. */
    fun isSecret(path: String): Boolean {
        val name = path.substringAfterLast('/').lowercase()
        if (name in setOf(".env.example", ".env.sample", ".env.template")) return false
        return name == ".env" || name.startsWith(".env.") ||
            name.endsWith(".pem") || name.endsWith(".key") || name.endsWith(".p12") || name.endsWith(".pfx") ||
            name.startsWith("id_rsa") || name.startsWith("id_ed25519") || name.startsWith("id_ecdsa") ||
            name in setOf("hosts.yml", ".npmrc", ".netrc", ".git-credentials", "auth.json", "credentials.json")
    }

    /** git with [args] in [dir]: (exit code, output). */
    suspend fun run(dir: String, vararg args: String): Pair<Int, String> {
        val out = StringBuilder()
        val code = runCatching {
            com.cl0de.app.Graph.runtime.runGuest(listOf("git", "-c", "core.quotepath=off") + args, cwd = dir, timeoutSec = 120, extraEnv = mapOf("GIT_TERMINAL_PROMPT" to "0")) { out.appendLine(it) }
        }.getOrElse { out.append(it.message); -1 }
        return code to out.toString()
    }

    suspend fun status(dir: String): Status {
        val (code, out) = run(dir, "status", "--porcelain=v1", "-b")
        if (code != 0) return Status(false, "", 0, 0, emptyList(), out.trim().takeIf { !it.contains("not a git repository") }) // i18n-ignore
        val lines = out.lines().filter { it.isNotBlank() }
        val head = lines.firstOrNull { it.startsWith("## ") }?.removePrefix("## ").orEmpty()
        val branch = head.substringBefore("...").substringBefore(" ").ifBlank { "HEAD" }
        val ahead = Regex("ahead (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
        val behind = Regex("behind (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
        val entries = lines.filterNot { it.startsWith("## ") }.mapNotNull { l ->
            if (l.length < 4) null else Entry(l.drop(3).substringAfter(" -> ").trim('"'), l[0], l[1])
        }
        return Status(true, branch, ahead, behind, entries.map { it.path to it.kind }, entries = entries, upstream = "..." in head)
    }

    /** The diff of one file: staged, unstaged, or a new file against nothing. Cut at 256 KB. */
    suspend fun diffFile(dir: String, e: Entry, staged: Boolean): String {
        val (_, out) = when {
            e.untracked -> run(dir, "diff", "--no-color", "--no-index", "--", "/dev/null", e.path)
            staged -> run(dir, "diff", "--no-color", "--cached", "--", e.path)
            else -> run(dir, "diff", "--no-color", "--", e.path)
        }
        val text = out.trim()
        return if (text.length > 256_000) text.take(256_000) + "\n… (diff cut here)" else text // i18n-ignore
    }

    suspend fun stage(dir: String, paths: List<String>): Pair<Int, String> =
        if (paths.isEmpty()) 0 to "" else run(dir, *(listOf("add", "--") + paths).toTypedArray())

    suspend fun unstage(dir: String, paths: List<String>): Pair<Int, String> {
        if (paths.isEmpty()) return 0 to ""
        val r = run(dir, *(listOf("restore", "--staged", "--") + paths).toTypedArray())
        // a repository with no commit yet has no HEAD to restore from
        return if (r.first == 0) r else run(dir, *(listOf("rm", "--cached", "-r", "--ignore-unmatch", "--") + paths).toTypedArray())
    }

    /** Throw one file's changes away. A new file is deleted; a tracked one goes back to the last commit. */
    suspend fun discard(dir: String, e: Entry): Pair<Int, String> =
        if (e.untracked) run(dir, "clean", "-f", "--", e.path)
        else run(dir, "restore", "--staged", "--worktree", "--", e.path)

    /** Commit what is staged, nothing else. */
    suspend fun commitSelected(dir: String, message: String): Pair<Int, String> = run(dir, "commit", "-m", message)

    /**
     * Everything changed goes into one commit, except secret-looking files: those stay uncommitted
     * unless the user stages and confirms them by hand.
     */
    suspend fun commitAll(dir: String, message: String): Pair<Int, String> {
        val st = status(dir)
        val paths = st.entries.filter { !it.secret }.map { it.path }
        if (paths.isEmpty()) return 1 to "Nothing to commit: only secret-looking files changed, and those are never committed by themselves." // i18n-ignore
        val add = stage(dir, paths)
        if (add.first != 0) return add
        return commitSelected(dir, message)
    }

    suspend fun fetch(dir: String) = run(dir, "fetch", "--prune")
    suspend fun pull(dir: String) = run(dir, "pull", "--ff-only")

    /** Push; a branch with no upstream yet gets one on origin. */
    suspend fun push(dir: String, branch: String = "", upstream: Boolean = true): Pair<Int, String> =
        if (upstream || branch.isBlank() || branch == "HEAD") run(dir, "push")
        else run(dir, "push", "-u", "origin", branch)

    suspend fun remotes(dir: String): List<String> =
        run(dir, "remote").let { (c, o) -> if (c == 0) o.lines().filter { it.isNotBlank() } else emptyList() }

    /** (name, email) git would commit as; either can be empty when it was never set. */
    suspend fun identity(dir: String): Pair<String, String> {
        val name = run(dir, "config", "user.name").second.trim()
        val email = run(dir, "config", "user.email").second.trim()
        return name to email
    }

    suspend fun setIdentity(dir: String, name: String, email: String): Pair<Int, String> {
        val a = run(dir, "config", "user.name", name)
        if (a.first != 0) return a
        return run(dir, "config", "user.email", email)
    }

    /** One tap: this path stops showing up as a change. Writes the folder's .gitignore directly. */
    fun addToGitignore(dir: String, path: String): Boolean = runCatching {
        val f: File = com.cl0de.app.Graph.paths.host(dir.trimEnd('/') + "/.gitignore")
        val line = "/" + path.trimStart('/')
        val cur = if (f.isFile) f.readText() else ""
        if (cur.lines().any { it.trim() == line || it.trim() == path }) return@runCatching true
        f.parentFile?.mkdirs()
        f.writeText(cur + (if (cur.isEmpty() || cur.endsWith("\n")) "" else "\n") + line + "\n")
        true
    }.getOrDefault(false)

    suspend fun init(dir: String): Pair<Int, String> {
        val r = run(dir, "init")
        if (r.first == 0) runCatching {
            val f = com.cl0de.app.Graph.paths.host(dir.trimEnd('/') + "/.gitignore")
            if (!f.exists()) f.writeText("node_modules/\n.env\n.env.*\n!.env.example\nbuild/\ndist/\n*.apk\n") // i18n-ignore
        }
        return r
    }

    suspend fun log(dir: String): List<String> = run(dir, "log", "--oneline", "-n", "12").let { (c, o) -> if (c == 0) o.lines().filter { it.isNotBlank() } else emptyList() }
    suspend fun diffStat(dir: String): String = run(dir, "diff", "--stat").second.trim()

    /** A first try at a message from the changed files, for the user to edit. */
    fun suggest(s: Status): String = when {
        s.files.isEmpty() -> ""
        s.files.size == 1 -> "Update " + s.files[0].first.substringAfterLast('/') // i18n-ignore
        else -> "Update " + s.files.take(3).joinToString(", ") { it.first.substringAfterLast('/') } + (if (s.files.size > 3) " and ${s.files.size - 3} more" else "")
    }
}
