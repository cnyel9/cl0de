package com.cl0de.app.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.Color
import com.cl0de.app.R

class AppIcon(val id: String, val label: String, val component: String, val bg: Color, val fgRes: Int)

/** The app's icon set: each one is a separate activity-alias in the manifest. */
object AppIcons {
    // only Cl0de's own: plain on black and on white, and the winter pair, which is picked by hand and never switched to by itself
    val all = listOf(
        // the alias everyone starts with shows the plain cloud; "cloud_dark" is the winter one (the ids stay, the pictures swapped)
        AppIcon("look_cloud", "Cl0de", "com.cl0de.app.IconLookCloud", Color(0xFF000000), R.drawable.ic_fg_look_cloud),
        AppIcon("cloud_light", "Cl0de, light", "com.cl0de.app.IconCloudLight", Color(0xFFF4F5F7), R.drawable.ic_fg_cloud_light),
        AppIcon("cloud_dark", "Cl0de, winter", "com.cl0de.app.IconCloudDark", Color(0xFF000000), R.drawable.ic_fg_look_cloud_winter),
        AppIcon("cloud_light_winter", "Cl0de, winter light", "com.cl0de.app.IconCloudLightWinter", Color(0xFFF4F5F7), R.drawable.ic_fg_cloud_light_winter),
    )

    /**
     * An icon that was taken out reads as plain Cl0de. Its alias stays in the manifest showing the Cl0de
     * icon, so the launcher entry keeps working and nothing is switched (switching drops shortcuts on some launchers).
     */
    fun current(id: String): String = if (all.any { it.id == id }) id else "look_cloud"

    const val DEFAULT = "look_cloud"

    /** Aliases of the icons that were taken out: still in the manifest, switched off whenever an icon is picked. */
    private val gone = listOf(
        "Terracotta", "Classic", "Blue", "Cream", "CreamBlue", "Graphite", "Green", "Mustard", "Pink", "Teal", "Violet",
        "LookClaude", "LookTerminal", "LookDesktop", "LookHairline", "LookChatgpt", "LookKimi", "LookNotebook",
    ).map { "com.cl0de.app.Icon$it" }

    /** Enables the chosen alias and disables the rest; the app doesn't restart. */
    fun apply(ctx: Context, id: String) {
        val pm = ctx.packageManager
        // Enable the new one first, then disable the old ones: otherwise for a moment there's no entry point at all.
        all.sortedByDescending { it.id == id }.forEach { icon ->
            val state = if (icon.id == id) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            pm.setComponentEnabledSetting(ComponentName(ctx, icon.component), state, PackageManager.DONT_KILL_APP)
        }
        gone.forEach { runCatching { pm.setComponentEnabledSetting(ComponentName(ctx, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) } }
    }
}
