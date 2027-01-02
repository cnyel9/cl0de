package com.cl0de.app.runtime

import com.cl0de.app.BuildConfig
import com.cl0de.app.data.Integrations
import com.cl0de.app.data.Scheduler
import com.cl0de.app.data.Kits
import com.cl0de.app.data.I18n
import com.cl0de.app.data.Vault
import com.cl0de.app.data.Brain
import com.cl0de.app.data.SDeep
import com.cl0de.app.data.SOffline
import com.cl0de.app.data.CHAT_DIR
import com.cl0de.app.data.PhoneBridge
import com.cl0de.app.Graph
import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import com.cl0de.app.api.OpenCodeApi
import com.cl0de.app.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.MessageDigest
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Owns the local server: installs the Ubuntu rootfs and OpenCode, runs
 * `opencode serve` inside proot and keeps the process alive.
 */
class RuntimeController(
    private val app: Application,
    val paths: RuntimePaths,
    private val prefs: Prefs,
    private val api: OpenCodeApi,
) {
    companion object {
        const val ROOTFS_URL = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz"
        const val ROOTFS_SHA = "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2"
        // Pin a tested version: the client is written against its API.
        const val OC_VERSION = "1.19.6"
        const val OC_SHA = "5b68c1f4c5e75b4134e664cc8f36d634d64208d4fcfe5bcf3b48bab699c2dbac"
        /** The same Ubuntu archive elsewhere (one checksum for all), for networks where Canonical's server is slow or closed. */
        val ROOTFS_MIRRORS = listOf(
            "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz",
            "https://mirrors.aliyun.com/ubuntu-cdimage/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz",
        )
        /** OpenCode's own npm package of the same version: GitHub is closed or crawls in some countries. */
        const val OC_NPM_SUM = "sha512-WnlZe6BgxKMeauniWrfiKNSq2tkz4FGwAdsBMeN5WPwsxURVu6Qm2eQuv1SvmJYGEmNKxyVfX3m1worvcP+c9Q=="
        fun ocNpm(v: String) = listOf("https://registry.npmjs.org", "https://registry.npmmirror.com").map { "$it/opencode-linux-arm64/-/opencode-linux-arm64-$v.tgz" }
        /** An empty file here asks the app to have the server reread its settings. */
        const val RELOAD = "/root/.config/cl0udly/reload"
        const val OC_BIN = "/usr/local/bin/opencode"
        fun ocUrl(v: String) = "https://github.com/anomalyco/opencode/releases/download/v$v/opencode-linux-arm64.tar.gz"
        // Bridge supervision pacing, shared by llama-server and the Deep bridge.
        const val WATCHDOG_INTERVAL_MS = 20_000L
        const val PORT_FREE_WAIT_MS = 90_000L
        // The offline-model server: its own port and its own place inside the rootfs.
        const val LLAMA_PORT = 8081
        const val LLAMA_DIR = "/opt/llama-b12179"
        // The Deep bridge: its own port and place too. One port for every build,
        // like llama (release and debug builds do not run a bridge side by side).
        const val DEEP_PORT = 8181
        const val DEEP_DIR = "/opt/deep"
        // The bundled DeepChat module is a third-party file kept byte-for-byte;
        // the pin is the gist revision the spike verified (ayashiiiyo rev 62bbbdb).
        const val DEEP_MODULE_SHA = "62e8885508f594012ffb8d4b4bafefc775ece69a091f79381b9c5b0910051a9a"
    }

    val state = MutableStateFlow<RuntimeState>(
        if (BuildConfig.DEMO || !paths.localSupported || prefs.runtimeReady && paths.opencodeBin.exists()) RuntimeState.Stopped else RuntimeState.NotInstalled
    )
    val log = MutableStateFlow<List<String>>(emptyList())

    private val proot = ProotCommand(paths, prefs)
    @Volatile private var process: Process? = null
    @Volatile private var stopRequested = false
    @Volatile private var installing = false

    // what the app says about its repairs stays in the log, so a bug report shows them
    private val medic = Medic(paths.host("/root/.config/opencode"), paths.host("/root/.local/share/opencode"), File(app.filesDir, "settings-that-work"), paths::host, ::logLine)
    /** The server goes down because the app wants it to (a repair): it starts again at once and nobody calls it a crash. */
    @Volatile private var planned = false
    @Volatile private var healedAt = 0L
    private val healing = kotlinx.coroutines.sync.Mutex()

    fun settingsWork() = medic.works(now = true)

    private fun tell(cure: Medic.Cure) {
        Graph.chats.toasts.tryEmit(I18n.t(when (cure) {
            Medic.Cure.Settings -> "OpenCode's settings had a mistake. It's fixed, the server starts again"
            Medic.Cure.Helper -> "A helper's file was broken. It's set aside, the server starts again"
            Medic.Cure.Database -> "The chat database was damaged. The server starts with a new one, the old one is kept"
            Medic.Cure.Space -> "The phone ran out of space. Download caches are cleared, the server starts again"
            Medic.Cure.None -> return
        }))
    }

    /**
     * The server runs but answers every request with "the settings are wrong" ([body]). Takes the mistake out and
     * restarts it, since it remembers the bad settings until then. [asked]: when the failed request went out; one
     * from before the last repair complains about what is already fixed. True when it is worth asking again.
     */
    suspend fun heal(body: String, asked: Long): Boolean = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
        healing.withLock {
            if (asked < healedAt) return@withLock true
            val p = process ?: return@withLock false
            // a reply that still runs is not cut off for this
            if (Graph.chats.statuses.value.isNotEmpty()) return@withLock false
            val cure = medic.answer(body)
            if (cure == Medic.Cure.None) return@withLock false
            tell(cure)
            planned = true
            state.value = RuntimeState.Starting()
            kill(p)
            healedAt = System.currentTimeMillis()
            kotlinx.coroutines.withTimeoutOrNull(120_000) { state.first { it is RuntimeState.Running } } != null
        }
    }

    private fun came(version: String) {
        state.value = RuntimeState.Running(version)
        prefs.opencodeVersion = version
        // asked once: when it can read its settings they are kept, when it can't, the request itself heals them
        Graph.scope.launch { runCatching { api.config() }.onSuccess { withContext(Dispatchers.IO) { medic.works() } } }
    }

    fun logLine(s: String) = log.update { (it + s).takeLast(600) }

    // ---------- install ----------

    /** "Stop" on the setup screen: cuts the download, the saved piece stays for Continue. */
    fun cancelInstall() = Downloader.cancel()

    /** The saved download piece, for the setup screen's Continue button. */
    fun savedDownloadBytes(): Long = Downloader.savedBytes(paths.downloads)

    /**
     * A setup failure in words a person can act on, with how much is already saved: the raw exception
     * ("UnknownHostException", a url with an HTTP code) stays in the log. The English text is what the
     * setup screen translates, numbers and all.
     */
    private fun installError(e: Throwable): String {
        val mb = (savedDownloadBytes() / 1_000_000.0).let { if (it >= 1) "%.0f".format(it) else "%.1f".format(it) }
        val m = e.message.orEmpty()
        return when {
            e is Downloader.Cancelled -> "Download stopped. $mb MB is saved, continue to carry on from there."
            m.contains("Checksum mismatch") -> "The downloaded file was damaged and has been thrown away for safety. Tap Try again to download it from the start."
            m.contains("No space", true) -> "There is not enough storage space for setup. Free some space and try again, the saved download is not lost."
            Regex("HTTP 5\\d\\d").containsMatchIn(m) -> "The download servers are having trouble. $mb MB is saved, continue again in a little while."
            m.contains("proot", true) || m.contains("smoke", true) || m.contains("did not answer", true) ->
                "The local environment could not run on this phone. This is usually a limit of the phone or Android, not the connection. Try compatibility mode on the server page, or connect a computer instead. The exact output is in the log below."
            e is java.io.IOException -> "The connection dropped during the download. $mb MB is saved, continue to carry on from there, not from the start."
            else -> m.ifBlank { e.javaClass.simpleName }
        }
    }

    suspend fun install() = withContext(Dispatchers.IO) {
        if (installing || !paths.localSupported) return@withContext
        installing = true
        Downloader.resetCancel()
        try {
            step("Preparing", null)
            paths.downloads.mkdirs()
            if (!paths.rootfsReady && paths.downloads.usableSpace in 1 until 400_000_000L)
                throw java.io.IOException("No space for setup") // i18n-ignore
            paths.libDir.mkdirs()
            File(paths.nativeDir, "libtalloc.so").copyTo(File(paths.libDir, "libtalloc.so.2"), overwrite = true)

            if (!paths.rootfsReady) {
                val tgz = File(paths.downloads, "ubuntu-base.tar.gz")
                step("Downloading Ubuntu", 0f)
                var mirror = ""
                Downloader.fetchAny((listOf(ROOTFS_URL) + ROOTFS_MIRRORS).map { Downloader.Source(it, ROOTFS_SHA) }, tgz,
                    onSource = { if (it > 0) mirror = I18n.t("Trying another server") }) { d, t ->
                    step("Downloading Ubuntu", frac(d, t), listOf(mirror, mb(d, t)).filter { it.isNotBlank() }.joinToString(", "))
                }
                step("Unpacking Ubuntu", 0f)
                paths.rootfs.deleteRecursively()
                val r = TarExtractor.extract(tgz, paths.rootfs) { d, t -> step("Unpacking Ubuntu", frac(d, t)) }
                logLine("rootfs: ${r.files} files, skipped ${r.skipped}") // i18n-ignore
                configureRootfs()
                tgz.delete()
            }

            Vault.restore()
            installOpencode(OC_VERSION, OC_URL_OR(OC_VERSION), OC_SHA)
            smokeTest()
            // the archive stays until the smoke test passes: a failed check must not mean downloading
            // OpenCode again from nothing on the next try
            File(paths.downloads, "opencode-$OC_VERSION.tar.gz").delete()

            prefs.runtimeReady = true
            state.value = RuntimeState.Stopped
        } catch (e: Throwable) {
            logLine("Install failed: ${e.message}") // i18n-ignore
            state.value = RuntimeState.InstallFailed(installError(e))
        } finally {
            installing = false
        }
    }

    /**
     * OpenCode broke (a damaged binary, an update cut off): download it again over the old one. Only the program
     * is replaced; Ubuntu and everything under /root (chats, projects, sign-ins, memory) stay as they are.
     */
    suspend fun reinstallOpencode() = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
        if (installing || !paths.localSupported) return@withContext
        stopServer()
        kotlinx.coroutines.withTimeoutOrNull(15_000) { while (serverAlive) kotlinx.coroutines.delay(200) }
        logLine("Reinstalling OpenCode, chats and projects stay") // i18n-ignore
        install()
        if (state.value is RuntimeState.Stopped) startServer()
    }

    /** Stops the server, deletes the undo history (gigabytes after long tasks), starts it again. Chats stay. */
    // to the end even if the screen that asked for it closes: cut off in the middle, the server stayed stopped
    suspend fun clearUndoHistory() = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
        val was = serverAlive
        stopServer()
        kotlinx.coroutines.withTimeoutOrNull(15_000) { while (serverAlive) kotlinx.coroutines.delay(200) }
        Storage.clearSnapshots(paths)
        logLine("Undo history cleared") // i18n-ignore
        if (was) startServer()
    }

    private fun OC_URL_OR(v: String) = ocUrl(v)

    private fun installOpencode(version: String, url: String, sha: String?) {
        val tgz = File(paths.downloads, "opencode-$version.tar.gz")
        step("Downloading OpenCode $version", 0f)
        var mirror = ""
        Downloader.fetchAny(listOf(Downloader.Source(url, sha)) + (if (version == OC_VERSION) ocNpm(version).map { Downloader.Source(it, OC_NPM_SUM) } else emptyList()), tgz,
            onSource = { if (it > 0) mirror = I18n.t("Trying another server") }) { d, t ->
            step("Downloading OpenCode $version", frac(d, t), listOf(mirror, mb(d, t)).filter { it.isNotBlank() }.joinToString(", "))
        }
        step("Installing OpenCode", 0f)
        val tmp = File(paths.downloads, "oc-extract")
        tmp.deleteRecursively()
        TarExtractor.extract(tgz, tmp) { d, t -> step("Installing OpenCode", frac(d, t)) }
        val bin = tmp.walkTopDown().firstOrNull { it.isFile && it.name == "opencode" } ?: error("No opencode binary in the archive")
        paths.opencodeBin.parentFile?.mkdirs()
        paths.opencodeBin.delete()
        bin.copyTo(paths.opencodeBin, overwrite = true)
        paths.opencodeBin.setExecutable(true, false)
        tmp.deleteRecursively()
        // tgz is deleted by install() after the smoke test, not here
        prefs.opencodeVersion = version
    }

    private suspend fun smokeTest() {
        step("Checking startup", null)
        suspend fun once(): Pair<Int, String> {
            val out = StringBuilder()
            val code = runGuest(listOf(OC_BIN, "--version"), timeoutSec = 120) { out.appendLine(it) }
            return code to out.toString()
        }
        var (code, out) = once()
        if (code != 0 || !Regex("\\d+\\.\\d+\\.\\d+").containsMatchIn(out)) {
            logLine("First launch failed (code $code), retrying with PROOT_NO_SECCOMP=1")
            prefs.noSeccomp = true
            val second = once()
            code = second.first; out = second.second
            if (code != 0 || !Regex("\\d+\\.\\d+\\.\\d+").containsMatchIn(out)) {
                prefs.noSeccomp = false
                error("opencode does not start in proot (code $code): ${out.trim().takeLast(400)}") // i18n-ignore
            }
        }
        logLine("opencode: ${out.trim()}")
    }

    private fun configureRootfs() {
        fun w(guest: String, text: String) {
            val f = paths.host(guest)
            f.parentFile?.mkdirs()
            f.delete()
            f.writeText(text)
        }
        Dns.write(paths, Dns.servers(app))
        w("/etc/hosts", "127.0.0.1 localhost\n::1 localhost ip6-localhost\n")
        w("/etc/hostname", "opencode-mobile\n")
        // apt inside proot can't drop privileges to the _apt user.
        w("/etc/apt/apt.conf.d/99proot", "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\n")
        Storage.slimApt(paths)
        val pem = app.assets.open("cacert.pem").use { it.readBytes() }
        for (p in listOf("/etc/ssl/certs/ca-certificates.crt", "/etc/ssl/cert.pem")) {
            val f = paths.host(p); f.parentFile?.mkdirs(); f.delete(); f.writeBytes(pem)
        }
        paths.host("/root/work").mkdirs()
        paths.host("/root/.config/opencode").mkdirs()
        paths.host("/tmp").mkdirs()
        File(paths.rootfs, ".oc-configured").writeText("1")
    }

    private fun step(name: String, p: Float?, detail: String = "") {
        state.value = RuntimeState.Installing(name, p, detail)
    }
    private fun frac(d: Long, t: Long) = if (t > 0) (d.toFloat() / t).coerceIn(0f, 1f) else null
    private fun mb(d: Long, t: Long) = if (t > 0) "%.0f / %.0f MB".format(d / 1e6, t / 1e6) else "%.0f MB".format(d / 1e6)

    // ---------- run ----------

    suspend fun supervise() = withContext(Dispatchers.IO) {
        stopRequested = false
        Storage.slimApt(paths)
        runCatching { Storage.tidy(paths) }
        Dns.watch(app, paths)
        var failures = 0
        var neverUp = 0
        var attempt = 0
        var lastError: String? = null
        var windowStart = System.currentTimeMillis()
        while (isActive && !stopRequested) {
            attempt++
            state.value = RuntimeState.Starting(attempt, System.currentTimeMillis(), lastError)
            runCatching { killStray() }
            freePort()
            paths.host(CHAT_DIR).mkdirs()
            paths.host(RELOAD).parentFile?.mkdirs()
            Brain.install()
            Kits.install()
            Brain.skipNpm()
            PhoneBridge.seedConfig()
            var cameUp = false
            medic.starting()
            PhoneFiles.serverStarting()
            val said = java.util.Collections.synchronizedList(ArrayList<String>())
            val cmd = proot.build(
                listOf(OC_BIN, "serve", "--hostname", "127.0.0.1", "--port", prefs.serverPort),
                // the chats' folder: what the app asks without naming one loads once, together with the chats, not twice
                cwd = CHAT_DIR,
                extraEnv = mapOf(
                    "OPENCODE_SERVER_PASSWORD" to prefs.serverPassword,
                    // the past-chats skill reads old chats through the server's own API
                    "OPENCODE_URL" to "http://127.0.0.1:${prefs.serverPort}",
                    "CL0UDLY_RELOAD" to RELOAD,
                    "OPENCODE_DISABLE_AUTOUPDATE" to "true",
                    // no language servers fetched behind the user's back: hundreds of megabytes of storage and memory
                    "OPENCODE_DISABLE_LSP_DOWNLOAD" to "true",
                    // two minutes by default: on a phone unpacking an app or a build takes longer and was cut off midway
                    "OPENCODE_EXPERIMENTAL_BASH_DEFAULT_TIMEOUT_MS" to "900000",
                ),
            )
            val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            pb.environment().putAll(proot.env())
            val p = try { pb.start() } catch (e: Exception) {
                state.value = RuntimeState.Crashed("The local environment could not start on this phone: ${e.message}. This is usually a limit of the phone or Android, not the connection. Tap for the log and the choices.", attempt, gaveUp = true)
                return@withContext
            }
            process = p
            val listening = kotlinx.coroutines.CompletableDeferred<Unit>()
            val reader = launch {
                runCatching { p.inputStream.bufferedReader().forEachLine { logLine(it); if (said.size < 400) said.add(it); if ("server listening on" in it) listening.complete(Unit) } }
                listening.complete(Unit)
            }
            try {
                var version: String? = null
                val deadline = System.currentTimeMillis() + 120_000
                val pulse = Pulse()
                // OpenCode opens its port a moment before it listens there, and a request sent into that gap is never
                // answered: each one cost seconds, longer on a slow phone. So nothing is asked until it says it is ready
                while (isActive && !listening.isCompleted && System.currentTimeMillis() < deadline - 60_000) {
                    kotlinx.coroutines.withTimeoutOrNull(5_000) { listening.await() }
                    if (!listening.isCompleted) pulse.stuck()
                }
                while (isActive && p.isAlive && System.currentTimeMillis() < deadline && version == null) {
                    val t0 = System.currentTimeMillis()
                    // a slow phone (or a busy first start) answers after the 2 s quick check: wait longer after a while
                    version = try { api.healthVersionOrThrow(patient = System.currentTimeMillis() > deadline - 90_000) } catch (e: Exception) { android.util.Log.d("ocm-health", "err ${e.javaClass.simpleName} ${e.message}"); logLine("health: ${e.javaClass.simpleName} ${e.message}"); null }
                    android.util.Log.d("ocm-health", "version=$version in ${System.currentTimeMillis() - t0}ms")
                    if (version == null) {
                        if (pulse.stuck()) { logLine("The server hangs at its start, trying again"); kill(p); break } // i18n-ignore
                        delay(100)
                    }
                }
                if (version != null) {
                    cameUp = true
                    came(version)
                    failures = 0; attempt = 0; lastError = null
                }
                // Watchdog: the process is alive but not answering (hung), so restart it instead of waiting forever.
                val dog = launch {
                    var bad = 0
                    var busySince = 0L
                    val since = System.currentTimeMillis()
                    while (isActive && p.isAlive) {
                        val cpu = cpuTicks()
                        delay(15_000)
                        val v = runCatching { kotlinx.coroutines.withTimeout(12_000) { api.healthVersionOrThrow(patient = true) } }
                        val ok = v.isSuccess
                        // it came up after the start wait ran out: the app said "Starting…" forever over a working server (#35)
                        v.getOrNull()?.let { ver -> cameUp = true; if (state.value !is RuntimeState.Running) { came(ver); failures = 0; attempt = 0; lastError = null } }
                        // not answering but computing: it is chewing on something big (compacting a long chat, a huge file),
                        // and a restart would throw that away and start it over. Ten minutes of that is a hang after all
                        val working = !ok && cpuTicks() - cpu > 100
                        busySince = if (!working) 0L else if (busySince == 0L) System.currentTimeMillis() else busySince
                        val patience = working && System.currentTimeMillis() - busySince < 600_000
                        if (patience && bad == 0) logLine("Server is busy, waiting for it") // i18n-ignore
                        bad = if (ok) 0 else if (patience) maxOf(bad, 1) else bad + 1
                        // never answered since this start: a weak phone can take minutes over its first request (reading from
                        // storage, little CPU), and killing it there started the same wait over and over (#43)
                        if (!cameUp && pulse.stuck()) { logLine("The server hangs at its start, trying again"); kill(p); break } // i18n-ignore
                        val loading = state.value !is RuntimeState.Running && System.currentTimeMillis() - since < 360_000
                        if (bad >= 4 && !loading) { logLine("Server stopped answering, restarting"); kill(p); break } // i18n-ignore
                    }
                }
                // an agent that changed the settings asks to reread them once its reply is done (the fix-and-extend skill)
                val ears = launch {
                    val ask = paths.host(RELOAD)
                    while (isActive) {
                        delay(3_000)
                        if (!ask.isFile || api.busy) continue
                        ask.delete()
                        logLine("Reading the settings again") // i18n-ignore
                        runCatching { api.disposeAll() }
                        runCatching { api.config() }
                        runCatching { Graph.catalog.refresh() }
                    }
                }
                runInterruptible { p.waitFor() }
                dog.cancel(); ears.cancel()
                // the last lines say why it stopped
                kotlinx.coroutines.withTimeoutOrNull(1_000) { reader.join() }
            } finally {
                p.destroy()
                if (p.isAlive) { runCatching { p.waitFor(3, TimeUnit.SECONDS) }; if (p.isAlive) p.destroyForcibly() }
                // a new run may have started its own by now
                if (process === p) process = null
                reader.cancel()
            }
            if (stopRequested) break
            if (planned) { planned = false; continue }
            val code = runCatching { p.exitValue() }.getOrDefault(-1)
            logLine("Server exited (code $code)") // i18n-ignore
            val now = System.currentTimeMillis()
            if (now - windowStart > 120_000) { failures = 0; windowStart = now }
            failures++
            recentCrashes = failures
            // it said what's wrong: that is repaired, and it starts again without a pause
            if (!cameUp) {
                val cure = medic.treat(said.toList())
                if (cure == Medic.Cure.Space) runCatching { Storage.clear(paths, "build") } // i18n-ignore
                if (cure != Medic.Cure.None) { tell(cure); failures = 0; recentCrashes = 0; continue }
            }
            // it died three times before it ever answered: on some kernels (older Xiaomi, MediaTek) proot's fast mode
            // passes the short check at install and fails under the server, so the other mode gets its turn
            neverUp = if (cameUp) 0 else neverUp + 1
            if (neverUp == 3) { prefs.noSeccomp = !prefs.noSeccomp; logLine("Never came up, trying PROOT_NO_SECCOMP=${if (prefs.noSeccomp) 1 else 0}") } // i18n-ignore
            // it doesn't say why: what it downloaded for itself goes (it comes back), then the program itself is checked
            if (neverUp == 2) { logLine("Never came up, clearing OpenCode's cache"); Storage.deleteTree(paths.host("/root/.cache/opencode")) } // i18n-ignore
            if (neverUp == 5) runCatching {
                val out = StringBuilder()
                val ok = runGuest(listOf(OC_BIN, "--version"), timeoutSec = 120) { out.appendLine(it) } == 0 && Regex("\\d+\\.\\d+\\.\\d+").containsMatchIn(out)
                if (!ok) { logLine("OpenCode itself is damaged, downloading it again"); installOpencode(OC_VERSION, OC_URL_OR(OC_VERSION), OC_SHA) } // i18n-ignore
            }.onFailure { logLine("Medic: ${it.message}") } // i18n-ignore
            lastError = "the server stopped with code $code before it answered" // i18n-ignore
            if (neverUp >= 6 || attempt >= 12) {
                // every automatic repair has had its turn (cache, compatibility mode, the program itself):
                // restarting forever only burns battery behind a spinner, so stop and say so plainly
                state.value = RuntimeState.Crashed(
                    "The local server could not start after $attempt tries (last: code $code). The automatic repairs are used up. This is usually a limit of the phone or Android, not the connection. Tap for the log, compatibility mode and trying again by hand.",
                    attempt, gaveUp = true,
                )
                break
            }
            state.value = RuntimeState.Crashed("Server stopped (code $code, try $attempt). Restarting…", attempt)
            delay((1500L * failures).coerceAtMost(30_000))
        }
        // a gave-up crash stays on screen with its reason; only a plain stop reads as stopped
        if ((state.value as? RuntimeState.Crashed)?.gaveUp != true) state.value = RuntimeState.Stopped
    }

    /**
     * CPU time the server has used so far, in clock ticks (100 a second), 0 when it isn't found. Growing while the
     * server doesn't answer means it is busy; standing still means it hangs.
     */
    fun cpuTicks(): Long {
        val port = prefs.serverPort
        return File("/proc").listFiles()?.sumOf { d ->
            if (d.name.toIntOrNull() == null) return@sumOf 0L
            val args = runCatching { File(d, "cmdline").readText().split('\u0000') }.getOrNull() ?: return@sumOf 0L
            if ("serve" !in args || args.windowed(2).none { it[0] == "--port" && it[1] == port }) return@sumOf 0L
            // after the name in brackets: state is field 3, utime and stime are 14 and 15
            runCatching { File(d, "stat").readText().substringAfterLast(')').trim().split(' ').let { it[11].toLong() + it[12].toLong() } }.getOrDefault(0L)
        } ?: 0L
    }

    /** Bytes the server has read so far, from files and storage; null when the phone doesn't tell. */
    private fun bytesRead(): Long? {
        val port = prefs.serverPort
        var known = false
        val sum = File("/proc").listFiles()?.sumOf { d ->
            if (d.name.toIntOrNull() == null) return@sumOf 0L
            val args = runCatching { File(d, "cmdline").readText().split('\u0000') }.getOrNull() ?: return@sumOf 0L
            if ("serve" !in args || args.windowed(2).none { it[0] == "--port" && it[1] == port }) return@sumOf 0L
            runCatching { File(d, "io").readLines().filter { it.startsWith("rchar") || it.startsWith("read_bytes") }.sumOf { it.substringAfter(':').trim().toLong() } }
                .onSuccess { known = true }.getOrDefault(0L)
        } ?: 0L
        return sum.takeIf { known }
    }

    /**
     * Tells a start that is slow from one that hangs. A weak phone may need minutes, but it computes or reads all the
     * while; one that did neither for a minute won't come up, and used to be waited for eight minutes.
     */
    private inner class Pulse {
        private var cpu = 0L
        private var io = -1L
        private var alive = System.currentTimeMillis()
        private var looked = 0L

        fun stuck(): Boolean {
            val now = System.currentTimeMillis()
            if (now - looked < 5_000) return false
            looked = now
            val c = cpuTicks(); val b = bytesRead()
            if (b == null || c - cpu > 5 || b != io) { cpu = c; io = b ?: -1L; alive = now }
            return now - alive > 60_000
        }
    }

    /** While the server is on its way up a request can only get lost: waits for it, six minutes at most. */
    suspend fun whenUp() {
        // the app has just opened and the server is about to be started
        if (state.value is RuntimeState.Stopped && prefs.autoStartServer && !userStopped) kotlinx.coroutines.withTimeoutOrNull(3_000) { state.first { it !is RuntimeState.Stopped } }
        if (state.value is RuntimeState.Starting) kotlinx.coroutines.withTimeoutOrNull(360_000) { state.first { it !is RuntimeState.Starting } }
    }

    /** It used the CPU over the next two seconds: busy, not hung. */
    suspend fun isWorking(): Boolean = withContext(Dispatchers.IO) { val a = cpuTicks(); delay(2_000); cpuTicks() - a > 20 }

    /** Crashes in the last two minutes; several in a row on Android 12+ is usually Android killing proot's processes. */
    @Volatile var recentCrashes = 0
        private set

    /** Android 12+ kills an app's "extra" child processes unless Developer options turn that off. */
    fun androidKillsChildren(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 31) return false
        val v = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
                .invoke(null, "persist.sys.fflag.override.settings_enable_monitor_phantom_procs", "true") as String
        }.getOrDefault("true")
        return v != "false"
    }

    private val strays by lazy { Strays(android.os.Process.myPid(), android.os.Process.myUid(), app.packageName) }

    /**
     * Clears away what an earlier run left (see [Strays]) and waits until it is really gone: a server started a moment
     * too early found its port still taken.
     */
    private fun killStray() {
        repeat(20) { i ->
            val left = strays.find(prefs.serverPort)
            if (left.isEmpty()) return
            left.forEach {
                if (i == 0) logLine("Stopping what was left from before (pid ${it.pid}, ${it.args[0].substringAfterLast('/')})") // i18n-ignore
                android.os.Process.sendSignal(it.pid, 9)
            }
            Thread.sleep(100)
        }
    }

    /** The port is still taken after the cleanup: some other app has it, so the server moves to the next free one. */
    private suspend fun freePort() {
        val want = prefs.serverPort.toIntOrNull() ?: return
        repeat(10) { if (Strays.free(want)) return; delay(200) }
        val port = Strays.pick(want)
        if (port != want) { logLine("Port $want is taken by another app, using $port"); prefs.serverPort = port.toString() } // i18n-ignore
    }

    /** A hung proot may ignore the polite signal, and waiting for it would keep the server down for good. */
    private fun kill(p: Process) {
        p.destroy()
        if (!runCatching { p.waitFor(4, TimeUnit.SECONDS) }.getOrDefault(false)) p.destroyForcibly()
    }

    /**
     * Back in the app after hours away: the phone may have slept the server into a state where it is alive but
     * deaf. Ask it right away and restart it if it doesn't answer, instead of leaving the screen dead until
     * the watchdog's next minute.
     */
    fun checkNow() {
        if (userStopped || state.value !is RuntimeState.Running) return
        val p = process ?: return startServer()
        Graph.scope.launch(Dispatchers.IO) {
            // a server deep in a reply can be slow to answer: give it time, and never cut a reply that is
            // still running (that ended it with "All fibers interrupted"); the minute watchdog still catches a real hang
            repeat(3) { i ->
                if (runCatching { kotlinx.coroutines.withTimeout(12_000) { api.healthVersionOrThrow(patient = true) } }.isSuccess) return@launch
                if (Graph.chats.statuses.value.isNotEmpty()) return@launch
                if (i < 2) delay(2_000)
            }
            if (isWorking()) return@launch
            if (process === p && p.isAlive) { logLine("Server did not answer after the app came back, restarting"); kill(p) } // i18n-ignore
        }
    }

    /** The user stopped the server: then we don't start it when they come back to the app. */
    @Volatile var userStopped = false

    /** The server process is still alive (after stopServer it doesn't exit right away). */
    val serverAlive get() = process != null

    fun requestStop() {
        stopRequested = true
        process?.destroy()
    }

    /** Start the server through a foreground service, otherwise Android kills the process in the background. */
    fun startServer() {
        val s = state.value
        if (!paths.localSupported) return
        if (s is RuntimeState.NotInstalled || s is RuntimeState.Installing || s is RuntimeState.InstallFailed) return
        userStopped = false
        resting = false
        ContextCompat.startForegroundService(app, Intent(app, ServerService::class.java).setAction(ServerService.ACTION_START))
    }

    /**
     * Restart from the terminal panel and elsewhere: a planned kill the supervise loop picks up at once.
     * Not stop-then-start from the UI: stopServer is asynchronous and a fast start can land in the old
     * service, whose loop then exits and leaves the server dead in silence.
     */
    fun restartServer() {
        when (state.value) {
            is RuntimeState.Running, is RuntimeState.Starting, is RuntimeState.Crashed -> {
                val p = process
                if (p == null) startServer() else { planned = true; state.value = RuntimeState.Starting(); kill(p) }
            }
            is RuntimeState.Stopped -> startServer()
            else -> Unit // NotInstalled / Installing / InstallFailed: the setup screen owns those
        }
    }

    /** A terminal session is alive: swiping the app away must not rest the server under it. */
    @Volatile var terminalAlive = false

    /** The proot argv for the terminal session (the same spawn the guest commands use). */
    fun prootArgv(guestArgv: List<String>, cwd: String = "/root", extraEnv: Map<String, String> = emptyMap()): List<String> = proot.build(guestArgv, cwd, extraEnv)

    /** The host environment proot itself needs; a PTY child replaces its environment, so this must ride along. */
    fun prootEnv(): Map<String, String> = proot.env()

    fun stopServer() {
        stopLlama()
        userStopped = true
        requestStop()
        app.stopService(Intent(app, ServerService::class.java))
        if (state.value !is RuntimeState.NotInstalled) state.value = RuntimeState.Stopped
        Graph.scope.launch(Dispatchers.IO) { delay(3_000); if (userStopped && process == null) runCatching { killStray() } }
    }

    /** The server went to rest by itself: coming back to the app starts it, whatever "Start with the app" says. */
    @Volatile var resting = false
        private set

    /** Something still needs the server with the app closed: work in a chat, a connector, a task by the clock, a command. */
    fun needed(): Boolean = api.busy || guests.get() > 0 || terminalAlive ||
        deepState.value is DeepState.Running || llamaState.value is LlamaState.Running ||
        Integrations.running.values.any { it.isAlive } ||
        Scheduler.tasks.value.any { it.enabled }

    /** The app was swiped away and nothing is left to do: the server stops until it is opened again. */
    fun rest() {
        logLine("Nothing to do and the app is closed, stopping the server") // i18n-ignore
        // the local model frees its RAM; the Deep bridge stays, its DeepChat session lives in its memory
        stopLlama()
        resting = true
        requestStop()
        app.stopService(Intent(app, ServerService::class.java))
        state.value = RuntimeState.Stopped
        Graph.scope.launch(Dispatchers.IO) { delay(3_000); if (process == null && state.value is RuntimeState.Stopped) runCatching { killStray() } }
    }

    /** Commands of the app's own running inside Ubuntu (a backup, a download, the Terminal screen). */
    private val guests = java.util.concurrent.atomic.AtomicInteger()

    /** A long-running process inside Ubuntu (the updater's test server); the caller stops it. */
    fun startGuest(argv: List<String>, cwd: String, extraEnv: Map<String, String>, logTo: File): Process {
        val pb = ProcessBuilder(proot.build(argv, cwd, extraEnv)).redirectErrorStream(true).redirectOutput(logTo)
        pb.environment().putAll(proot.env())
        return pb.start()
    }

    /** Run a command inside Ubuntu (installing git and so on). */
    suspend fun runGuest(
        argv: List<String>,
        cwd: String = "/root",
        timeoutSec: Long = 900,
        extraEnv: Map<String, String> = emptyMap(),
        /** false for the Terminal screen: what you type there is yours, not the server's log. */
        log: Boolean = true,
        onLine: (String) -> Unit = {},
    ): Int = withContext(Dispatchers.IO) {
        val pb = ProcessBuilder(proot.build(argv, cwd, extraEnv)).redirectErrorStream(true)
        pb.environment().putAll(proot.env())
        val p = pb.start()
        guests.incrementAndGet()
        val rd = launch { runCatching { p.inputStream.bufferedReader().forEachLine { onLine(it); if (log) logLine(it) } } }
        val done = try { runInterruptible { p.waitFor(timeoutSec, TimeUnit.SECONDS) } } finally { guests.decrementAndGet(); if (p.isAlive) p.destroyForcibly() }
        if (!done) { rd.cancel(); return@withContext -1 }
        rd.join()
        p.exitValue()
    }

    /**
     * git, ripgrep and the like: without them the agent in Ubuntu is nearly useless. Compilers (gcc, g++, make,
     * about 250 MB) only when asked. Old uncompressed package lists go first, so the new ones are gzipped.
     */
    suspend fun installDevTools(compilers: Boolean = false, onLine: (String) -> Unit): Int {
        Storage.slimApt(paths)
        val pkgs = if (compilers) "build-essential" else "git ripgrep curl ca-certificates openssh-client unzip less nano python3" // i18n-ignore
        val script = "dpkg --configure -a; rm -rf /var/lib/apt/lists/* && apt-get update && apt-get install -y --no-install-recommends $pkgs; rc=\$?; apt-get clean; exit \$rc"
        return runGuest(listOf("/bin/bash", "-lc", script), onLine = onLine).also {
            Toolbox.forget()
            if (it == 0) { if (compilers) prefs.compilersUpdated = System.currentTimeMillis() else prefs.devToolsUpdated = System.currentTimeMillis() }
        }
    }

    /** Downloads what a kit needs; safe to run again after a cut-off download. */
    suspend fun installKit(k: Kits.Kit, onLine: (String) -> Unit): Int {
        Storage.slimApt(paths)
        Kits.install()
        return runGuest(listOf("/bin/bash", "-lc", "bash ${Kits.DIR}/${k.script}"), timeoutSec = 3600, onLine = onLine).also { Toolbox.forget() }
    }

    // ---------- llama-server (offline models) ----------
    // A sibling supervision next to supervise(): its own process, port, stop flag and
    // state, so nothing here can disturb the OpenCode server. The same patient rules
    // apply: no spawn on a busy port, a quiet startup grace with no deadline, and a
    // watchdog that only judges a server that already answered once.

    val llamaState = MutableStateFlow<LlamaState>(LlamaState.Stopped)

    @Volatile private var llamaProcess: Process? = null
    @Volatile private var llamaStopRequested = false
    @Volatile private var llamaWantedModel: String? = null
    private var llamaJob: Job? = null
    private val llamaScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val llamaHttp = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).build()

    /** 80% of the cores, at least 4, at most 8 (the value the Tahap 0 device test used). */
    fun llamaThreads(): Int = (Runtime.getRuntime().availableProcessors() * 4 / 5).coerceIn(4, 8)

    private fun llamaLog(s: String) = logLine("[llama] $s")

    /** llama-server answers /health with 503 while the model loads and 200 once it serves. */
    private fun llamaHealthy(callTimeoutSec: Long): Boolean = try {
        val c = llamaHttp.newBuilder().callTimeout(callTimeoutSec, TimeUnit.SECONDS).build()
        c.newCall(Request.Builder().url("http://127.0.0.1:$LLAMA_PORT/health").build()).execute().use { it.isSuccessful }
    } catch (e: Exception) { false }

    fun startLlama(modelId: String, guestModel: String, guestMmproj: String?) {
        val cur = llamaState.value
        if (llamaWantedModel == modelId && (cur is LlamaState.Starting || cur is LlamaState.Running)) return
        llamaJob?.cancel(); llamaJob = null
        llamaProcess?.destroy()
        llamaStopRequested = false
        llamaWantedModel = modelId
        llamaState.value = LlamaState.Starting(modelId)
        llamaJob = llamaScope.launch { superviseLlama(modelId, guestModel, guestMmproj) }
    }

    fun stopLlama() {
        llamaStopRequested = true
        llamaWantedModel = null
        llamaJob?.cancel(); llamaJob = null
        llamaProcess?.destroy()
        if (llamaState.value !is LlamaState.Stopped) llamaState.value = LlamaState.Stopped
    }

    private suspend fun superviseLlama(modelId: String, guestModel: String, guestMmproj: String?) = withContext(Dispatchers.IO) {
        // the same gate as the OpenCode supervisor: never race the runtime setup
        while (isActive && !llamaStopRequested && (installing || !paths.rootfsReady)) {
            if (state.value is RuntimeState.InstallFailed || (state.value is RuntimeState.NotInstalled && !installing)) {
                llamaState.value = LlamaState.Failed(SOffline.failRuntimeNotReady)
                return@withContext
            }
            delay(1000)
        }
        if (llamaStopRequested || !isActive) return@withContext

        // How ggml finds its CPU backend: automatic discovery first, then the explicit
        // armv8.2 variants. The way that already worked on this device (remembered) is
        // tried first, but the chain is always complete: a remembered way that starts
        // failing falls through to the others, it never narrows the chain to itself.
        // The 8.6/9.2 variants are never tried: phones in this class don't have those
        // instruction sets.
        val v2 = "$LLAMA_DIR/libggml-cpu-armv8.2_2.so"
        val v1 = "$LLAMA_DIR/libggml-cpu-armv8.2_1.so"
        val fullChain: List<Pair<String, Map<String, String>>> = listOf(
            "auto" to emptyMap(),
            v2 to mapOf("GGML_BACKEND_PATH" to v2),
            v1 to mapOf("GGML_BACKEND_PATH" to v1),
        )
        val remembered = prefs.llamaBackend
        val candidates: List<Pair<String, Map<String, String>>> =
            if (remembered.isBlank() || remembered == "auto") fullChain
            else fullChain.filter { it.first == remembered } + fullChain.filter { it.first != remembered }
        var failures = 0
        // one display name per backend way, shared by every line that mentions it
        fun backendName(label: String): String = if (label == "auto") "automatic discovery" else label
        // ONE atomic line per death, written only once the decision is known (the
        // OpenCode supervisor's shape): exit code, lifetime, whether it ever answered
        // a health check, the model and backend that died, and what happens next
        fun deathLine(code: Int, aliveSec: Long, wasHealthy: Boolean, backend: String, nextAction: String): String =
            "server exited (code $code) after ${aliveSec}s" +
                (if (wasHealthy) ", after it had answered a health check" else ", before it ever answered a health check") +
                ", model: $modelId, backend: $backend — $nextAction"
        while (isActive && !llamaStopRequested) {
            if (!awaitLlamaPortFree()) {
                if (llamaStopRequested) break
                failures++
                llamaLog("port $LLAMA_PORT stayed busy, retrying shortly")
                delay((1500L * failures).coerceAtMost(30_000))
                continue
            }
            var served = false
            // the last death of this round: recorded where the process dies, logged
            // once, where the decision is made (next backend / giving up / restart)
            var lastExitCode: Int? = null
            var lastAliveSec = 0L
            var lastHealthy = false
            var lastBackend = ""
            chain@ for ((index, cand) in candidates.withIndex()) {
                val (label, env) = cand
                if (llamaStopRequested || !isActive) break@chain
                llamaState.value = LlamaState.Starting(modelId)
                val argv = buildList {
                    add("$LLAMA_DIR/llama-server")
                    add("--host"); add("127.0.0.1"); add("--port"); add(LLAMA_PORT.toString())
                    add("-m"); add(guestModel)
                    add("-c"); add("4096")
                    // one slot only: the default 4 slots split this phone's little CPU,
                    // chat wrote at only ~2.2 tok/s on device against the bench's 4.5
                    add("--parallel"); add("1")
                    add("-t"); add(llamaThreads().toString())
                    if (guestMmproj != null) { add("--mmproj"); add(guestMmproj) }
                }
                val pb = ProcessBuilder(proot.build(argv, cwd = "/root", extraEnv = env)).redirectErrorStream(true)
                pb.environment().putAll(proot.env())
                val spawnedAt = System.currentTimeMillis()
                val p = try { pb.start() } catch (e: Exception) {
                    llamaLog("could not start proot: ${e.message}")
                    break@chain
                }
                llamaProcess = p
                llamaLog("server process started for $modelId (backend: ${backendName(label)}), waiting for it to answer…")
                val recent = java.util.Collections.synchronizedList(mutableListOf<String>())
                val reader = launch { runCatching { p.inputStream.bufferedReader().forEachLine { l -> recent.add(l); if (recent.size > 200) recent.removeAt(0); llamaLog(l) } } }
                var healthy = false
                var dog: Job? = null
                try {
                    while (isActive && !llamaStopRequested && p.isAlive && !healthy) {
                        healthy = llamaHealthy(2)
                        if (!healthy) delay(1000)
                    }
                    if (healthy) {
                        served = true
                        prefs.llamaBackend = label
                        llamaState.value = LlamaState.Running(modelId)
                        failures = 0
                        llamaLog("server is up: $modelId on port $LLAMA_PORT (took ${(System.currentTimeMillis() - spawnedAt) / 1000}s, backend: ${backendName(label)})")
                        dog = launch {
                            var bad = 0
                            while (isActive && !llamaStopRequested && p.isAlive) {
                                delay(WATCHDOG_INTERVAL_MS)
                                if (llamaHealthy(15)) bad = 0 else {
                                    bad++
                                    llamaLog("watchdog: health check failed ($bad/3)")
                                    if (bad >= 3) { llamaLog("watchdog: server stopped answering, restarting it"); p.destroy(); break }
                                }
                            }
                        }
                        runInterruptible { p.waitFor() }
                    }
                } finally {
                    dog?.cancel()
                    p.destroy()
                    if (p.isAlive) { runCatching { p.waitFor(3, TimeUnit.SECONDS) }; if (p.isAlive) p.destroyForcibly() }
                    if (llamaProcess == p) llamaProcess = null
                    // drain the reader to EOF before the buffer is inspected below: a
                    // process that dies fast can otherwise lose its last lines, and with
                    // them the "no backends are loaded" that moves the chain along
                    withTimeoutOrNull(2_000) { reader.join() }
                    reader.cancel()
                }
                if (llamaStopRequested || !isActive) break@chain
                // record the death now; its one atomic line is written where the
                // decision is made below (or by the outer restart), never in fragments
                lastExitCode = runCatching { p.exitValue() }.getOrDefault(-1)
                lastAliveSec = (System.currentTimeMillis() - spawnedAt) / 1000
                lastHealthy = healthy
                lastBackend = backendName(label)
                if (served) break@chain // it ran and ended: the outer loop restarts it whole and logs the death there
                val noBackend = synchronized(recent) { recent.any { it.contains("no backends are loaded") } }
                if (noBackend && index < candidates.lastIndex) {
                    llamaLog(deathLine(lastExitCode!!, lastAliveSec, lastHealthy, lastBackend, "trying next backend: ${backendName(candidates[index + 1].first)}"))
                    lastExitCode = null
                    continue@chain
                }
                if (noBackend) {
                    llamaLog(deathLine(lastExitCode!!, lastAliveSec, lastHealthy, lastBackend, "giving up"))
                    lastExitCode = null
                    llamaState.value = LlamaState.Failed(SOffline.failNoBackend)
                }
                break@chain
            }
            if (llamaStopRequested || !isActive) break
            if (llamaState.value is LlamaState.Failed) break
            failures++
            val restartIn = (1500L * failures).coerceAtMost(30_000)
            val death = lastExitCode
            if (death != null) {
                // a death that reached the outer loop (it served, or died for a
                // non-backend reason) gets its atomic line here, with the restart
                llamaLog(deathLine(death, lastAliveSec, lastHealthy, lastBackend, "restarting in ${restartIn / 1000}s (failure $failures)"))
                lastExitCode = null
            } else {
                llamaLog("restarting in ${restartIn / 1000}s")
            }
            llamaState.value = LlamaState.Starting(modelId)
            delay(restartIn)
        }
        if (llamaState.value !is LlamaState.Failed) llamaState.value = LlamaState.Stopped
    }

    /** The llama twin of awaitPortFree, watching the llama stop flag instead. */
    private suspend fun awaitLlamaPortFree(): Boolean {
        fun free(): Boolean = try {
            ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress("127.0.0.1", LLAMA_PORT)); close() }
            true
        } catch (e: Exception) { false }
        if (free()) return true
        llamaLog("port $LLAMA_PORT is still held by the previous server, waiting for it to free up")
        val deadline = System.currentTimeMillis() + PORT_FREE_WAIT_MS
        while (!llamaStopRequested && System.currentTimeMillis() < deadline) {
            delay(1000)
            if (free()) { llamaLog("port $LLAMA_PORT is free again"); return true }
        }
        return !llamaStopRequested && free()
    }

    // ---------- Deep bridge (DeepChat provider) ----------
    // A second sibling supervision, next to llama's: its own process, port, stop
    // flag and state, so nothing here can disturb the OpenCode server or the
    // offline-model server. Two deliberate differences from llama: the bridge is
    // NOT stopped when the app backgrounds or the selected provider changes
    // (the DeepChat session lives in the bridge's memory; killing it throws the
    // session away and forces a fresh bootstrap), and its health endpoint is
    // local liveness only, so the watchdog never kills a healthy bridge over
    // an upstream outage. Start is lazy (a model pick warms it up), the send
    // gate is the arbiter.

    val deepState = MutableStateFlow<DeepState>(DeepState.Stopped)

    @Volatile private var deepProcess: Process? = null
    @Volatile private var deepStopRequested = false
    /** Bumped on every start/stop transition: a superseded supervisor never touches the newer one's process. */
    @Volatile private var deepGeneration = 0
    private var deepJob: Job? = null
    private val deepScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val deepLock = Any()
    private val deepHttp = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).build()
    @Volatile private var nodePath = "/usr/bin/node"

    private fun deepLog(s: String) = logLine("[deep] $s")

    /**
     * Local liveness only: the bridge answers /health while its process lives,
     * with its service marker in the body (so a foreign process that happens to
     * hold the port is never adopted as the bridge). It says nothing about the
     * DeepChat session or the network, on purpose.
     */
    fun deepHealthy(callTimeoutSec: Long): Boolean = try {
        val c = deepHttp.newBuilder().callTimeout(callTimeoutSec, TimeUnit.SECONDS).build()
        c.newCall(Request.Builder().url("http://127.0.0.1:$DEEP_PORT/health").build()).execute().use {
            it.isSuccessful && (it.body?.string()?.contains("cl0de-deep-bridge") == true)
        }
    } catch (e: Exception) { false }

    fun startDeep() {
        synchronized(deepLock) {
            val cur = deepState.value
            if (deepJob?.isActive == true && (cur is DeepState.Starting || cur is DeepState.Running)) return
            deepStopRequested = false
            val gen = ++deepGeneration
            deepState.value = DeepState.Starting
            deepJob = deepScope.launch { superviseDeep(gen) }
        }
    }

    /** Stop and wait: the caller (reset, service teardown) needs the process really gone. */
    fun stopDeep() {
        val p: Process?
        synchronized(deepLock) {
            deepStopRequested = true
            deepGeneration++
            deepJob?.cancel()
            deepJob = null
            p = deepProcess
        }
        if (p != null) {
            p.destroy()
            if (p.isAlive) { runCatching { p.waitFor(3, TimeUnit.SECONDS) }; if (p.isAlive) p.destroyForcibly() }
            synchronized(deepLock) { if (deepProcess == p) deepProcess = null }
        }
        if (deepState.value !is DeepState.Stopped) deepState.value = DeepState.Stopped
    }

    private suspend fun superviseDeep(gen: Int) = withContext(Dispatchers.IO) {
        fun stale() = gen != deepGeneration || deepStopRequested
        // the same gate as the llama supervisor: never race the runtime setup
        while (isActive && !stale() && (installing || !paths.rootfsReady)) {
            if (state.value is RuntimeState.InstallFailed || (state.value is RuntimeState.NotInstalled && !installing)) {
                deepState.value = DeepState.Failed(SDeep.failRuntimeNotReady)
                return@withContext
            }
            delay(1000)
        }
        if (stale() || !isActive) return@withContext
        // The module and bridge bytes in the rootfs must match this build's
        // assets before anything spawns. This runs on every bridge start, not
        // only on a fresh rootfs (configureRootfs never runs again for an
        // existing install): an app update is how a new module version lands.
        if (!stageDeepFiles()) { deepState.value = DeepState.Failed(SDeep.failStaging); return@withContext }
        if (stale() || !isActive) return@withContext
        // No JavaScript runtime is guaranteed in the rootfs (the setup installs
        // none): provision Node.js here, on the start path, the same for fresh
        // and long-lived rootfs installs.
        if (!ensureNodeRuntime()) { deepState.value = DeepState.Failed(SDeep.failNoNode); return@withContext }
        var failures = 0
        while (isActive && !stale()) {
            if (!awaitDeepPortFree(gen)) {
                if (stale()) break
                failures++
                deepLog("port $DEEP_PORT stayed busy, retrying shortly")
                delay((1500L * failures).coerceAtMost(30_000))
                continue
            }
            deepState.value = DeepState.Starting
            // direct argv through proot, foreground, like llama-server: no shell
            // wrapper and no daemonizing, so the Process held here is the bridge
            val pb = ProcessBuilder(proot.build(listOf(nodePath, "$DEEP_DIR/deep-bridge.mjs"), cwd = "/root")).redirectErrorStream(true)
            pb.environment().putAll(proot.env())
            val spawnedAt = System.currentTimeMillis()
            val p = try { pb.start() } catch (e: Exception) {
                deepLog("could not start proot: ${e.message}")
                failures++
                delay((1500L * failures).coerceAtMost(30_000))
                continue
            }
            synchronized(deepLock) { deepProcess = p }
            deepLog("bridge process started, waiting for it to answer…")
            val reader = launch { runCatching { p.inputStream.bufferedReader().forEachLine { deepLog(it) } } }
            var healthy = false
            var dog: Job? = null
            try {
                // quiet startup grace, like llama: poll every second, a failure
                // here never counts and never restarts anything
                while (isActive && !stale() && p.isAlive && !healthy) {
                    healthy = deepHealthy(2)
                    if (!healthy) delay(1000)
                }
                if (healthy) {
                    deepState.value = DeepState.Running
                    failures = 0
                    deepLog("bridge is up on port $DEEP_PORT (took ${(System.currentTimeMillis() - spawnedAt) / 1000}s)")
                    // the watchdog only judges a bridge that already answered
                    // once, with the same patient rules as llama's
                    dog = launch {
                        var bad = 0
                        while (isActive && !stale() && p.isAlive) {
                            delay(WATCHDOG_INTERVAL_MS)
                            if (deepHealthy(15)) bad = 0 else {
                                bad++
                                deepLog("watchdog: health check failed ($bad/3)")
                                if (bad >= 3) { deepLog("watchdog: bridge stopped answering, restarting it"); p.destroy(); break }
                            }
                        }
                    }
                    runInterruptible { p.waitFor() }
                }
            } finally {
                dog?.cancel()
                p.destroy()
                if (p.isAlive) { runCatching { p.waitFor(3, TimeUnit.SECONDS) }; if (p.isAlive) p.destroyForcibly() }
                synchronized(deepLock) { if (deepProcess == p) deepProcess = null }
                // drain the reader before the death is logged below, so the
                // bridge's last lines are not lost
                withTimeoutOrNull(2_000) { reader.join() }
                reader.cancel()
            }
            if (stale() || !isActive) break
            failures++
            val code = runCatching { p.exitValue() }.getOrDefault(-1)
            val restartIn = (1500L * failures).coerceAtMost(30_000)
            // one atomic line per death, like llama's: exit code, lifetime,
            // whether it ever answered a health check, and what happens next
            deepLog(
                "bridge exited (code $code) after ${(System.currentTimeMillis() - spawnedAt) / 1000}s" +
                    (if (healthy) ", after it had answered a health check" else ", before it ever answered a health check") +
                    " — restarting in ${restartIn / 1000}s",
            )
            deepState.value = DeepState.Starting
            delay(restartIn)
        }
        if (deepState.value !is DeepState.Failed) deepState.value = DeepState.Stopped
    }

    /** The llama twin of awaitPortFree, watching the deep stop flag and generation instead. */
    private suspend fun awaitDeepPortFree(gen: Int): Boolean {
        fun free(): Boolean = try {
            ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress("127.0.0.1", DEEP_PORT)); close() }
            true
        } catch (e: Exception) { false }
        if (free()) return true
        deepLog("port $DEEP_PORT is still held by a previous process, waiting for it to free up")
        val deadline = System.currentTimeMillis() + PORT_FREE_WAIT_MS
        while (!deepStopRequested && gen == deepGeneration && System.currentTimeMillis() < deadline) {
            delay(1000)
            if (free()) { deepLog("port $DEEP_PORT is free again"); return true }
        }
        return !deepStopRequested && gen == deepGeneration && free()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * Copy the Deep module and the bridge from the APK assets into the rootfs,
     * byte-exact, host-side as the app (the cacert.pem pattern). The module's
     * sha256 is pinned: an asset that doesn't match the pin is refused, a
     * staged copy that differs from the asset is replaced (delete first, then
     * write, the TarExtractor way), and the staged copy is verified afterwards,
     * not just the asset. Only ever called while no bridge process is running.
     */
    private fun stageDeepFiles(): Boolean = runCatching {
        paths.host(DEEP_DIR).mkdirs()
        fun stage(asset: String, guest: String, pinnedSha: String?) {
            val bytes = app.assets.open(asset).use { it.readBytes() }
            val assetSha = sha256Hex(bytes)
            if (pinnedSha != null) check(assetSha == pinnedSha) { "bundled $asset does not match its pinned sha256" }
            val target = paths.host(guest)
            val stagedSha = if (target.isFile) sha256Hex(target.readBytes()) else null
            if (stagedSha != assetSha) {
                target.delete()
                target.writeBytes(bytes)
            }
            check(sha256Hex(target.readBytes()) == assetSha) { "staged $guest failed verification" }
        }
        stage("deepchat.mjs", "$DEEP_DIR/deepchat.mjs", DEEP_MODULE_SHA)
        stage("deep-bridge.mjs", "$DEEP_DIR/deep-bridge.mjs", null)
        true
    }.getOrElse { e -> deepLog("staging failed: ${e.message}"); false }

    // One lock for Node.js provisioning: concurrent bridge starts on a fresh
    // rootfs would race the same apt-get install (one loses the dpkg lock and
    // lands in a false Failed). nodePath is shared state for the same reason.
    private val nodeMutex = Mutex()

    /**
     * The rootfs setup installs no JavaScript runtime: check for node inside
     * the guest, and install the distro nodejs package when it is missing.
     * Idempotent (the check comes first), and on the bridges' start path, so
     * fresh and long-lived rootfs installs are provisioned alike.
     */
    private suspend fun ensureNodeRuntime(): Boolean = nodeMutex.withLock { ensureNodeRuntimeLocked() }

    private suspend fun ensureNodeRuntimeLocked(): Boolean {
        suspend fun findNode(): String? {
            val out = StringBuilder()
            val code = runCatching {
                runGuest(listOf("/bin/bash", "-lc", "command -v node"), timeoutSec = 120) { out.appendLine(it) }
            }.getOrDefault(-1)
            if (code != 0) return null
            return out.toString().lineSequence().map { it.trim() }.lastOrNull { it.startsWith("/") && it.endsWith("node") }
        }
        findNode()?.let { nodePath = it; return true }
        logLine("Node.js is not in the environment yet, installing it (one time)…")
        val code = runCatching {
            runGuest(listOf("/bin/bash", "-lc", "apt-get update && apt-get install -y --no-install-recommends nodejs"), timeoutSec = 1200)
        }.getOrDefault(-1)
        if (code != 0) { logLine("Node.js install failed (exit $code)"); return false }
        val found = findNode()
        if (found == null) { logLine("Node.js install finished but node is still not on the guest PATH"); return false }
        nodePath = found
        logLine("Node.js is ready: $found")
        return true
    }

    fun resetRuntime() {
        Vault.save()
        stopDeep()
        stopServer()
        paths.rootfs.deleteRecursively()
        paths.downloads.deleteRecursively()
        prefs.runtimeReady = false
        state.value = RuntimeState.NotInstalled
    }
}
