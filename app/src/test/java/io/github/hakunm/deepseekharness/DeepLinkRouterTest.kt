package io.github.hakunm.deepseekharness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkRouterTest {

    @Test
    fun parsesAllRegisteredDsharnessgoRoutes() {
        assertEquals(DshDeepLinkRoute.Chat("Hello World"), DshDeepLinkRouter.parse("dsharnessgo://chat?prompt=Hello%20World"))
        assertEquals(DshDeepLinkRoute.Chat("你好 DSH"), DshDeepLinkRouter.parse("dsharnessgo://chat?PROMPT=%E4%BD%A0%E5%A5%BD%20DSH"))
        assertEquals(DshDeepLinkRoute.Chat(null), DshDeepLinkRouter.parse("dsharnessgo://chat?prompt=%20%20"))
        assertEquals(DshDeepLinkRoute.Chat(null), DshDeepLinkRouter.parse("dsharnessgo://unknown"))

        assertEquals(DshDeepLinkRoute.NewChat, DshDeepLinkRouter.parse("dsharnessgo://new"))
        assertEquals(DshDeepLinkRoute.NewChat, DshDeepLinkRouter.parse("dsharnessgo://new-chat"))
        assertEquals(DshDeepLinkRoute.Theme, DshDeepLinkRouter.parse("dsharnessgo://theme"))
        assertEquals(DshDeepLinkRoute.Theme, DshDeepLinkRouter.parse("dsharnessgo://themes"))
        assertEquals(DshDeepLinkRoute.Plugins, DshDeepLinkRouter.parse("dsharnessgo://plugins"))
        assertEquals(DshDeepLinkRoute.Files, DshDeepLinkRouter.parse("dsharnessgo://files"))
        assertEquals(DshDeepLinkRoute.Files, DshDeepLinkRouter.parse("dsharnessgo://workspace"))
        assertEquals(DshDeepLinkRoute.Automation, DshDeepLinkRouter.parse("dsharnessgo://automation"))
        assertEquals(DshDeepLinkRoute.Automation, DshDeepLinkRouter.parse("dsharnessgo://automations"))
        assertEquals(DshDeepLinkRoute.Settings, DshDeepLinkRouter.parse("dsharnessgo://settings"))
        assertEquals(DshDeepLinkRoute.DesktopConnect, DshDeepLinkRouter.parse("dsharnessgo://desktop"))
        assertEquals(DshDeepLinkRoute.DesktopConnect, DshDeepLinkRouter.parse("dsharnessgo://connect"))
    }

    @Test
    fun parsesEventPathsMatchingIosRouter() {
        assertEquals(DshDeepLinkRoute.Theme, DshDeepLinkRouter.parse("dsharnessgo://event/liquid-glass"))
        assertEquals(DshDeepLinkRoute.Theme, DshDeepLinkRouter.parse("dsharnessgo://event/themes"))
        assertEquals(DshDeepLinkRoute.Theme, DshDeepLinkRouter.parse("dsharnessgo://event/theme"))
        assertEquals(DshDeepLinkRoute.Plugins, DshDeepLinkRouter.parse("dsharnessgo://event/plugins"))
        assertEquals(DshDeepLinkRoute.Files, DshDeepLinkRouter.parse("dsharnessgo://event/workspace"))
        assertEquals(DshDeepLinkRoute.Files, DshDeepLinkRouter.parse("dsharnessgo://event/files"))
        assertEquals(DshDeepLinkRoute.Chat("hi"), DshDeepLinkRouter.parse("dsharnessgo://event/other?prompt=hi"))
    }

    @Test
    fun rejectsUnrelatedSchemesAndInvalidUrls() {
        assertNull(DshDeepLinkRouter.parse("https://example.com/chat"))
        assertNull(DshDeepLinkRouter.parse("javascript:alert(1)"))
        assertNull(DshDeepLinkRouter.parse("file:///etc/passwd"))
        assertNull(DshDeepLinkRouter.parse(""))
        assertNull(DshDeepLinkRouter.parse("not a valid uri :::"))
    }
}
