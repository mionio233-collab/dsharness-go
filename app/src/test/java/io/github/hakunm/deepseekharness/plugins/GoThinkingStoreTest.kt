package io.github.hakunm.deepseekharness.plugins

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import io.github.hakunm.deepseekharness.BuildConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoThinkingStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context get() = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getFilesDir(): File = temporary.root
    }
    private fun open() = GoPluginStore(context).also { store ->
        runBlocking { withTimeout(5000) { store.ready.first { it } } }
    }
    private fun plugin(width: Int = 128, height: Int = 64): GoPlugin {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bitmap.recycle()
        return GoPlugin("test.rice", "干饭", author = "Test", minAppVersion = 10010,
            thinking = GoThinkingStatus(Base64.encodeToString(bytes, Base64.NO_WRAP), 2, 1,
                listOf(100, 100), "干饭中，用时{duration}"))
    }

    @Test fun enableDisablePauseAndReloadKeepThinkingSeparateFromPets() {
        val store = open()
        val rice = plugin()
        val other = rice.copy(id = "test.other")
        val pet = GoPlugin("test.pet", "Pet", author = "Test", pet = GoPet())
        listOf(rice, other, pet).forEach { store.install(it) }
        assertTrue(store.state.value.active().isEmpty())
        store.setEnabled(rice.id, true); store.setEnabled(pet.id, true); store.setEnabled(other.id, true)
        assertEquals(setOf(other.id, pet.id), open().state.value.active().map { it.id }.toSet())
        store.safeMode(true); assertTrue(open().state.value.active().isEmpty())
        store.safeMode(false); store.setEnabled(other.id, false)
        assertEquals(listOf(pet.id), open().state.value.active().map { it.id })
    }

    @Test fun invalidRasterOrNonSquareCellsCannotReplaceEnabledPlugin() {
        val store = open()
        val good = plugin()
        store.install(good); store.setEnabled(good.id, true)
        listOf(plugin(129, 64), plugin(128, 63), plugin(16, 8),
            good.copy(thinking = good.thinking!!.copy(imageBase64 = "c3ByaXRl"))).forEach {
            assertThrows(IllegalArgumentException::class.java) { store.install(it.copy(version = 2)) }
            assertEquals(listOf(good), store.state.value.active())
        }
    }

    @Test fun bundledVideoPackageInstallsDecodesAndKeepsMatchingEndpoints() {
        val app = RuntimeEnvironment.getApplication()
        val rice = app.assets.open("go-marketplace/go.official.rice.thinking.json").use {
            GoPluginFormat.decode(it.bufferedReader().readText(), BuildConfig.VERSION_CODE)
        }
        val animation = rice.thinking!!
        assertEquals(159, animation.frameDurations.size)
        assertEquals(6623, animation.frameDurations.sum())
        assertEquals(10011, rice.minAppVersion)
        val bytes = Base64.decode(animation.imageBase64, Base64.DEFAULT)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)!!
        try {
            assertEquals(1976, bitmap.width)
            assertEquals(1976, bitmap.height)
            val first = IntArray(152 * 152)
            val last = IntArray(first.size)
            val chewing = IntArray(first.size)
            bitmap.getPixels(first, 0, 152, 0, 0, 152, 152)
            bitmap.getPixels(last, 0, 152, 158 % 13 * 152, 158 / 13 * 152, 152, 152)
            bitmap.getPixels(chewing, 0, 152, 63 % 13 * 152, 63 / 13 * 152, 152, 152)
            assertArrayEquals(first, last)
            assertFalse(first.contentEquals(chewing))
        } finally { bitmap.recycle() }
        val store = open()
        store.install(rice)
        store.setEnabled(rice.id, true)
        assertEquals(rice, open().state.value.active().single())
    }
}
