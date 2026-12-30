package io.github.hakunm.deepseekharness.local

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.net.Uri
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Base64

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class LocalAttachmentStoreTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val testDirectory = File(base.cacheDir, "attachment-tests-${java.util.UUID.randomUUID()}").apply { mkdirs() }
    private val provider = TestAttachmentProvider().apply {
        attachInfo(base, ProviderInfo().apply { authority = "io.github.hakunm.deepseekharness.testattachments" })
    }
    private val context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = testDirectory
        override fun getContentResolver(): ContentResolver = ContentResolver.wrap(provider)
        override fun checkUriPermission(uri: Uri?, pid: Int, uid: Int, modeFlags: Int): Int = PackageManager.PERMISSION_GRANTED
    }
    private val uri = Uri.parse("content://io.github.hakunm.deepseekharness.testattachments/item")

    @After
    fun tearDown() {
        testDirectory.deleteRecursively()
        TestAttachmentProvider.setPayload("attachment", "application/octet-stream", ByteArray(0))
    }

    @Test
    fun importsUnknownSizeUtf8TextIntoPrivateStorageWithSanitizedName() = runBlocking {
        TestAttachmentProvider.setPayload(
            name = "../notes?.txt",
            mime = "application/octet-stream",
            bytes = "hello from picker".toByteArray(),
            includeSize = false,
        )

        val attachment = LocalAttachmentStore(context).`import`(uri)
        val stored = File(attachment.localPath)

        assertEquals("notes_.txt", attachment.name)
        assertEquals("text/plain", attachment.mimeType)
        assertEquals("hello from picker", attachment.textContent)
        assertTrue(stored.isFile)
        assertTrue(stored.toPath().startsWith(File(context.filesDir, "chat_attachments").toPath()))
        assertFalse(attachment.localPath.contains("../"))
    }

    @Test
    fun normalizesSelectedPngAndKeepsItUnderTheImageDimensionCap() = runBlocking {
        TestAttachmentProvider.setPayload(
            name = "photo.png",
            mime = "image/png",
            bytes = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
            ),
        )

        val attachment = LocalAttachmentStore(context).`import`(uri)
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(attachment.localPath, bounds)

        assertTrue(attachment.isImage)
        assertEquals("image/png", attachment.mimeType)
        assertTrue(bounds.outWidth in 1..LocalAttachmentStore.MAX_IMAGE_DIMENSION)
        assertTrue(bounds.outHeight in 1..LocalAttachmentStore.MAX_IMAGE_DIMENSION)
        assertTrue(File(attachment.localPath).isFile)
    }

    @Test
    fun rejectsMalformedUtf8AndUnknownSizeOverflowWithoutPartialFiles() = runBlocking {
        val store = LocalAttachmentStore(context)
        TestAttachmentProvider.setPayload("bad.txt", "text/plain", byteArrayOf(0xc3.toByte(), 0x28))
        assertTrue(runCatching { store.`import`(uri) }.exceptionOrNull()?.message.orEmpty().contains("UTF-8"))
        TestAttachmentProvider.setPayload(
            "large.bin", "application/octet-stream",
            ByteArray((LocalAttachmentStore.MAX_BYTES_PER_ATTACHMENT + 1).toInt()), false,
        )
        assertTrue(runCatching { store.`import`(uri) }.exceptionOrNull()?.message.orEmpty().contains("limit"))
        assertTrue(File(context.filesDir, "chat_attachments").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun rejectsNonContentUriAndCapsMultiSelect() {
        val store = LocalAttachmentStore(context)
        val invalid = runCatching {
            runBlocking { store.`import`(Uri.parse("file:///sdcard/secret.txt")) }
        }.exceptionOrNull()
        assertTrue(invalid is IllegalArgumentException)

        val tooMany = runCatching {
            runBlocking { store.importAll(List(LocalAttachmentStore.MAX_ATTACHMENTS_PER_MESSAGE + 1) { uri }) }
        }.exceptionOrNull()
        assertTrue(tooMany is IllegalArgumentException)
    }
}
