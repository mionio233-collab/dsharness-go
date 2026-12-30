package io.github.hakunm.deepseekharness.ui

/** Only actual provider reasoning is eligible, never synthetic tool/progress labels. */
internal fun reasoningPreviewLine(reasoning: String?, streaming: Boolean, hasBody: Boolean): String? {
    if (!streaming || hasBody) return null
    return reasoning?.lineSequence()?.map { it.trim() }?.lastOrNull { it.isNotEmpty() }
}
