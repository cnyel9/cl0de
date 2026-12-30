package com.cl0de.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cl0de.app.Graph
import com.cl0de.app.data.DeepModels
import com.cl0de.app.data.SDeep
import com.cl0de.app.ui.theme.Ic
import com.cl0de.app.ui.theme.Oc

/**
 * The chat-only info strip in chat: while a Deep model is selected, a thin pill
 * (AccessBanner's shape) states that the provider is everyday chat, not an
 * agent. It hides itself for any other provider. Dismissal is remembered per
 * provider only (not per model, and deliberately NOT persisted like the access
 * banner's): closing it silences it until the selection leaves Deep and comes
 * back, or the app process restarts. The text is never truncated: it wraps to
 * as many lines as it needs so the whole notice is always readable.
 */
@Composable
fun DeepInfoBanner() {
    val c = Oc.c
    val prefs = Graph.prefs
    var dismissed by remember(prefs.providerId) { mutableStateOf(false) }
    if (prefs.providerId != DeepModels.ID || dismissed) return
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(CircleShape).background(c.surface).border(1.dp, c.border, CircleShape)
            .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ico(Ic.Chat, tint = c.textDim, size = 17.dp); Spacer(Modifier.width(10.dp))
        Txt(SDeep.chatOnly, Modifier.weight(1f), size = 14.sp)
        IconBtn(Ic.Close, { dismissed = true }, tint = c.textDim, size = 38.dp, iconSize = 18.dp)
    }
}
