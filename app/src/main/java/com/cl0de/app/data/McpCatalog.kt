package com.cl0de.app.data

import com.cl0de.app.Graph
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File

/**
 * The one-tap MCP catalog in Connectors. Tier 0 is remote and installs nothing; tier 1 is a local
 * server whose runtime (Node 24 with npm, or uv) is provisioned once on the phone, with the download
 * size shown before the tap, pinned package versions, and a pre-warm so the first connect does not
 * die inside a download. Secrets are typed by the user into a password field and live only in the
 * config entry (headers or environment); a backup without keys strips them (see Backup).
 */
object McpCatalog {
    enum class Needs { None, Node, Uv }

    class Entry(
        val id: String,
        val title: String,
        val desc: String,
        /** Shown before installing: what will be downloaded, honestly rounded. */
        val size: String,
        val needs: Needs,
        /** Label of the secret field, when the entry needs one from the user. */
        val secretLabel: String? = null,
        val config: (String) -> JsonObject,
        /** Runs once after provisioning so the package is already on disk at first connect. */
        val prewarm: List<String>? = null,
    )

    private fun remote(url: String, secret: String = "", header: String? = null) = buildJsonObject {
        put("type", "remote"); put("url", url); put("enabled", true); put("timeout", 60_000)
        if (header != null && secret.isNotBlank()) putJsonObject("headers") { put(header, "Bearer $secret") }
    }

    private fun local(command: List<String>, env: Map<String, String> = emptyMap()) = buildJsonObject {
        put("type", "local"); put("enabled", true); put("timeout", 60_000)
        putJsonArray("command") { command.forEach { add(JsonPrimitive(it)) } }
        if (env.isNotEmpty()) putJsonObject("environment") { env.forEach { (k, v) -> put(k, v) } }
    }

    val entries: List<Entry> = listOf(
        Entry(
            "context7", "Context7", "Up-to-date library documentation for the agent. Free without a key; your documentation questions go to Context7.",
            "Nothing to download", Needs.None,
            config = { remote("https://mcp.context7.com/mcp") },
        ),
        Entry(
            "deepwiki", "DeepWiki", "Ask questions about public GitHub repositories. Free, no sign-in; only public repos, and answers can lag behind the newest code.",
            "Nothing to download", Needs.None,
            config = { remote("https://mcp.deepwiki.com/mcp") },
        ),
        Entry(
            "github", "GitHub (read-only)", "Read repositories, issues and pull requests with your own fine-grained token. Make one on GitHub with read-only access and an expiry date, then paste it here. It is stored only in this phone's config.",
            "Nothing to download", Needs.None, secretLabel = "GitHub token",
            config = { secret -> remote("https://api.githubcopilot.com/mcp/readonly", secret, "Authorization") },
        ),
        Entry(
            "fetch", "Fetch", "Fetch a web page and hand it to the agent as readable text. Pages it fetches are untrusted input, like anything from the web.",
            "uv runtime, about 15 MB once, plus the Fetch package", Needs.Uv,
            config = { local(listOf("/root/.local/bin/mcp-server-fetch")) },
            prewarm = listOf("/usr/local/bin/uv", "tool", "install", "mcp-server-fetch==2025.4.7"),
        ),
        Entry(
            "memory", "Memory", "A small knowledge graph the agent can write to, kept in /root/memory. Cl0de already has its own memory; this is a second, separate one.",
            "Node 24 runtime, about 45 MB once, plus the Memory package", Needs.Node,
            config = { local(listOf("/usr/local/bin/mcp-server-memory"), mapOf("MEMORY_FILE_PATH" to "/root/memory/mcp-memory.jsonl")) },
            prewarm = listOf("/usr/local/bin/npm", "install", "-g", "@modelcontextprotocol/server-memory@2025.4.25"),
        ),
        Entry(
            "sequential-thinking", "Sequential Thinking", "A scratchpad tool for step-by-step reasoning. It costs extra tokens; the model already reasons on its own.",
            "Node 24 runtime, about 45 MB once, plus the package", Needs.Node,
            config = { local(listOf("/usr/local/bin/mcp-server-sequential-thinking")) },
            prewarm = listOf("/usr/local/bin/npm", "install", "-g", "@modelcontextprotocol/server-sequential-thinking@2025.4.25"),
        ),
    )

    fun entry(id: String): Entry? = entries.firstOrNull { it.id == id }

    /** Names already in the global config, with whether each is enabled there. */
    suspend fun installed(): Map<String, Boolean> = runCatching {
        val mcp = Graph.api.config()["mcp"] as? JsonObject ?: return@runCatching emptyMap()
        mcp.mapValues { (_, v) -> (v as? JsonObject)?.get("enabled")?.let { (it as? JsonPrimitive)?.content != "false" } ?: true }
    }.getOrDefault(emptyMap())

    private fun hostFile(guest: String): File = Graph.paths.host(guest)

    suspend fun runtimeReady(needs: Needs): Boolean = when (needs) {
        Needs.None -> true
        Needs.Uv -> hostFile("/usr/local/bin/uv").isFile
        Needs.Node -> {
            if (!hostFile("/usr/local/bin/node").isFile || !hostFile("/usr/local/bin/npm").isFile) false
            else {
                val out = StringBuilder()
                val code = runCatching { Graph.runtime.runGuest(listOf("/usr/local/bin/node", "--version"), timeoutSec = 30) { out.appendLine(it) } }.getOrDefault(-1)
                code == 0 && (Regex("v(\\d+)").find(out)?.groupValues?.get(1)?.toIntOrNull() ?: 0) >= 22
            }
        }
    }

    /**
     * Provision the runtime once. Node is the official 24 LTS linux-arm64 tarball, verified against
     * the release SHASUMS256; uv is the official aarch64 release. Both land in /usr/local/bin, which
     * is on the guest PATH. A failure here writes no config.
     */
    private suspend fun provision(needs: Needs, onLine: (String) -> Unit): Boolean {
        if (runtimeReady(needs)) return true
        val script = when (needs) {
            Needs.None -> return true
            Needs.Node -> """
                set -e
                cd /tmp
                V=v24.11.0
                F=node-${'$'}V-linux-arm64.tar.gz
                echo "Downloading Node 24 (about 45 MB)…"
                curl -fsSL --retry 3 -o ${'$'}F https://nodejs.org/dist/${'$'}V/${'$'}F
                curl -fsSL -o SHASUMS256.txt https://nodejs.org/dist/${'$'}V/SHASUMS256.txt
                grep " ${'$'}F${'$'}" SHASUMS256.txt | sha256sum -c -
                echo "Installing Node 24…"
                tar -xzf ${'$'}F -C /usr/local --strip-components=1
                rm -f ${'$'}F SHASUMS256.txt
                /usr/local/bin/node --version
                /usr/local/bin/npm --version
            """.trimIndent()
            Needs.Uv -> """
                set -e
                cd /tmp
                V=0.9.5
                F=uv-aarch64-unknown-linux-gnu.tar.gz
                echo "Downloading uv (about 15 MB)…"
                curl -fsSL --retry 3 -o ${'$'}F https://github.com/astral-sh/uv/releases/download/${'$'}V/${'$'}F
                if curl -fsSL -o ${'$'}F.sha256 https://github.com/astral-sh/uv/releases/download/${'$'}V/${'$'}F.sha256; then
                  sed -i "s| .*|  ${'$'}F|" ${'$'}F.sha256
                  sha256sum -c ${'$'}F.sha256
                fi
                echo "Installing uv…"
                tar -xzf ${'$'}F
                install -m 755 uv-aarch64-unknown-linux-gnu/uv uv-aarch64-unknown-linux-gnu/uvx /usr/local/bin/
                rm -rf ${'$'}F ${'$'}F.sha256 uv-aarch64-unknown-linux-gnu
                /usr/local/bin/uv --version
            """.trimIndent()
        }
        val code = Graph.runtime.runGuest(listOf("/bin/bash", "-lc", script), timeoutSec = 900, onLine = onLine)
        return code == 0 && runtimeReady(needs)
    }

    /**
     * Install one catalog entry: provision, pre-warm, write the config while chats are quiet, then
     * connect and wait for the server to say so. Returns null on success, or the reason it failed.
     */
    suspend fun install(e: Entry, secret: String, onLine: (String) -> Unit): String? {
        if (e.secretLabel != null && secret.isBlank()) return "This one needs ${e.secretLabel.lowercase()} first."
        if (!provision(e.needs, onLine)) return "The runtime could not be installed. Nothing was added; check the connection and free space, then try again."
        if (e.prewarm != null) {
            onLine("Downloading ${e.title}…")
            val code = Graph.runtime.runGuest(e.prewarm, timeoutSec = 900, onLine = onLine)
            if (code != 0) return "${e.title} could not be downloaded. Nothing was added."
        }
        if (e.id == "memory") runCatching { hostFile("/root/memory").mkdirs() }
        val cfg = e.config(secret.trim())
        if (!Graph.api.patchWhenQuiet(buildJsonObject { putJsonObject("mcp") { put(e.id, cfg) } }))
            return "The chats stayed busy, so nothing was written. Try again when the reply is done."
        runCatching { Graph.api.mcpConnect(e.id) }
        // verify, don't assume: poll the status the server itself reports
        repeat(30) {
            val st = runCatching { Graph.api.mcpStatus()[e.id] as? JsonObject }.getOrNull()
            when (st?.get("status")?.let { (it as? JsonPrimitive)?.content }) {
                "connected" -> return null
                "failed", "error" -> return st["error"]?.let { (it as? JsonPrimitive)?.content }
                    ?: "${e.title} was added but did not connect. Its switch in the list can try again."
            }
            delay(1_000)
        }
        return "${e.title} was added, but the server has not confirmed the connection yet. Check its status in the list."
    }

    /**
     * Add a connector the user typed: an https URL becomes a remote server, anything else is a
     * local command split on spaces. Written while chats are quiet, then connected and verified
     * against the status the server itself reports. Null on success, else the reason.
     */
    suspend fun addCustom(name: String, target: String): String? {
        val id = name.trim().lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-')
        if (id.isEmpty()) return "Give the connector a name first."
        if (id in installed()) return "A connector with that name is already installed."
        val t = target.trim()
        if (t.isEmpty()) return "Paste the server URL or the command that starts it."
        val cfg = if (t.startsWith("https://") || t.startsWith("http://")) remote(t)
            else local(t.split(Regex("\\s+")).filter { it.isNotEmpty() })
        if (!Graph.api.patchWhenQuiet(buildJsonObject { putJsonObject("mcp") { put(id, cfg) } }))
            return "The chats stayed busy, so nothing was written. Try again when the reply is done."
        runCatching { Graph.api.mcpConnect(id) }
        repeat(30) {
            val st = runCatching { Graph.api.mcpStatus()[id] as? JsonObject }.getOrNull()
            when (st?.get("status")?.let { (it as? JsonPrimitive)?.content }) {
                "connected" -> return null
                "failed", "error" -> return st["error"]?.let { (it as? JsonPrimitive)?.content }
                    ?: "It was added but did not connect. Its switch in the list can try again."
            }
            delay(1_000)
        }
        return "It was added, but the server has not confirmed the connection yet. Check its status in the list."
    }

    /** The switch writes `enabled` into the config too, so off stays off across a server restart. */
    suspend fun setEnabled(name: String, on: Boolean) {
        Graph.api.patchWhenQuiet(buildJsonObject {
            putJsonObject("mcp") { putJsonObject(name) { put("enabled", on) } }
        })
        runCatching { if (on) Graph.api.mcpConnect(name) else Graph.api.mcpDisconnect(name) }
    }

    /**
     * Remove an entry for good. A config patch can only merge, never delete a key, so the entry is
     * taken out of the config file itself and the server reloads. False when the file could not be
     * read as plain JSON (comments in it), in which case the entry is at least disabled.
     */
    suspend fun remove(name: String): Boolean {
        runCatching { Graph.api.mcpDisconnect(name) }
        val done = runCatching {
            val f = listOf("/root/.config/opencode/opencode.jsonc", "/root/.config/opencode/opencode.json")
                .map { hostFile(it) }.firstOrNull { it.isFile } ?: return@runCatching false
            val root = org.json.JSONObject(f.readText())
            val mcp = root.optJSONObject("mcp") ?: return@runCatching true
            mcp.remove(name)
            val tmp = File(f.parentFile, f.name + ".cl0de-tmp")
            tmp.writeText(root.toString(2))
            if (!tmp.renameTo(f)) { f.delete(); check(tmp.renameTo(f)) }
            true
        }.getOrDefault(false)
        if (done) runCatching { Graph.api.disposeAll() } else setEnabled(name, false)
        return done
    }
}
