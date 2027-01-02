package com.cl0de.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cl0de.app.ui.theme.Ic
import com.cl0de.app.ui.theme.Mo
import com.cl0de.app.ui.theme.Oc
import com.cl0de.app.ui.theme.rememberMotionEnabled
import kotlinx.coroutines.launch

/** One thing a version brought: an icon, a short name and a line saying what it does for you. */
class Feature(val icon: ImageVector, val title: String, val text: String)

/** The features of each version for [WhatsNewPage]; older versions only have plain lines in WhatsNew.notes. */
object WhatsNewFeatures {
    val byVersion: Map<String, List<Feature>> by lazy {
        mapOf(
            "0.1.2" to listOf(
                Feature(Ic.Edit, "Edit code and use Git", "Open a file from Files or a reply and edit it in Cl0de. Git shows each changed file with its diff, stage and commit only what you pick, pull, push and fetch, and secret files like .env are kept out of commits"),
                Feature(Ic.Puzzle, "Connectors in one tap", "Context7 and DeepWiki connect at once, GitHub read-only with your own token, and Fetch, Memory and Sequential Thinking install their runtime on the phone when you tap. The agent can also photograph a preview page and read its console errors"),
                Feature(Ic.Bot, "Other agents, your accounts", "Codex, Claude Code and Antigravity install from their official sources and open in the terminal, where you sign in with your own account. DeepSeek models stay in the model menu, no heavy harness on the phone"),
                Feature(Ic.Phone, "Build Android apps here", "Install the build kit once, then build a plain Java app or wrap a web page into an APK and install it from Cl0de. No Gradle, Kotlin or Compose on the phone, and the page says so plainly"),
                Feature(Ic.Undo, "Take back a task", "Under a reply that changed files, one quiet line says how many. Look at the diff, or put the files back as they were before the task, and bring the changes forward again. The chat itself stays"),
                Feature(Ic.Zap, "Light mode and honest fixes", "One switch in Settings turns off animation and effects for a slow phone. Chat search says when it is searching and when it can only search titles, and a server that cannot start now says how many tries it made and why"),
                Feature(Ic.Shield, "No more parcel crash", "Sharing or copying a very long reply, a big notification, or a large home-screen widget could crash the app. Those are now cut to a safe size at the door, and the cut is said out loud"),
            ),
            "0.1.1" to listOf(
                Feature(Ic.Mic, "Speak, and it writes", "Offline dictation with TinyASR: words appear as you say them, no internet needed. The first tap downloads the Indonesian pack, 29.9 MB, and a dictionary keeps names written your way"),
                Feature(Ic.Terminal, "A real terminal", "In the side menu: a full terminal in the phone's Ubuntu, with ESC, CTRL and ALT keys, and buttons to start, restart or stop the OpenCode server"),
                Feature(Ic.Shield, "Backup for a new phone", "One file with your chats and settings, in two kinds: complete, with a clear warning that it holds your keys, or without keys"),
                Feature(Ic.Refresh, "Models step in for each other", "When Deep or a free model runs out or fails, the chat moves to the other by itself and tells you. An expired OpenCode key also heals itself"),
                Feature(Ic.Moon, "Work goes on with the screen off", "Long tasks keep running while the phone is locked, and a notification tells you when they finish or need your yes"),
                Feature(Ic.Check, "Smaller and in Indonesian", "The app starts in Indonesian, Deep is the first model on a fresh install, setup downloads resume after a dropped connection, and the APK shrank from 17.5 MB to about 7 MB"),
            ),
        )
    }
}

/** A version with a name of its own: shown big instead of "What's new". */
val WhatsNewHeadline = emptyMap<String, String>()

/** "What's new" opened by hand from About: shows the newest version's page again. */
object WhatsNewUi { var open by androidx.compose.runtime.mutableStateOf(false) }

/**
 * What's new after an update, in the almost way: the version's sign (a ball of dots with a moon on its ring) on
 * top, the version, then plain lines, a name and what it does, and one button at the bottom. No colors, no tiles.
 */
@Composable
fun WhatsNewPage(version: String, features: List<Feature>, onDone: () -> Unit) {
    val c = Oc.c
    val scope = rememberCoroutineScope()
    val motion = rememberMotionEnabled()
    val enter = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(Mo.SCREEN, easing = Mo.Out)) }
    fun close() = scope.launch { if (motion) enter.animateTo(0f, tween(Mo.SMALL, easing = Mo.Out)); onDone() }
    BackHandler { close() }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = enter.value }.background(c.bg)
            .clickable(remember { MutableInteractionSource() }, null) {},
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 140.dp)
                .graphicsLayer { translationY = (1f - enter.value) * 24.dp.toPx() },
        ) {
            // the octopus of this version's picture shows the new things itself
            if (version == "0.1.2") { Spacer(Modifier.height(20.dp)); OctopusDemo(Modifier.riseIn(0)); Spacer(Modifier.height(24.dp)) }
            else OrbitMark(Modifier.fillMaxWidth().height(260.dp).riseIn(0), dot = c.text.copy(alpha = 0.62f), line = c.text.copy(alpha = 0.16f))
            Txt(version, Modifier.riseIn(0), size = 14.sp, color = c.textDim, raw = true)
            Spacer(Modifier.height(4.dp))
            val headline = WhatsNewHeadline[version]
            if (headline != null) Txt(headline, Modifier.riseIn(0), size = 44.sp, weight = FontWeight.SemiBold, lineHeight = 48.sp, raw = true)
            else Txt("What's new", Modifier.riseIn(0), size = 30.sp, weight = FontWeight.SemiBold)
            Spacer(Modifier.height(26.dp))
            features.forEachIndexed { i, f ->
                Column(Modifier.fillMaxWidth().padding(bottom = 20.dp).riseIn(i + 1, 12.dp)) {
                    Txt(f.title, size = 16.sp, weight = FontWeight.Medium, lineHeight = 21.sp)
                    Spacer(Modifier.height(2.dp))
                    Txt(f.text, size = 15.sp, color = c.textDim, lineHeight = 21.sp)
                }
            }
        }
        // the button stays at the thumb, the list fades out under it on the page's own color
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(0f to c.bg.copy(alpha = 0f), 0.35f to c.bg, 1f to c.bg))
                .navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 36.dp, bottom = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Pill("Got it", { close() }, Modifier.widthIn(max = 512.dp).fillMaxWidth().riseIn(features.size + 1))
        }
    }
}
