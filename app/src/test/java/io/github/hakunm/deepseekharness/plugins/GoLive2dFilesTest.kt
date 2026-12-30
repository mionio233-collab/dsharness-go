package io.github.hakunm.deepseekharness.plugins

import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GoLive2dFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun modelReferencesCannotEscapeImportedDirectory() {
        val root = temp.newFolder("model")
        GoLive2dFiles.safeFile(root, "runtime/texture.png")
        listOf("../secret", "runtime/../../secret", "C:/secret", "/secret", "").forEach { path ->
            assertThrows(IllegalArgumentException::class.java) {
                GoLive2dFiles.safeFile(root, path)
            }
        }
    }

    @Test fun missingReferencedModelAssetIsRejected() {
        val root = temp.newFolder("model")
        File(root, "pet.model3.json").writeText(
            """{"Version":3,"FileReferences":{"Moc":"pet.moc3","Textures":["textures/pet.png"]}}"""
        )
        assertThrows(IllegalArgumentException::class.java) {
            GoLive2dFiles.validateModel(root, File(root, "pet.model3.json"))
        }
    }
}
