package com.cl0de.app

import kotlinx.coroutines.launch
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.cl0de.app.ui.OcRoot
import com.cl0de.app.ui.theme.OcTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // no saved state: the app was started fresh, not brought back from the background
        if (savedInstanceState == null) com.cl0de.app.ui.NavMemory.startFresh()
        setContent { OcTheme { OcRoot() } }
        // notifications carry progress, Allow / Deny and finished answers while the screen is off, and
        // Android 13+ only grants them when asked at runtime: asked once here, the banner and Settings
        // remain the way back if it was refused
        if (android.os.Build.VERSION.SDK_INT >= 33 && !Graph.prefs.notifyAsked &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Graph.prefs.notifyAsked = true
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 41)
        }
        com.cl0de.app.ui.ScreenGuard.apply(this)
        handle(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: android.content.Intent?) {
        // cl0de://connect?… — a QR code from a computer, opened by the camera or as a link
        if (i?.action == android.content.Intent.ACTION_VIEW) i.dataString?.let { com.cl0de.app.data.ConnectLink.offer(it) }
        // a widget's button that asks the agent: its words wait in the input of a new chat, nothing is sent by itself
        i?.getStringExtra("ask")?.let { com.cl0de.app.data.ShareInbox.pending.value = com.cl0de.app.data.ShareInbox.Shared(it, emptyList()); Graph.chats.openRequest.value = "route:home" }
        i?.getStringExtra("session")?.let { Graph.chats.openRequest.value = it }
        if (i?.action == android.content.Intent.ACTION_SEND || i?.action == android.content.Intent.ACTION_SEND_MULTIPLE) {
            com.cl0de.app.data.ShareInbox.take(this, i)
            Graph.chats.openRequest.value = "route:home"
        }
        // debug build only: adb am start --es dev_edition kimi --es dev_route settings|home|drawer
        if (BuildConfig.DEBUG) {
            i?.getStringExtra("dev_edition")?.let { Graph.prefs.edition = it }
            i?.getStringExtra("dev_route")?.let { Graph.chats.openRequest.value = "route:$it" }
            i?.getStringExtra("dev_holiday")?.let { com.cl0de.app.ui.components.MascotSignals.forced = com.cl0de.app.ui.components.Holiday.parse(it) }
        }
    }

    override fun onPause() { super.onPause(); com.cl0de.app.data.Widgets.resumed.value = false }

    override fun onStart() {
        super.onStart(); Graph.chats.foreground = true; com.cl0de.app.data.LiveNotify.onForeground()
        // back to the chat that was open: what finished meanwhile in it is seen now
        Graph.chats.viewers.filterValues { it > 0 }.keys.forEach { Graph.chats.seen(it) }
    }
    override fun onStop() { super.onStop(); com.cl0de.app.ui.screens.Speaker.stop(); Graph.chats.foreground = false; com.cl0de.app.data.LiveNotify.onBackground() }

    override fun onResume() {
        super.onResume()
        com.cl0de.app.data.Widgets.resumed.value = true
        // Android may have killed the server in the background: start it again unless it was stopped by hand.
        val s = Graph.runtime.state.value
        if ((Graph.prefs.autoStartServer || Graph.runtime.resting) && !Graph.runtime.userStopped && (s is com.cl0de.app.runtime.RuntimeState.Crashed || s is com.cl0de.app.runtime.RuntimeState.Stopped)) Graph.runtime.startServer()
        else if (!Graph.devices.isRemote) Graph.runtime.checkNow()
        // back from the background: the model list is asked again, so a server that restarted meanwhile shows its models
        if (s is com.cl0de.app.runtime.RuntimeState.Running || Graph.devices.isRemote) Graph.scope.launch { runCatching { Graph.catalog.refresh() } }
    }
}
