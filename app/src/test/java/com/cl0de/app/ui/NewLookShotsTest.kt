package com.cl0de.app.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.cl0de.app.Graph
import com.cl0de.app.api.Caps
import com.cl0de.app.api.EventHub
import com.cl0de.app.api.Limit
import com.cl0de.app.api.ModelInfo
import com.cl0de.app.api.OpenCodeApi
import com.cl0de.app.api.ProviderInfo
import com.cl0de.app.data.Catalog
import com.cl0de.app.data.ChatHub
import com.cl0de.app.data.Devices
import com.cl0de.app.data.Prefs
import com.cl0de.app.data.UsageTracker
import com.cl0de.app.runtime.RuntimeController
import com.cl0de.app.runtime.RuntimePaths
import com.cl0de.app.ui.components.ModelCard
import com.cl0de.app.ui.screens.WelcomeStep
import com.cl0de.app.ui.theme.Oc
import com.cl0de.app.ui.theme.OcTheme
import java.io.File
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The new welcome (with its little chat played to the end) and the model cards, at 360 and 411 dp. Pictures go to app/build/shots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class NewLookShotsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun wire() {
        val a = compose.activity.application
        Graph.app = a
        a.applicationInfo.nativeLibraryDir = a.filesDir.absolutePath
        Graph.prefs = Prefs(a).apply { colorMode = "dark"; modelId = "deepseek-v4.1-flash"; providerId = "opencode" }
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

    private fun save(name: String) {
        val dir = File("build/shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun model(id: String, name: String, ctx: Long, input: Double, think: Boolean, images: Boolean) = ModelInfo(
        id, name, capabilities = Caps(reasoning = think, input = com.cl0de.app.api.Modalities(text = true, image = images)), limit = Limit(ctx),
        cost = buildJsonObject { put("input", JsonPrimitive(input)); put("output", JsonPrimitive(input * 4)) },
    )

    private fun cards(name: String) {
        wire()
        compose.setContent {
            OcTheme {
                Column(Modifier.fillMaxWidth().background(Oc.c.surfaceHigh).padding(vertical = 10.dp)) {
                    ModelCard("opencode", model("deepseek-v4.1-flash", "DeepSeek V4.1 Flash", 128_000, 0.27, true, false), selected = true, pinned = true, onLong = {}) {}
                    ModelCard("anthropic", model("claude-sonnet-5-5", "Claude Sonnet 5.5", 1_000_000, 3.0, true, true), selected = false, pinned = false, onLong = {}) {}
                    ModelCard("openai", model("gpt-free", "GPT Mini Free", 200_000, 0.0, false, true), selected = false, pinned = false, onLong = {}) {}
                }
            }
        }
        compose.waitForIdle()
        save(name)
    }

    private fun welcome(name: String) {
        wire()
        compose.mainClock.autoAdvance = false
        compose.setContent { OcTheme { Box(Modifier.fillMaxSize().background(Oc.c.bg)) { WelcomeStep() } } }
        compose.mainClock.advanceTimeBy(8_000)
        save(name)
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun cardsNarrow() = cards("models-360dp")

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun cardsNormal() = cards("models-411dp")

    @Test @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun welcomeNormal() = welcome("welcome-411dp")

    @Test @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun welcomeSmall() = welcome("welcome-360x640dp")
}
