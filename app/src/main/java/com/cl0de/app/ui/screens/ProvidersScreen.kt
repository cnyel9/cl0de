package com.cl0de.app.ui.screens

import com.cl0de.app.ui.openIn
import androidx.compose.animation.core.tween
import com.cl0de.app.ui.theme.Mo

import com.cl0de.app.ui.theme.screenBackdrop
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cl0de.app.Graph
import com.cl0de.app.api.AllProvider
import com.cl0de.app.api.AuthMethod
import com.cl0de.app.api.str
import com.cl0de.app.ui.Nav
import com.cl0de.app.ui.components.Chip
import com.cl0de.app.ui.components.IconBtn
import com.cl0de.app.ui.components.OcDialog
import com.cl0de.app.ui.components.OcSheet
import com.cl0de.app.ui.components.OcTextField
import com.cl0de.app.ui.components.Pill
import com.cl0de.app.ui.components.SectionLabel
import com.cl0de.app.ui.components.SettingsGroup
import com.cl0de.app.ui.components.SettingsRow
import com.cl0de.app.ui.components.SmallButton
import com.cl0de.app.ui.components.Spinner
import com.cl0de.app.ui.components.TopBar
import com.cl0de.app.ui.components.Txt
import com.cl0de.app.ui.theme.Ic
import com.cl0de.app.ui.theme.Oc
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.launch

private val popular = listOf("opencode-go", "opencode", "anthropic", "openai", "github-copilot", "google", "openrouter", "xai", "deepseek", "groq", "mistral", "nvidia", "zai", "moonshotai")

@Composable
fun ProvidersScreen(nav: Nav) {
    val c = Oc.c
    val scope = rememberCoroutineScope()
    val connected by Graph.catalog.providers.collectAsState()
    var all by remember { mutableStateOf<List<AllProvider>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var connect by remember { mutableStateOf<AllProvider?>(null) }
    var disconnect by remember { mutableStateOf<String?>(null) }
    // "custom" for your own server, "pollinations" for its key
    var custom by remember { mutableStateOf<String?>(null) }
    var addTo by remember { mutableStateOf<Pair<String, String>?>(null) }
    // switched off here before: the server no longer lists them
    var off by remember { mutableStateOf<List<AllProvider>>(emptyList()) }
    var mine by remember { mutableStateOf(emptySet<String>()) }

    // the saved keys open only after the phone's own lock (fingerprint, face or PIN)
    var keys by remember { mutableStateOf<List<com.cl0de.app.data.KeyHistory.Saved>?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun showKeys() = scope.launch {
        keys = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // the keys OpenCode holds now join the history the first time, so a key set before this version is there too
            runCatching {
                val auth = com.cl0de.app.api.OcJson.parseToJsonElement(Graph.paths.host("/root/.local/share/opencode/auth.json").readText()) as kotlinx.serialization.json.JsonObject
                auth.forEach { (id, v) -> (v as? kotlinx.serialization.json.JsonObject)?.takeIf { it.str("type") == "api" }?.str("key")?.let { com.cl0de.app.data.KeyHistory.remember(id, it) } }
            }
            com.cl0de.app.data.KeyHistory.all()
        }
    }
    val lockLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) showKeys()
    }
    fun unlock() {
        val km = ctx.getSystemService(android.app.KeyguardManager::class.java)
        @Suppress("DEPRECATION") val i = km?.takeIf { it.isDeviceSecure }?.createConfirmDeviceCredentialIntent(
            com.cl0de.app.data.I18n.t("Your saved keys"), com.cl0de.app.data.I18n.t("Unlock to see the API keys you entered"),
        )
        if (i != null) lockLauncher.launch(i)
        else Graph.chats.toasts.tryEmit(com.cl0de.app.data.I18n.t("Set a screen lock on the phone first: the keys open only behind it"))
    }
    keys?.let { list ->
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        OcDialog("Your saved keys", { keys = null }, "Done", { keys = null }, dismissText = "Close") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (list.isEmpty()) Txt("No keys yet. Each key you enter from now on is kept here.", size = 15.sp, color = c.textDim, lineHeight = 21.sp)
                list.forEach { k ->
                    var open by remember { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Txt(Graph.catalog.providerName(k.provider), size = 15.sp, raw = true)
                            Txt(if (open) k.key else com.cl0de.app.data.KeyHistory.masked(k.key), size = 13.sp, color = c.textDim, family = Oc.mono, raw = true)
                        }
                        IconBtn(Ic.Eye, { open = !open }, size = 36.dp, iconSize = 17.dp, tint = c.textDim)
                        IconBtn(Ic.Copy, {
                            clip.setText(androidx.compose.ui.text.AnnotatedString(k.key))
                            Graph.chats.toasts.tryEmit(com.cl0de.app.data.I18n.t("Copied"))
                        }, size = 36.dp, iconSize = 17.dp, tint = c.textDim)
                    }
                }
            }
        }
    }

    // a server still starting refuses the first tries: an empty list here read as "no providers at all" (#43)
    suspend fun load() {
        while (true) {
            runCatching { Graph.api.allProviders().all }.onSuccess { l ->
                all = l
                val names = mapOf("opencode" to "OpenCode Zen", "opencode-go" to "OpenCode Go", "anthropic" to "Anthropic", "openai" to "OpenAI", "github-copilot" to "GitHub Copilot", "google" to "Google", "openrouter" to "OpenRouter", "xai" to "xAI", "deepseek" to "DeepSeek", "groq" to "Groq", "mistral" to "Mistral", "nvidia" to "Nvidia") // i18n-ignore
                off = com.cl0de.app.data.CustomProviders.off().filter { (id, _) -> l.none { it.id == id } }.map { (id, name) -> AllProvider(id, name ?: names[id] ?: id) }
                mine = runCatching { Graph.api.config() }.getOrNull().let { cfg -> off.map { it.id }.filter { com.cl0de.app.data.CustomProviders.isCustom(it, cfg) }.toSet() }
                loading = false; return
            }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            kotlinx.coroutines.delay(2_000)
        }
    }
    LaunchedEffect(Unit) { load() }

    // one that needs no new key comes back as it was: your own server, the free OpenCode and Copilot models
    fun bringBack(p: AllProvider) = Graph.scope.launch {
        runCatching { com.cl0de.app.data.CustomProviders.enable(p.id); Graph.api.disposeAll(); Graph.catalog.refresh() }
            .onSuccess { Graph.chats.toasts.tryEmit("${p.name} connected") }.onFailure { Graph.chats.toasts.tryEmit(it.message ?: "Couldn't save") }
        load()
    }

    val shown = connected
    val connectedIds = connected.map { it.id }.toSet()
    val available = (all + off).filter { it.id !in connectedIds && (query.isBlank() || it.name.contains(query, true) || it.id.contains(query, true)) }
        .sortedWith(compareBy({ popular.indexOf(it.id).let { i -> if (i < 0) 999 else i } }, { it.name.lowercase() }))

    Column(Modifier.fillMaxSize().screenBackdrop("ProvidersScreen1")) {
        TopBar("Providers", left = { IconBtn(Ic.Back, { nav.pop() }) })
        LazyColumn(Modifier.weight(1f).navigationBarsPadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
            item {
                Box(Modifier.padding(top = 4.dp)) {
                    SettingsGroup {
                        SettingsRow("Free models", subtitle = "Copilot and OpenCode's free ones", icon = Ic.Sparkle, chevron = true, onClick = { nav.push(com.cl0de.app.ui.Route.Login) })
                        SettingsRow("Custom provider", subtitle = "Any OpenAI or Anthropic compatible API, Ollama, your own server", icon = Ic.Server, chevron = true, onClick = { custom = "custom" })
                        SettingsRow("Pollinations key", subtitle = "Pollinations works again with a key", icon = Ic.Key, chevron = true, onClick = { custom = "pollinations" })
                        if (!Graph.devices.isRemote) SettingsRow("Your saved keys", subtitle = "Every key you entered, shown after the phone's lock", icon = Ic.Key, chevron = true, onClick = { unlock() })
                    }
                }
            }
            item { SectionLabel("Connected") }
            item {
                if (shown.isEmpty()) Txt("Nothing connected yet", Modifier.padding(horizontal = 20.dp), size = 16.sp, color = c.textDim)
                else SettingsGroup {
                    shown.forEach { p ->
                        SettingsRow(p.name.ifBlank { p.id }, subtitle = "${p.models.size} models", leading = { com.cl0de.app.ui.components.Monogram(p.id, p.name.ifBlank { p.id }) }, onClick = { addTo = p.id to p.name.ifBlank { p.id } }, trailing = {
                            if (p.id == "opencode-go") Chip("Go", color = c.bg, bg = c.text)
                            // a quiet text button: the red is saved for the confirmation
                            Txt("Disconnect", Modifier.clip(Oc.pill).clickable { disconnect = p.id }.padding(horizontal = 10.dp, vertical = 12.dp), size = 14.sp, color = c.textDim)
                        })
                    }
                }
            }
            item {
                SectionLabel("Add provider")
                Box(Modifier.padding(horizontal = 16.dp)) { OcTextField(query, { query = it }, placeholder = "Search providers") }
                Spacer(Modifier.height(12.dp))
            }
            if (loading) item(key = "loading") { com.cl0de.app.ui.components.Skeleton(Modifier.animateItem(fadeInSpec = tween(Mo.SMALL, easing = Mo.Out), placementSpec = null, fadeOutSpec = tween(Mo.TAP, easing = Mo.Out)).padding(horizontal = 20.dp, vertical = 8.dp), lines = 5, height = 44.dp) }
            item {
                SettingsGroup {
                    available.take(60).forEach { p ->
                        SettingsRow(p.name.ifBlank { p.id }, subtitle = p.id, leading = { com.cl0de.app.ui.components.Monogram(p.id, p.name.ifBlank { p.id }) }, chevron = true, onClick = {
                            if (off.any { it.id == p.id } && (p.id == "opencode" || p.id == com.cl0de.app.data.FreeModels.COPILOT_ID || p.id in mine)) bringBack(p)
                            // one console key opens both, and the guided sign-in saves it for both (#47)
                            else if ((p.id == "opencode" || p.id == "opencode-go") && !Graph.devices.isRemote) nav.push(com.cl0de.app.ui.Route.ConsoleLogin("")) else connect = p
                        })
                    }
                }
            }
        }
    }

    custom?.let { k -> CustomProviderSheet(k == "pollinations") { custom = null; scope.launch { load() } } }
    // a tap on a connected provider: its address and key changed in place, models added by their id
    addTo?.let { (id, name) ->
        var ids by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var key by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        LaunchedEffect(id) { runCatching { com.cl0de.app.data.CustomProviders.baseUrl(id) }.getOrNull()?.let { url = it } }
        val oauth = id == com.cl0de.app.data.FreeModels.COPILOT_ID || id == com.cl0de.app.data.FreeModels.POLLINATIONS_ID
        OcDialog(name, { addTo = null }, if (saving) "Saving…" else "Save", if (ids.isBlank() && key.isBlank() && url.isBlank() || saving) null else ({
            saving = true
            scope.launch {
                val list = ids.split(',', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                runCatching {
                    com.cl0de.app.data.CustomProviders.edit(id, url, key)
                    if (list.isNotEmpty()) com.cl0de.app.data.CustomProviders.addModels(id, list)
                    else { runCatching { Graph.api.disposeAll() }; runCatching { Graph.catalog.refresh() } }
                }
                    .onSuccess { Graph.chats.toasts.tryEmit(if (list.isNotEmpty()) com.cl0de.app.data.I18n.t("Added to the model menu") + ": " + list.joinToString(", ") else com.cl0de.app.data.I18n.t("Saved")); addTo = null; load() }
                    .onFailure { Graph.chats.toasts.tryEmit(it.message ?: "Couldn't save") }
                saving = false
            }
        }), dismissText = "Cancel") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!oauth) {
                    Txt("Address (base URL). Empty uses the provider's own.", size = 15.sp, color = c.textDim, lineHeight = 21.sp)
                    OcTextField(url, { url = it }, placeholder = "https://…/v1", mono = true)
                    Txt("New API key. Empty keeps the current one.", size = 15.sp, color = c.textDim, lineHeight = 21.sp)
                    OcTextField(key, { key = it }, placeholder = "Paste key", password = true, mono = true)
                }
                Txt("Add models by their ID, as the provider names them. Separate several with commas.", size = 15.sp, color = c.textDim, lineHeight = 21.sp)
                OcTextField(ids, { ids = it }, placeholder = "e.g. gpt-4.1-mini", mono = true)
            }
        }
    }
    connect?.let { p ->
        ConnectSheet(p, onDone = { connect = null; scope.launch { load() } })
    }
    disconnect?.let { id ->
        val name = connected.firstOrNull { it.id == id }?.name?.ifBlank { null } ?: id
        OcDialog("Disconnect $name?", { disconnect = null }, "Disconnect", {
            disconnect = null
            // the app's scope: leaving the screen mustn't stop it halfway
            Graph.scope.launch {
                runCatching { Graph.catalog.disconnect(id) }
                    .onFailure { Graph.chats.toasts.tryEmit(com.cl0de.app.data.I18n.t("Couldn't disconnect") + " $name: " + (it.message ?: "")) }
                runCatching { load() }
            }
        }, danger = true) { Txt("Its key or sign-in is removed from the phone, and its models leave the model list. Chats stay.", size = 16.sp, color = Oc.c.textDim) }
    }
}

@Composable
private fun ConnectSheet(p: AllProvider, onDone: () -> Unit) {
    val c = Oc.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var methods by remember { mutableStateOf<List<AuthMethod>?>(null) }
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var oauthIndex by remember { mutableStateOf<Int?>(null) }
    var oauthHint by remember { mutableStateOf<String?>(null) }
    var oauthMode by remember { mutableStateOf("code") }
    var code by remember { mutableStateOf("") }

    LaunchedEffect(p.id) {
        methods = runCatching { Graph.api.providerAuthMethods()[p.id] }.getOrNull().orEmpty().ifEmpty { listOf(AuthMethod("api", "API key")) }
    }

    fun finish() { scope.launch { runCatching { com.cl0de.app.data.CustomProviders.enable(p.id) }; runCatching { Graph.api.disposeAll() }; Graph.catalog.refresh(); Graph.chats.toasts.tryEmit("${p.name} connected"); onDone() } }

    OcSheet(onDone, p.name.ifBlank { p.id }, skipHalf = false) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (methods == null) Box(Modifier.fillMaxWidth().padding(24.dp)) { Spinner(26.dp) }
            methods?.forEachIndexed { i, m ->
                if (m.type == "api") {
                    Txt(m.label.ifBlank { "API key" }, size = 16.sp, color = c.textDim)
                    OcTextField(key, { key = it }, placeholder = "Paste key", password = true, mono = true)
                    if (p.id == "opencode-go" || p.id == "opencode") {
                        Txt("Get a key at opencode.ai/console (Go and Zen use the same console).", size = 14.sp, color = c.textDim)
                        SmallButton("Open console", { ctx.openIn(Intent(Intent.ACTION_VIEW, Uri.parse("https://opencode.ai/console")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
                    }
                    Pill(if (busy) "Connecting…" else "Connect", {
                        busy = true; error = null
                        scope.launch {
                            runCatching { Graph.api.setApiKey(p.id, key.trim()) }.onSuccess { finish() }.onFailure { error = it.message }
                            busy = false
                        }
                    }, enabled = key.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth())
                } else {
                    Pill(m.label.ifBlank { "Sign in" }, {
                        busy = true; error = null
                        scope.launch {
                            runCatching { Graph.api.oauthAuthorize(p.id, i) }.onSuccess { r ->
                                oauthIndex = i
                                oauthMode = r.str("method") ?: "code"
                                oauthHint = r.str("instructions")
                                r.str("url")?.let { u -> ctx.openIn(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                if (oauthMode == "auto") {
                                    runCatching { Graph.api.oauthCallback(p.id, i, null) }.onSuccess { finish() }.onFailure { error = it.message }
                                }
                            }.onFailure { error = it.message }
                            busy = false
                        }
                    }, filled = false, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                }
            }
            oauthHint?.let { Txt(it, size = 15.sp, color = c.textDim) }
            if (oauthIndex != null && oauthMode == "code") {
                OcTextField(code, { code = it }, placeholder = "Paste the code from the browser", mono = true)
                Pill("Complete sign-in", {
                    busy = true
                    scope.launch {
                        runCatching { Graph.api.oauthCallback(p.id, oauthIndex!!, code.trim()) }.onSuccess { finish() }.onFailure { error = it.message }
                        busy = false
                    }
                }, enabled = code.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth())
            }
            error?.let { Txt(it, size = 15.sp, color = c.danger) }
        }
    }
}
