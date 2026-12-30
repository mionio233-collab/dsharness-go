package io.github.hakunm.deepseekharness.ui

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class LocalHtmlPreviewTest {
    @Test fun htmlBlocksAreExtractedWithoutMarkdownFences() {
        assertEquals("<h1>Hello</h1>\n", htmlReply("Here is the page:\n```html\n<h1>Hello</h1>\n```"))
        assertEquals("<!DOCTYPE html><html></html>", htmlReply("<!DOCTYPE html><html></html>"))
        assertNull(htmlReply("```kotlin\nprintln(1)\n```"))
    }
    @Test fun workspaceResourcesRejectTraversal() {
        val root = File(System.getProperty("java.io.tmpdir"), "preview-workspace").canonicalFile
        assertEquals(File(root, "css/style.css"), workspaceFile(root, "css/style.css"))
        assertNull(workspaceFile(root, "../secret"))
        assertNull(workspaceFile(root, "css/../../secret"))
    }
}
