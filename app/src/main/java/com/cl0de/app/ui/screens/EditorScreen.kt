package com.cl0de.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cl0de.app.Graph
import com.cl0de.app.ui.Nav
import com.cl0de.app.ui.components.IconBtn
import com.cl0de.app.ui.components.OcDialog
import com.cl0de.app.ui.components.OcTextField
import com.cl0de.app.ui.components.SmallButton
import com.cl0de.app.ui.components.Spinner
import com.cl0de.app.ui.components.TopBar
import com.cl0de.app.ui.components.Txt
import com.cl0de.app.ui.components.highlight
import com.cl0de.app.ui.theme.Oc
import com.cl0de.app.ui.theme.screenBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

private const val EDIT_LIMIT = 512 * 1024

/** What was read from disk, so a save can tell whether the file moved under the editor. */
private class LoadedFile(
    val text: String,
    val hash: String,
    val mtime: Long,
    val size: Long,
    val crlf: Boolean,
    val bom: Boolean,
)

private fun sha(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Strict UTF-8: a file that is not text is refused with a reason, never mangled. */
private fun loadForEdit(f: File): Result<LoadedFile> = runCatching {
    require(f.isFile) { "This file is not here anymore." }
    require(!java.nio.file.Files.isSymbolicLink(f.toPath())) { "This is a link to another file. Open the real file to edit it." }
    require(f.length() <= EDIT_LIMIT) { "This file is bigger than 512 KB, so it opens read-only in the viewer instead of the editor." }
    val bytes = f.readBytes()
    require(bytes.none { it == 0.toByte() }) { "This does not look like a text file." }
    val bom = bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
    val body = if (bom) bytes.copyOfRange(3, bytes.size) else bytes
    val decoded = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(body)).toString()
    LoadedFile(decoded.replace("\r\n", "\n"), sha(bytes), f.lastModified(), f.length(), "\r\n" in decoded, bom)
}.recoverCatching { e ->
    if (e is java.nio.charset.CharacterCodingException) error("This file is not UTF-8 text, so the editor will not touch it.")
    throw e
}

/** Atomic save: a temp file in the same folder, the old permissions copied, then a rename over. */
private fun saveAtomic(f: File, text: String, crlf: Boolean, bom: Boolean) {
    val out = (if (crlf) text.replace("\n", "\r\n") else text).toByteArray(Charsets.UTF_8)
    val bytes = if (bom) byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + out else out
    val tmp = File(f.parentFile, ".cl0de-edit-" + f.name + ".tmp")
    FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
    runCatching {
        val perms = java.nio.file.Files.getPosixFilePermissions(f.toPath())
        java.nio.file.Files.setPosixFilePermissions(tmp.toPath(), perms)
    }
    if (!tmp.renameTo(f)) {
        // some filesystems refuse to rename over: the temp copy is complete, so swapping is still safe
        f.delete()
        check(tmp.renameTo(f)) { "Could not save: the file could not be replaced." }
    }
}

/**
 * The code editor: one local file, edited and saved in the app. BasicTextField with line numbers,
 * syntax colours for files up to about 1500 lines, undo and redo, find, and a save that notices when
 * the agent (or anything else) changed the file on disk meanwhile instead of silently overwriting it.
 * Remote files stay read-only; this screen only ever gets a path on this phone.
 */
@Composable
fun EditorScreen(guestPath: String, nav: Nav) {
    val c = Oc.c
    val scope = rememberCoroutineScope()
    val file = remember(guestPath) { Graph.paths.host(guestPath) }
    var loaded by remember(guestPath) { mutableStateOf<LoadedFile?>(null) }
    var failure by remember(guestPath) { mutableStateOf<String?>(null) }
    var value by remember(guestPath) { mutableStateOf(TextFieldValue("")) }
    var original by remember(guestPath) { mutableStateOf("") }
    val undoStack = remember(guestPath) { ArrayDeque<TextFieldValue>() }
    val redoStack = remember(guestPath) { ArrayDeque<TextFieldValue>() }
    var lastPush by remember(guestPath) { mutableStateOf(0L) }
    var saving by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf(false) }
    var leaveAsk by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var find by remember { mutableStateOf("") }
    var findOpen by remember { mutableStateOf(false) }

    fun applyLoaded(l: LoadedFile) {
        loaded = l; original = l.text; value = TextFieldValue(l.text)
        undoStack.clear(); redoStack.clear(); conflict = false
    }
    LaunchedEffect(guestPath) {
        withContext(Dispatchers.IO) { loadForEdit(file) }
            .onSuccess { applyLoaded(it) }
            .onFailure { failure = it.message ?: "This file can't be edited." }
    }
    val dirty = loaded != null && value.text != original
    BackHandler(dirty) { leaveAsk = true }

    fun save(force: Boolean = false) {
        val l = loaded ?: return
        if (saving) return
        saving = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    if (!force && file.isFile) {
                        val now = file.readBytes()
                        if (sha(now) != l.hash) return@runCatching "conflict"
                    }
                    saveAtomic(file, value.text, l.crlf, l.bom)
                    "saved"
                }
            }
            saving = false
            r.onSuccess { what ->
                if (what == "conflict") conflict = true
                else {
                    original = value.text
                    loaded = LoadedFile(value.text, sha(file.readBytes()), file.lastModified(), file.length(), l.crlf, l.bom)
                    note = "Saved"
                }
            }.onFailure { note = it.message ?: "Could not save." }
        }
    }

    Column(Modifier.fillMaxSize().screenBackdrop("Editor").imePadding()) {
        TopBar(
            guestPath.substringAfterLast('/') + if (dirty) " •" else "",
            left = { IconBtn(com.cl0de.app.ui.theme.Ic.Back, { if (dirty) leaveAsk = true else nav.pop() }) },
            right = {
                SmallButton("Undo", {
                    undoStack.removeLastOrNull()?.let { redoStack.addLast(value); value = it }
                })
                Spacer(Modifier.width(6.dp))
                SmallButton("Redo", {
                    redoStack.removeLastOrNull()?.let { undoStack.addLast(value); value = it }
                })
                Spacer(Modifier.width(6.dp))
                SmallButton("Find", { findOpen = !findOpen })
                Spacer(Modifier.width(6.dp))
                SmallButton(if (saving) "Saving…" else "Save", { save() }, filled = dirty)
            },
        )
        Txt(guestPath, Modifier.padding(horizontal = 20.dp).padding(bottom = 6.dp), size = 12.sp, color = c.textDim, family = Oc.mono, maxLines = 1, raw = true)
        if (findOpen) Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) { OcTextField(find, { find = it }, placeholder = "Find in file", mono = true) }
            Spacer(Modifier.width(8.dp))
            SmallButton("Next", {
                if (find.isNotEmpty()) {
                    val from = value.selection.end
                    val at = value.text.indexOf(find, from).takeIf { it >= 0 } ?: value.text.indexOf(find)
                    if (at >= 0) value = value.copy(selection = TextRange(at, at + find.length))
                    else note = "Not found in this file"
                }
            }, filled = true)
        }
        note?.let { Txt(it, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), size = 13.sp, color = c.textDim) }
        when {
            failure != null -> Txt(failure!!, Modifier.padding(24.dp), size = 15.sp, color = c.textDim, lineHeight = 22.sp)
            loaded == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(26.dp) }
            else -> {
                val lines = value.text.count { it == '\n' } + 1
                val longest = remember(value.text) { value.text.lineSequence().maxOfOrNull { it.length } ?: 0 }
                val ext = guestPath.substringAfterLast('.', "")
                // colours only while they stay cheap: a long file is plain text rather than a laggy one
                val transformation = remember(value.text, ext, c) {
                    if (lines <= 1500 && value.text.length <= 100_000) VisualTransformation { t ->
                        TransformedText(highlight(t.text, ext, c), OffsetMapping.Identity)
                    } else VisualTransformation.None
                }
                Row(
                    Modifier.weight(1f).fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 24.dp),
                ) {
                    Txt(
                        (1..lines).joinToString("\n"),
                        Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp),
                        size = 12.sp, color = c.textDim.copy(alpha = 0.6f), family = Oc.mono, lineHeight = 19.sp, raw = true,
                    )
                    BasicTextField(
                        value = value,
                        onValueChange = { next ->
                            if (next.text != value.text) {
                                val now = System.currentTimeMillis()
                                if (now - lastPush > 600 || next.text.count { it == '\n' } != value.text.count { it == '\n' }) {
                                    undoStack.addLast(value)
                                    while (undoStack.size > 50) undoStack.removeFirst()
                                    lastPush = now
                                }
                                redoStack.clear()
                            }
                            value = next
                        },
                        textStyle = TextStyle(color = c.text, fontSize = 13.sp, fontFamily = Oc.mono, lineHeight = 19.sp),
                        cursorBrush = SolidColor(c.text),
                        visualTransformation = transformation,
                        modifier = Modifier.width(maxOf(320, longest * 8 + 40).dp).padding(top = 10.dp, end = 16.dp),
                    )
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
    if (conflict) OcDialog(
        "This file changed on disk", { conflict = false }, "Overwrite", { conflict = false; save(force = true) },
        dismissText = "Reload",
    ) {
        Txt("Something else changed it while you were editing, maybe the agent. Overwrite keeps your text; Reload throws your edits away and shows the file as it is now.", size = 15.sp, color = c.textDim, lineHeight = 21.sp)
        Spacer(Modifier.padding(top = 10.dp))
        SmallButton("Reload the file", {
            conflict = false
            scope.launch { withContext(Dispatchers.IO) { loadForEdit(file) }.onSuccess { applyLoaded(it) } }
        })
    }
    if (leaveAsk) OcDialog(
        "Leave without saving?", { leaveAsk = false }, "Leave", { leaveAsk = false; nav.pop() },
        dismissText = "Stay", danger = true,
    ) {
        Txt("Your edits to this file are not saved yet.", size = 15.sp, color = c.textDim, lineHeight = 21.sp)
    }
}
