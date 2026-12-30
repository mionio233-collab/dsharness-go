package io.github.hakunm.deepseekharness.ui

/** HTML extraction only. Delivery links now open the external browser. */
internal fun htmlReply(content: String): String? {
    Regex("```(?:html|htm)\\s*\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        .find(content)?.groupValues?.get(1)?.let { return it }
    return content.trim().takeIf { it.startsWith("<!doctype html", true) || it.startsWith("<html", true) }
}
