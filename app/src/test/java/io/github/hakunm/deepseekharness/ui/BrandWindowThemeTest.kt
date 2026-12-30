package io.github.hakunm.deepseekharness.ui

import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import io.github.hakunm.deepseekharness.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 32])
class BrandWindowThemeTest {
    @Test
    fun pageWindowBackgroundIsSolidWithoutBrandArtwork() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_DeepSeekHarness)
        val attributes = context.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
        try {
            assertTrue("Page windows must not retain splash artwork", attributes.getDrawable(0) is ColorDrawable)
        } finally {
            attributes.recycle()
        }
    }

    @Test
    @Config(sdk = [32])
    fun systemSplashStillUsesTheLauncherIcon() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_DeepSeekHarness)
        val attributes = context.obtainStyledAttributes(intArrayOf(android.R.attr.windowSplashScreenAnimatedIcon))
        try {
            assertEquals(R.mipmap.ic_launcher, attributes.getResourceId(0, 0))
        } finally {
            attributes.recycle()
        }
    }
}
