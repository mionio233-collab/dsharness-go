package io.github.hakunm.deepseekharness.ui.chat

import io.github.hakunm.deepseekharness.AppLocale
import io.github.hakunm.deepseekharness.data.ChatDisplayItem
import io.github.hakunm.deepseekharness.data.ChatItemKind
import java.util.Locale

enum class ResponseModifyStyle(
    val labelZh: String,
    val labelEn: String,
    val instructionZh: String,
    val instructionEn: String,
) {
    SHORTER(
        labelZh = "更简短",
        labelEn = "Shorter",
        instructionZh = "请把刚才的回复精简得更简短凝练，只保留核心要点。",
        instructionEn = "Please rewrite your previous answer more concisely, keeping only the key points.",
    ),
    DETAILED(
        labelZh = "更详细",
        labelEn = "More detailed",
        instructionZh = "请把刚才的回复展开得更详细，补充具体步骤、例子与边界条件。",
        instructionEn = "Please expand your previous answer with more detail, concrete steps, examples, and edge cases.",
    ),
    SIMPLER(
        labelZh = "更通俗",
        labelEn = "Simpler",
        instructionZh = "请用更通俗易懂的大白话重新解释刚才的内容，避免晦涩术语。",
        instructionEn = "Please explain your previous answer in simpler, everyday terms without jargon.",
    ),
    PROFESSIONAL(
        labelZh = "更专业",
        labelEn = "More professional",
        instructionZh = "请用更专业、严谨、结构化的表达重写刚才的回复。",
        instructionEn = "Please rewrite your previous answer in a more professional, rigorous, and structured tone.",
    );

    fun label(isChinese: Boolean): String = if (isChinese) labelZh else labelEn
    fun instruction(isChinese: Boolean): String = if (isChinese) instructionZh else instructionEn
}

/**
 * Mirrors iOS `ChatFollowUpAdvisor.swift`:
 * - Context-aware follow-up suggestion chips for code / structured / general replies
 * - CJK-aware `DictationTextMerger` (avoids inserting bogus ASCII spaces between Chinese/Japanese/Korean characters)
 * - Exact `ChatMessageActionBarPolicy` ensuring multi-step turns show actions ONLY on the final completed assistant block.
 */
object ChatFollowUpAdvisor {
    fun greetingKey(hour: Int): String = when (hour) {
        in 5..11 -> "morning"
        in 12..17 -> "afternoon"
        in 18..22 -> "evening"
        else -> "late_night"
    }

    fun suggestions(lastReply: String, language: AppLocale.SupportedLanguage): List<String> {
        val text = lastReply.trim()
        if (text.isEmpty()) return emptyList()
        val isZh = language == AppLocale.SupportedLanguage.ZH_HANS || language == AppLocale.SupportedLanguage.ZH_HANT
        val hasCode = text.contains("```")
        val hasStructure = text.contains("\n- ") || text.contains("\n1. ") || text.contains("## ")
        return when {
            hasCode && isZh -> listOf("解释这段代码的关键逻辑", "补充边界条件和单元测试", "有没有更简洁高效的实现？")
            hasCode -> listOf("Explain the key logic", "Add edge-case tests", "Can we simplify or optimize this?")
            hasStructure && isZh -> listOf("把核心结论总结成 3 条", "给出最优先执行的下一步", "举一个具体实例说明")
            hasStructure -> listOf("Summarize in 3 bullets", "What is the top next step?", "Give a concrete example")
            isZh -> listOf("继续展开细节", "用更通俗的方式解释", "给出可落地的操作清单")
            else -> listOf("Elaborate further", "Explain it more simply", "Give an actionable checklist")
        }
    }
}

object DictationTextMerger {
    private fun isCjkOrFullwidth(ch: Char): Boolean {
        val code = ch.code
        return code in 0x3000..0x9FFF || code in 0xAC00..0xD7AF || code in 0xFF00..0xFFEF
    }

    private fun isTightPunctuation(ch: Char): Boolean =
        ch in ",.!?;:)]}，。！？；：、）》」』】"

    private fun isOpeningPunctuation(ch: Char): Boolean =
        ch in "([{（《「『【"

    /**
     * Merges dictated speech into an existing draft cleanly:
     * - Preserves existing draft unchanged when [spoken] is blank (silent stop).
     * - Never inserts extra ASCII space adjacent to CJK characters or tight punctuation.
     */
    fun merge(existing: String, spoken: String): String {
        val cleanSpoken = spoken.trim()
        if (cleanSpoken.isEmpty()) return existing
        val trimmedExisting = existing.trimEnd()
        if (trimmedExisting.isEmpty()) return cleanSpoken

        val prevLast = trimmedExisting.last()
        val nextFirst = cleanSpoken.first()
        val needsSpace = !isCjkOrFullwidth(prevLast) &&
            !isCjkOrFullwidth(nextFirst) &&
            !isOpeningPunctuation(prevLast) &&
            !isTightPunctuation(nextFirst) &&
            !prevLast.isWhitespace()
        return if (needsSpace) "$trimmedExisting $cleanSpoken" else "$trimmedExisting$cleanSpoken"
    }
}

object ChatMessageActionBarPolicy {
    /**
     * Mirrors iOS `ChatMessageActionBarPolicy.shouldShowActionBar`:
     * - Never shows actions on any assistant item after the latest user message while streaming.
     * - In multi-step turns (consecutive assistant items before the next user item), shows actions
     *   ONLY on the final assistant item of that turn.
     */
    fun applyToRemoteItems(items: List<ChatDisplayItem>, isCurrentlyStreaming: Boolean): List<ChatDisplayItem> {
        val lastUserIdx = items.indexOfLast { it.kind == ChatItemKind.USER }
        return items.mapIndexed { idx, item ->
            if (item.kind != ChatItemKind.ASSISTANT) {
                item
            } else {
                val inActiveTail = isCurrentlyStreaming && idx > lastUserIdx
                val hasLaterAssistantInSameTurn = run {
                    var j = idx + 1
                    var found = false
                    while (j < items.size) {
                        val nextKind = items[j].kind
                        if (nextKind == ChatItemKind.USER) break
                        if (nextKind == ChatItemKind.ASSISTANT && items[j].body.isNotBlank()) {
                            found = true
                            break
                        }
                        j++
                    }
                    found
                }
                val visible = item.actionsVisible && !item.streaming && !inActiveTail && !hasLaterAssistantInSameTurn
                if (visible == item.actionsVisible) item else item.copy(actionsVisible = visible)
            }
        }
    }
}

data class ToolMentionOption(
    val trigger: String,
    val title: String,
    val subtitle: String,
    val insertion: String,
) {
    companion object {
        val defaults: List<ToolMentionOption> = listOf(
            ToolMentionOption("image", "@生成图片", "根据描述生成高清配图", "@生成图片 "),
            ToolMentionOption("canvas", "@Canvas", "生成可预览网页或交互式原型", "@Canvas "),
            ToolMentionOption("research", "@Deep Research", "深度调研并生成结构化报告", "@Deep Research "),
            ToolMentionOption("places", "@附近地点", "搜索真实地点并附带地图卡片", "@附近地点 "),
            ToolMentionOption("workspace", "@工作区", "读取或整理绑定工作区中的文件", "@工作区 "),
        )

        fun matchQuery(input: String): List<ToolMentionOption> {
            val atIdx = input.lastIndexOf('@')
            if (atIdx < 0) return emptyList()
            if (atIdx > 0 && !input[atIdx - 1].isWhitespace()) return emptyList()
            val query = input.substring(atIdx + 1)
            if (query.contains('\n') || query.contains(' ') || query.length > 18) return emptyList()
            val q = query.lowercase(Locale.ROOT)
            if (q.isEmpty()) return defaults
            return defaults.filter {
                it.trigger.contains(q) || it.title.lowercase(Locale.ROOT).contains(q)
            }
        }

        fun applySelection(input: String, option: ToolMentionOption): String {
            val atIdx = input.lastIndexOf('@')
            if (atIdx < 0) return input + option.insertion
            return input.substring(0, atIdx) + option.insertion
        }
    }
}
