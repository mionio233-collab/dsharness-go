package io.github.hakunm.deepseekharness.voice

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.Color
import io.github.hakunm.deepseekharness.local.LocalProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors

@Serializable
enum class VoiceOrbPalette(val displayName: String, val colorsHex: List<Long>) {
    SAPPHIRE("星海蓝", listOf(0xFF38BDF8, 0xFF3B82F6, 0xFF6366F1)),
    EMERALD("青翠绿", listOf(0xFF34D399, 0xFF10B981, 0xFF06B6D4)),
    AMBER("暖阳金", listOf(0xFFFBBF24, 0xFFF97316, 0xFFFB7185)),
    VIOLET("星云紫", listOf(0xFFA78BFA, 0xFF8B5CF6, 0xFFEC4899)),
    ROSE("晨曦粉", listOf(0xFFFB7185, 0xFFF472B6, 0xFFC084FC)),
    AURORA("极光彩", listOf(0xFF22D3EE, 0xFF818CF8, 0xFF34D399));

    fun composeColors(): List<Color> = colorsHex.map { Color(it) }
}

@Serializable
enum class VoicePersonaStyle(
    val labelZh: String,
    val subtitleZh: String,
    val llmStyleInstruction: String,
) {
    WARM(
        "温暖亲切",
        "像熟悉的朋友自然聊天",
        "Speak with warm, genuine, friendly human cadence like a close knowledgeable friend.",
    ),
    CONCISE(
        "干练精简",
        "直奔重点，节奏明快",
        "Speak crisp, clear, direct and concise with calm professional pacing.",
    ),
    PLAYFUL(
        "灵动元气",
        "轻快活泼带笑意",
        "Speak lively, bright, and engaging with light warmth and natural rhythm.",
    ),
    GENTLE(
        "温柔治愈",
        "轻声细腻，夜间陪伴感",
        "Speak softly, gently, and soothingly with calm comforting phrasing.",
    ),
}

@Serializable
enum class VoiceBargeInSensitivity(val labelZh: String, val subtitleZh: String) {
    STANDARD("标准防误触", "外放推荐 · 硬件消回声 + 防自打断"),
    SENSITIVE("灵敏打断", "耳机推荐 · 轻声开口即可秒级插话"),
    TAP_ONLY("仅点击打断", "播报时暂停监听，点击屏幕或麦克风打断"),
}

@Serializable
enum class LiveVoiceRoutingMode(val labelZh: String) {
    AUTO_FASTEST_FLASH("自动挑选最快 Flash 模型"),
    PINNED_MODEL("指定固定语音模型"),
    FOLLOW_ACTIVE_CHAT("跟随主界面当前模型"),
}

/**
 * Detected language of a single live spoken turn.
 * Used strictly on the wire (LLM reply language lock + TTS locale) — NEVER rendered as a badge in the UI!
 */
enum class LiveDetectedLanguage(
    val bcp47: String,
    val ttsLocale: Locale,
    val llmReplyDirective: String,
) {
    ZH(
        "zh-CN",
        Locale.SIMPLIFIED_CHINESE,
        "LANGUAGE MATCHING: The user spoke Chinese. Reply in natural spoken Chinese by default — HOWEVER, if the user explicitly asks you to reply, speak, or translate in another language (e.g. '我说中文你说英文'), ALWAYS follow the user's explicit target language instead.",
    ),
    EN(
        "en-US",
        Locale.US,
        "LANGUAGE MATCHING: The user spoke English. Reply ONLY in natural spoken English (do NOT reply in Chinese) unless the user explicitly asks you to reply in another language.",
    ),
    JA(
        "ja-JP",
        Locale.JAPAN,
        "LANGUAGE MATCHING: The user spoke Japanese. Reply ONLY in natural spoken Japanese unless the user explicitly asks you to reply in another language.",
    ),
    KO(
        "ko-KR",
        Locale.KOREA,
        "LANGUAGE MATCHING: The user spoke Korean. Reply ONLY in natural spoken Korean unless the user explicitly asks you to reply in another language.",
    ),
    ES(
        "es-ES",
        Locale("es", "ES"),
        "LANGUAGE MATCHING: The user spoke Spanish. Reply ONLY in natural spoken Spanish unless the user explicitly asks for another language.",
    ),
    FR(
        "fr-FR",
        Locale.FRANCE,
        "LANGUAGE MATCHING: The user spoke French. Reply ONLY in natural spoken French unless the user explicitly asks for another language.",
    );

    fun llmReplyDirective(isUserLocked: Boolean): String {
        if (!isUserLocked) return llmReplyDirective
        return when (this) {
            ZH -> "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): The user explicitly asked YOU to reply in Chinese even if they speak another language. Reply ONLY in natural spoken Chinese starting RIGHT NOW (including any confirmation). Do NOT ask the user to change the language they speak."
            EN -> "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): The user explicitly asked YOU to reply in English while they may continue speaking Chinese or another language. Reply ONLY in natural spoken English starting RIGHT NOW (even your confirmation like 'Got it' MUST be in English, NOT Chinese). Do NOT ask the user to speak English."
            JA -> "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): ユーザーは返答言語として日本語を指定しました。この返答の最初から（「わかりました」などの確認も含め）必ず自然な話し言葉の日本語のみで返答してください（中国語で返答しないこと）。ユーザーは中国語のまま話して構いません。"
            KO -> "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): 사용자가 한국어로 답변하도록 지정했습니다. 지금 이 답변부터 확인 멘트까지 모두 자연스러운 구어체 한국어로만 답변하세요 (중국어로 답변하지 마세요)."
            ES -> "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): Reply ONLY in natural spoken Spanish starting RIGHT NOW, even if the user keeps speaking Chinese or another language."
            FR -> "USER-REQUESTED REPLY LANGUAGE (ACTIVE IMMEDIATELY ON THIS VERY TURN): Réponds UNIQUEMENT en français naturel dès CETTE réponse, même si l'utilisateur continue à parler chinois ou une autre langue."
        }
    }

    fun wireLanguageHint(isUserLocked: Boolean): String = if (isUserLocked) {
        when (this) {
            ZH -> "[用户已指定你从本轮起立刻用中文回复：请严格仅用自然中文口语回答]"
            EN -> "[ACTIVE IMMEDIATELY ON THIS REPLY: Reply strictly in natural spoken English right now (do NOT confirm in Chinese, and do NOT tell the user to speak English — they may speak Chinese)]"
            JA -> "[この返答から今すぐ日本語のみで返答してください：確認の一言も含め中国語を使わず、自然な日本語のみで答えてください]"
            KO -> "[지금 이 답변부터 즉시 자연스러운 한국어로만 답변하세요 (중국어 사용 금지)]"
            ES -> "[Responde ahora mismo únicamente en español natural]"
            FR -> "[Réponds dès maintenant uniquement en français naturel]"
        }
    } else {
        when (this) {
            ZH -> "[默认用自然中文口语回复；若用户明确要求用其他语言回复，请严格改用用户指定的语言]"
            EN -> "[Reply strictly in natural spoken English only unless user explicitly asked for another language]"
            JA -> "[必ず自然な話し言葉の日本語のみで返答してください]"
            KO -> "[반드시 자연스러운 구어체 한국어로만 답변하세요]"
            ES -> "[Responde únicamente en español natural]"
            FR -> "[Réponds uniquement en français naturel]"
        }
    }

    companion object {
        private val spanishMarkers = setOf("hola", "gracias", "tiempo", "clima", "como", "cómo", "qué", "por", "favor", "buenos", "días", "mañana")
        private val frenchMarkers = setOf("bonjour", "merci", "salut", "météo", "comment", "pourquoi", "avec", "demain", "aujourd", "s'il")

        fun detectFromTranscript(raw: String, fallbackTag: String = "zh"): LiveDetectedLanguage {
            val text = raw.trim()
            if (text.isEmpty()) return fromLanguageTag(fallbackTag)
            var kana = 0
            var hangul = 0
            var han = 0
            var latin = 0
            for (ch in text) {
                val code = ch.code
                when {
                    code in 0x3040..0x30FF || code in 0x31F0..0x31FF -> kana++
                    code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F -> hangul++
                    code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> han++
                    ch in 'a'..'z' || ch in 'A'..'Z' || code in 0x00C0..0x024F -> latin++
                }
            }
            if (kana > 0) return JA
            if (hangul > 0) return KO
            if (han > 0 && han * 2 >= latin) return ZH
            if (latin > 0) {
                val words = text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}']+")).filter { it.isNotEmpty() }
                if (words.any { it in spanishMarkers }) return ES
                if (words.any { it in frenchMarkers }) return FR
                return EN
            }
            return fromLanguageTag(fallbackTag)
        }

        fun matchesExpectedLanguage(raw: String, expected: LiveDetectedLanguage): Boolean {
            val text = raw.trim()
            if (text.isEmpty()) return false
            var kana = 0
            var hangul = 0
            var han = 0
            var latin = 0
            for (ch in text) {
                val code = ch.code
                when {
                    code in 0x3040..0x30FF -> kana++
                    code in 0xAC00..0xD7AF || code in 0x1100..0x11FF -> hangul++
                    code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> han++
                    ch in 'a'..'z' || ch in 'A'..'Z' -> latin++
                }
            }
            return when (expected) {
                JA -> kana >= 2
                KO -> hangul >= 2
                EN, ES, FR -> latin >= 6 && latin > han * 2
                ZH -> han >= 2 || (han + latin) >= 2
            }
        }

        fun fromLanguageTag(tag: String): LiveDetectedLanguage {
            val lower = tag.lowercase(Locale.ROOT)
            return when {
                lower.startsWith("ja") -> JA
                lower.startsWith("ko") -> KO
                lower.startsWith("en") -> EN
                lower.startsWith("es") -> ES
                lower.startsWith("fr") -> FR
                else -> ZH
            }
        }
    }
}

/**
 * Detects explicit user reply-language directives in Live Voice mode
 * (e.g. "我说中文，你说英文", "以后用日语回复我", "Reply in English", "恢复自动语言").
 */
sealed interface LiveReplyLanguageDirective {
    data class LockReplyLanguage(val language: LiveDetectedLanguage) : LiveReplyLanguageDirective
    data object ResetToAutoMatch : LiveReplyLanguageDirective
    data object OneTurnFlexible : LiveReplyLanguageDirective
    data object None : LiveReplyLanguageDirective

    data class Resolution(
        val directive: LiveReplyLanguageDirective,
        val nextSessionOverride: LiveDetectedLanguage?,
        val effectiveReplyLanguage: LiveDetectedLanguage?,
        val isUserLocked: Boolean,
    )

    companion object {
        private val resetRegexes = listOf(
            Regex("""恢复.{0,4}(自动|正常|默认).{0,4}(语言|切换|对话)"""),
            Regex("""我说什么(语言)?你(就)?说什么"""),
            Regex("""我说啥你(就)?说啥"""),
            Regex("""(取消|关闭|解除|停止).{0,4}(英文|英语|日语|日文|韩语|韩文|法语|西语|西班牙语|外语).{0,4}(模式|限制|回复|回答)?"""),
            Regex("""(不用|不要|别)(一直|再|只)?(说|讲|用)(英文|英语|日语|日文|韩语|韩文|法语|西班牙语)了?"""),
            Regex("""match\s+my\s+language""", RegexOption.IGNORE_CASE),
            Regex("""auto(\s|-)?(detect|switch)?\s+language""", RegexOption.IGNORE_CASE),
            Regex("""stop\s+(speaking|replying\s+in|answering\s+in)\s+(english|chinese|mandarin|japanese|korean|spanish|french)""", RegexOption.IGNORE_CASE),
            Regex("""back\s+to\s+(auto|normal)(\s+language)?""", RegexOption.IGNORE_CASE),
        )

        private val zhPairedRegex = Regex(
            """(?:我(?:说|讲|用)[^，,。；;！？!?\n]{0,16}[，,、\s]*(?:然后|而)?你|你(?:就|以后|接下来|全程|只|都|来|负责|帮我|给我)?)\s*(?:也|就|只|一直|全程|改|换|切|可以|请)?\s*(?:说|讲|用|改用|换成|切换成|切换为|改成|回复|回答|回|答|聊)\s*(?:一下|一点|纯|的)?\s*(英文|英语|美式英语|英式英语|中文|汉语|普通话|国语|日语|日文|韩语|韩文|朝鲜语|法语|法文|西班牙语|西语)""",
        )
        private val enPairedRegex = Regex(
            """(?:you\s+(?:only\s+)?(?:speak|reply|answer|respond|talk)|(?:reply|answer|respond)\s+(?:to\s+me\s+)?(?:only\s+)?)(?:in\s+)?(english|chinese|mandarin|japanese|korean|spanish|french)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val persistentCueRegex = Regex(
            """(以后|接下来|从现在|一直|全程|一直用|跟我聊|跟我对话|练口语|陪我练|from\s+now\s+on|always\s+reply)""",
            RegexOption.IGNORE_CASE,
        )
        private val oneTurnRegexes = listOf(
            Regex("""(怎么说|怎么读|怎么念|怎么写|怎么表达|怎么翻译|翻译成|译成|什么意思)"""),
            Regex("""(how\s+do\s+you\s+say|how\s+to\s+say|translate\s+.*\s+(?:to|into)|what\s+is\s+.*\s+in\s+(?:english|chinese|japanese|korean|spanish|french))""", RegexOption.IGNORE_CASE),
        )
        private val zhDirectRegexes = listOf(
            Regex("""(?:请|以后|接下来|从现在(?:起|开始)?|一直|全程|现在|麻烦|可以|能不能|帮我|给我|咱们|我们).{0,10}(?:用|说|讲|改用|改为|改成|换成|换用|切换成|切换为|切回)\s*(英文|英语|美式英语|英式英语|中文|汉语|普通话|国语|日语|日文|韩语|韩文|朝鲜语|法语|法文|西班牙语|西语)"""),
            Regex("""(?:^|[，,。；;！？!?\s])(?:只|全|改|换|切)?(?:用|说|讲|改用|换成|切换成|切换为|切回)(英文|英语|美式英语|英式英语|中文|汉语|普通话|国语|日语|日文|韩语|韩文|朝鲜语|法语|法文|西班牙语|西语)(?:回复|回答|说|讲|聊天|对话|跟我聊|交流|吧|好吗|可以吗|行吗|哦|啊|$)"""),
            Regex("""(?:练|练习)(英文|英语|日语|日文|韩语|韩文|法语|法文|西班牙语|西语)(?:口语|对话|听力)"""),
        )
        private val selfLanguageStatementRegex = Regex("""我(?:只|只会|会|能|习惯)?(?:说|讲|用)(?:英文|英语|中文|汉语|普通话|日语|日文|韩语|韩文|法语|西班牙语)""")
        private val aiDirectiveGuardRegex = Regex("""(你|回复|回答|切换|改用|换成|练|对话|以后|接下来)""")
        private val enDirectRegexes = listOf(
            Regex("""(?:switch|change)(?:\s+(?:your\s+)?(?:language|replies|responses))?\s+to\s+(english|chinese|mandarin|japanese|korean|spanish|french)\b""", RegexOption.IGNORE_CASE),
            Regex("""(?:please\s+)?(?:speak|talk)\s+(?:to\s+me\s+)?(?:only\s+)?(?:in\s+)?(english|chinese|mandarin|japanese|korean|spanish|french)(?:\s+only|\s+please|\s+from\s+now\s+on|\s+to\s+me|[.!?\s]*$)""", RegexOption.IGNORE_CASE),
            Regex("""use\s+(?:only\s+)?(english|chinese|mandarin|japanese|korean|spanish|french)\s+(?:from\s+now\s+on|for\s+(?:your\s+)?replies|to\s+reply|to\s+answer)""", RegexOption.IGNORE_CASE),
        )
        private val jaDirectRegex = Regex("""(英語|えいご|中国語|ちゅうごくご|日本語|にほんご|韓国語|かんこくご|フランス語|スペイン語)で(?:話して|はなして|答えて|こたえて|返して|かえして|返信|会話)""")
        private val koDirectRegex = Regex("""(영어|중국어|일본어|한국어|프랑스어|스페인어)로\s*(?:말해|대답해|답해|대화)""")

        fun resolve(
            utterance: String,
            spokenLanguage: LiveDetectedLanguage,
            currentSessionOverride: LiveDetectedLanguage?,
        ): Resolution = when (val d = detect(utterance)) {
            is LockReplyLanguage -> Resolution(d, d.language, d.language, isUserLocked = true)
            ResetToAutoMatch -> Resolution(d, null, spokenLanguage, isUserLocked = false)
            OneTurnFlexible -> Resolution(d, currentSessionOverride, null, isUserLocked = false)
            None -> if (currentSessionOverride != null) {
                Resolution(None, currentSessionOverride, currentSessionOverride, isUserLocked = true)
            } else {
                Resolution(None, null, spokenLanguage, isUserLocked = false)
            }
        }

        fun detect(rawText: String): LiveReplyLanguageDirective {
            val text = rawText.trim()
            if (text.isEmpty()) return None
            val lower = text.lowercase(Locale.ROOT)

            if (resetRegexes.any { it.containsMatchIn(lower) }) return ResetToAutoMatch

            zhPairedRegex.findAll(lower).lastOrNull()?.groupValues?.getOrNull(1)?.let(::parseToken)?.let {
                return LockReplyLanguage(it)
            }
            enPairedRegex.findAll(lower).lastOrNull()?.groupValues?.getOrNull(1)?.let(::parseToken)?.let {
                return LockReplyLanguage(it)
            }

            if (!persistentCueRegex.containsMatchIn(lower) && oneTurnRegexes.any { it.containsMatchIn(lower) }) {
                return OneTurnFlexible
            }

            for (re in zhDirectRegexes) {
                val tok = re.findAll(lower).lastOrNull()?.groupValues?.getOrNull(1) ?: continue
                if (selfLanguageStatementRegex.containsMatchIn(lower) && !aiDirectiveGuardRegex.containsMatchIn(lower)) {
                    continue
                }
                parseToken(tok)?.let { return LockReplyLanguage(it) }
            }
            for (re in enDirectRegexes) {
                val tok = re.findAll(lower).lastOrNull()?.groupValues?.getOrNull(1) ?: continue
                parseToken(tok)?.let { return LockReplyLanguage(it) }
            }
            jaDirectRegex.findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.let(::parseToken)?.let {
                return LockReplyLanguage(it)
            }
            koDirectRegex.findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.let(::parseToken)?.let {
                return LockReplyLanguage(it)
            }
            return None
        }

        private fun parseToken(raw: String): LiveDetectedLanguage? = when (raw.trim().lowercase(Locale.ROOT)) {
            "英文", "英语", "美式英语", "英式英语", "english", "英語", "えいご", "영어" -> LiveDetectedLanguage.EN
            "中文", "汉语", "普通话", "国语", "chinese", "mandarin", "中国語", "ちゅうごくご", "중국어" -> LiveDetectedLanguage.ZH
            "日语", "日文", "japanese", "日本語", "にほんご", "일본어" -> LiveDetectedLanguage.JA
            "韩语", "韩文", "朝鲜语", "korean", "韓国語", "かんこくご", "한국어" -> LiveDetectedLanguage.KO
            "法语", "法文", "french", "フランス語", "프랑스어" -> LiveDetectedLanguage.FR
            "西班牙语", "西语", "spanish", "スペイン語", "스페인어" -> LiveDetectedLanguage.ES
            else -> null
        }
    }
}

@Serializable
data class VoiceProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val subtitle: String = "",
    val isCustom: Boolean = false,
    val orbPalette: VoiceOrbPalette = VoiceOrbPalette.SAPPHIRE,
    val languageTag: String = "zh-CN",
    val recommendedPersona: VoicePersonaStyle = VoicePersonaStyle.WARM,
    val pitch: Float = 1.0f,
    val rateMultiplier: Float = 1.0f,
    /** Built-in Kokoro Multi-Lang v1.1 speaker index (0=af_maple, 3=zf_001, 4=zf_002, 5=zf_003, 58=zm_009, 59=zm_010). */
    val kokoroSpeakerId: Int = 3,
    val fishReferenceId: String = "",
    val minimaxVoiceId: String = "female-shaonv",
    val siliconFlowVoiceId: String = "FunAudioLLM/CosyVoice2-0.5B:claire",
    val openAIVoiceId: String = "coral",
    val remoteVoiceIdsByEngine: Map<String, String> = emptyMap(),
    val referenceAudioPath: String? = null,
    val referenceFileName: String? = null,
    val referenceTranscript: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
) {
    fun resolvedVoiceId(engine: TtsEngineKind, modelId: String = ""): String {
        remoteVoiceIdsByEngine[engine.name]?.takeIf { it.isNotBlank() }?.let { return it }
        return when (engine) {
            TtsEngineKind.ON_DEVICE_KOKORO -> kokoroSpeakerId.toString()
            TtsEngineKind.ON_DEVICE_ZIPVOICE -> referenceAudioPath.orEmpty()
            TtsEngineKind.SYSTEM -> languageTag
            TtsEngineKind.FISH_AUDIO -> fishReferenceId
            TtsEngineKind.MINIMAX -> minimaxVoiceId
            TtsEngineKind.SILICON_FLOW -> {
                if (!isCustom && modelId.isNotBlank() && ':' in siliconFlowVoiceId) {
                    "$modelId:${siliconFlowVoiceId.substringAfter(':')}"
                } else siliconFlowVoiceId
            }
            TtsEngineKind.OPENAI_COMPATIBLE -> openAIVoiceId
        }
    }

    companion object {
        val builtInPresets: List<VoiceProfile> = listOf(
            VoiceProfile(
                id = "preset-xinglan",
                name = "星澜",
                subtitle = "温暖亲切 · 朋友聊天感",
                orbPalette = VoiceOrbPalette.SAPPHIRE,
                languageTag = "zh-CN",
                recommendedPersona = VoicePersonaStyle.WARM,
                pitch = 1.04f,
                rateMultiplier = 1.02f,
                kokoroSpeakerId = 3,
                fishReferenceId = "fbe02f8306fc4d3d915e9871722a39d5",
                minimaxVoiceId = "female-shaonv",
                siliconFlowVoiceId = "FunAudioLLM/CosyVoice2-0.5B:claire",
                openAIVoiceId = "coral",
            ),
            VoiceProfile(
                id = "preset-chengyu",
                name = "澄宇",
                subtitle = "松弛磁性 · 低沉有质感",
                orbPalette = VoiceOrbPalette.EMERALD,
                languageTag = "zh-CN",
                recommendedPersona = VoicePersonaStyle.CONCISE,
                pitch = 0.86f,
                rateMultiplier = 0.98f,
                kokoroSpeakerId = 58,
                fishReferenceId = "b4bdf5dc66004241a21ff2df165bf442",
                minimaxVoiceId = "male-qn-qingse",
                siliconFlowVoiceId = "FunAudioLLM/CosyVoice2-0.5B:alex",
                openAIVoiceId = "ash",
            ),
            VoiceProfile(
                id = "preset-xiaoyue",
                name = "小悦",
                subtitle = "灵动元气 · 轻快带笑意",
                orbPalette = VoiceOrbPalette.AMBER,
                languageTag = "zh-CN",
                recommendedPersona = VoicePersonaStyle.PLAYFUL,
                pitch = 1.14f,
                rateMultiplier = 1.06f,
                kokoroSpeakerId = 4,
                fishReferenceId = "5c353fdb312f4888836a9a5680099ef0",
                minimaxVoiceId = "female-tianmei",
                siliconFlowVoiceId = "FunAudioLLM/CosyVoice2-0.5B:bella",
                openAIVoiceId = "shimmer",
            ),
            VoiceProfile(
                id = "preset-chenzhou",
                name = "沉舟",
                subtitle = "沉稳专业 · 播客主播感",
                orbPalette = VoiceOrbPalette.VIOLET,
                languageTag = "zh-CN",
                recommendedPersona = VoicePersonaStyle.CONCISE,
                pitch = 0.82f,
                rateMultiplier = 0.96f,
                kokoroSpeakerId = 59,
                fishReferenceId = "bbfff76fd7c74f35a04a33366574f2d6",
                minimaxVoiceId = "presenter_male",
                siliconFlowVoiceId = "FunAudioLLM/CosyVoice2-0.5B:benjamin",
                openAIVoiceId = "onyx",
            ),
            VoiceProfile(
                id = "preset-qingqian",
                name = "清浅",
                subtitle = "温柔治愈 · 夜间陪伴感",
                orbPalette = VoiceOrbPalette.ROSE,
                languageTag = "zh-CN",
                recommendedPersona = VoicePersonaStyle.GENTLE,
                pitch = 1.08f,
                rateMultiplier = 0.94f,
                kokoroSpeakerId = 5,
                fishReferenceId = "faccba1a8ac54016bcfc02761285e67f",
                minimaxVoiceId = "female-yujie",
                siliconFlowVoiceId = "FunAudioLLM/CosyVoice2-0.5B:anna",
                openAIVoiceId = "sage",
            ),
            VoiceProfile(
                id = "preset-nova",
                name = "Nova",
                subtitle = "双语自然 · 清晰流畅",
                orbPalette = VoiceOrbPalette.AURORA,
                languageTag = "en-US",
                recommendedPersona = VoicePersonaStyle.WARM,
                pitch = 1.02f,
                rateMultiplier = 1.03f,
                kokoroSpeakerId = 0,
                fishReferenceId = "933563129e564b19a115bedd57b7406a",
                minimaxVoiceId = "English_Graceful_Lady",
                siliconFlowVoiceId = "FunAudioLLM/CosyVoice2-0.5B:diana",
                openAIVoiceId = "nova",
            ),
        )
    }
}

@Serializable
enum class VoiceTurnPace(val silenceMs: Long, val labelZh: String) {
    FAST(650L, "快速"), STANDARD(900L, "标准"), RELAXED(1250L, "从容"),
}

object LiveVoiceEndpointPolicy {
    const val MAX_UTTERANCE_SECONDS = 25
    const val MERGE_MS = 1200L
    private val unfinished = listOf(
        "然后", "但是", "不过", "而且", "或者", "那个", "就是", "还有", "因为", "所以", "如果",
        "我想问", "帮我查", "请问", "帮我", "嗯",
    )

    fun effectiveSilenceMs(baseSilenceMs: Long, activeText: String, speechDurationMs: Long): Long {
        val text = activeText.trimEnd()
        val last = text.lastOrNull() ?: return baseSilenceMs
        if (last in ",，、：:") return maxOf(baseSilenceMs, 1200L)
        val core = text.trimEnd { it.isWhitespace() || it in "。.？?！!…" }
        if (unfinished.any(core::endsWith)) return maxOf(baseSilenceMs, 1200L)
        if (speechDurationMs >= 600L && last in "？?！!") return minOf(baseSilenceMs, 650L)
        return baseSilenceMs
    }

    fun canMerge(committedAtMs: Long, startedAtMs: Long, audioStarted: Boolean, usedTool: Boolean) =
        !audioStarted && !usedTool && startedAtMs - committedAtMs in 0L..MERGE_MS
}

@Serializable
enum class VoiceEvent {
    session_start, utterance_start, utterance_commit, long_utterance_cap, utterance_merged, pure_stop,
    barge_in_echo_reject, barge_in_confirmed, tts_enqueue, tts_ready, tts_first_audio, playback_stop, stream_end, queue_drain,
}

@Serializable
enum class VoiceReason { silence, max_duration, pure_stop, interrupted, completed, recognition_final, ratio, content_echo }

@Serializable
private data class VoiceDiagnostic(
    val relMs: Long,
    val turnSeq: Long,
    val event: VoiceEvent,
    val reason: VoiceReason? = null,
    val charCount: Int? = null,
    val utteranceMs: Long? = null,
    val queueDepth: Int? = null,
    val synthWaitMs: Long? = null,
    val firstAudioMs: Long? = null,
)

class LiveVoiceDiagnosticsStore(cacheDir: File, private val disk: Executor = Executor { it.run() }) {
    private val file = File(cacheDir, "live-voice-diagnostics.jsonl")
    private val entries = ArrayDeque<VoiceDiagnostic>(500)
    private var rewriteScheduled = false
    private var start = System.nanoTime()

    init {
        // 只恢复通过强类型解码的条目，绝不原样导出缓存内容。
        if (file.isFile) runCatching {
            var lines = 0
            file.forEachLine { line ->
                lines++
                runCatching { Json.decodeFromString<VoiceDiagnostic>(line) }.getOrNull()?.let(::add)
            }
            if (lines != entries.size) scheduleRewrite()
        }
    }

    private fun add(entry: VoiceDiagnostic) {
        if (entries.size == 500) entries.removeFirst()
        entries.addLast(entry)
    }

    @Synchronized fun resetSessionClock() { start = System.nanoTime() }
    @Synchronized fun entryCount() = entries.size
    @Synchronized fun exportJsonl() = entries.joinToString("") { Json.encodeToString(it) + "\n" }

    @Synchronized fun clear() {
        entries.clear()
        scheduleRewrite()
    }

    @Synchronized private fun scheduleRewrite() {
        if (rewriteScheduled) return
        rewriteScheduled = true
        disk.execute {
            val snapshot = synchronized(this) {
                rewriteScheduled = false
                entries.toList()
            }
            runCatching {
                if (snapshot.isEmpty() && file.delete()) return@runCatching
                file.writeText(snapshot.joinToString("") { Json.encodeToString(it) + "\n" })
            }
        }
    }

    @Synchronized fun record(
        event: VoiceEvent, turnSeq: Long, reason: VoiceReason? = null, charCount: Int? = null,
        utteranceMs: Long? = null, queueDepth: Int? = null, synthWaitMs: Long? = null, firstAudioMs: Long? = null,
    ) {
        val entry = VoiceDiagnostic((System.nanoTime() - start) / 1_000_000, turnSeq, event, reason,
            charCount, utteranceMs, queueDepth, synthWaitMs, firstAudioMs)
        add(entry)
        // 写入与清空在同一串行队列执行，避免音频回调被磁盘阻塞。
        if (entries.size == 500) scheduleRewrite()
        else if (!rewriteScheduled) disk.execute {
            runCatching { file.appendText(Json.encodeToString(entry) + "\n") }
        }
    }
}

@Serializable
data class LiveVoiceSettings(
    val selectedVoiceId: String = VoiceProfile.builtInPresets.first().id,
    val customVoices: List<VoiceProfile> = emptyList(),
    val personaStyle: VoicePersonaStyle = VoicePersonaStyle.WARM,
    val speechRate: Float = 1.04f,
    val routingMode: LiveVoiceRoutingMode = LiveVoiceRoutingMode.AUTO_FASTEST_FLASH,
    val pinnedProviderId: String? = null,
    val pinnedModelId: String? = null,
    val ttftHistoryMs: Map<String, Int> = emptyMap(),
    val syncTextWithSpeech: Boolean = true,
    val playLiveChimes: Boolean = true,
    val bargeInSensitivity: VoiceBargeInSensitivity = VoiceBargeInSensitivity.STANDARD,
    val ttsEngine: TtsEngineKind = TtsEngineKind.SYSTEM,
    val ttsBaseUrl: String = "",
    val ttsModelId: String = "",
    val autoFallbackToSystemVoice: Boolean = true,
    val turnPace: VoiceTurnPace = VoiceTurnPace.STANDARD,
    val diagnosticsEnabled: Boolean = false,
) {
    val allVoices: List<VoiceProfile>
        get() = customVoices + VoiceProfile.builtInPresets

    val activeVoice: VoiceProfile
        get() = allVoices.firstOrNull { it.id == selectedVoiceId } ?: VoiceProfile.builtInPresets.first()

    val effectiveTtsBaseUrl: String
        get() = ttsBaseUrl.trim().ifEmpty { ttsEngine.defaultBaseUrl }

    val effectiveTtsModel: String
        get() = ttsModelId.trim().ifEmpty { ttsEngine.defaultModel }

    /** True when Fish Audio S2/S3 is active and performs inline `[bracket]` emotion / paralanguage cues. */
    val supportsInlineEmotionCues: Boolean
        get() = ttsEngine == TtsEngineKind.FISH_AUDIO && !effectiveTtsModel.equals("s1", ignoreCase = true)

    fun withRecordedTTFT(providerId: String, modelId: String, ms: Int): LiveVoiceSettings {
        val clamped = ms.coerceIn(50, 30_000)
        val key = latencyKey(providerId, modelId)
        val prev = ttftHistoryMs[key]
        val next = if (prev != null) (prev * 0.7 + clamped * 0.3).toInt() else clamped
        return copy(ttftHistoryMs = ttftHistoryMs + (key to next))
    }

    /**
     * Builds a low-latency spoken-conversation system prompt tailored to Real-Time Live Voice mode,
     * enforcing turn-by-turn language matching AND Fish Audio emotional acting cues when enabled.
     */
    fun buildLiveVoiceSystemPrompt(
        turnLanguage: LiveDetectedLanguage? = null,
        isUserLocked: Boolean = false,
    ): String {
        val nowStr = java.text.SimpleDateFormat("yyyy-MM-dd (EEEE) HH:mm", Locale.US).format(java.util.Date())
        val languageRule = turnLanguage?.llmReplyDirective(isUserLocked)
            ?: "LANGUAGE RULE: Always prioritize any explicit reply language requested by the user (e.g. if they speak Chinese and ask you to reply in English, reply ONLY in English). Otherwise, match the exact language of the user's latest utterance."
        val emotionBlock = if (supportsInlineEmotionCues) {
            LiveEmotionCue.llmActingDirective
        } else {
            "- Never write stage directions, emotion tags or bracketed cues; express feelings only through natural wording and punctuation (such as \"……\")."
        }
        return """
            $languageRule
            CURRENT LOCAL DATE & TIME: $nowStr
            You are DSHarness Go in live real-time voice conversation mode (voice persona: ${activeVoice.name}).
            ${personaStyle.llmStyleInstruction}
            CRITICAL REAL-TIME VOICE RULES:
            - $languageRule
            - This is a live spoken phone-like conversation. Respond immediately without long internal deliberation or chain-of-thought.
            - Start with a crisp short opening clause (6 to 12 CJK characters or 4 to 8 English words) ending with a natural comma so speech playback begins instantaneously.
            - Give the direct answer in the very first sentence with zero robotic preamble.
            - Keep replies natural, human, and concise (typically 1 to 3 short spoken sentences, roughly 30 to 90 CJK characters or 25 to 60 English words) unless the user explicitly asks you to elaborate.
            - Speak numbers naturally in words when comfortable for TTS.
            - Output pure spoken prose only: NEVER use Markdown headings, bold/italic asterisks, bullet lists, numbered lists, tables, or code blocks.
            $emotionBlock
        """.trimIndent()
    }

    companion object {
        fun latencyKey(providerId: String, modelId: String): String = "$providerId::$modelId"
    }
}

data class LiveVoiceModelRouteCandidate(
    val provider: LocalProvider,
    val modelId: String,
    val speedScore: Int,
    val tierLabelZh: String,
    val averageTTFTMs: Int?,
    val isFlashTier: Boolean,
) {
    val id: String get() = "${provider.id}::$modelId"
    val displayTitle: String get() = io.github.hakunm.deepseekharness.ui.chat.shortModelDisplayName(modelId)
}

/**
 * Automatically scans ALL configured providers (with API keys) and selects the fastest Flash / Lite
 * model for Real-Time Live Voice without mutating the user's main chat model selection.
 */
object LiveVoiceModelRouter {
    private val mediaKeywords = listOf(
        "dall-e", "midjourney", "flux", "sdxl", "stable-diffusion", "imagen", "kolors",
        "wanx", "kling", "sora", "veo", "suno", "udio", "tts", "whisper", "embedding",
        "embed", "rerank", "moderation", "audio-preview", "image-generation",
    )

    private fun isImageOrMediaModel(modelId: String): Boolean {
        val lower = modelId.lowercase(Locale.ROOT)
        return mediaKeywords.any { lower.contains(it) }
    }

    fun rankedCandidates(
        providers: List<LocalProvider>,
        activeProviderId: String?,
        ttftHistoryMs: Map<String, Int> = emptyMap(),
    ): List<LiveVoiceModelRouteCandidate> {
        val candidates = mutableListOf<LiveVoiceModelRouteCandidate>()
        val seen = hashSetOf<String>()

        for (provider in providers) {
            if (provider.apiKey.isBlank()) continue
            val pool = buildList {
                provider.defaultModel?.takeIf { it.isNotBlank() }?.let { add(it) }
                addAll(provider.models)
                if (provider.baseUrl.contains("api.deepseek.com", ignoreCase = true) &&
                    provider.models.none { it.equals("deepseek-chat", ignoreCase = true) }
                ) {
                    add("deepseek-chat")
                }
            }
            for (raw in pool) {
                val modelId = raw.trim()
                if (modelId.isEmpty() || isImageOrMediaModel(modelId)) continue
                val key = "${provider.id}::${modelId.lowercase(Locale.ROOT)}"
                if (!seen.add(key)) continue
                val ttft = ttftHistoryMs[LiveVoiceSettings.latencyKey(provider.id, modelId)]
                val scored = score(modelId, provider.id == activeProviderId, ttft)
                candidates += LiveVoiceModelRouteCandidate(
                    provider = provider,
                    modelId = modelId,
                    speedScore = scored.score,
                    tierLabelZh = scored.tierLabelZh,
                    averageTTFTMs = ttft,
                    isFlashTier = scored.isFlashTier,
                )
            }
        }

        return candidates.sortedWith(
            compareByDescending<LiveVoiceModelRouteCandidate> { it.speedScore }
                .thenBy { it.averageTTFTMs ?: Int.MAX_VALUE }
                .thenBy { it.modelId.lowercase(Locale.ROOT) },
        )
    }

    fun resolveRoute(
        providers: List<LocalProvider>,
        activeProvider: LocalProvider?,
        activeModelId: String?,
        settings: LiveVoiceSettings,
    ): LiveVoiceModelRouteCandidate? {
        val ranked = rankedCandidates(providers, activeProvider?.id, settings.ttftHistoryMs)
        when (settings.routingMode) {
            LiveVoiceRoutingMode.AUTO_FASTEST_FLASH -> {
                ranked.firstOrNull()?.let { return it }
            }
            LiveVoiceRoutingMode.PINNED_MODEL -> {
                val pid = settings.pinnedProviderId
                val mid = settings.pinnedModelId
                if (!pid.isNullOrBlank() && !mid.isNullOrBlank()) {
                    ranked.firstOrNull { it.provider.id == pid && it.modelId == mid }?.let { return it }
                }
                ranked.firstOrNull()?.let { return it }
            }
            LiveVoiceRoutingMode.FOLLOW_ACTIVE_CHAT -> {
                if (activeProvider != null && activeProvider.apiKey.isNotBlank()) {
                    var model = activeModelId?.takeIf { it.isNotBlank() }
                        ?: activeProvider.defaultModel
                        ?: activeProvider.models.firstOrNull()
                    if (!model.isNullOrBlank()) {
                        if (activeProvider.baseUrl.contains("api.deepseek.com", ignoreCase = true) &&
                            model.equals("deepseek-reasoner", ignoreCase = true)
                        ) {
                            model = "deepseek-chat"
                        }
                        val ttft = settings.ttftHistoryMs[LiveVoiceSettings.latencyKey(activeProvider.id, model)]
                        val scored = score(model, true, ttft)
                        return LiveVoiceModelRouteCandidate(
                            provider = activeProvider,
                            modelId = model,
                            speedScore = scored.score,
                            tierLabelZh = scored.tierLabelZh,
                            averageTTFTMs = ttft,
                            isFlashTier = scored.isFlashTier,
                        )
                    }
                }
                ranked.firstOrNull()?.let { return it }
            }
        }
        return null
    }

    private data class SpeedScore(val score: Int, val tierLabelZh: String, val isFlashTier: Boolean)

    private fun score(modelId: String, isActiveProvider: Boolean, averageTTFTMs: Int?): SpeedScore {
        val lower = modelId.lowercase(Locale.ROOT)
        var points = 50
        var tier = "标准对话"
        var isFlash = false

        when {
            lower.contains("flash-lite") || lower.contains("flash_lite") -> {
                points = 132; tier = "极速 Flash"; isFlash = true
            }
            lower.contains("flash-eco") || lower.contains("flash_eco") -> {
                points = 128; tier = "极速 Flash"; isFlash = true
            }
            lower.contains("flash") -> {
                points = 122; tier = "极速 Flash"; isFlash = true
            }
            lower.contains("haiku") -> {
                points = 108; tier = "高速轻量"; isFlash = true
            }
            lower.contains("nano") -> {
                points = 104; tier = "高速轻量"; isFlash = true
            }
            listOf("mini", "lite", "turbo", "instant", "fast", "air").any { lower.contains(it) } -> {
                points = 96; tier = "高速轻量"; isFlash = true
            }
            lower == "deepseek-chat" || lower.endsWith("/deepseek-chat") -> {
                points = 90; tier = "高速对话"; isFlash = true
            }
            lower.contains("gpt-4o") || lower.contains("sonnet") || lower.contains("plus") -> {
                points = 64; tier = "标准对话"
            }
        }

        when {
            lower.contains("reasoner") || lower.contains("-r1") || lower.endsWith("r1") || lower.contains("/r1") -> {
                points -= 75; tier = "推理模型"; isFlash = false
            }
            lower.contains("thinking") || lower.contains("qwq") -> {
                points -= 65; tier = "推理模型"; isFlash = false
            }
            lower.startsWith("o1") || lower.startsWith("o3") || lower.contains("/o1") || lower.contains("/o3") -> {
                points -= 65; tier = "推理模型"; isFlash = false
            }
            lower.contains("opus") || lower.contains("ultra") -> {
                points -= 55; if (!isFlash) tier = "旗舰模型"
            }
            lower.contains("max") && !isFlash -> {
                points -= 40; tier = "旗舰模型"
            }
            lower.contains("pro") && !isFlash -> {
                points -= 24; tier = "旗舰模型"
            }
        }

        if (isActiveProvider) points += 6
        if (averageTTFTMs != null) {
            points += when {
                averageTTFTMs <= 550 -> 14
                averageTTFTMs <= 950 -> 8
                averageTTFTMs <= 1600 -> 2
                averageTTFTMs >= 3000 -> -16
                else -> 0
            }
        }
        return SpeedScore(points, tier, isFlash)
    }
}

class LiveVoiceSettingsStore private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val voicesDir = File(appContext.filesDir, "dsh_voices").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val diagnostics by lazy { LiveVoiceDiagnosticsStore(appContext.cacheDir, Executors.newSingleThreadExecutor()) }
    private val _state = MutableStateFlow(load())
    val state: StateFlow<LiveVoiceSettings> = _state.asStateFlow()

    val current: LiveVoiceSettings get() = _state.value

    private fun load(): LiveVoiceSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return LiveVoiceSettings()
        return runCatching { json.decodeFromString<LiveVoiceSettings>(raw) }.getOrDefault(LiveVoiceSettings())
    }

    fun update(transform: (LiveVoiceSettings) -> LiveVoiceSettings) {
        val next = transform(_state.value)
        _state.value = next
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(next)).apply()
    }

    fun selectVoice(voiceId: String) {
        update { cur ->
            val target = cur.allVoices.firstOrNull { it.id == voiceId }
            cur.copy(
                selectedVoiceId = target?.id ?: cur.selectedVoiceId,
                personaStyle = target?.recommendedPersona ?: cur.personaStyle,
            )
        }
    }

    fun recordTTFT(providerId: String, modelId: String, ms: Int) {
        update { it.withRecordedTTFT(providerId, modelId, ms) }
    }

    private val securePrefs by lazy {
        runCatching {
            androidx.security.crypto.EncryptedSharedPreferences.create(
                appContext,
                SECURE_PREFS_NAME,
                androidx.security.crypto.MasterKey.Builder(appContext)
                    .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                    .build(),
                androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrNull()
    }
    private val memoryOnlySecrets = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun saveTtsApiKey(engine: TtsEngineKind, apiKey: String) {
        val clean = apiKey.trim()
        val keyName = "tts_key_${engine.name}"
        val sec = securePrefs
        if (sec != null) {
            sec.edit().apply {
                if (clean.isEmpty()) remove(keyName) else putString(keyName, clean)
            }.apply()
        } else {
            // Never fall back to plaintext SharedPreferences when Android Keystore is unavailable (e.g., JVM tests).
            if (clean.isEmpty()) memoryOnlySecrets.remove(keyName) else memoryOnlySecrets[keyName] = clean
        }
        // Always scrub any legacy plaintext key entry from ordinary prefs.
        if (prefs.contains(keyName)) {
            prefs.edit().remove(keyName).apply()
        }
    }

    fun loadTtsApiKey(engine: TtsEngineKind): String {
        val keyName = "tts_key_${engine.name}"
        val sec = securePrefs
        if (sec != null) {
            val encrypted = sec.getString(keyName, "").orEmpty()
            if (encrypted.isNotBlank()) {
                if (prefs.contains(keyName)) prefs.edit().remove(keyName).apply()
                return encrypted
            }
            // One-time silent migration from legacy plaintext SharedPreferences -> EncryptedSharedPreferences.
            val legacy = prefs.getString(keyName, "").orEmpty().trim()
            if (legacy.isNotEmpty()) {
                sec.edit().putString(keyName, legacy).apply()
                prefs.edit().remove(keyName).apply()
                return legacy
            }
            return ""
        }
        return memoryOnlySecrets[keyName].orEmpty()
    }

    fun isOnDeviceTtsReady(cfg: LiveVoiceSettings = current): Boolean {
        if (!cfg.ttsEngine.isOnDevice) return false
        return OnDeviceTtsPackManager.isEngineReady(appContext, cfg.ttsEngine)
    }

    fun isExpressiveTtsReady(cfg: LiveVoiceSettings = current): Boolean {
        if (!cfg.ttsEngine.isCloudOrSelfHosted) return false
        val host = runCatching { java.net.URI(cfg.effectiveTtsBaseUrl.trim()).host?.lowercase(Locale.ROOT).orEmpty() }
            .getOrDefault("")
        val isLocalHost = host == "127.0.0.1" || host == "localhost" || host == "::1" ||
            host.startsWith("192.168.") || host.startsWith("10.")
        val isOfficialFishHost = host == "fish.audio" || host == "api.fish.audio" || host.endsWith(".fish.audio")
        val selfHosted = isLocalHost || (cfg.ttsEngine == TtsEngineKind.FISH_AUDIO && host.isNotEmpty() && !isOfficialFishHost)
        return selfHosted || loadTtsApiKey(cfg.ttsEngine).isNotBlank()
    }

    sealed interface CustomVoiceSyncOutcome {
        data object AlreadySynced : CustomVoiceSyncOutcome
        data class RegisteredCloud(val remoteId: String) : CustomVoiceSyncOutcome
        data object EnabledInlineZeroShot : CustomVoiceSyncOutcome
        data class Failed(val message: String) : CustomVoiceSyncOutcome
    }

    suspend fun syncCustomVoiceForCurrentEngine(
        voice: VoiceProfile,
        forceRetryCloud: Boolean = false,
    ): Pair<VoiceProfile, CustomVoiceSyncOutcome> {
        val cfg = current
        val existing = voice.remoteVoiceIdsByEngine[cfg.ttsEngine.name].orEmpty()
        if (!forceRetryCloud && existing.isNotBlank()) return voice to CustomVoiceSyncOutcome.AlreadySynced
        if (!voice.isCustom || !cfg.ttsEngine.isCloudOrSelfHosted || !isExpressiveTtsReady(cfg)) {
            return voice to CustomVoiceSyncOutcome.Failed("请先配置当前语音引擎的 API Key")
        }
        val path = voice.referenceAudioPath ?: return voice to CustomVoiceSyncOutcome.Failed("未找到本地参考音频文件")
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return voice to CustomVoiceSyncOutcome.Failed("参考音频文件不存在")
        val mime = when (file.extension.lowercase(Locale.ROOT)) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            else -> "audio/mp4"
        }
        return runCatching {
            val remoteId = ExpressiveTtsClient.registerCustomVoice(
                displayName = voice.name,
                transcript = voice.referenceTranscript.orEmpty(),
                audioBytes = file.readBytes(),
                fileName = file.name,
                mimeType = mime,
                settings = cfg,
                apiKey = loadTtsApiKey(cfg.ttsEngine),
            )
            val updated = voice.copy(
                remoteVoiceIdsByEngine = voice.remoteVoiceIdsByEngine + (cfg.ttsEngine.name to remoteId),
                fishReferenceId = if (cfg.ttsEngine == TtsEngineKind.FISH_AUDIO && remoteId != "inline") remoteId else voice.fishReferenceId,
            )
            update { cur ->
                cur.copy(customVoices = cur.customVoices.map { if (it.id == voice.id) updated else it })
            }
            val outcome = if (remoteId == "inline") CustomVoiceSyncOutcome.EnabledInlineZeroShot else CustomVoiceSyncOutcome.RegisteredCloud(remoteId)
            updated to outcome
        }.getOrElse { err ->
            voice to CustomVoiceSyncOutcome.Failed(err.message ?: "同步失败")
        }
    }

    /**
     * Imports a user-selected reference audio file (MP3/WAV/M4A/OGG) into private voice storage
     * and creates a saved custom [VoiceProfile] ready for immediate selection.
     */
    fun importCustomVoice(
        name: String,
        audioUri: Uri?,
        transcript: String = "",
        palette: VoiceOrbPalette = VoiceOrbPalette.AURORA,
        pitch: Float = 1.0f,
    ): VoiceProfile {
        val id = "custom-${UUID.randomUUID().toString().take(8)}"
        var savedPath: String? = null
        var originalFileName: String? = null
        if (audioUri != null) {
            val folder = File(voicesDir, id).apply { mkdirs() }
            originalFileName = queryDisplayName(audioUri) ?: "reference.wav"
            val ext = originalFileName.substringAfterLast('.', "wav")
                .filter { it.isLetterOrDigit() }
                .take(6)
                .ifBlank { "wav" }
            val dest = File(folder, "ref.$ext")
            val staged = File(folder, ".ref-${UUID.randomUUID()}.tmp")
            try {
                appContext.contentResolver.openInputStream(audioUri)?.use { input ->
                    java.io.FileOutputStream(staged).use { out ->
                        input.copyTo(out)
                        out.flush()
                        runCatching { out.fd.sync() }
                    }
                }
                if (staged.isFile && staged.length() > 0L) {
                    io.github.hakunm.deepseekharness.local.SafeFileImporter.moveAtomically(staged, dest)
                    savedPath = dest.absolutePath
                }
            } finally {
                if (staged.exists()) staged.delete()
            }
        }
        val cleanName = name.trim().ifBlank { "我的声音" }
        val profile = VoiceProfile(
            id = id,
            name = cleanName,
            subtitle = if (originalFileName != null) "自定义参考音色 · $originalFileName" else "自定义音色",
            isCustom = true,
            orbPalette = palette,
            pitch = pitch.coerceIn(0.7f, 1.35f),
            referenceAudioPath = savedPath,
            referenceFileName = originalFileName,
            referenceTranscript = transcript.trim().takeIf { it.isNotEmpty() },
        )
        update { cur ->
            cur.copy(
                customVoices = listOf(profile) + cur.customVoices,
                selectedVoiceId = profile.id,
            )
        }
        return profile
    }

    fun updateCustomVoice(
        voiceId: String,
        name: String,
        transcript: String,
        palette: VoiceOrbPalette,
        pitch: Float,
        newAudioUri: Uri? = null,
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        var replacedPath: String? = null
        var replacedFileName: String? = null
        if (newAudioUri != null) {
            val folder = File(voicesDir, voiceId).apply { mkdirs() }
            val display = queryDisplayName(newAudioUri) ?: "reference.wav"
            val ext = display.substringAfterLast('.', "wav")
                .filter { it.isLetterOrDigit() }
                .take(6)
                .ifBlank { "wav" }
            val dest = File(folder, "ref.$ext")
            val staged = File(folder, ".ref-${UUID.randomUUID()}.tmp")
            try {
                appContext.contentResolver.openInputStream(newAudioUri)?.use { input ->
                    java.io.FileOutputStream(staged).use { out ->
                        input.copyTo(out)
                        out.flush()
                        runCatching { out.fd.sync() }
                    }
                }
                if (staged.isFile && staged.length() > 0L) {
                    io.github.hakunm.deepseekharness.local.SafeFileImporter.moveAtomically(staged, dest)
                    replacedPath = dest.absolutePath
                    replacedFileName = display
                }
            } finally {
                if (staged.exists()) staged.delete()
            }
        }
        update { cur ->
            cur.copy(
                customVoices = cur.customVoices.map { voice ->
                    if (voice.id == voiceId) {
                        val audioChanged = replacedPath != null
                        voice.copy(
                            name = cleanName,
                            subtitle = if (audioChanged && replacedFileName != null) "自定义参考音色 · $replacedFileName" else voice.subtitle,
                            orbPalette = palette,
                            pitch = pitch.coerceIn(0.7f, 1.35f),
                            referenceAudioPath = replacedPath ?: voice.referenceAudioPath,
                            referenceFileName = replacedFileName ?: voice.referenceFileName,
                            referenceTranscript = transcript.trim().takeIf { it.isNotEmpty() },
                            remoteVoiceIdsByEngine = if (audioChanged) emptyMap() else voice.remoteVoiceIdsByEngine,
                        )
                    } else voice
                },
            )
        }
    }

    fun deleteCustomVoice(voiceId: String) {
        val folder = File(voicesDir, voiceId)
        if (folder.exists()) runCatching { folder.deleteRecursively() }
        update { cur ->
            val remaining = cur.customVoices.filterNot { it.id == voiceId }
            val nextSelected = if (cur.selectedVoiceId == voiceId) {
                remaining.firstOrNull()?.id ?: VoiceProfile.builtInPresets.first().id
            } else {
                cur.selectedVoiceId
            }
            cur.copy(customVoices = remaining, selectedVoiceId = nextSelected)
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    companion object {
        private const val PREFS_NAME = "dsh_live_voice_settings"
        private const val SECURE_PREFS_NAME = "dsh_live_voice_secrets"
        private const val KEY_SETTINGS = "settings_json"
        @Volatile private var instance: LiveVoiceSettingsStore? = null

        fun get(context: Context): LiveVoiceSettingsStore =
            instance ?: synchronized(this) {
                instance ?: LiveVoiceSettingsStore(context).also { instance = it }
            }
    }
}
