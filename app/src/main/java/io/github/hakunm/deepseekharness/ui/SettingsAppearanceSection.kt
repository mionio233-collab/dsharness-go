package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.ui.theme.DshThemeSettingsContent

/**
 * Unified Theme & Appearance Settings page inside SettingsScreen,
 * directly matching ccch1mneyyy/dsh-go's 主题 page (Image 4) + Apple Liquid Glass & plugins.
 */
@Composable
internal fun SettingsAppearanceSection() {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("settings-appearance-page"),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        DshThemeSettingsContent(showLiquidGlassAndPlugins = true)
    }
}
