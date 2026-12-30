package com.cl0de.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import com.cl0de.app.Graph
import com.cl0de.app.api.QuestionItem
import com.cl0de.app.api.QuestionReq
import com.cl0de.app.data.Devices
import com.cl0de.app.data.I18n
import com.cl0de.app.data.Prefs
import com.cl0de.app.runtime.RuntimePaths
import com.cl0de.app.ui.screens.QuestionPanel
import com.cl0de.app.ui.theme.OcTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class QuestionPanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val question = QuestionReq(
        id = "q1",
        sessionID = "s1",
        questions = listOf(
            QuestionItem(question = "First question", header = "", options = emptyList(), multiple = false, custom = true),
            QuestionItem(question = "Second question", header = "", options = emptyList(), multiple = false, custom = true),
        ),
    )

    @Before fun wire() {
        val a = compose.activity.application
        a.applicationInfo.nativeLibraryDir = a.filesDir.absolutePath
        Graph.app = a
        Graph.prefs = Prefs(a).apply { colorMode = "dark" }
        Graph.paths = RuntimePaths(a)
        Graph.devices = Devices(Graph.prefs)
        I18n.lang = "en"
    }

    @After fun back() { I18n.lang = "system" }

    private fun typeAndPressEnter(text: String) {
        compose.onNode(hasSetTextAction()).performClick()
        compose.onNode(hasSetTextAction()).performTextInput(text)
        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
    }

    @Test fun alwaysModeSendsOnEnter() {
        Graph.prefs.enterKeyModeValue = "always"
        compose.setContent { OcTheme { QuestionPanel(question, null) } }
        compose.waitForIdle()
        typeAndPressEnter("hello")
        compose.onNodeWithText("Second question").assertExists()
    }

    @Test fun neverModeDoesNotSendOnEnter() {
        Graph.prefs.enterKeyModeValue = "never"
        compose.setContent { OcTheme { QuestionPanel(question, null) } }
        compose.waitForIdle()
        typeAndPressEnter("hello")
        compose.onNodeWithText("Second question").assertDoesNotExist()
    }
}
