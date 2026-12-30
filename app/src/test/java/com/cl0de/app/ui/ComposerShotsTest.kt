package com.cl0de.app.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.cl0de.app.Graph
import com.cl0de.app.api.EventHub
import com.cl0de.app.api.OpenCodeApi
import com.cl0de.app.data.Catalog
import com.cl0de.app.data.ChatHub
import com.cl0de.app.data.Devices
import com.cl0de.app.data.Prefs
import com.cl0de.app.data.UsageTracker
import com.cl0de.app.runtime.RuntimeController
import com.cl0de.app.runtime.RuntimePaths
import com.cl0de.app.ui.components.ComposerHost
import com.cl0de.app.ui.components.ComposerState
import com.cl0de.app.ui.theme.Oc
import com.cl0de.app.ui.theme.OcTheme
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Cl0de input on a 1080px wide phone at 2.625 px per dp (a Pixel 9a), idle and open with a draft, to lay
 * next to the Claude app's screenshots pixel by pixel. Pictures go to app/build/shots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h923dp-420dpi")
class ComposerShotsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun wire() {
        val a = compose.activity.application
        Graph.app = a
        a.applicationInfo.nativeLibraryDir = a.filesDir.absolutePath
        Graph.prefs = Prefs(a).apply { colorMode = "dark"; modelId = "Sonnet 5.5"; providerId = "anthropic"; variant = "medium"; uiScale = "110" }
        Graph.paths = RuntimePaths(a)
        Graph.devices = Devices(Graph.prefs)
        Graph.api = OpenCodeApi(Graph.prefs)
        Graph.runtime = RuntimeController(a, Graph.paths, Graph.prefs, Graph.api)
        Graph.events = EventHub(Graph.api, Graph.runtime)
        Graph.chats = ChatHub(Graph.api, Graph.events, Graph.prefs)
        // the catalog first: the usage tracker asks it for the plan in use as soon as it is made
        Graph.catalog = Catalog(Graph.api, Graph.prefs, Graph.events)
        Graph.usage = UsageTracker(a, Graph.api, Graph.prefs, Graph.events)
    }

    private fun shot(name: String, text: String, offers: List<String> = emptyList()) {
        wire()
        val state = ComposerState().apply { input = androidx.compose.ui.text.input.TextFieldValue(text) }
        compose.setContent {
            OcTheme {
                Column(Modifier.fillMaxWidth().background(Oc.c.bg)) {
                    Spacer(Modifier.height(if (offers.isEmpty()) 20.dp else 60.dp))
                    ComposerHost(state, Nav(), busy = false, onSend = {}, onStop = {}, placeholder = "Ask Claude", onVoice = {}, suggestions = offers)
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
        compose.waitForIdle()
        val dir = File("build/shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun idle() = shot("composer-idle", "")

    /** The cloud's next step must stop before the mic, however long it is. */
    @Test fun offerShort() = shot("composer-offer-short", "", listOf("Добавь тёмную тему"))
    @Test fun offerLong() = shot("composer-offer-long", "", listOf("Добавь календарь в стиле macos"))
    @Test fun offerLongest() = shot("composer-offer-longest", "", listOf("Добавь календарь в стиле macos с напоминаниями, неделями и праздниками по странам"))

    /** The install screen mid-way: the first stage done, the second running. */
    @Test fun setup() {
        wire()
        compose.setContent { OcTheme { com.cl0de.app.ui.screens.SetupScreen(com.cl0de.app.runtime.RuntimeState.Installing("Unpacking Ubuntu", 0.42f)) } }
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(1500)
        File("build/shots").mkdirs()
        File("build/shots/setup.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The opening, a frame every 16ms (60 Hz), as the Claude app's was taken apart from a screen recording. */
    @Test fun frames() {
        wire()
        val state = ComposerState()
        compose.setContent {
            OcTheme {
                Column(Modifier.fillMaxWidth().background(Oc.c.bg)) {
                    Spacer(Modifier.height(20.dp))
                    ComposerHost(state, Nav(), busy = false, onSend = {}, onStop = {}, placeholder = "Ask Claude", onVoice = {})
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        state.input = androidx.compose.ui.text.input.TextFieldValue("Hello")
        val dir = File("build/shots").apply { mkdirs() }
        for (i in 0..12) {
            compose.mainClock.advanceTimeByFrame()
            File(dir, "frame-%02d.png".format(i)).outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun open() = shot("composer-open", "Hello")
}
