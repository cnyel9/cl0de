package com.cl0de.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cl0de.app.Graph
import com.cl0de.app.data.Checkpoints
import com.cl0de.app.ui.components.DiffView
import com.cl0de.app.ui.components.OcDialog
import com.cl0de.app.ui.components.OcSheet
import com.cl0de.app.ui.components.SmallButton
import com.cl0de.app.ui.components.Spinner
import com.cl0de.app.ui.components.Txt
import com.cl0de.app.ui.components.tap
import com.cl0de.app.ui.theme.Oc
import kotlinx.coroutines.launch

/**
 * The quiet line under a reply that changed files: "3 files changed +12 −4", with Look and Put back.
 * After putting back, the same line reads "Changes put back" with Bring forward. Nothing shows when
 * a task changed no files. The chat is never touched; only the turn's files move.
 */
@Composable
fun CheckpointBar(sessionId: String, messageId: String): Boolean {
    val c = Oc.c
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { Checkpoints.load() }
    val all by Checkpoints.turns.collectAsState()
    val turn = all.firstOrNull { it.sessionId == sessionId && it.anchor == messageId && messageId.isNotBlank() }
        ?: return false
    var look by remember(turn.id) { mutableStateOf(false) }
    var confirm by remember(turn.id) { mutableStateOf(false) }
    var conflicts by remember(turn.id) { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember(turn.id) { mutableStateOf(false) }
    val undone = turn.state == "undone"

    fun apply(force: Set<String> = emptySet()) {
        if (busy) return
        busy = true
        Graph.scope.launch {
            val left = runCatching { Checkpoints.apply(turn, undo = !undone, force = force) }.getOrDefault(emptyList())
            conflicts = left
            busy = false
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(
            if (undone) "Changes put back"
            else com.cl0de.app.data.I18n.t("%d files changed").replace("%d", turn.files.size.toString()) +
                "  +${turn.adds} −${turn.dels}",
            Modifier.padding(start = 10.dp, end = 4.dp),
            size = 13.sp, color = c.textDim, raw = undone.not(),
        )
        // generous tap areas on a small line: these are the two things a thumb aims for here
        Txt(
            "Look",
            Modifier.clip(Oc.pill).tap(scale = 1f) { look = true }.padding(horizontal = 12.dp, vertical = 10.dp),
            size = 13.sp, color = c.textDim,
        )
        if (busy) Spinner(16.dp, stroke = 2.dp)
        else Txt(
            if (undone) "Bring forward" else "Put back",
            Modifier.clip(Oc.pill).tap(scale = 1f) { confirm = true }.padding(horizontal = 12.dp, vertical = 10.dp),
            size = 13.sp, color = c.textDim,
        )
    }
    if (confirm) OcDialog(
        if (undone) "Bring these changes forward?" else "Put these files back?",
        { confirm = false },
        if (undone) "Bring forward" else "Put back",
        { confirm = false; apply() },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            turn.files.take(12).forEach { f ->
                Txt("${f.path}  +${f.adds} −${f.dels}", size = 13.sp, color = c.textDim, family = Oc.mono, maxLines = 1, raw = true)
            }
            if (turn.files.size > 12) Txt("and ${turn.files.size - 12} more", size = 13.sp, color = c.textDim)
            Txt(
                if (undone) "The files go back to how the task left them. The chat stays as it is."
                else "Only these files go back to how they were before the task. The chat stays as it is, and you can bring the changes forward again.",
                Modifier.padding(top = 8.dp), size = 14.sp, color = c.textDim, lineHeight = 20.sp,
            )
            if (turn.partial) Txt("A file over 10 MB was left out of the snapshot, so it does not move.", Modifier.padding(top = 6.dp), size = 13.sp, color = c.warn, lineHeight = 19.sp)
            if (turn.shared) Txt("Another chat was working in the same folder, so this may include its changes too.", Modifier.padding(top = 6.dp), size = 13.sp, color = c.warn, lineHeight = 19.sp)
            if (turn.outside.isNotEmpty()) Txt(
                com.cl0de.app.data.I18n.t("Changed outside the project folder, so not put back: %s").replace("%s", turn.outside.joinToString(", ")),
                Modifier.padding(top = 6.dp), size = 13.sp, color = c.warn, lineHeight = 19.sp, raw = true,
            )
            Txt("Secret-looking files like .env are never snapshotted, so they never move either.", Modifier.padding(top = 6.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp)
        }
    }
    if (conflicts.isNotEmpty()) OcDialog(
        "Some files changed since", { conflicts = emptyList() }, "Overwrite them",
        { val f = conflicts.toSet(); conflicts = emptyList(); apply(force = f) },
        dismissText = "Keep mine", danger = true,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            conflicts.forEach { Txt(it, size = 13.sp, color = c.textDim, family = Oc.mono, maxLines = 1, raw = true) }
            Txt(
                "These no longer match what the task left, probably because you edited them yourself. Nothing was overwritten. Overwriting throws those later edits away.",
                Modifier.padding(top = 8.dp), size = 14.sp, color = c.textDim, lineHeight = 20.sp,
            )
        }
    }
    if (look) {
        var openPath by remember(turn.id) { mutableStateOf<String?>(null) }
        var diffText by remember(turn.id) { mutableStateOf<String?>(null) }
        OcSheet({ look = false }, "Files changed", skipHalf = false) {
            Column(
                Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp).heightIn(max = 640.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                turn.files.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clip(Oc.round(10.dp)).tap(scale = 1f) {
                            if (openPath == f.path) openPath = null
                            else {
                                openPath = f.path; diffText = null
                                scope.launch { diffText = runCatching { Checkpoints.diff(turn, f.path) }.getOrDefault("") }
                            }
                        }.padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Txt(f.path, Modifier.weight(1f), size = 14.sp, family = Oc.mono, maxLines = 1, raw = true)
                        Spacer(Modifier.width(8.dp))
                        Txt("+${f.adds} −${f.dels}", size = 13.sp, color = c.textDim, raw = true)
                    }
                    if (openPath == f.path) {
                        val d = diffText
                        when {
                            d == null -> Spinner(20.dp)
                            d.isBlank() -> Txt("No diff to show. The file may be binary.", size = 13.sp, color = c.textDim)
                            else -> DiffView(d, f.path)
                        }
                    }
                }
                if (turn.outside.isNotEmpty()) Txt(
                    com.cl0de.app.data.I18n.t("Changed outside the project folder, so not put back: %s").replace("%s", turn.outside.joinToString(", ")),
                    size = 13.sp, color = c.warn, lineHeight = 19.sp, raw = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton(if (undone) "Bring forward" else "Put back", { look = false; confirm = true }, filled = true)
                }
            }
        }
    }
    return true
}
