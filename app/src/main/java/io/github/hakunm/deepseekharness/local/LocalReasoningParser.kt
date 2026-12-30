package io.github.hakunm.deepseekharness.local

/** Parses only the leading protocol block; tags in the answer remain literal text. */
internal class LocalReasoningParser(
    template: String,
    private val onBody: (String) -> Unit = {},
    private val onReasoning: (String) -> Unit = {},
) {
    private enum class Channel { PREFIX, REASONING, BODY }
    private val open = if (template == LocalChatTemplates.GEMMA4) "<|channel>thought" else "<think>"
    private val close = if (template == LocalChatTemplates.GEMMA4) "<channel|>" else "</think>"
    private var channel = when (template) {
        LocalChatTemplates.DEEPSEEK_R1 -> Channel.REASONING
        else -> Channel.PREFIX
    }
    private val pending = StringBuilder()
    private val body = StringBuilder()
    private val reasoning = StringBuilder()
    private var finished = false
    val text: String get() = body.toString()
    val reasoningContent: String? get() = reasoning.toString().takeIf { it.isNotBlank() }

    fun accept(delta: String) {
        check(!finished)
        pending.append(delta)
        drain(false)
    }

    fun finish() {
        if (finished) return
        drain(true)
        finished = true
    }

    private fun emit(value: String) {
        if (value.isEmpty()) return
        if (channel == Channel.REASONING) {
            reasoning.append(value)
            onReasoning(value)
        } else {
            body.append(value)
            onBody(value)
        }
    }

    private fun drain(final: Boolean) {
        if (channel == Channel.PREFIX) {
            val candidate = pending.toString().trimStart()
            if (candidate.startsWith(open)) {
                pending.delete(0, pending.length - candidate.length + open.length)
                channel = Channel.REASONING
            } else if (open.startsWith(candidate) && !final) {
                return
            } else {
                channel = Channel.BODY
            }
        }
        if (channel == Channel.REASONING) {
            val end = pending.indexOf(close)
            if (end >= 0) {
                emit(pending.substring(0, end))
                pending.delete(0, end + close.length)
                channel = Channel.BODY
            } else {
                // Hold a possible delimiter suffix across arbitrary JNI/batch boundaries.
                val keep = if (final) 0 else (1 until close.length).lastOrNull {
                    pending.endsWith(close.take(it))
                } ?: 0
                val count = pending.length - keep
                emit(pending.substring(0, count))
                pending.delete(0, count)
                return
            }
        }
        emit(pending.toString())
        pending.clear()
    }
}
