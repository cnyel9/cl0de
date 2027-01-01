package com.cl0de.app.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.cl0de.app.Graph
import com.cl0de.app.MainActivity
import com.cl0de.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Foreground service that hosts the `opencode serve` process. */
class ServerService : Service() {
    companion object {
        const val ACTION_START = "com.cl0de.app.START"
        const val ACTION_STOP = "com.cl0de.app.STOP"
        /** "Keep CPU awake" changed while the server runs: take or let go of the wakelock now (issue #25). */
        const val ACTION_WAKE = "com.cl0de.app.WAKE"
        /** Whether the CPU wakelock is held right now, for the Server screen. */
        var wakeHeld by androidx.compose.runtime.mutableStateOf(false)
            private set
        private const val CHANNEL = "server"
        private const val ID = 1
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.e("Cl0de", "server service job failed", e) }) // i18n-ignore
    private var job: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var wakeJob: Job? = null
    private var wakeUntil = 0L
    private var idleSince = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        startForeground(ID, notification("Starting server…"))
        if (intent?.action == ACTION_STOP) {
            Graph.runtime.stopServer()
            stopSelf()
            return START_NOT_STICKY
        }
        applyWake()
        if (intent?.action == ACTION_WAKE && job != null) return START_STICKY
        if (job == null) {
            job = scope.launch {
                launch {
                    Graph.runtime.state.collect { s ->
                        val text = when (s) {
                            is RuntimeState.Running -> "OpenCode ${s.version}, localhost:${Graph.prefs.serverPort}"
                            is RuntimeState.Crashed -> "Server crashed"
                            else -> "Starting server…"
                        }
                        getSystemService(NotificationManager::class.java).notify(ID, notification(text))
                    }
                }
                Graph.runtime.supervise()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private var closing: Job? = null

    /**
     * Swiped away from the recent apps: the server used to stay until Force Stop and drain the battery (issue #56).
     * What is running is finished first; twenty quiet seconds, since a cut-off task goes on by itself after a moment.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!Graph.prefs.stopOnSwipe || closing?.isActive == true) return
        closing = scope.launch {
            var quiet = 0
            while (quiet < 4) {
                kotlinx.coroutines.delay(5_000)
                if (Graph.chats.foreground || !Graph.prefs.stopOnSwipe) return@launch
                quiet = if (Graph.runtime.needed()) 0 else quiet + 1
            }
            Graph.runtime.rest()
        }
    }

    override fun onDestroy() {
        Graph.runtime.requestStop()
        Graph.runtime.stopLlama()
        Graph.runtime.stopDeep()
        wakeJob?.cancel(); wakeJob = null
        scope.cancel()
        wake?.let { if (it.isHeld) it.release() }
        wake = null; wakeHeld = false
        super.onDestroy()
    }

    /**
     * "Keep CPU awake" holds the wakelock while work actually runs, not all night idle: a lock held
     * forever drains the battery and gets the switch turned off, and then the CPU sleeps mid-task.
     * Busy means a chat running, the terminal alive or the server still starting; after two idle
     * minutes the lock goes. Each hold is timed (15 minutes) and renewed by the watcher while busy,
     * so a dead watcher can never pin the CPU awake. Called on start and whenever the switch moves.
     */
    private fun applyWake() {
        if (!Graph.prefs.keepAwake) {
            wakeJob?.cancel(); wakeJob = null
            wake?.let { if (it.isHeld) it.release() }
            wake = null; wakeUntil = 0L; wakeHeld = false
            return
        }
        if (wakeJob?.isActive == true) { wakeTick(); return }
        wakeTick()
        wakeJob = scope.launch {
            while (true) { kotlinx.coroutines.delay(15_000); wakeTick() }
        }
    }

    private fun wakeTick() {
        if (!Graph.prefs.keepAwake) { applyWake(); return }
        val busy = Graph.chats.statuses.value.isNotEmpty() || Graph.runtime.terminalAlive ||
            Graph.runtime.state.value is RuntimeState.Starting
        val now = System.currentTimeMillis()
        if (busy) {
            idleSince = 0L
            if (wake == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ocmobile:server").apply { setReferenceCounted(false) }
            }
            val w = wake!!
            if (!w.isHeld || wakeUntil - now < 60_000) {
                if (w.isHeld) w.release()
                w.acquire(15 * 60 * 1000L)
                wakeUntil = now + 15 * 60 * 1000L
            }
        } else {
            if (idleSince == 0L) idleSince = now
            if (now - idleSince > 120_000) {
                wake?.let { if (it.isHeld) it.release() }
                wakeUntil = 0L
            }
        }
        wakeHeld = wake?.isHeld == true
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, com.cl0de.app.data.I18n.t("OpenCode server"), NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ServerService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("OpenCode")
            .setContentText(com.cl0de.app.data.I18n.t(text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, com.cl0de.app.data.I18n.t("Stop"), stop).build())
            .build()
    }
}
