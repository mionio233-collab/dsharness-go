package io.github.hakunm.deepseekharness.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteImagePreviewTest {
    @Test fun extractsHttpsImageUrlsFromAssistantReply() {
        assertEquals(listOf("https://example.com/a.png?x=1"), imageUrlsInReply("图片：https://example.com/a.png?x=1。"))
    }
    @Test fun ignoresNonImageOrInsecureUrls() {
        assertEquals(emptyList<String>(), imageUrlsInReply("http://example.com/a.png https://example.com/a.txt"))
    }
}
