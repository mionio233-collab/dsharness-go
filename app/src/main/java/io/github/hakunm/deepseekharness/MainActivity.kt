package io.github.hakunm.deepseekharness

import android.content.Context
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import io.github.hakunm.deepseekharness.ui.DeepSeekHarnessApp
import io.github.hakunm.deepseekharness.ui.theme.DeepSeekHarnessTheme

class MainActivity : AppCompatActivity() {
    private val viewModel by viewModels<HarnessViewModel>()

    /**
     * 应用内语言在这里生效：首次启动默认中文，之后尊重「设置 → 语言」里的选择。
     * 不再使用 AppCompatDelegate.setApplicationLocales（在 Android 13+ 上实测无效）。
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeResult(intent)
        io.github.hakunm.deepseekharness.automation.AutomationScheduler(applicationContext).reconcile(
            io.github.hakunm.deepseekharness.automation.AutomationStore.get(applicationContext).state.value.tasks)
        setContent {
            val revision = AppLocale.revision
            val configuration = androidx.compose.ui.platform.LocalConfiguration.current
            val localized = androidx.compose.runtime.remember(revision, configuration) { AppLocale.wrap(this) }
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.activity.compose.LocalActivityResultRegistryOwner provides this@MainActivity,
                androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides this@MainActivity,
                androidx.activity.compose.LocalActivity provides this@MainActivity,
                androidx.compose.ui.platform.LocalContext provides localized,
                androidx.compose.ui.platform.LocalConfiguration provides localized.resources.configuration,
            ) {
                DeepSeekHarnessTheme {
                    val isLight = io.github.hakunm.deepseekharness.ui.theme.DswTheme.colors.isLight
                    androidx.compose.runtime.SideEffect {
                        val insets = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                        insets.isAppearanceLightStatusBars = isLight
                        insets.isAppearanceLightNavigationBars = isLight
                    }
                    DeepSeekHarnessApp(viewModel)
                }
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestHighRefreshRate()
    }

    /** Prefer the highest refresh-rate mode matching the current physical resolution (e.g. 120Hz LTPO). */
    private fun requestHighRefreshRate() {
        val activeDisplay = display ?: return
        val current = activeDisplay.mode
        val best = activeDisplay.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate }
            ?: return
        if (best.refreshRate > current.refreshRate) {
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = best.modeId
            }
        }
    }

    override fun onStart() {
        super.onStart()
        io.github.hakunm.deepseekharness.agent.PhoneAgentStatus.foreground.value = true
        viewModel.onAppForegrounded()
    }
    override fun onStop() {
        io.github.hakunm.deepseekharness.agent.PhoneAgentStatus.foreground.value = false
        super.onStop()
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeResult(intent)
    }
    private fun consumeResult(intent: android.content.Intent?) {
        DeepLinkNavigation.consume(intent)
        io.github.hakunm.deepseekharness.automation.AutomationNavigation.consume(intent)
        ChatNotifications.consume(intent)
        val token = intent?.getLongExtra(io.github.hakunm.deepseekharness.agent.PhoneConversationReturn.EXTRA, -1L) ?: return
        io.github.hakunm.deepseekharness.agent.PhoneConversationReturn.consume(token)
        intent.removeExtra(io.github.hakunm.deepseekharness.agent.PhoneConversationReturn.EXTRA)
    }
}
