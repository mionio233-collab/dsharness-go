package io.github.hakunm.deepseekharness.local

/**
 * Local benign popup auto-dismiss helper (inspired by dsh-go "自动点掉弹窗").
 * Strictly matches non-destructive dismiss buttons (splash ad skip, "later", "not now", "got it")
 * and NEVER touches payment, credential, permission-grant, or confirm/agree controls.
 */
internal object PhoneAutoDismiss {
    private val safeDismissPattern = Regex(
        """^(?:跳过(?:广告)?(?:\s*\d+[s秒]?)?|以后再说|暂不更新|稍后再说|下次再说|暂不开启|暂不需要|我知道了|知道了|关闭广告|不再提示|skip(?:\s+ad)?(?:\s*\d+s?)?|not\s+now|maybe\s+later|later|no\s+thanks|got\s+it|dismiss)$""",
        RegexOption.IGNORE_CASE,
    )

    private val unsafeContextPattern = Regex(
        """支付|付款|扣款|转账|密码|验证码|权限|授权|卸载|删除|清空|注销|pay|purchase|password|otp|permission|delete|uninstall""",
        RegexOption.IGNORE_CASE,
    )

    fun findDismissTarget(screen: PhoneScreen, policy: PhonePermissionPolicy): PhoneNode? {
        if (screen.paymentContext || policy.protectedPackage(screen.packageName)) return null
        if (PhonePermissionPolicy.screenCaptureConsent(screen)) return null
        // Skip system settings / installers / permission dialogs completely
        val pkgLower = screen.packageName.lowercase()
        if ("settings" in pkgLower || "installer" in pkgLower || "permission" in pkgLower || "systemui" in pkgLower) {
            return null
        }
        // If any non-editable prompt mentions security/payment/delete, never auto-dismiss
        if (screen.nodes.any { !it.editable && unsafeContextPattern.containsMatchIn(it.label) }) {
            return null
        }

        return screen.nodes.firstOrNull { node ->
            if (!node.enabled || node.sensitive || node.editable || node.paymentAction) return@firstOrNull false
            val text = node.label.trim()
            if (text.isEmpty() || text.length > 16) return@firstOrNull false
            if (!safeDismissPattern.matches(text)) return@firstOrNull false
            val executable = node.clickable || node.clickTargetId?.let { id ->
                screen.nodes.singleOrNull { it.id == id }?.let { it.clickable && it.enabled }
            } == true
            executable && policy.permits(screen, node, "click")
        }
    }
}
