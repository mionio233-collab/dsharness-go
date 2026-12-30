package io.github.hakunm.deepseekharness.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable

/** Shared above account/settings branches so signing in does not discard the originating page. */
@Stable
class SettingsNavigation internal constructor(initial: List<String> = listOf("home")) {
    private var pages by mutableStateOf(initial.ifEmpty { listOf("home") })
    val current: String get() = pages.last()

    fun open(page: String) { if (page != current) pages = pages + page }
    fun reset() { pages = listOf("home") }
    fun back(): Boolean {
        if (pages.size == 1) return false
        pages = pages.dropLast(1)
        return true
    }

    companion object {
        val Saver = listSaver<SettingsNavigation, String>(save = { it.pages }, restore = { SettingsNavigation(it) })
    }
}

@Composable
fun rememberSettingsNavigation(): SettingsNavigation = rememberSaveable(saver = SettingsNavigation.Saver) { SettingsNavigation() }
