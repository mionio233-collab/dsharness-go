package io.github.hakunm.deepseekharness.ui

import org.junit.Assert.*
import org.junit.Test

class GeneratedImagePresentationTest {
    @Test fun removesDuplicateImageSlotButKeepsCaption() {
        val text = "照片已生成：\n\n![照片](https://example.test/a.png?sig=abc)\n\n咖啡馆场景"
        assertEquals("照片已生成：\n\n咖啡馆场景", imageReplyText(text, true))
        assertEquals(text, imageReplyText(text, false))
    }
    @Test fun oldUuidNamesUseUserPromptAndCustomNamesRemain() {
        assertEquals("美女喝可乐的照片.png", imageDisplayName("remote-uuid.png", "生成一个美女喝可乐的照片"))
        assertEquals("美女吃寿司.png", imageDisplayName("美女吃寿司.png", "new prompt"))
    }
}
