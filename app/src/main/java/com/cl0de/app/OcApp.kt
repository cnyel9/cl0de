package com.cl0de.app

import com.cl0de.app.data.Sync
import coil3.request.allowHardware
import com.cl0de.app.data.BugReport
import com.cl0de.app.runtime.OcUpdater
import com.cl0de.app.data.I18n
import com.cl0de.app.data.Integrations
import com.cl0de.app.data.LangMaker
import android.app.Application
import com.cl0de.app.api.EventHub
import com.cl0de.app.api.OpenCodeApi
import com.cl0de.app.data.Brain
import com.cl0de.app.data.Catalog
import com.cl0de.app.data.DeepModels
import com.cl0de.app.data.LiveNotify
import com.cl0de.app.data.PhoneBridge
import com.cl0de.app.data.PhoneControl
import com.cl0de.app.data.Widgets
import com.cl0de.app.data.Devices
import com.cl0de.app.data.ChatHub
import com.cl0de.app.data.Memory
import com.cl0de.app.data.Prefs
import com.cl0de.app.data.Scheduler
import com.cl0de.app.data.UsageTracker
import com.cl0de.app.runtime.RuntimeController
import com.cl0de.app.runtime.RuntimePaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.cl0de.app.data.Vault

class OcApp : Application() {
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    override fun onCreate() {
        // our own toolbar over selected text (Copy / Select all / Reply / Read aloud), via LocalTextToolbar
        androidx.compose.foundation.ComposeFoundationFlags.isNewContextMenuEnabled = false
        super.onCreate()
        // pictures the processor can draw too: ScreenGuard needs that, and a chip-only one would crash it
        coil3.SingletonImageLoader.setSafe { ctx -> coil3.ImageLoader.Builder(ctx).allowHardware(false).build() }
        Graph.init(this)
    }
}

/** Single place where dependencies are wired up: the app is small, no DI framework needed. */
object Graph {
    lateinit var app: Application
    // one failed background job (a dropped connection, a file gone) shows as a toast instead of closing the app
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.e("Cl0de", "background job failed", e) // i18n-ignore
        if (::chats.isInitialized) chats.toasts.tryEmit(e.message?.take(200) ?: "Something went wrong")
    })
    lateinit var prefs: Prefs
    /** False in UI previews, where the app never started. */
    fun isPrefsReady() = ::prefs.isInitialized
    lateinit var paths: RuntimePaths
    lateinit var runtime: RuntimeController
    lateinit var devices: Devices
    lateinit var api: OpenCodeApi
    lateinit var events: EventHub
    lateinit var chats: ChatHub
    lateinit var usage: UsageTracker
    lateinit var catalog: Catalog
    lateinit var ocUpdater: OcUpdater

    fun init(a: Application) {
        app = a
        BugReport.recordCrashes(a)
        prefs = Prefs(a)
        LangMaker.load()
        I18n.lang = prefs.language
        paths = RuntimePaths(a)
        // the ad build's demo chats live outside git; by name, so a clean checkout builds without them
        if (BuildConfig.DEMO) runCatching { Class.forName("com.cl0de.app.DemoSeed").let { it.getMethod("apply", Application::class.java).invoke(it.getField("INSTANCE").get(null), a) } }
        devices = Devices(prefs)
        api = OpenCodeApi(prefs)
        runtime = RuntimeController(a, paths, prefs, api)
        // a fresh install gets the welcome even when Android brought the settings back from its backup (they carry
        // "onboarded" from the old install, so the first launch went straight to the home screen). An update doesn't
        // count: only an install whose first and last install times are the same. The mark lives outside the backup.
        val install = a.getSharedPreferences("install", android.content.Context.MODE_PRIVATE)
        if (!install.getBoolean("seen", false)) {
            runCatching { a.packageManager.getPackageInfo(a.packageName, 0) }.getOrNull()?.let { if (it.firstInstallTime == it.lastUpdateTime) prefs.onboarded = false }
            install.edit().putBoolean("seen", true).apply()
        }
        // people who used the app before the welcome screen existed don't see it again
        if (!prefs.onboarded && paths.rootfsReady && prefs.loginSeen) prefs.onboarded = true
        // no local server on this phone: no sign-in screen for it, but the welcome is shown (it used to be skipped,
        // which left these phones without one; those that skipped it and never gave a name get it once now)
        if (!paths.localSupported) {
            prefs.loginSeen = true
            if (!prefs.welcomeOffered) { if (prefs.userName.isBlank()) prefs.onboarded = false; prefs.welcomeOffered = true }
        }
        // a fresh install starts on Deep (chat, no account needed): seeded here, synchronously, because
        // Deep registers with the server asynchronously and the catalog's first refresh would otherwise
        // plant a free model before Deep ever appears. deepSeedPending guards the seed until registration
        // is proven (Catalog.ensureSelection, DeepModels.syncProvider). Every condition keeps an existing
        // user untouched: onboarded, a model or default already chosen (also what an Auto Backup restore
        // brings back), signed in, Deep disconnected by hand, or a phone without a local server.
        if (!prefs.onboarded && paths.localSupported && !prefs.hasModel && prefs.defaultModel.isBlank() &&
            !prefs.deepDisabled && prefs.signedIn.isBlank()) {
            prefs.providerId = DeepModels.ID
            prefs.modelId = DeepModels.DEFAULT_MODEL
            prefs.variant = ""
            prefs.defaultModel = DeepModels.ID + "\t" + DeepModels.DEFAULT_MODEL + "\t"
            prefs.deepSeedPending = true
        }
        events = EventHub(api, runtime)
        chats = ChatHub(api, events, prefs)
        // the catalog first: the usage tracker asks it for the plan of the model in use as soon as it's made
        catalog = Catalog(api, prefs, events)
        usage = UsageTracker(a, api, prefs, events)
        events.start(scope)
        chats.start()
        catalog.start()
        usage.start()
        ocUpdater = OcUpdater(runtime, scope).also { it.start() }
        Sync.start(a)
        Scheduler.load(a)
        PhoneBridge.start()
        PhoneControl.start()
        scope.launch(Dispatchers.IO) { Widgets.load() }
        LiveNotify.start()
        // the server is up: connect the "phone" MCP to it (the config entry changes only when needed)
        scope.launch { runtime.state.collect { if (it is com.cl0de.app.runtime.RuntimeState.Running) PhoneBridge.register() } }
        Memory.sync()
        if (paths.rootfsReady) Brain.install()
        Vault.restore()
        Vault.reconcileAccount()
        scope.launch(Dispatchers.IO) { while (true) { Vault.save(); Vault.reconcileAccount(); delay(30_000) } }
        // a language being made (or changed) in a chat shows up within seconds
        scope.launch(Dispatchers.IO) { while (true) { runCatching { LangMaker.pull() }; delay(4_000) } }
        scope.launch(Dispatchers.IO) { Integrations.installSkill(); Integrations.watch() }
    }
}
