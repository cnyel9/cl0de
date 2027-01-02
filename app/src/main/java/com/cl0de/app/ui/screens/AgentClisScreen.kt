package com.cl0de.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cl0de.app.Graph
import com.cl0de.app.data.Kits
import com.cl0de.app.ui.Nav
import com.cl0de.app.ui.components.IconBtn
import com.cl0de.app.ui.components.OcTextField
import com.cl0de.app.ui.components.Pill
import com.cl0de.app.ui.components.SectionLabel
import com.cl0de.app.ui.components.Segmented
import com.cl0de.app.ui.components.SettingsGroup
import com.cl0de.app.ui.components.SettingsRow
import com.cl0de.app.ui.components.SmallButton
import com.cl0de.app.ui.components.Spinner
import com.cl0de.app.ui.components.TopBar
import com.cl0de.app.ui.components.Txt
import com.cl0de.app.ui.theme.Ic
import com.cl0de.app.ui.theme.Oc
import com.cl0de.app.ui.theme.screenBackdrop
import kotlinx.coroutines.launch
import java.io.File

/**
 * Other coding agents beside the built-in one, as a catalog: install the official CLI into the
 * phone's Ubuntu on your tap, sign in with your own account in the terminal, then open a session
 * there. Cl0de never bundles these binaries and never touches their tokens; the terminal is their
 * own interface. Sizes are the honest ranges from the vendors' installers and grow with updates,
 * so keep about twice the size free.
 */
private class AgentCli(
    val id: String,
    val title: String,
    val bin: String,
    val size: String,
    val plan: String,
    val warning: String,
    val installScript: String,
    val loginCommand: String,
    val openCommand: String,
)

private val AGENT_CLIS = listOf(
    AgentCli(
        "codex", "Codex", "codex",
        "About 160 MB download, 430 to 450 MB installed",
        "Needs a ChatGPT Plus, Pro, Team, Edu or Enterprise plan, or a paid API key. Sign-in uses a device code, which works well on a phone.",
        "Its Linux sandbox cannot run inside this phone's environment, so sessions open with the sandbox off and approvals on: every risky step asks you first, and the environment itself is not a security wall.",
        "curl -fsSL https://chatgpt.com/codex/install.sh | sh",
        "codex login --device-auth",
        "codex --sandbox danger-full-access --ask-for-approval on-request",
    ),
    AgentCli(
        "claude", "Claude Code", "claude",
        "About 350 to 400 MB installed, and it updates itself",
        "Needs a Claude Pro, Max, Team or Enterprise plan, or a Console API account. The free Claude plan does not include it. Sign-in opens a browser page and you paste the code back into the terminal.",
        "It asks for 4 GB of RAM; on a 4 GB phone close other apps and run one agent at a time. It can also download updates by itself in the background.",
        "curl -fsSL https://claude.ai/install.sh | bash",
        "claude auth login",
        "claude",
    ),
    AgentCli(
        "agy", "Antigravity", "agy",
        "About 250 to 360 MB installed, plus its cache",
        "Signs in with your Google account; the no-browser login prints a link and waits for a pasted code. Your quota is between you and Google, and Google may use interactions to improve the product unless you opt out in its settings.",
        "It normally keeps its sign-in in a system keyring, which this environment does not have, so staying signed in is not guaranteed yet.",
        "curl -fsSL https://antigravity.google/cli/install.sh | bash",
        "agy login --no-browser",
        "agy",
    ),
)

private fun agentInstalled(bin: String): Boolean =
    Graph.paths.host("/root/.local/bin/$bin").isFile || Graph.paths.host("/usr/local/bin/$bin").isFile

@Composable
fun AgentClisScreen(nav: Nav) {
    val c = Oc.c
    var busy by remember { mutableStateOf<String?>(null) }
    var log by remember { mutableStateOf(emptyList<String>()) }
    var note by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }

    Column(Modifier.fillMaxSize().screenBackdrop("AgentClis")) {
        TopBar("Other agents", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Txt(
                "Install an official agent CLI into this phone's Ubuntu, sign in with your own account in the terminal, and work there. One agent at a time on a small phone; they all share this environment, so treat it as one workspace, not separate sandboxes.",
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp), size = 14.sp, color = c.textDim, lineHeight = 20.sp,
            )
            if (Graph.devices.isRemote || !Graph.paths.localSupported) {
                Txt("These install in the local environment on this phone, which is not active right now.", Modifier.padding(24.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp)
                return@Column
            }
            AGENT_CLIS.forEach { a ->
                val have = remember(refresh, busy) { agentInstalled(a.bin) }
                SectionLabel(a.title)
                SettingsGroup {
                    SettingsRow(
                        if (have) "Installed" else "Not installed",
                        subtitle = a.size,
                        icon = if (have) Ic.Check else Ic.Download,
                    )
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Txt(a.plan, size = 14.sp, color = c.textDim, lineHeight = 20.sp)
                        Txt(a.warning, size = 14.sp, color = c.warn, lineHeight = 20.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (busy == a.id) Spinner(20.dp)
                            else SmallButton(if (have) "Update" else "Install", {
                                if (busy == null) {
                                    busy = a.id; log = emptyList(); note = null
                                    Graph.scope.launch {
                                        val code = runCatching {
                                            Graph.runtime.runGuest(listOf("/bin/bash", "-lc", a.installScript), timeoutSec = 1800) { line ->
                                                log = (log + line).takeLast(8)
                                            }
                                        }.getOrDefault(-1)
                                        note = if (code == 0 && agentInstalled(a.bin)) "${a.title} is installed. Sign in next."
                                        else "${a.title} did not install (exit $code). The last lines are above; check the connection and free space."
                                        busy = null; refresh++
                                    }
                                }
                            }, filled = !have)
                            if (have) {
                                SmallButton("Sign in", { openTerminalWith(nav, a.loginCommand) })
                                SmallButton("Open", { openTerminalWith(nav, a.openCommand) }, filled = true)
                            }
                        }
                    }
                }
            }
            if (log.isNotEmpty()) Column(Modifier.padding(horizontal = 24.dp, vertical = 10.dp)) {
                log.forEach { Txt(it, size = 12.sp, color = c.textDim, family = Oc.mono, maxLines = 1, raw = true) }
            }
            note?.let { Txt(it, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), size = 14.sp, color = c.textDim, lineHeight = 20.sp) }
            SectionLabel("DeepSeek")
            SettingsGroup {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt("DeepSeek Harness is not installed here on purpose: it needs Node 22 or newer, takes about 0.74 to 1.3 GB, works with an API key rather than a subscription, and its own makers warn it is a developer preview that has not had a security audit. On this phone that is a heavy, risky install.", size = 14.sp, color = c.textDim, lineHeight = 20.sp)
                    Txt("DeepSeek models themselves work fine here: pick one in the model menu through the providers you already have.", size = 14.sp, color = c.textDim, lineHeight = 20.sp)
                }
            }
        }
    }
}

/**
 * Build an Android app on the phone with the kit that is already in the app: plain Java against
 * Google's Android API, or a web page wrapped into an APK, signed and installable from here.
 * The limits are stated on the page, not discovered after a failed build.
 */
@Composable
fun AndroidBuildScreen(nav: Nav) {
    val c = Oc.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val kit = Kits.all.first { it.id == "android" }
    var refresh by remember { mutableStateOf(0) }
    val ready = remember(refresh) { Kits.ready(kit) }
    var busy by remember { mutableStateOf<String?>(null) }
    var log by remember { mutableStateOf(emptyList<String>()) }
    var note by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf("java") }
    var project by remember { mutableStateOf("/root/work/my-app") }
    var webFolder by remember { mutableStateOf("/root/work/my-web") }
    var appName by remember { mutableStateOf("My App") }
    var pkg by remember { mutableStateOf("com.me.myapp") }
    var apkGuest by remember { mutableStateOf<String?>(null) }

    fun runLines(name: String, block: suspend ((String) -> Unit) -> Int, done: (Int) -> String) {
        if (busy != null) return
        busy = name; log = emptyList(); note = null
        Graph.scope.launch {
            val code = runCatching { block { line -> log = (log + line).takeLast(10) } }.getOrDefault(-1)
            note = done(code)
            busy = null; refresh++
        }
    }

    Column(Modifier.fillMaxSize().screenBackdrop("AndroidBuild")) {
        TopBar("Build Android apps", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Txt(
                "Build a small Android app right on this phone, without Gradle: plain Java (Java 8) against the Android API, or a web page wrapped into an app. No Kotlin, Compose, AndroidX, libraries from Maven or AAB bundles here; a project that needs those belongs on a computer or GitHub Actions.",
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp), size = 14.sp, color = c.textDim, lineHeight = 20.sp,
            )
            if (Graph.devices.isRemote || !Graph.paths.localSupported) {
                Txt("Building happens in the local environment on this phone, which is not active right now.", Modifier.padding(24.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp)
                return@Column
            }
            SectionLabel("Build kit")
            SettingsGroup {
                SettingsRow(
                    if (ready) "Kit installed" else "Kit not installed",
                    subtitle = "Java 17, aapt2, zipalign, apksigner, R8 and the Android 34 API, about 400 MB once",
                    icon = if (ready) Ic.Check else Ic.Download,
                    trailing = {
                        if (busy == "kit") Spinner(20.dp)
                        else SmallButton(if (ready) "Update" else "Install kit", {
                            runLines("kit", { onLine -> Graph.runtime.installKit(kit, onLine) }) { code ->
                                if (code == 0) "The build kit is ready." else "The kit did not install (exit $code). Check the connection and free space."
                            }
                        }, filled = !ready)
                    },
                )
            }
            SectionLabel("Project")
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Segmented(listOf("java" to "Java project", "web" to "Web wrapper"), mode, { mode = it })
                if (mode == "web") {
                    Txt("Folder with index.html", size = 13.sp, color = c.textDim)
                    OcTextField(webFolder, { webFolder = it }, placeholder = "/root/work/my-web", mono = true)
                    Txt("App name", size = 13.sp, color = c.textDim)
                    OcTextField(appName, { appName = it }, placeholder = "My App")
                    Txt("Package", size = 13.sp, color = c.textDim)
                    OcTextField(pkg, { pkg = it }, placeholder = "com.me.myapp", mono = true)
                }
                Txt(if (mode == "web") "Project folder to create" else "Project folder (AndroidManifest.xml and src/)", size = 13.sp, color = c.textDim)
                OcTextField(project, { project = it }, placeholder = "/root/work/my-app", mono = true)
                Pill(if (busy == "build") "Building…" else "Build APK", {
                    val proj = project.trim().trimEnd('/')
                    val out = "$proj/app.apk"
                    apkGuest = null
                    runLines("build", { onLine ->
                        Kits.install()
                        var code = 0
                        if (mode == "web") {
                            code = Graph.runtime.runGuest(
                                listOf("/bin/bash", Kits.DIR + "/android-web.sh", webFolder.trim(), proj, appName.trim(), pkg.trim()),
                                timeoutSec = 600, onLine = onLine,
                            )
                        }
                        if (code == 0) code = Graph.runtime.runGuest(
                            listOf("/bin/bash", Kits.DIR + "/android-build.sh", proj, out),
                            timeoutSec = 1800, onLine = onLine,
                        )
                        code
                    }) { code ->
                        if (code == 0 && Graph.paths.host(out).isFile) {
                            apkGuest = out
                            "Built: $out"
                        } else "The build failed (exit $code). The last lines above say where; the agent can fix the project in a chat."
                    }
                }, enabled = busy == null && ready && project.isNotBlank(), modifier = Modifier.fillMaxWidth())
                if (!ready) Txt("Install the kit first, then build.", size = 13.sp, color = c.textDim)
                apkGuest?.let { guest ->
                    val f: File = Graph.paths.host(guest)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Txt("${f.name}, ${f.length() / 1024} KB", Modifier.weight(1f), size = 14.sp, color = c.textDim, raw = true)
                        Spacer(Modifier.width(8.dp))
                        SmallButton("Install APK", {
                            runCatching {
                                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                                val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
                                    .setDataAndType(uri, "application/vnd.android.package-archive")
                                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                ctx.startActivity(i)
                            }.onFailure { note = "Android would not open the installer for this APK." }
                        }, filled = true)
                    }
                    Txt("Apps are signed with one key kept in the kit folder. Back that key up: without it, a later build cannot update an installed app.", size = 13.sp, color = c.textDim, lineHeight = 19.sp)
                }
                if (log.isNotEmpty()) Column {
                    log.forEach { Txt(it, size = 12.sp, color = c.textDim, family = Oc.mono, maxLines = 1, raw = true) }
                }
                note?.let { Txt(it, size = 14.sp, color = c.textDim, lineHeight = 20.sp) }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
