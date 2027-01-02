package com.cl0de.app.ui.screens

import com.cl0de.app.Graph
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cl0de.app.data.Git
import com.cl0de.app.ui.components.DiffView
import com.cl0de.app.ui.components.Ico
import com.cl0de.app.ui.components.OcDialog
import com.cl0de.app.ui.components.OcSheet
import com.cl0de.app.ui.components.OcTextField
import com.cl0de.app.ui.components.Pill
import com.cl0de.app.ui.components.SmallButton
import com.cl0de.app.ui.components.Spinner
import com.cl0de.app.ui.components.Txt
import com.cl0de.app.ui.components.tap
import com.cl0de.app.ui.theme.Ic
import com.cl0de.app.ui.theme.Oc
import kotlinx.coroutines.launch

/**
 * Git for the chat's folder: branch, changed files with staged and unstaged apart, tap a file for its
 * diff, tick to stage, commit only what is staged, pull, push and fetch. Secret-looking files carry a
 * red mark, never ride into Commit all, and committing one by hand asks first.
 */
@Composable
fun GitSheet(dir: String, onDismiss: () -> Unit) {
    val c = Oc.c
    val scope = rememberCoroutineScope()
    var st by remember { mutableStateOf<Git.Status?>(null) }
    var log by remember { mutableStateOf(emptyList<String>()) }
    var remotes by remember { mutableStateOf(emptyList<String>()) }
    var identity by remember { mutableStateOf("" to "") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf("") }
    var diffFor by remember { mutableStateOf<Pair<Git.Entry, Boolean>?>(null) }
    var diffText by remember { mutableStateOf<String?>(null) }
    var discardAsk by remember { mutableStateOf<Git.Entry?>(null) }
    var secretAsk by remember { mutableStateOf(false) }
    var idName by remember { mutableStateOf("") }
    var idEmail by remember { mutableStateOf("") }

    suspend fun load() {
        st = Git.status(dir); log = Git.log(dir)
        if (st?.repo == true) { remotes = Git.remotes(dir); identity = Git.identity(dir) }
        if (message.isBlank()) message = st?.let { Git.suggest(it) }.orEmpty()
    }
    LaunchedEffect(dir) {
        load()
        // ahead and behind are only honest after a fetch; a quiet one, and a failure changes nothing
        if (st?.repo == true && remotes.isNotEmpty()) runCatching { Git.fetch(dir) }.onSuccess { load() }
    }
    fun act(name: String, block: suspend () -> Pair<Int, String>) {
        busy = name
        // a commit or push goes on if the sheet closes
        Graph.scope.launch { val (_, out) = runCatching { block() }.getOrElse { 1 to (it.message ?: "Git failed") }; output = out.trim().takeLast(1500); load(); busy = null }
    }
    val staged = st?.entries?.filter { it.staged }.orEmpty()
    val stagedSecrets = staged.filter { it.secret }

    OcSheet(onDismiss, "Git", skipHalf = false) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp).heightIn(max = 680.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val s = st
            Txt(dir, size = 13.sp, color = c.textDim, family = Oc.mono, raw = true)
            when {
                s == null -> Spinner(24.dp)
                !s.repo -> {
                    Txt(s.error ?: "This folder isn't a git repository yet.", size = 15.sp, color = c.textDim)
                    if (s.error == null) {
                        Txt("Starting one also writes a basic .gitignore, so .env and build folders stay out of commits.", size = 14.sp, color = c.textDim, lineHeight = 20.sp)
                        Pill("Start a repository here", { act("init") { Git.init(dir) } }, modifier = Modifier.fillMaxWidth())
                    }
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Txt(s.branch, size = 17.sp, raw = true)
                        Spacer(Modifier.width(10.dp))
                        Txt(listOfNotNull(if (s.ahead > 0) com.cl0de.app.data.I18n.t("${s.ahead} to push") else null, if (s.behind > 0) com.cl0de.app.data.I18n.t("${s.behind} to pull") else null).joinToString(", ").ifBlank { com.cl0de.app.data.I18n.t("up to date") }, size = 14.sp, color = c.textDim, raw = true)
                    }
                    if (remotes.isEmpty()) Txt("No remote yet, so push and pull have nowhere to go. The agent can add one, or GitHub sign-in can create the repository.", size = 14.sp, color = c.textDim, lineHeight = 20.sp)
                    if (identity.first.isBlank() || identity.second.isBlank()) {
                        Txt("Git does not know who is committing yet. Set a name and email once:", size = 14.sp, color = c.warn, lineHeight = 20.sp)
                        OcTextField(idName, { idName = it }, placeholder = "Your name")
                        OcTextField(idEmail, { idEmail = it }, placeholder = "you@example.com", mono = true)
                        SmallButton("Save identity", {
                            if (idName.isNotBlank() && idEmail.isNotBlank()) act("identity") { Git.setIdentity(dir, idName.trim(), idEmail.trim()) }
                        }, filled = true)
                    }
                    if (s.entries.isEmpty()) Txt("No changes", size = 15.sp, color = c.textDim)
                    s.entries.take(60).forEach { e ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // tick = staged. A generous tap area: this is the main control of the sheet
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).tap(scale = 1f) {
                                    if (busy == null) act("stage") { if (e.staged && !e.unstaged) Git.unstage(dir, listOf(e.path)) else Git.stage(dir, listOf(e.path)) }
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.size(24.dp).clip(Oc.round(7.dp))
                                        .border(1.5.dp, if (e.staged) c.link else c.border, Oc.round(7.dp))
                                        .background(if (e.staged) c.link else androidx.compose.ui.graphics.Color.Transparent),
                                    contentAlignment = Alignment.Center,
                                ) { if (e.staged) Ico(Ic.Check, tint = c.bg, size = 16.dp) }
                            }
                            Column(Modifier.weight(1f).clip(Oc.round(10.dp)).tap(scale = 1f) {
                                diffFor = e to e.staged; diffText = null
                                scope.launch { diffText = runCatching { Git.diffFile(dir, e, e.staged) }.getOrDefault("") }
                            }.padding(vertical = 8.dp, horizontal = 4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Txt(e.path, size = 14.sp, maxLines = 1, family = Oc.mono, raw = true, modifier = Modifier.weight(1f, fill = false))
                                    if (e.secret) {
                                        Spacer(Modifier.width(8.dp))
                                        Txt("secret", size = 11.sp, color = c.danger, modifier = Modifier.clip(Oc.pill).background(c.danger.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 2.dp))
                                    }
                                }
                                Txt(
                                    listOf(e.kind, if (e.staged) "staged" else null, if (e.unstaged && !e.untracked) "unstaged" else null)
                                        .filterNotNull().joinToString(", ") { com.cl0de.app.data.I18n.t(it) },
                                    size = 12.sp, color = when { e.conflict -> c.danger; e.kind in setOf("new", "added") -> c.ok; e.deleted -> c.danger; else -> c.textDim }, raw = true,
                                )
                            }
                            SmallButton("Discard", { discardAsk = e }, danger = true)
                        }
                    }
                    if (s.entries.size > 60) Txt("and ${s.entries.size - 60} more", size = 13.sp, color = c.textDim)
                    if (s.entries.isNotEmpty()) {
                        OcTextField(message, { message = it }, placeholder = "What changed")
                        if (staged.isNotEmpty()) Pill(
                            if (busy == "commit") "Committing…" else com.cl0de.app.data.I18n.t("Commit %d staged").replace("%d", staged.size.toString()),
                            {
                                if (stagedSecrets.isNotEmpty()) secretAsk = true
                                else { act("commit") { Git.commitSelected(dir, message.trim()) }; message = "" }
                            },
                            enabled = busy == null && message.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                        )
                        Pill(
                            if (busy == "commitall") "Committing…" else "Commit all except secrets",
                            { act("commitall") { Git.commitAll(dir, message.trim()) }; message = "" },
                            enabled = busy == null && message.isNotBlank(), modifier = Modifier.fillMaxWidth(), filled = staged.isEmpty(),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton(if (busy == "fetch") "Fetching…" else "Fetch", { if (busy == null) act("fetch") { Git.fetch(dir) } })
                        SmallButton(if (busy == "pull") "Pulling…" else "Pull", { if (busy == null) act("pull") { Git.pull(dir) } })
                        SmallButton(if (busy == "push") "Pushing…" else "Push", { if (busy == null) act("push") { Git.push(dir, s.branch, s.upstream) } }, filled = s.ahead > 0)
                        SmallButton("Refresh", { scope.launch { load() } })
                    }
                    if (output.isNotBlank()) Txt(output, size = 12.sp, color = c.textDim, family = Oc.mono, raw = true)
                    if (log.isNotEmpty()) {
                        Txt("Last commits", size = 14.sp, color = c.textDim, modifier = Modifier.padding(top = 6.dp))
                        log.forEach { Txt(it, size = 13.sp, maxLines = 1, family = Oc.mono, raw = true) }
                    }
                }
            }
        }
    }
    diffFor?.let { (e, stagedSide) ->
        OcSheet({ diffFor = null }, e.path.substringAfterLast('/'), skipHalf = false) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp).heightIn(max = 640.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Txt(e.path, size = 13.sp, color = c.textDim, family = Oc.mono, raw = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (e.staged && e.unstaged && !e.untracked) SmallButton(if (stagedSide) "Show unstaged" else "Show staged", {
                        diffFor = e to !stagedSide; diffText = null
                        scope.launch { diffText = runCatching { Git.diffFile(dir, e, !stagedSide) }.getOrDefault("") }
                    })
                    if (!Graph.devices.isRemote) SmallButton("Edit", {
                        diffFor = null; onDismiss()
                        Graph.chats.openRequest.value = "route:editor:" + dir.trimEnd('/') + "/" + e.path
                    })
                    SmallButton("Ignore this file", {
                        scope.launch {
                            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Git.addToGitignore(dir, e.path) }
                            output = if (ok) com.cl0de.app.data.I18n.t("Added to .gitignore") else com.cl0de.app.data.I18n.t("Could not write .gitignore")
                            load()
                        }
                    })
                }
                val d = diffText
                when {
                    d == null -> Spinner(24.dp)
                    d.isBlank() -> Txt("No diff to show. The file may be binary, or already the same as the last commit.", size = 14.sp, color = c.textDim, lineHeight = 20.sp)
                    else -> DiffView(d, e.path)
                }
            }
        }
    }
    discardAsk?.let { e ->
        OcDialog("Discard changes to this file?", { discardAsk = null }, "Discard", {
            discardAsk = null; act("discard") { Git.discard(dir, e) }
        }, danger = true) {
            Txt(e.path, size = 14.sp, family = Oc.mono, raw = true)
            Txt(if (e.untracked) "The file itself is deleted. This cannot be undone." else "Staged and unstaged changes go back to the last commit. This cannot be undone.", Modifier.padding(top = 8.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp)
        }
    }
    if (secretAsk) OcDialog(
        "Commit secret-looking files?", { secretAsk = false }, "Commit them", {
            secretAsk = false; act("commit") { Git.commitSelected(dir, message.trim()) }; message = ""
        }, danger = true,
    ) {
        Txt(stagedSecrets.joinToString("\n") { it.path }, size = 14.sp, family = Oc.mono, raw = true, lineHeight = 20.sp)
        Txt("Anyone who gets this repository gets these files. Only commit them if that is really what you want.", Modifier.padding(top = 8.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp)
    }
}
