package com.cl0de.app.ui.screens

import com.cl0de.app.ui.theme.screenBackdrop
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import com.cl0de.app.data.Backup
import com.cl0de.app.ui.Nav
import com.cl0de.app.ui.components.IconBtn
import com.cl0de.app.ui.components.OcDialog
import com.cl0de.app.ui.components.SectionLabel
import com.cl0de.app.ui.components.SettingsGroup
import com.cl0de.app.ui.components.SettingsRow
import com.cl0de.app.ui.components.Spinner
import com.cl0de.app.ui.components.TopBar
import com.cl0de.app.ui.components.Txt
import com.cl0de.app.ui.theme.Ic
import com.cl0de.app.ui.theme.Oc
import kotlinx.coroutines.launch

/** Backup and moving to another build or phone. */
@Composable
fun BackupScreen(nav: Nav) {
    val c = Oc.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Backup.state.collectAsState()
    var pending by remember { mutableStateOf<android.net.Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it }
    val busy = st is Backup.State.Working
    var exporting by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    fun startExport(includeSecrets: Boolean) {
        choosing = false; exporting = true
        Graph.scope.launch { try { Backup.export(ctx, includeSecrets) } finally { exporting = false } }
    }

    Column(Modifier.fillMaxSize().screenBackdrop("BackupScreen1")) {
        TopBar("Backup & move", left = { IconBtn(Ic.Back, { if (!busy) nav.pop() }) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Txt(
                "One file with everything: chats, memory, skills, projects and your settings. Restore it on another phone or after reinstalling. Caches, offline models and voice packs stay behind and download again there.",
                Modifier.padding(horizontal = 20.dp).padding(bottom = 14.dp), size = 15.sp, color = c.textDim, lineHeight = 21.sp,
            )
            SettingsGroup {
                SettingsRow("Back up everything", subtitle = "Saved to Downloads/OpenCode", icon = Ic.Download,
                    onClick = { if (!busy && !Graph.devices.isRemote) choosing = true })
                SettingsRow("Restore from a backup", subtitle = "Replaces what is here now", icon = Ic.Undo,
                    onClick = { if (!busy) picker.launch(arrayOf("*/*")) })
            }
            if (Graph.devices.isRemote) Txt("Backups cover the server on this phone. Switch to it first.", Modifier.padding(20.dp), size = 14.sp, color = c.textDim)
            when (val s = st) {
                is Backup.State.Working -> Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner(18.dp); Spacer(Modifier.width(12.dp)); Txt(s.step + "…", Modifier.weight(1f), size = 15.sp)
                    // only the packing can stop halfway; a restore must finish once it started
                    if (exporting) com.cl0de.app.ui.components.Pill("Cancel", { Backup.cancelExport() }, filled = false)
                }
                is Backup.State.Saved -> {
                    SectionLabel("Done")
                    Txt("${s.where}, ${"%.1f".format(java.util.Locale.US, s.bytes / 1048576.0)} MB", Modifier.padding(horizontal = 20.dp), size = 15.sp, family = Oc.mono)
                    Spacer(Modifier.height(6.dp))
                    Txt("Keep it private: it holds your sign-ins.", Modifier.padding(horizontal = 20.dp), size = 14.sp, color = c.textDim)
                }
                is Backup.State.Restored -> Txt("Restored. Restarting…", Modifier.padding(20.dp), size = 15.sp)
                is Backup.State.Failed -> Txt(s.message, Modifier.padding(20.dp), size = 14.sp, color = c.danger, lineHeight = 19.sp)
                else -> {}
            }
        }
    }
    if (choosing) OcDialog("Back up everything?", { choosing = false }) {
        Column {
            Txt("With keys (moving phones): the file holds your sign-ins, API keys, GitHub and SSH tokens and remote passwords, and it is not encrypted. Anyone who gets the file can use those accounts. Never send it through a chat or a public cloud.", size = 15.sp, color = c.danger, lineHeight = 21.sp)
            Spacer(Modifier.height(14.dp))
            com.cl0de.app.ui.components.Pill("Full backup, with keys", { startExport(true) }, filled = false)
            Spacer(Modifier.height(18.dp))
            Txt("Without keys: chats, memory, skills, projects and settings, but no sign-ins and no API keys. You sign in again on the other phone.", size = 15.sp, color = c.textDim, lineHeight = 21.sp)
            Spacer(Modifier.height(14.dp))
            com.cl0de.app.ui.components.Pill("Backup without keys", { startExport(false) })
        }
    }
    pending?.let { uri ->
        OcDialog("Restore this backup?", { pending = null }, confirmText = "Restore", danger = true, onConfirm = {
            pending = null; Graph.scope.launch { Backup.restore(ctx, uri) }
        }) { Txt("Chats, memory, skills and settings from the file replace the ones here completely, and the app restarts when it is done. Back up what is here first if you may want it back. Only restore a file you made yourself or fully trust: it carries settings and scripts the agent will run.", size = 15.sp, color = c.textDim, lineHeight = 21.sp) }
    }
}
