package io.github.hakunm.deepseekharness.local

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LocalVisionStoreTest {
    @Test fun scanAndRestartNeverRegisterProjectorsOrPartialDownloadsAsChatModels() {
        val context = RuntimeEnvironment.getApplication() as Context
        context.getSharedPreferences("local_model_store", Context.MODE_PRIVATE).edit().clear().commit()
        val store = LocalModelStore(context)
        store.modelsDir.mkdirs()
        val files = listOf("test-chat.gguf", "mmproj-F16.gguf",
            LocalVisionCatalog.projectors[0].storageFileName,
            LocalVisionCatalog.projectors[1].storageFileName, "test-part.gguf.part")
            .map { File(store.modelsDir, it).apply { writeBytes(byteArrayOf(1, 2, 3)) } }
        try {
            val scanned = store.scanDir()
            assertEquals(listOf("test-chat.gguf"), scanned.map { File(it.path).name })
            assertEquals(scanned, LocalModelStore(context).scanDir())
            assertTrue(runCatching { store.add(files[1].path) }.isFailure)
            assertTrue(files.drop(1).all { it.exists() })
        } finally {
            files.forEach { it.delete() }
            context.getSharedPreferences("local_model_store", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
