package io.github.hakunm.deepseekharness.agent

import android.content.res.Configuration
import android.os.PowerManager
import android.view.Display
import android.view.WindowManager
import android.widget.TextView
import io.github.hakunm.deepseekharness.R
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneOverlayCrashTest {
    @Test fun allActionsHaveChineseAndEnglishLabelsInEnumOrder() {
        val context = RuntimeEnvironment.getApplication()
        for (locale in listOf(Locale.ENGLISH, Locale.SIMPLIFIED_CHINESE)) {
            val localized = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(locale) })
            val labels = localized.resources.getStringArray(R.array.phone_overlay_actions)
            assertEquals(PhoneStatusAction.entries.size, labels.size)
            for (action in PhoneStatusAction.entries) assertEquals(labels[action.ordinal], phoneOverlayActionTitle(localized, action))
            assertEquals(if (locale == Locale.ENGLISH) "Long pressing a control" else "长按页面控件", labels[PhoneStatusAction.LONG_PRESS.ordinal])
            assertEquals(if (locale == Locale.ENGLISH) "Dragging a control" else "拖动页面控件", labels[PhoneStatusAction.DRAG.ordinal])
            assertEquals(if (locale == Locale.ENGLISH) "Going back" else "返回上一页", labels[PhoneStatusAction.BACK.ordinal])
            assertEquals(if (locale == Locale.ENGLISH) "Returning home" else "返回桌面", labels[PhoneStatusAction.HOME.ordinal])
        }
    }

    @Test fun renderBackHomeAndNewActionsDoesNotCrashMainThread() {
        val service = Robolectric.buildService(PhoneControlService::class.java).create().get()
        shadowOf(service.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        @Suppress("DEPRECATION")
        shadowOf(service.getSystemService(WindowManager::class.java).defaultDisplay).setState(Display.STATE_ON)
        PhoneOverlaySettings(service).enable(true)
        val overlay = PhoneStatusOverlay(service)
        try {
            val current = PhoneStatusOverlay::class.java.getDeclaredField("current").apply { isAccessible = true }
            val view = PhoneStatusOverlay::class.java.getDeclaredField("view").apply { isAccessible = true }
            for (action in PhoneStatusAction.entries) {
                current.set(overlay, PhoneStatus(1, PhoneSource.PREVIEW, PhonePhase.EXECUTING, action))
                overlay.maskForCapture(false) // Executes the production render path, including old index=10 crash.
                val text = view.get(overlay) as TextView
                assertTrue(text.text.isNotBlank())
            }
        } finally { overlay.close(); PhoneOverlaySettings(service).enable(false); service.onDestroy() }
    }

    @Test fun windowTokenAndSecurityRejectionsRecoverButProgrammingErrorsEscape() {
        phoneWindowOperation { throw WindowManager.BadTokenException() }
        phoneWindowOperation { throw SecurityException() }
        val bug = ArrayIndexOutOfBoundsException("unexpected")
        try { phoneWindowOperation { throw bug }; fail("must propagate") }
        catch (actual: ArrayIndexOutOfBoundsException) { assertSame(bug, actual) }
    }
}
