package com.cl0de.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cl0de.app.Graph
import com.cl0de.app.data.Attachments
import com.cl0de.app.runtime.SpaceMap
import com.cl0de.app.runtime.Storage
import com.cl0de.app.ui.Nav
import com.cl0de.app.ui.Route
import com.cl0de.app.ui.components.FileView
import com.cl0de.app.ui.components.IconBtn
import com.cl0de.app.ui.components.Ico
import com.cl0de.app.ui.components.OcDialog
import com.cl0de.app.ui.components.SectionLabel
import com.cl0de.app.ui.components.SettingsGroup
import com.cl0de.app.ui.components.SettingsRow
import com.cl0de.app.ui.components.Skeleton
import com.cl0de.app.ui.components.SmallButton
import com.cl0de.app.ui.components.TopBar
import com.cl0de.app.ui.components.Txt
import com.cl0de.app.ui.components.ViewSrc
import com.cl0de.app.ui.components.riseIn
import com.cl0de.app.ui.theme.screenBackdrop
import com.cl0de.app.ui.components.tap
import com.cl0de.app.ui.theme.Ic
import com.cl0de.app.ui.theme.Mo
import com.cl0de.app.ui.theme.Oc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Where the space went, like the storage page of a phone: one number, a bar split by what takes it, then each
 * part with a Clear button when it can go without losing what you'd miss, and your biggest folders. People
 * had Cl0de at 10 to 20 GB without knowing why; the old dialog only showed three lumps.
 */
@Composable
fun StorageScreen(nav: Nav) {
    val c = Oc.c
    val scope = rememberCoroutineScope()
    // the last count right away, corrected when the new one is ready
    var map by remember { mutableStateOf<SpaceMap?>(Storage.last) }
    var busy by remember { mutableStateOf<String?>(null) }
    var ask by remember { mutableStateOf<com.cl0de.app.runtime.SpacePart?>(null) }
    fun count() = scope.launch { map = withContext(Dispatchers.IO) { Storage.map(Graph.runtime.paths) } }
    LaunchedEffect(Unit) { count() }
    fun clear(key: String) = Graph.scope.launch {
        busy = key
        runCatching {
            if (key == "undo") Graph.runtime.clearUndoHistory()
            else withContext(Dispatchers.IO) { Storage.clear(Graph.runtime.paths, key) }
            if (key == "build") Graph.prefs.ocPrevVersion = ""
        }
        val before = map?.total ?: 0
        map = withContext(Dispatchers.IO) { Storage.map(Graph.runtime.paths) }
        busy = null
        val gain = before - (map?.total ?: before)
        if (gain > 0) Graph.chats.toasts.tryEmit(com.cl0de.app.data.I18n.t("Freed") + " " + size(gain))
    }

    Column(Modifier.fillMaxSize().screenBackdrop("Storage")) {
        TopBar("Storage", left = { IconBtn(Ic.Back, { nav.pop() }) })
        val m = map
        if (m == null) {
            Counting()
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Column(Modifier.padding(horizontal = 24.dp).riseIn(0)) {
                Txt(size(m.total), size = 40.sp, weight = FontWeight.SemiBold, raw = true)
                Txt(if (m.freeable > 50_000_000) com.cl0de.app.data.I18n.t("can be freed") + ": " + size(m.freeable) else "Nothing big to clear", size = 15.sp, color = c.textDim, raw = m.freeable > 50_000_000)
                Spacer(Modifier.height(18.dp))
                SpaceBar(m)
            }
            Spacer(Modifier.height(20.dp))
            SettingsGroup(Modifier.riseIn(1)) {
                m.parts.forEachIndexed { i, p ->
                    Row(
                        Modifier.fillMaxWidth().background(c.surface).padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(c.text.copy(alpha = shade(i))))
                        Spacer(Modifier.width(14.dp))
                        // the name gets the whole width (it was cut to "Прикреплённые ф…" next to its size);
                        // the size stands on the right, over the Clear button
                        Column(Modifier.weight(1f)) {
                            Txt(p.title, size = 17.sp, maxLines = 2, lineHeight = 22.sp)
                            Txt(p.note, size = 13.sp, color = c.textDim, lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Txt(size(p.bytes), size = 15.sp, color = c.textDim, raw = true, maxLines = 1)
                            if (p.clearable && p.bytes > 1_000_000) {
                                Spacer(Modifier.height(8.dp))
                                SmallButton(if (busy == p.key) "Clearing…" else "Clear", { if (busy == null) ask = p })
                            }
                        }
                    }
                }
            }
            if (m.folders.isNotEmpty()) {
                SectionLabel("Biggest folders")
                SettingsGroup(Modifier.riseIn(2)) {
                    m.folders.forEach { (path, n) ->
                        SettingsRow(path.removePrefix("/root/"), subtitle = size(n), icon = Ic.Folder, onClick = { nav.push(Route.Files(path)) })
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            SettingsGroup(Modifier.riseIn(3)) {
                SettingsRow("Browse files", subtitle = "Everything in the local Ubuntu", icon = Ic.Folder, onClick = { nav.push(Route.Files("/root")) })
                SettingsRow("Keep undo history", subtitle = "Off saves the most space on big projects", icon = Ic.Undo, trailing = {
                    var on by remember { mutableStateOf(Graph.prefs.undoHistory) }
                    com.cl0de.app.ui.components.OcSwitch(on) { v ->
                        on = v; Graph.prefs.undoHistory = v
                        scope.launch { runCatching { Graph.api.patchWhenQuiet(kotlinx.serialization.json.buildJsonObject { put("snapshot", kotlinx.serialization.json.JsonPrimitive(v)) }) } }
                    }
                })
            }
            Txt(
                "Temp files older than three days and saved tool output older than a week go by themselves when the server starts.",
                Modifier.padding(horizontal = 24.dp, vertical = 14.dp), size = 13.sp, color = c.textDim, lineHeight = 19.sp,
            )
        }
    }
    ask?.let { p ->
        OcDialog(com.cl0de.app.data.I18n.t("Clear") + " " + com.cl0de.app.data.I18n.t(p.title) + "?", { ask = null }, "Clear " + size(p.bytes), {
            ask = null; clear(p.key)
        }, danger = p.key == "undo" || p.key == "uploads") {
            Txt(p.note, size = 15.sp, color = c.textDim, lineHeight = 21.sp)
        }
    }
}

/**
 * While the phone is measured: the number of files looked at so far, rolling up digit by digit like an old
 * counter, so the wait shows that something is happening and how much there is.
 */
@Composable
private fun Counting() {
    val c = Oc.c
    val start = remember { com.cl0de.app.runtime.Storage.seen }
    var n by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { n = com.cl0de.app.runtime.Storage.seen - start; kotlinx.coroutines.delay(90) } }
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Row {
            "%,d".format(n).replace(',', ' ').forEachIndexed { i, ch ->
                // each digit rolls on its own: the last ones spin, the first ones move now and then
                androidx.compose.animation.AnimatedContent(ch, label = "digit$i", transitionSpec = {
                    (androidx.compose.animation.slideInVertically(tween(Mo.SMALL, easing = Mo.Out)) { it / 2 } + androidx.compose.animation.fadeIn(tween(Mo.TAP))) togetherWith
                        (androidx.compose.animation.slideOutVertically(tween(Mo.SMALL, easing = Mo.Out)) { -it / 2 } + androidx.compose.animation.fadeOut(tween(Mo.TAP)))
                }) { d -> Txt(d.toString(), size = 40.sp, weight = FontWeight.SemiBold, family = Oc.mono, raw = true) }
            }
        }
        Txt("files looked through", size = 15.sp, color = c.textDim)
        Spacer(Modifier.height(18.dp))
        // the bar runs as a short ink stroke going back and forth until the real one takes its place
        val run = androidx.compose.animation.core.rememberInfiniteTransition(label = "count")
        val x by run.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(1100, easing = Mo.Out), androidx.compose.animation.core.RepeatMode.Reverse), label = "x")
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(c.surface)) {
            val w = maxWidth * 0.28f
            Box(Modifier.offset(x = (maxWidth - w) * x).width(w).fillMaxHeight().clip(CircleShape).background(c.text.copy(alpha = 0.5f)))
        }
    }
}

/** 3,4 GB rather than 3460 MB: these are big numbers. */
private fun size(b: Long) = if (b >= 1_000_000_000) "%.1f GB".format(b / 1e9) else Attachments.human(b)

/** Monochrome steps for the parts: the biggest is the darkest ink, the rest fade, no colors. */
private fun shade(i: Int) = (1f - i * 0.14f).coerceAtLeast(0.18f)

@Composable
private fun SpaceBar(m: SpaceMap) {
    val c = Oc.c
    val grow by animateFloatAsState(1f, tween(Mo.MEDIUM, easing = Mo.Out), label = "bar")
    Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(c.surface), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        m.parts.forEachIndexed { i, p ->
            val w = (p.bytes.toFloat() / m.total.coerceAtLeast(1)).coerceAtLeast(0.004f) * grow
            Box(Modifier.weight(w).height(12.dp).background(c.text.copy(alpha = shade(i))))
        }
    }
}

/** The card after an update or once a week when Cl0de takes more than 3 GB: the top parts and a way in. */
@Composable
fun StorageOffer(nav: Nav) {
    val c = Oc.c
    LaunchedEffect(Unit) { runCatching { com.cl0de.app.runtime.StorageCheck.maybe() } }
    val found by com.cl0de.app.runtime.StorageCheck.offer.collectAsState()
    // after the What's new page, never on top of it
    if (Graph.prefs.seenVersion != com.cl0de.app.data.Updater.current) return
    val first = found ?: return
    val scope = rememberCoroutineScope()
    var map by remember(first) { mutableStateOf(first) }
    var busy by remember { mutableStateOf<String?>(null) }
    val done = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    fun close() { com.cl0de.app.runtime.StorageCheck.offer.value = null }
    // a tap per part, right here: no second screen and no second question (files sent into chats stay, old
    // chats would lose them)
    fun clear(key: String) = Graph.scope.launch {
        busy = key
        runCatching {
            if (key == "undo") Graph.runtime.clearUndoHistory()
            else withContext(Dispatchers.IO) { Storage.clear(Graph.runtime.paths, key) }
            if (key == "build") Graph.prefs.ocPrevVersion = ""
        }
        map = withContext(Dispatchers.IO) { Storage.map(Graph.runtime.paths) }
        done += key; busy = null
    }
    val parts = first.offered.map { it.key }
    OcDialog(com.cl0de.app.data.I18n.t("Cl0de takes") + " " + size(map.total), { close() }, "Done", { close() }, dismissText = "Not now") {
        Column {
            if (parts.isEmpty()) Txt("Nothing here can go without losing what you'd miss.", size = 15.sp, color = c.textDim, lineHeight = 21.sp)
            parts.forEach { key ->
                val p = map.parts.firstOrNull { it.key == key } ?: first.parts.first { it.key == key }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(p.title, size = 16.sp, maxLines = 2, lineHeight = 21.sp)
                        Txt(if (key in done) com.cl0de.app.data.I18n.t("Cleared") else size(p.bytes), size = 14.sp, color = c.textDim, raw = true)
                    }
                    Spacer(Modifier.width(12.dp))
                    when {
                        key in done -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Ico(Ic.Check, tint = c.text, size = 20.dp) }
                        busy == key -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                            androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = c.text, strokeWidth = 2.dp)
                        }
                        else -> SmallButton("Clear", { if (busy == null) clear(key) })
                    }
                }
            }
            Txt(
                "Chats and projects stay.", Modifier.padding(top = 8.dp), size = 14.sp, color = c.textDim,
            )
            Txt("Open storage", Modifier.padding(top = 10.dp).clickable { close(); nav.push(Route.Storage) }, size = 15.sp, weight = androidx.compose.ui.text.font.FontWeight.Medium)
        }
    }
}

/**
 * The local Ubuntu's files, asked for by people who wanted to see what the agent made: folders first, a tap opens
 * a file in the app's viewer, the ⋯ of a row shares or deletes it. Back goes up a folder.
 */
@Composable
fun FilesScreen(start: String, nav: Nav) {
    val c = Oc.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var dir by remember { mutableStateOf(start) }
    var items by remember { mutableStateOf<List<File>?>(null) }
    var menuFor by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<File?>(null) }
    var reload by remember { mutableStateOf(0) }
    // names picked by holding a row: then a tap adds or removes, and the bar below acts on all of them
    var picked by remember(dir) { mutableStateOf(emptySet<String>()) }
    var deletingAll by remember { mutableStateOf(false) }
    LaunchedEffect(dir, reload) {
        items = withContext(Dispatchers.IO) {
            Graph.paths.host(dir).listFiles()?.sortedWith(compareBy<File>({ !it.isRealDir() }, { it.name.startsWith(".") }, { it.name.lowercase() })) ?: emptyList()
        }
    }
    fun guest(f: File) = (dir.trimEnd('/') + "/" + f.name)
    BackHandler(dir != "/" && dir != start) { dir = dir.trimEnd('/').substringBeforeLast('/').ifBlank { "/" } }
    BackHandler(picked.isNotEmpty()) { picked = emptySet() }
    fun toggle(f: File) { picked = if (f.name in picked) picked - f.name else picked + f.name }

    Column(Modifier.fillMaxSize().screenBackdrop("Files")) {
        if (picked.isNotEmpty()) TopBar("${picked.size} selected", left = { IconBtn(Ic.Close, { picked = emptySet() }) }, right = {
            IconBtn(Ic.ListCheck, { items?.let { l -> picked = if (picked.size == l.size) emptySet() else l.map { it.name }.toSet() } }, contentDescription = com.cl0de.app.data.I18n.t("Select all"))
        })
        else TopBar(dir.trimEnd('/').substringAfterLast('/').ifBlank { "/" }, left = { IconBtn(Ic.Back, { if (dir != "/" && dir != start) dir = dir.trimEnd('/').substringBeforeLast('/').ifBlank { "/" } else nav.pop() }) })
        Txt(dir, Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp), size = 13.sp, color = c.textDim, family = Oc.mono, maxLines = 1, raw = true)
        val list = items
        if (list == null) { Skeleton(Modifier.padding(24.dp), lines = 6, height = 18.dp); return@Column }
        if (list.isEmpty()) Txt("This folder is empty", Modifier.padding(24.dp), size = 15.sp, color = c.textDim)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 32.dp)) {
            itemsIndexed(list, key = { _, f -> dir + f.name }) { i, f ->
                val folder = f.isRealDir()
                Row(
                    Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(Oc.round(14.dp)).riseIn(i)
                        .background(if (f.name in picked) c.surface else androidx.compose.ui.graphics.Color.Transparent)
                        .tap(scale = 1f, onLongClick = { toggle(f) }) {
                            if (picked.isNotEmpty()) toggle(f) else if (folder) dir = guest(f) else if (f.isFile) FileView.open(ViewSrc.Local(f))
                        }
                        .padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Ico(if (folder) Ic.Folder else Ic.File, tint = if (f.name.startsWith(".")) c.textDim else c.text, size = 22.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Txt(f.name, size = 16.sp, maxLines = 1, raw = true, color = if (f.name.startsWith(".")) c.textDim else c.text)
                        Txt(if (folder) "${f.list()?.size ?: 0} " + com.cl0de.app.data.I18n.t("items") else if (java.nio.file.Files.isSymbolicLink(f.toPath())) "link" else size(f.length()), size = 13.sp, color = c.textDim, raw = true)
                    }
                    if (picked.isEmpty()) IconBtn(Ic.More, { menuFor = f }, tint = c.textDim, iconSize = 20.dp)
                    else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (f.name in picked) Ico(Ic.Check, tint = c.text, size = 20.dp) }
                }
            }
        }
        if (picked.isNotEmpty()) Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val chosen = list.filter { it.name in picked }
            SmallButton("Delete", { deletingAll = true }, danger = true)
            if (chosen.all { it.isFile }) SmallButton("Share", { shareFiles(ctx, chosen); picked = emptySet() })
            SmallButton(if (chosen.size == 1) "Copy path" else "Copy paths", {
                (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("paths", chosen.joinToString("\n") { guest(it) }))
                picked = emptySet()
            })
        }
    }
    menuFor?.let { f ->
        OcDialog(f.name, { menuFor = null }, "Close", null, dismissText = "Close") {
            Column {
                if (f.isFile) SettingsRow("Edit", icon = Ic.Edit, onClick = { menuFor = null; nav.push(Route.Editor(guest(f))) })
                if (f.isFile) SettingsRow("Share", icon = Ic.Share, onClick = { menuFor = null; shareFiles(ctx, listOf(f)) })
                SettingsRow("Select", icon = Ic.ListCheck, onClick = { menuFor = null; toggle(f) })
                SettingsRow("Copy path", icon = Ic.Copy, onClick = {
                    menuFor = null
                    (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("path", guest(f)))
                })
                SettingsRow("Delete", icon = Ic.Trash, titleColor = c.danger, onClick = { menuFor = null; deleting = f })
            }
        }
    }
    if (deletingAll) {
        val chosen = items.orEmpty().filter { it.name in picked }
        OcDialog("Delete ${chosen.size} items?", { deletingAll = false }, "Delete", {
            deletingAll = false; picked = emptySet()
            // off the list at once: a big folder takes a while to go
            items = items?.minus(chosen.toSet())
            Graph.scope.launch { withContext(Dispatchers.IO) { chosen.forEach { Storage.deleteTree(it) } }; reload++ }
        }, danger = true) {
            Txt(chosen.take(6).joinToString("\n") { it.name } + if (chosen.size > 6) "\n…" else "", size = 15.sp, lineHeight = 21.sp, raw = true)
            Txt("They go for good, they aren't moved to a bin.", Modifier.padding(top = 10.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp)
        }
    }
    deleting?.let { f ->
        OcDialog(com.cl0de.app.data.I18n.t("Delete") + " " + f.name + "?", { deleting = null }, "Delete", {
            deleting = null
            Graph.scope.launch { withContext(Dispatchers.IO) { Storage.deleteTree(f) }; reload++ }
        }, danger = true) {
            Txt("It goes for good, it isn't moved to a bin.", size = 15.sp, color = c.textDim, lineHeight = 21.sp)
        }
    }
}

private fun shareFiles(ctx: android.content.Context, files: List<File>) {
    runCatching {
        val uris = ArrayList(files.map { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) })
        val send = if (uris.size == 1) android.content.Intent(android.content.Intent.ACTION_SEND).putExtra(android.content.Intent.EXTRA_STREAM, uris[0])
            else android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
        ctx.startActivity(android.content.Intent.createChooser(send.setType("*/*").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Graph.chats.toasts.tryEmit("Couldn't share it") }
}

/** A folder to walk into: links inside the rootfs point at Ubuntu paths, which on the phone lead elsewhere. */
private fun File.isRealDir() = isDirectory && !java.nio.file.Files.isSymbolicLink(toPath())

/**
 * The terminal session, held outside the composable: navigating to a chat and back, or rotating,
 * must not kill the bash that is running. One session for now, no tabs. The view is only a window
 * onto it and is re-attached whenever the screen shows again.
 */
/** A command to run in a fresh terminal session, set by the agent catalog's Sign in / Open buttons. */
internal object TerminalLaunch { var pending: String? = null }

/** Open the terminal on a fresh session that runs [command] (an agent sign-in or session). */
internal fun openTerminalWith(nav: Nav, command: String) {
    TerminalLaunch.pending = command
    nav.push(Route.Terminal)
}

private object TerminalHolder {
    var session: com.termux.terminal.TerminalSession? = null
    var view: com.termux.view.TerminalView? = null
    var finished by mutableStateOf(false)
    var ctrl by mutableStateOf(false)
    var alt by mutableStateOf(false)
    var fontPx by mutableStateOf(0)

    private val client = object : com.termux.terminal.TerminalSessionClient {
        override fun onTextChanged(changedSession: com.termux.terminal.TerminalSession) { view?.onScreenUpdated() }
        override fun onTitleChanged(changedSession: com.termux.terminal.TerminalSession) {}
        override fun onSessionFinished(finishedSession: com.termux.terminal.TerminalSession) {
            finished = true
            Graph.runtime.terminalAlive = false
            view?.onScreenUpdated()
        }
        override fun onCopyTextToClipboard(session: com.termux.terminal.TerminalSession, text: String) {
            val cm = Graph.app.getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("terminal", com.cl0de.app.data.ParcelSafe.text(text))) // i18n-ignore
        }
        override fun onPasteTextFromClipboard(session: com.termux.terminal.TerminalSession) {
            val cm = Graph.app.getSystemService(android.content.ClipboardManager::class.java)
            val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(Graph.app)?.toString().orEmpty()
            if (text.isNotEmpty()) session.write(text.toByteArray(Charsets.UTF_8), 0, text.toByteArray(Charsets.UTF_8).size)
        }
        override fun onBell(session: com.termux.terminal.TerminalSession) {}
        override fun onColorsChanged(session: com.termux.terminal.TerminalSession) { view?.invalidate() }
        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun getTerminalCursorStyle(): Int = 0
        override fun logError(tag: String, message: String) { android.util.Log.e(tag, message) }
        override fun logWarn(tag: String, message: String) { android.util.Log.w(tag, message) }
        override fun logInfo(tag: String, message: String) { android.util.Log.i(tag, message) }
        override fun logDebug(tag: String, message: String) { android.util.Log.d(tag, message) }
        override fun logVerbose(tag: String, message: String) { android.util.Log.v(tag, message) }
        override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) { android.util.Log.e(tag, message, e) }
        override fun logStackTrace(tag: String, e: Exception) { android.util.Log.e(tag, "", e) }
    }

    /** The running session, or a fresh bash in the local Ubuntu through the same proot spawn as everything else. */
    fun ensure(): com.termux.terminal.TerminalSession {
        session?.takeIf { !finished }?.let { return it }
        val argv = Graph.runtime.prootArgv(listOf("/bin/bash", "-l"), cwd = "/root")
        // a PTY child replaces its environment entirely, so proot's own variables must ride along;
        // the guest environment is still set by env -i inside proot
        val env = (Graph.runtime.prootEnv() + ("TERM" to "xterm-256color")).map { "${it.key}=${it.value}" }.toTypedArray() // i18n-ignore
        val s = com.termux.terminal.TerminalSession(argv[0], Graph.paths.rootfs.path, argv.toTypedArray(), env, 2000, client)
        session = s
        finished = false
        Graph.runtime.terminalAlive = true
        return s
    }

    fun startAgain() { session = null; finished = false; ensure() }

    /** A fresh bash for a catalog command: the old session ends, so the command never lands inside a running program. */
    fun freshFor(command: String) {
        session?.finishIfRunning()
        session = null; finished = false
        ensure()
        Graph.scope.launch {
            kotlinx.coroutines.delay(700)
            send(command + "\n")
        }
    }

    fun close() {
        session?.finishIfRunning()
        Graph.runtime.terminalAlive = false
    }

    fun send(bytes: ByteArray) { session?.write(bytes, 0, bytes.size) }
    fun send(text: String) = send(text.toByteArray(Charsets.UTF_8))
}

/**
 * A real terminal into the local Ubuntu: a PTY (vendored Termux emulator and view, see NOTICE.md)
 * running bash through proot, so interactive programs, colours, resize and Ctrl-C work. The server
 * panel above it starts, stops and restarts OpenCode without leaving the terminal; the bash session
 * itself is separate from the server and survives both.
 */
@Composable
fun TerminalScreen(nav: Nav) {
    val c = Oc.c
    Column(Modifier.fillMaxSize().screenBackdrop("Terminal").imePadding()) {
        TopBar("Terminal", left = { IconBtn(Ic.Back, { nav.pop() }) })
        // before any Termux class is touched: no local Ubuntu, no terminal (32-bit phones, remote device)
        if (Graph.devices.isRemote || !Graph.paths.localSupported || !Graph.paths.rootfsReady) {
            Txt("The terminal works with the local server on this phone.", Modifier.padding(24.dp), size = 15.sp, color = c.textDim)
            return@Column
        }
        LaunchedEffect(Unit) {
            TerminalLaunch.pending?.let { cmd -> TerminalLaunch.pending = null; TerminalHolder.freshFor(cmd) }
        }
        val rt by Graph.runtime.state.collectAsState()
        val serverText = when (val s = rt) {
            is com.cl0de.app.runtime.RuntimeState.Running -> "OpenCode ${s.version}, localhost:${Graph.prefs.serverPort}" // i18n-ignore
            is com.cl0de.app.runtime.RuntimeState.Starting -> "Starting server…"
            is com.cl0de.app.runtime.RuntimeState.Crashed -> "Server crashed"
            else -> "Server stopped"
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Txt(serverText, Modifier.weight(1f), size = 13.sp, color = c.textDim, raw = true)
            SmallButton("Start", { Graph.runtime.startServer() })
            SmallButton("Restart", { Graph.runtime.restartServer() })
            SmallButton("Stop", { Graph.runtime.stopServer() })
        }
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { ctx ->
                com.termux.view.TerminalView(ctx, null).apply {
                    isFocusable = true
                    isFocusableInTouchMode = true
                    if (TerminalHolder.fontPx == 0) TerminalHolder.fontPx = (13 * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(18)
                    // vendor order: setTextSize creates the renderer, setTypeface reads its size
                    setTextSize(TerminalHolder.fontPx)
                    setTypeface(android.graphics.Typeface.MONOSPACE)
                    setTerminalViewClient(object : com.termux.view.TerminalViewClient {
                        override fun onScale(scale: Float): Float {
                            if (scale in 0.9f..1.1f) return 1f
                            TerminalHolder.fontPx = (TerminalHolder.fontPx * if (scale > 1f) 1.1f else 0.9f).toInt().coerceIn(18, 72)
                            setTextSize(TerminalHolder.fontPx)
                            return 1f
                        }
                        override fun onSingleTapUp(e: android.view.MotionEvent) {
                            requestFocus()
                            val imm = ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                            imm?.showSoftInput(this@apply, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                        }
                        override fun shouldBackButtonBeMappedToEscape() = false
                        override fun shouldEnforceCharBasedInput() = true
                        override fun shouldUseCtrlSpaceWorkaround() = false
                        override fun isTerminalViewSelected() = true
                        override fun copyModeChanged(copyMode: Boolean) {}
                        override fun onKeyDown(keyCode: Int, e: android.view.KeyEvent, session: com.termux.terminal.TerminalSession?) = false
                        override fun onKeyUp(keyCode: Int, e: android.view.KeyEvent) = false
                        override fun onLongPress(event: android.view.MotionEvent) = false
                        override fun readControlKey(): Boolean { val v = TerminalHolder.ctrl; TerminalHolder.ctrl = false; return v }
                        override fun readAltKey(): Boolean { val v = TerminalHolder.alt; TerminalHolder.alt = false; return v }
                        override fun readShiftKey() = false
                        override fun readFnKey() = false
                        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: com.termux.terminal.TerminalSession?) = false
                        override fun onEmulatorSet() {}
                        override fun logError(tag: String, message: String) { android.util.Log.e(tag, message) }
                        override fun logWarn(tag: String, message: String) { android.util.Log.w(tag, message) }
                        override fun logInfo(tag: String, message: String) { android.util.Log.i(tag, message) }
                        override fun logDebug(tag: String, message: String) { android.util.Log.d(tag, message) }
                        override fun logVerbose(tag: String, message: String) { android.util.Log.v(tag, message) }
                        override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) { android.util.Log.e(tag, message, e) }
                        override fun logStackTrace(tag: String, e: Exception) { android.util.Log.e(tag, "", e) }
                    })
                    TerminalHolder.view = this
                    attachSession(TerminalHolder.ensure())
                }
            },
            update = { v ->
                TerminalHolder.view = v
                val s = TerminalHolder.ensure()
                if (TerminalHolder.fontPx > 0) v.setTextSize(TerminalHolder.fontPx)
                if (v.mTermSession !== s) v.attachSession(s)
            },
            onRelease = { v -> if (TerminalHolder.view === v) TerminalHolder.view = null },
            modifier = Modifier.weight(1f).fillMaxWidth().background(androidx.compose.ui.graphics.Color.Black),
        )
        if (TerminalHolder.finished) Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Txt("Session ended", Modifier.weight(1f), size = 14.sp, color = c.textDim)
            SmallButton("Start again", { TerminalHolder.startAgain() }, filled = true)
        }
        // the keys a phone keyboard does not have; CTRL and ALT stick for the next key
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            @Composable fun key(label: String, filled: Boolean = false, action: () -> Unit) {
                SmallButton(label, action, filled = filled)
            }
            key("ESC") { TerminalHolder.send(byteArrayOf(27)) } // i18n-ignore
            key("CTRL", TerminalHolder.ctrl) { TerminalHolder.ctrl = !TerminalHolder.ctrl } // i18n-ignore
            key("ALT", TerminalHolder.alt) { TerminalHolder.alt = !TerminalHolder.alt } // i18n-ignore
            key("TAB") { TerminalHolder.send(byteArrayOf(9)) } // i18n-ignore
            key("←") { TerminalHolder.send("\u001b[D") } // i18n-ignore
            key("↑") { TerminalHolder.send("\u001b[A") } // i18n-ignore
            key("↓") { TerminalHolder.send("\u001b[B") } // i18n-ignore
            key("→") { TerminalHolder.send("\u001b[C") } // i18n-ignore
            key("HOME") { TerminalHolder.send("\u001b[H") } // i18n-ignore
            key("END") { TerminalHolder.send("\u001b[F") } // i18n-ignore
            key("PGUP") { TerminalHolder.send("\u001b[5~") } // i18n-ignore
            key("PGDN") { TerminalHolder.send("\u001b[6~") } // i18n-ignore
            key("|") { TerminalHolder.send("|") } // i18n-ignore
            key("/") { TerminalHolder.send("/") } // i18n-ignore
            key("-") { TerminalHolder.send("-") } // i18n-ignore
            key("^C") { TerminalHolder.send(byteArrayOf(3)) } // i18n-ignore
            key("Close session") { TerminalHolder.close() }
        }
    }
}
