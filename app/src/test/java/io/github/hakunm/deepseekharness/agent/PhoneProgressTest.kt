package io.github.hakunm.deepseekharness.agent

import io.github.hakunm.deepseekharness.local.PhoneNode
import org.junit.Assert.*
import org.junit.Test

class PhoneProgressTest {
    @Test fun updatesAreBoundedSanitizedAndFenced() {
        val store = PhoneStatusStore()
        val old = store.begin(progressSummary = "正在查找地址栏")
        store.update(old, PhonePhase.EXECUTING, progressSummary = "正在点击下载按钮")
        assertEquals("正在点击下载按钮", store.state.value!!.progressSummary)
        for (unsafe in listOf("x".repeat(81), "邮箱 user@example.com", "https://host/path?q=key", "验证码 123456", "password abc", "a\nb", "a\u2028b")) {
            store.update(old, PhonePhase.THINKING, progressSummary = unsafe)
            assertNull(store.state.value!!.progressSummary)
        }
        store.finish(old, PhonePhase.SUCCESS)
        store.update(old, PhonePhase.THINKING, progressSummary = "过期摘要")
        val next = store.begin(sessionId = "next")
        assertNull(store.state.value!!.progressSummary)
        store.update(old, PhonePhase.THINKING, progressSummary = "过期摘要")
        store.hide(old)
        assertEquals(next, store.state.value!!.token)
        assertNull(store.state.value!!.progressSummary)
    }
    @Test fun publicContentUsesLatestSanitizedSentence() {
        assertEquals("准备查找 Chrome 地址栏", PhoneProgress.publicIntent("准备查找 Chrome 地址栏", false))
        assertEquals("Preparing to enter a web address", PhoneProgress.publicIntent("Preparing to enter a web address", true))
        for (unsafe in listOf("搜索 user@example.com", "搜索 account alice", "搜索 123456789", "搜索 https://example.test", "搜索\n第二段", "搜索" + "字".repeat(90), "<think>搜索</think>"))
            assertNull(PhoneProgress.publicIntent(unsafe, false))
        assertNull(PhoneProgress.publicIntent("完整答案包含任意内容", false))
    }
    @Test fun newestPublicSentenceSurvivesToolPhasesAndOldTokens() {
        val store = PhoneStatusStore()
        val token = store.begin()
        val old = "当前在控制台界面，我现在打开应用商店搜索该游戏。"
        val latest = "应用商店已打开，我再观察一次界面元素。"
        store.publicProgress(token, PhoneProgress.publicIntent(old, false))
        assertEquals(old, store.state.value!!.progressSummary)
        store.publicProgress(token, PhoneProgress.publicIntent("$old\n\n$latest", false))
        store.update(token, PhonePhase.OBSERVING, progressSummary = "已读取页面控件")
        assertEquals(latest, store.state.value!!.progressSummary)
        store.publicProgress(token, PhoneProgress.publicIntent("搜索 password secret", false))
        assertNull(store.state.value!!.progressSummary)
        store.finish(token, PhonePhase.CANCELLED)
        store.publicProgress(token, old)
        assertNull(store.state.value!!.progressSummary)
        val next = store.begin()
        store.publicProgress(token, latest)
        assertEquals(next, store.state.value!!.token)
        assertNull(store.state.value!!.progressSummary)
    }
    @Test fun targetsUseOnlyRecognizedNonSensitiveControls() {
        val node = PhoneNode(0, "Search", listOf(0, 0, 10, 10), true, false, true, false, false)
        assertEquals("搜索框", PhoneProgress.target(node, false))
        assertEquals("address bar", PhoneProgress.target(node.copy(label = "Search or type URL"), true))
        assertNull(PhoneProgress.target(node.copy(sensitive = true), false))
        assertNull(PhoneProgress.target(node.copy(label = "alice@example.com Search"), false))
        assertNull(PhoneProgress.target(node.copy(label = "arbitrary screen content"), false))
        assertNull(PhoneProgress.target(node.copy(paymentAction = true), false))
        assertNull(PhoneProgress.appLabel("Huge".repeat(30)))
        assertNull(PhoneProgress.appLabel("Account Alice"))
    }
    @Test fun onlyConfirmedActionsClaimCompletionAndStayWithinBounds() {
        val before = PhoneProgress.action(PhoneStatusAction.CLICK, "Chrome", "下载按钮", false)
        val after = PhoneProgress.action(PhoneStatusAction.CLICK, "Chrome", "下载按钮", false, true)
        assertTrue(before.contains("正在点击")); assertFalse(before.contains("已点击"))
        assertTrue(after.contains("已点击")); assertTrue(after.contains("正在检查页面变化"))
        for (action in PhoneStatusAction.entries) for (english in listOf(false, true)) {
            val summary = PhoneProgress.action(action, "A".repeat(24), "address bar", english, true)
            assertTrue(summary.length <= PhoneProgress.MAX_LENGTH)
            assertNotNull(PhoneProgress.safe(summary))
        }
    }
}
