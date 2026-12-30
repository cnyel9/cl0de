package com.cl0de.app.ui.screens

import com.cl0de.app.ui.theme.screenBackdrop
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cl0de.app.Graph
import com.cl0de.app.api.NamedItem
import com.cl0de.app.api.str
import com.cl0de.app.ui.Nav
import com.cl0de.app.ui.components.ChoiceRow
import com.cl0de.app.ui.components.Chip
import com.cl0de.app.ui.components.IconBtn
import com.cl0de.app.ui.components.ModelSheet
import com.cl0de.app.ui.components.OcSheet
import com.cl0de.app.ui.components.Segmented
import com.cl0de.app.ui.components.SectionLabel
import com.cl0de.app.ui.components.SettingsGroup
import com.cl0de.app.ui.components.SettingsRow
import com.cl0de.app.ui.components.TopBar
import com.cl0de.app.ui.components.Txt
import com.cl0de.app.ui.theme.Ic
import com.cl0de.app.ui.theme.Oc
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
fun ModelsScreen(nav: Nav) {
    val c = Oc.c
    val scope = rememberCoroutineScope()
    val providers by Graph.catalog.providers.collectAsState()
    var cfg by remember { mutableStateOf(JsonObject(emptyMap())) }
    var pickMain by remember { mutableStateOf(false) }
    var pickSmall by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { cfg = runCatching { Graph.api.config() }.getOrDefault(cfg) }
    Column(Modifier.fillMaxSize().screenBackdrop("ModelsAndAgents1")) {
        TopBar("Models", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            SettingsGroup {
                SettingsRow("Model for new messages", subtitle = Graph.catalog.selectedLabel(), icon = Ic.Cpu, chevron = true, onClick = { pickMain = true })
                SettingsRow("Small model", subtitle = cfg.str("small_model") ?: "Auto (titles & summaries)", icon = Ic.Sparkle, chevron = true, onClick = { pickSmall = true })
            }
            SectionLabel("In chats")
            SettingsGroup {
                val prefs = Graph.prefs
                SettingsRow("Model per chat", subtitle = "Each chat keeps the model you picked in it", icon = Ic.Chat, trailing = { com.cl0de.app.ui.components.OcSwitch(prefs.modelPerChat) { prefs.modelPerChat = it } })
                SettingsRow("Continue after a cut-off", subtitle = "When the provider drops a reply midway, the agent carries on by itself", icon = Ic.Refresh, trailing = { com.cl0de.app.ui.components.OcSwitch(prefs.autoContinue) { prefs.autoContinue = it } })
            }
            SectionLabel("Available")
            SettingsGroup {
                providers.forEach { p -> SettingsRow(p.name.ifBlank { p.id }, subtitle = "${p.models.size} models", icon = Ic.Server) }
            }
        }
    }
    if (pickMain) ModelSheet { pickMain = false }
    if (pickSmall) OcSheet({ pickSmall = false }, "Small model", skipHalf = false) {
        LazyColumn(Modifier.padding(bottom = 24.dp)) {
            item { ChoiceRow("Auto", cfg.str("small_model") == null, { pickSmall = false }, subtitle = "Let OpenCode choose") }
            providers.forEach { p ->
                items(p.models.values.toList(), key = { p.id + it.id }) { m ->
                    val ref = p.id + "/" + m.id
                    ChoiceRow(m.name.ifBlank { m.id }, cfg.str("small_model") == ref, {
                        pickSmall = false
                        scope.launch { cfg = runCatching { Graph.api.patchConfig(buildJsonObject { put("small_model", ref) }) }.getOrDefault(cfg) }
                    }, subtitle = p.name)
                }
            }
        }
    }
}

@Composable
fun PermissionsScreen(nav: Nav) {
    val c = Oc.c
    val scope = rememberCoroutineScope()
    var cfg by remember { mutableStateOf(JsonObject(emptyMap())) }
    LaunchedEffect(Unit) { cfg = runCatching { Graph.api.config() }.getOrDefault(cfg) }
    val perm = cfg["permission"]
    fun valueOf(k: String): String = when (perm) {
        is JsonPrimitive -> perm.content
        is JsonObject -> (perm[k] as? JsonPrimitive)?.content ?: "default"
        else -> "default"
    }
    fun set(k: String, v: String) = scope.launch {
        cfg = runCatching { Graph.api.patchConfig(buildJsonObject { put("permission", buildJsonObject { put(k, v) }) }) }.getOrDefault(cfg)
    }
    val opts = listOf("allow" to "Allow", "ask" to "Ask", "deny" to "Deny")
    Column(Modifier.fillMaxSize().screenBackdrop("ModelsAndAgents2")) {
        TopBar("Permissions", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            SectionLabel("New sessions")
            Column(Modifier.padding(horizontal = 16.dp)) {
                Segmented(listOf("ask" to "Ask", "edits" to "Auto-edit", "auto" to "Auto"), Graph.prefs.permissionMode, { Graph.prefs.permissionMode = it })
                Txt(
                    "Applied to every session you start. Auto-edit lets the agent change files but asks before shell commands and web access.",
                    size = 14.sp, color = c.textDim, modifier = Modifier.padding(top = 10.dp), lineHeight = 20.sp,
                )
            }
            Spacer(Modifier.height(12.dp))
            SettingsGroup {
                var auto by remember { mutableStateOf(Graph.prefs.questionAuto) }
                SettingsRow("Answer questions by itself", subtitle = "When a question waits 10 minutes with no answer, the agent picks the best option and goes on", icon = Ic.Clock, trailing = {
                    com.cl0de.app.ui.components.OcSwitch(auto) { auto = it; Graph.prefs.questionAuto = it }
                })
            }
            SectionLabel("Global rules (opencode.json)")
            listOf("edit" to "File edits", "bash" to "Shell commands", "webfetch" to "Web fetch", "external_directory" to "Outside the project").forEach { (k, label) ->
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Txt(label, size = 17.sp, modifier = Modifier.padding(bottom = 8.dp, start = 4.dp))
                    Segmented(opts, valueOf(k), { set(k, it) })
                }
            }
        }
    }
}

@Composable
fun AgentsScreen(nav: Nav) {
    val c = Oc.c
    val scope = rememberCoroutineScope()
    val agents by Graph.catalog.agents.collectAsState()
    LaunchedEffect(Unit) { Graph.catalog.refresh() }
    // the agent being edited ("" = a new one)
    var editing by remember { mutableStateOf<String?>(null) }
    var profiles by remember { mutableStateOf(com.cl0de.app.data.Profiles.all()) }
    var naming by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().screenBackdrop("ModelsAndAgents3")) {
        TopBar("Agents", left = { IconBtn(Ic.Back, { nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            SettingsGroup {
                agents.forEach { a ->
                    SettingsRow(
                        a.name.replaceFirstChar { it.uppercase() }, subtitle = a.description, icon = Ic.Bot,
                        trailing = {
                            if (Graph.prefs.agent == a.name) Chip("Active", color = c.link)
                            Txt("Edit", Modifier.clip(Oc.pill).clickable { editing = a.name }.padding(horizontal = 10.dp, vertical = 12.dp), size = 14.sp, color = c.textDim)
                        },
                        onClick = {
                            Graph.prefs.agent = a.name
                            scope.launch { runCatching { Graph.api.patchConfig(buildJsonObject { put("default_agent", a.name) }) } }
                        },
                    )
                }
                SettingsRow("New agent", subtitle = "Its own model, instructions and permissions", icon = Ic.Plus, onClick = { editing = "" })
            }
            com.cl0de.app.ui.components.SectionLabel("Profiles")
            Txt("A model, an agent and a permission mode under one name, switched in one tap from the model menu.", size = 14.sp, color = c.textDim, modifier = Modifier.padding(horizontal = 20.dp), lineHeight = 20.sp)
            Spacer(Modifier.height(8.dp))
            SettingsGroup {
                profiles.forEach { pr ->
                    SettingsRow(
                        pr.name, subtitle = listOf(Graph.catalog.model(pr.provider, pr.model)?.name ?: pr.model, pr.agent, pr.perm).filter { it.isNotBlank() }.joinToString(", "), icon = Ic.Menu,
                        trailing = { Txt("Delete", Modifier.clip(Oc.pill).clickable { com.cl0de.app.data.Profiles.remove(pr.name); profiles = com.cl0de.app.data.Profiles.all() }.padding(horizontal = 10.dp, vertical = 12.dp), size = 14.sp, color = c.textDim) },
                        onClick = { com.cl0de.app.data.Profiles.apply(pr); Graph.chats.toasts.tryEmit("Profile ${pr.name} is on") },
                    )
                }
                SettingsRow("Save the current setup", subtitle = "The model, agent and permission mode you use now", icon = Ic.Plus, onClick = { naming = true })
            }
        }
    }
    editing?.let { n -> AgentEditSheet(n.ifBlank { null }) { editing = null; scope.launch { Graph.catalog.refresh() } } }
    if (naming) {
        var t by remember { mutableStateOf("") }
        com.cl0de.app.ui.components.OcDialog("Name the profile", { naming = false }, "Save", {
            if (t.isNotBlank()) { com.cl0de.app.data.Profiles.saveCurrent(t); profiles = com.cl0de.app.data.Profiles.all() }
            naming = false
        }) { com.cl0de.app.ui.components.OcTextField(t, { t = it }, placeholder = "Code, Quick, Offline…") }
    }
}
