package io.github.hakunm.deepseekharness.ui

import androidx.compose.runtime.Composable

/** Shared navigation entry for local and paired clients. */
@Composable
fun CommunityPluginsScreen(onBack: (() -> Unit)? = null, onOpenDesktop: (() -> Unit)? = null) {
    GoPluginHubScreen(onBack, onOpenDesktop)
}
