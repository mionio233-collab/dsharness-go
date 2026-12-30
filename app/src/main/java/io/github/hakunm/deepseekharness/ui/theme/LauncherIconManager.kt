package io.github.hakunm.deepseekharness.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.Color

/**
 * Switchable Android launcher icons ported from ccch1mneyyy/dsh-go (`LauncherIcons.kt`):
 * 雾蓝 (mist), 夜幕 (night), 霜白 (frost), 墨 (ink).
 * Keeps the active task alive while switching icons by enabling the target alias first
 * and resetting non-manifest-default aliases back to DEFAULT rather than DISABLED.
 */
enum class DshLauncherIcon(
    val id: String,
    val labelZh: String,
    val aliasSuffix: String,
    val gradTop: Color,
    val gradBottom: Color,
    val glyphColor: Color,
    val isLightBg: Boolean,
) {
    MIST(
        id = "mist",
        labelZh = "雾蓝",
        aliasSuffix = ".LauncherMistAlt",
        gradTop = Color(0xFF9AB0E8),
        gradBottom = Color(0xFF405AAD),
        glyphColor = Color(0xFFF5F8FF),
        isLightBg = false,
    ),
    NIGHT(
        id = "night",
        labelZh = "夜幕",
        aliasSuffix = ".LauncherNight",
        gradTop = Color(0xFF2C3D6C),
        gradBottom = Color(0xFF0C122D),
        glyphColor = Color(0xFFF5F8FF),
        isLightBg = false,
    ),
    FROST(
        id = "frost",
        labelZh = "霜白",
        aliasSuffix = ".LauncherFrost",
        gradTop = Color(0xFFFCFDFF),
        gradBottom = Color(0xFFDDE5F8),
        glyphColor = Color(0xFF36519E),
        isLightBg = true,
    ),
    INK(
        id = "ink",
        labelZh = "墨",
        aliasSuffix = ".LauncherInk",
        gradTop = Color(0xFF292B30),
        gradBottom = Color(0xFF0D0E11),
        glyphColor = Color(0xFFF5F7FB),
        isLightBg = false,
    );

    companion object {
        private const val ORIGINAL_ALIAS = ".LauncherMist"

        fun fromId(id: String?): DshLauncherIcon = entries.firstOrNull { it.id == id } ?: MIST

        fun apply(context: Context, icon: DshLauncherIcon): Boolean = runCatching {
            val pm = context.packageManager
            val pkg = context.packageName
            val originalComp = ComponentName(pkg, pkg + ORIGINAL_ALIAS)
            val targetComp = if (icon == MIST) {
                // Prefer ORIGINAL if still enabled, else MIST_ALT
                val origState = pm.getComponentEnabledSetting(originalComp)
                if (origState != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) originalComp
                else ComponentName(pkg, pkg + MIST.aliasSuffix)
            } else {
                ComponentName(pkg, pkg + icon.aliasSuffix)
            }

            // 1. Enable target first so the app always has a valid launcher entry
            val targetEnableState = if (targetComp == originalComp) {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }
            pm.setComponentEnabledSetting(targetComp, targetEnableState, PackageManager.DONT_KILL_APP)

            // 2. Turn off all other aliases
            entries.forEach { other ->
                val comp = ComponentName(pkg, pkg + other.aliasSuffix)
                if (comp != targetComp) {
                    pm.setComponentEnabledSetting(
                        comp,
                        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
            if (targetComp != originalComp) {
                pm.setComponentEnabledSetting(
                    originalComp,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
            true
        }.getOrDefault(false)
    }
}
