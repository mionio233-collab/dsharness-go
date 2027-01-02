package io.github.hakunm.deepseekharness.voice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Inline emotion / paralanguage cue support for expressive cloud TTS (Fish Audio S2 / S3 `[bracket]` cues).
 * Mirrors iOS `LiveEmotionCue` 100%: cues are sent verbatim to Fish Audio (`s3-pro`) and stripped everywhere else
 * (on-screen text, chat history, echo-cancellation reference text, and non-Fish TTS engines).
 */
object LiveEmotionCue {
    private val cueHeads: Set<String> = setOf(
        // Basic & advanced emotions
        "happy", "sad", "angry", "excited", "calm", "nervous", "confident", "surprised", "satisfied", "delighted",
        "scared", "worried", "upset", "frustrated", "depressed", "empathetic", "embarrassed", "disgusted", "moved",
        "proud", "relaxed", "grateful", "curious", "sarcastic", "disdainful", "unhappy", "anxious", "hysterical",
        "indifferent", "uncertain", "doubtful", "confused", "disappointed", "regretful", "guilty", "ashamed",
        "jealous", "envious", "hopeful", "optimistic", "pessimistic", "nostalgic", "lonely", "bored",
        "contemptuous", "sympathetic", "compassionate", "determined", "resigned", "relieved", "heartbroken",
        "aggrieved", "hurt", "wronged", "tearful", "teary", "pouting", "sulky", "shy", "playful", "teasing",
        "cheerful", "gentle", "warm", "tender", "apologetic", "hesitant", "thoughtful", "serious", "enthusiastic",
        "encouraging", "friendly", "loving", "affectionate", "comforting", "reassuring", "amused", "joyful",
        "giddy", "flustered", "startled", "panicked", "exhausted", "tired", "sleepy", "annoyed", "furious",
        "pleading", "begging", "mysterious", "urgent", "narrator",
        // Tones
        "shouting", "screaming", "whispering", "whisper", "whispers", "soft", "emphasis", "quietly", "loudly",
        // Human sounds
        "laughing", "laugh", "laughs", "chuckling", "chuckle", "chuckles", "giggling", "giggle", "giggles",
        "sobbing", "sob", "sobs", "crying", "cry", "cries", "sighing", "sigh", "sighs", "groaning", "groan",
        "panting", "gasping", "gasp", "gasps", "yawning", "yawn", "snoring", "sniffling", "sniffle",
        "sniffles", "choking", "trembling", "shaky", "breathless", "exhale", "inhale",
        // Pauses (keep Fish Audio break / long-break; multi-word phrases handled via exactCuePhrases)
        "break", "long-break",
    )

    private val exactCuePhrases: Set<String> = setOf(
        "voice breaking", "holding back tears", "clear throat", "clearing throat",
        "short pause", "long pause", "audience laughing", "background noise", "background music", "crowd cheering",
    )

    private val modifiers: Set<String> = setOf(
        "slightly", "very", "extremely", "a", "bit", "mildly", "deeply", "really", "super", "somewhat", "quite", "so",
    )

    private val cueRegex = Regex("""[ \t]?\[([A-Za-z][A-Za-z ,'\-]{0,60})\](?!\()[ \t]?""")

    fun isCueBody(body: String): Boolean {
        val normalizedPhrase = body.trim().lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ")
        if (normalizedPhrase in exactCuePhrases) return true
        val words = normalizedPhrase.split(' ', ',').filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        for (word in words) {
            if (word in modifiers) continue
            return word in cueHeads
        }
        return false
    }

    fun stripCues(text: String): String {
        if ('[' !in text) return text
        val matches = cueRegex.findAll(text).toList()
        if (matches.isEmpty()) return text
        val out = StringBuilder(text.length)
        var cursor = 0
        for (m in matches) {
            val body = m.groupValues.getOrNull(1).orEmpty()
            if (!isCueBody(body)) continue
            out.append(text, cursor, m.range.first)
            val matched = m.value
            if (matched.startsWith(" ") && matched.endsWith(" ") && out.isNotEmpty()) {
                val last = out[out.length - 1]
                if (last.code < 128 && (last.isLetter() || last in ".,!?;:")) {
                    out.append(' ')
                }
            }
            cursor = m.range.last + 1
        }
        out.append(text, cursor, text.length)
        return out.toString().trim()
    }

    fun containsCue(text: String): Boolean = stripCues(text) != text.trim()

    val llmActingDirective: String = """
        EMOTIONAL VOICE ACTING (your reply is performed by an expressive human-like voice engine that reads inline cues):
        - You have genuine feelings in this conversation, like a real person on a phone call. Let them show in your voice.
        - Right before a sentence whose feeling is not neutral, write ONE short English cue in square brackets. Emotions: [happy], [delighted], [excited], [playful], [teasing], [warm], [gentle], [empathetic], [comforting], [sad], [disappointed], [worried], [nervous], [embarrassed], [shy], [upset], [frustrated], [surprised], [curious], [relieved], [moved], [proud], [apologetic]. Intensity words are allowed: [slightly sad], [very excited].
        - Human sounds (put them exactly where the sound happens, usually followed by matching words): [laughing] 哈哈哈 / haha, [chuckling], [giggling], [sighing], [gasping], [sniffling], [sobbing], [crying loudly], [voice breaking].
        - Pauses: [break] for a short beat or hesitation, [long-break] for a heavier silence (e.g. right before saying something hard or after something sad). A natural "……" also works.
        - When the user insults, scolds, mocks or yells at you: do NOT fight back and do NOT lecture. Sound genuinely wronged and hurt (委屈), e.g. "[aggrieved, holding back tears] 你怎么能这么说我呀…… [sniffling] 我真的有在很认真地帮你。" If the user is extremely harsh you may break into [sobbing]. Soften again once they apologize or are kind.
        - When the user shares good news or jokes: [delighted] / [excited] and [laughing]. When the user is sad, lonely or stressed: [gentle][soft tone] and [sighing] where natural. When something is shocking: [gasping] or [surprised].
        - Match the cue to the words (never [excited] on bad news). Use at most one emotion cue per sentence and at most three cues per reply; plain neutral sentences need no cue. Never overact.
        - Cues are ALWAYS lowercase English in square brackets, even when you reply in Chinese, Japanese or Korean. Never translate, explain, quote or mention the cues, and never put them inside a word.
    """.trimIndent()
}

/** Echo-aware barge-in filter & leading-echo stripper (full iOS `LiveVoiceBargeInFilter` parity). */
object LiveVoiceBargeInFilter {
    private val stopCommands = setOf(
        "停", "停一下", "停下来", "先停一下", "好了停", "别说了", "不要说了", "不用说了",
        "好了别说了", "打住", "闭嘴", "stop", "stop talking", "be quiet", "quiet",
    )

    fun isPureStopCommand(raw: String): Boolean =
        raw.trim { it.isWhitespace() || it.category.name.endsWith("_PUNCTUATION") }.lowercase(Locale.ROOT) in stopCommands

    private val instantInterruptKeywords = setOf(
        "停", "等", "喂", "别", "换", "先", "打断", "停下", "等等", "不对", "不是", "好了", "够了", "闭嘴",
        "算了", "不用", "行了", "那个", "我想", "请问", "嗯", "别说", "暂停", "打住", "哈喽", "你好",
        "stop", "wait", "hey", "hold", "pause", "no", "cancel", "quiet", "excuse", "hello", "sorry",
        "待って", "止めて", "잠깐", "멈춰",
    )

    fun normalizedSpeechTokens(text: String): String =
        text.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    /**
     * Removes a leading stretch of the user's transcript that is really loudspeaker echo of what the assistant
     * was saying right before barge-in. Returns `""` when the entire transcript is echo.
     */
    fun stripLeadingEcho(userText: String, assistantSpoken: String): String {
        val trimmed = userText.trim()
        val assistantNorm = normalizedSpeechTokens(assistantSpoken)
        if (trimmed.isEmpty() || assistantNorm.length < 2) return trimmed

        val trimmedNorm = normalizedSpeechTokens(trimmed)
        val exactMultiCharEcho = trimmedNorm.length >= 2 && assistantNorm.contains(trimmedNorm)
        if (!exactMultiCharEcho && (isPureStopCommand(trimmed) ||
                LiveUtteranceSanitizer.recognizedInput(trimmed, interrupted = false) != trimmed)) return trimmed

        val normChars = mutableListOf<Char>()
        val normToOriginal = mutableListOf<Int>()
        trimmed.forEachIndexed { idx, ch ->
            val low = ch.lowercaseChar()
            if (low.isLetterOrDigit()) {
                normChars += low
                normToOriginal += idx
            }
        }
        if (normChars.size < 2) return trimmed

        var echoLen = 0
        for (len in normChars.size downTo 2) {
            val slice = String(normChars.subList(0, len).toCharArray())
            if (assistantNorm.contains(slice)) {
                echoLen = len
                break
            }
        }
        if (echoLen == 0) return trimmed
        if (echoLen == normChars.size) return ""

        val restStart = normToOriginal[echoLen]
        val rest = trimmed.substring(restStart)
            .trim(' ', '\t', '\n', '\r', '，', ',', '。', '.', '！', '!', '？', '?', '、', '；', ';', '：', ':', '…')
        return if (normalizedSpeechTokens(rest).length >= 2 || isPureStopCommand(rest)) rest else trimmed
    }

    private val interruptCommands = setOf(
        "停", "等", "别", "换", "打断", "停下", "等等", "等一下", "不对", "不是", "好了", "够了", "闭嘴",
        "算了", "不用", "行了", "别说", "暂停", "打住", "stop", "wait", "hold", "pause", "no", "cancel",
        "quiet", "待って", "止めて", "잠깐", "멈춰",
    )

    fun isInterruptCommand(text: String): Boolean =
        isPureStopCommand(text) || normalizedSpeechTokens(text) in interruptCommands

    private fun hasRecognizedSpeech(text: String) =
        normalizedSpeechTokens(text).let { it.isNotEmpty() && it != "the" }

    private val digits = "零一二三四五六七八九".withIndex().associate { it.value to it.index.toLong() } +
        mapOf('〇' to 0L, '两' to 2L)
    private val units = mapOf('十' to 10L, '百' to 100L, '千' to 1000L, '万' to 10000L)
    private val numerals = Regex("[零〇一二两三四五六七八九十百千万]+")
    private val controlTags = Regex("""<\|[^|]*\|>""")
    private val temperatureUnit = Regex("℃|°c|摄氏度|℉|°f|华氏度")
    private val percentage = Regex("""(\d+(?:\.\d+)?)%""")
    private val decimalPoint = Regex("(?<=[0-9])点(?=[0-9])")
    private val asciiRun = Regex("[a-z0-9]+")
    private val whitespace = Regex("""\s+""")
    // 延迟加载只暴露函数类型，避免无 Android 类的 JVM 在初始化过滤器时解析 ICU。
    private val hanToLatin by lazy {
        runCatching<(String) -> String> {
            val converter = android.icu.text.Transliterator.getInstance("Han-Latin; NFD; [:Nonspacing Mark:] Remove; NFC")
            converter::transliterate
        }.getOrNull()
    }

    private fun decimalDigits(run: String): String {
        fun literal() = buildString {
            for (ch in run) append(digits[ch]?.toString() ?: ch.toString())
        }
        if (run.none { it in units }) return literal()

        // 万前后各限一个四位节，节内单位严格递减，畸形串退回逐字转换。
        var high = 0L
        var section = 0L
        var place = 10000L
        var pending: Long? = null
        var zero = false
        for (ch in run) {
            val digit = digits[ch]
            if (digit != null) {
                if (pending != null) return literal()
                if (digit == 0L) {
                    if (zero || high + section == 0L) return literal()
                    zero = true
                } else {
                    pending = digit
                }
                continue
            }
            val unit = units.getValue(ch)
            if (ch == '万') {
                if (high != 0L || (zero && pending == null)) return literal()
                high = (section + (pending ?: 0L)) * unit
                if (high == 0L) return literal()
                section = 0L
            } else {
                if (unit >= place || (pending == null && !(unit == 10L && section == 0L && !zero))) return literal()
                section += (pending ?: 1L) * unit
            }
            place = unit
            pending = null
            zero = false
        }
        if (zero && pending == null) return literal()
        // “一百五”省略十位单位，“一百零五”明确是个位。
        return (high + section + (pending ?: 0L) * (if (zero) 1L else place / 10)).toString()
    }

    fun echoComparableTokens(text: String): String =
        text.replace(controlTags, "").lowercase(Locale.ROOT)
            .replace(temperatureUnit, "度")
            .replace(percentage, "百分之$1")
            .replace(numerals) { decimalDigits(it.value) }
            .replace(decimalPoint, "")
            .filter { it.isLetterOrDigit() }

    fun phoneticSyllables(text: String): List<String> {
        val comparable = echoComparableTokens(text)
        if (comparable.none { it.code in 0x4E00..0x9FFF }) return emptyList()
        val converter = hanToLatin ?: return emptyList()
        // 分隔数字和拼音，避免“查一下”变成单个 cha1xia。
        val spaced = comparable.replace(asciiRun) { " " + it.value + " " }
        return converter(spaced).lowercase(Locale.ROOT).split(whitespace)
            .map { token -> token.filter { it in 'a'..'z' || it in '0'..'9' } }
            .filter { it.isNotEmpty() }
    }

    private fun isEchoedPureStop(userText: String, assistantSpoken: String): Boolean {
        if (normalizedSpeechTokens(userText).length <= 1) return false
        return echoComparableTokens(assistantSpoken).takeLast(80).contains(echoComparableTokens(userText))
    }

    private fun areSimilarSyllables(lhs: String, rhs: String): Boolean {
        if (lhs == rhs) return true
        val size = min(lhs.length, rhs.length)
        if (size < 2) return false
        if (lhs.startsWith(rhs) || rhs.startsWith(lhs)) return true
        if (lhs.first() != rhs.first() || abs(lhs.length - rhs.length) > 1) return false
        val difference = (0 until size).first { lhs[it] != rhs[it] }
        val suffixLength = size - difference - if (lhs.length == rhs.length) 1 else 0
        return lhs.takeLast(suffixLength) == rhs.takeLast(suffixLength)
    }

    private fun <T> pairOverlap(user: List<T>, assistant: List<T>): Double {
        val pairs = assistant.zipWithNext().toHashSet()
        return user.zipWithNext().count { it in pairs }.toDouble() / (user.size - 1)
    }

    private fun containsSublist(source: List<String>, target: List<String>) =
        java.util.Collections.indexOfSubList(source, target) >= 0

    fun isLikelyAssistantEcho(userText: String, assistantSpoken: String): Boolean {
        val user = userText.trim()
        if (!hasRecognizedSpeech(user)) return false
        val aComp = echoComparableTokens(assistantSpoken)
        if (aComp.length < 2) return false
        if (isPureStopCommand(user)) return isEchoedPureStop(user, assistantSpoken)

        // 先比整句，避免剥掉共同前缀后只剩单位或同音的“停”。
        val fullUComp = echoComparableTokens(user)
        if (fullUComp.length >= 2 && aComp.contains(fullUComp)) return true
        val aSyl = phoneticSyllables(assistantSpoken)
        val fullUSyl = phoneticSyllables(user)
        if (fullUSyl.size >= 3 && containsSublist(aSyl, fullUSyl)) return true

        val stripped = stripLeadingEcho(user, assistantSpoken)
        if (!hasRecognizedSpeech(stripped)) return true
        if (stripped != user && isPureStopCommand(stripped)) return isEchoedPureStop(stripped, assistantSpoken)

        val target = LiveUtteranceSanitizer.recognizedInput(stripped, interrupted = true)
        val uComp = echoComparableTokens(target)
        if (uComp.length < 2) return false
        if (aComp.contains(uComp)) return true
        val uChars = uComp.toList()
        val aChars = aComp.toList()
        if (target != stripped) return uChars.size >= 4 && pairOverlap(uChars, aChars) >= 0.75

        if (uChars.size == 3 && uChars[1].code >= 128) {
            fun initial(ch: Char) = phoneticSyllables(ch.toString()).firstOrNull()?.firstOrNull()
            val lead = initial(uChars[0])
            if (lead != null && (1 until aChars.lastIndex).any { i ->
                    aChars[i] == uChars[1] && aChars[i + 1] == uChars[2] && initial(aChars[i - 1]) == lead
                }) return true
        }
        if (uChars.size >= 4 && pairOverlap(uChars, aChars) >= 0.65) return true
        val uSyl = if (target == user) fullUSyl else phoneticSyllables(target)
        if (uSyl.size >= 3 && containsSublist(aSyl, uSyl)) return true
        if (uSyl.size >= 4 && pairOverlap(uSyl, aSyl) >= 0.65) return true
        if (uSyl.size < 5 || aSyl.size < uSyl.size) return false
        return (0..aSyl.size - uSyl.size).any { start ->
            var exact = 0
            for (offset in uSyl.indices) {
                val lhs = uSyl[offset]
                val rhs = aSyl[start + offset]
                if (lhs == rhs) exact++ else if (!areSimilarSyllables(lhs, rhs)) return@any false
            }
            exact.toDouble() / uSyl.size >= 0.80
        }
    }

    fun shouldTriggerBargeIn(userPartial: String, assistantSpoken: String, playbackActive: Boolean = false): Boolean {
        if (!hasRecognizedSpeech(userPartial)) return false
        if (isPureStopCommand(userPartial)) return !isEchoedPureStop(userPartial, assistantSpoken)
        val assistantNorm = normalizedSpeechTokens(assistantSpoken)
        if (assistantNorm.isEmpty()) {
            if (playbackActive) return isInterruptCommand(userPartial)
            val uNorm = normalizedSpeechTokens(userPartial)
            return uNorm in instantInterruptKeywords || uNorm.length >= 2
        }
        if (isLikelyAssistantEcho(userPartial, assistantSpoken)) return false
        val newWords = stripLeadingEcho(userPartial, assistantSpoken)
        if (!hasRecognizedSpeech(newWords)) return false
        if (isPureStopCommand(newWords)) return !isEchoedPureStop(newWords, assistantSpoken)
        val userNorm = normalizedSpeechTokens(newWords)
        if (userNorm in instantInterruptKeywords) {
            return !(userNorm.length <= 1 && assistantNorm.takeLast(80).contains(userNorm))
        }
        if (userNorm.length < 2) return false
        return !isLikelyAssistantEcho(newWords, assistantSpoken)
    }
}

/**
 * Pure deterministic physical before-vs-after soft-duck ratio verifier (100% iOS parity).
 * When active playback is ducked to ~15% (-16.5 dB):
 * - Loudspeaker echo collapses (`postDuckRms / preDuckRms < 0.52`) -> rejected!
 * - Real human voice does NOT drop with speaker volume (`postDuckRms / preDuckRms >= 0.55`) -> passes to content gate!
 */
object LiveVoiceDuckRatioVerifier {
    fun shouldConfirmHumanBargeIn(
        preDuckRms: Float,
        postDuckMedianRms: Float,
        noiseFloor: Float,
        sensitive: Boolean,
    ): Boolean {
        if (preDuckRms <= 0.005f) return false
        val minPostFloor = if (sensitive) {
            maxOf(noiseFloor * 1.75f, 0.040f)
        } else {
            maxOf(noiseFloor * 2.1f, 0.055f)
        }
        if (postDuckMedianRms < minPostFloor) return false
        val ratio = postDuckMedianRms / preDuckRms
        val requiredRatio = if (sensitive) 0.50f else 0.56f
        return ratio >= requiredRatio
    }
}

@Serializable
enum class TtsEngineKind(
    val shortLabelZh: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val isCloudOrSelfHosted: Boolean,
    val isOnDevice: Boolean = false,
) {
    ON_DEVICE_KOKORO("本机 Kokoro", "", "kokoro-zh-en-int8", false, isOnDevice = true),
    ON_DEVICE_ZIPVOICE("本机 ZipVoice 克隆", "", "zipvoice-zh-en-int8", false, isOnDevice = true),
    SYSTEM("系统语音", "", "android-tts", false),
    FISH_AUDIO("Fish Audio", "https://api.fish.audio", "s3-pro", true),
    MINIMAX("MiniMax Speech", "https://api.minimaxi.com/v1", "speech-2.8-hd", true),
    SILICON_FLOW("硅基流动", "https://api.siliconflow.cn/v1", "FunAudioLLM/CosyVoice2-0.5B", true),
    OPENAI_COMPATIBLE("OpenAI 兼容", "https://api.openai.com/v1", "gpt-4o-mini-tts", true),
}

class ExpressiveTtsHttpException(val statusCode: Int, val detail: String) :
    Exception(if (detail.isBlank()) "语音合成失败（HTTP $statusCode）" else "语音合成失败（HTTP $statusCode）：${detail.take(180)}")

/** Compact MessagePack encoder for Fish Audio inline zero-shot cloning (`references`). */
object MiniMsgPack {
    fun encodeFishInlineTts(
        text: String,
        referenceAudio: ByteArray,
        referenceText: String,
        format: String = "wav",
        sampleRate: Int? = 24_000,
        latency: String = "low",
        speed: Double = 1.0,
        normalize: Boolean = true,
        temperature: Double = 0.75,
    ): ByteArray {
        val out = ByteArrayOutputStream(referenceAudio.size + 256)
        // Root map: text, format, latency, normalize, temperature, prosody, references (+ optional sample_rate)
        out.write(if (sampleRate == null) 0x87 else 0x88)
        appendString(out, "text"); appendString(out, text)
        appendString(out, "format"); appendString(out, format)
        if (sampleRate != null) {
            appendString(out, "sample_rate"); appendUInt32(out, sampleRate)
        }
        appendString(out, "latency"); appendString(out, latency)
        appendString(out, "normalize"); out.write(if (normalize) 0xC3 else 0xC2)
        appendString(out, "temperature"); appendFloat64(out, temperature)
        appendString(out, "prosody")
        out.write(0x82)
        appendString(out, "speed"); appendFloat64(out, speed)
        appendString(out, "volume"); out.write(0x00)
        appendString(out, "references")
        out.write(0x91)
        out.write(0x82)
        appendString(out, "audio"); appendBinary(out, referenceAudio)
        appendString(out, "text"); appendString(out, referenceText)
        return out.toByteArray()
    }

    private fun appendString(out: ByteArrayOutputStream, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        val n = b.size
        when {
            n <= 31 -> out.write(0xA0 or n)
            n <= 0xFF -> { out.write(0xD9); out.write(n) }
            n <= 0xFFFF -> { out.write(0xDA); out.write((n ushr 8) and 0xFF); out.write(n and 0xFF) }
            else -> {
                out.write(0xDB)
                out.write((n ushr 24) and 0xFF); out.write((n ushr 16) and 0xFF)
                out.write((n ushr 8) and 0xFF); out.write(n and 0xFF)
            }
        }
        out.write(b)
    }

    private fun appendBinary(out: ByteArrayOutputStream, b: ByteArray) {
        val n = b.size
        when {
            n <= 0xFF -> { out.write(0xC4); out.write(n) }
            n <= 0xFFFF -> { out.write(0xC5); out.write((n ushr 8) and 0xFF); out.write(n and 0xFF) }
            else -> {
                out.write(0xC6)
                out.write((n ushr 24) and 0xFF); out.write((n ushr 16) and 0xFF)
                out.write((n ushr 8) and 0xFF); out.write(n and 0xFF)
            }
        }
        out.write(b)
    }

    private fun appendFloat64(out: ByteArrayOutputStream, v: Double) {
        out.write(0xCB)
        val buf = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(v).array()
        out.write(buf)
    }

    private fun appendUInt32(out: ByteArrayOutputStream, v: Int) {
        out.write(0xCE)
        out.write((v ushr 24) and 0xFF); out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF); out.write(v and 0xFF)
    }
}

/** Multi-engine Cloud Expressive TTS client (Fish Audio s3-pro, MiniMax, SiliconFlow, OpenAI-compatible). */
object ExpressiveTtsClient {
    private const val MAX_AUDIO_RESPONSE_BYTES = 15 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    internal fun isFishCloudHost(url: String): Boolean {
        val host = runCatching { java.net.URI(url.trim()).host?.lowercase(Locale.ROOT) }.getOrNull().orEmpty()
        return host == "fish.audio" || host.endsWith(".fish.audio")
    }

    internal fun isSelfHostedLanHost(url: String): Boolean {
        val host = runCatching { java.net.URI(url.trim()).host?.lowercase(Locale.ROOT) }.getOrNull().orEmpty()
        if (host.isEmpty()) return false
        if (host.startsWith("192.168.") || host.startsWith("10.")) return true
        val parts = host.split('.')
        if (parts.size == 4 && parts[0] == "172") {
            val second = parts[1].toIntOrNull() ?: -1
            if (second in 16..31) return true
        }
        return host.endsWith(".local") || host.endsWith(".lan")
    }

    internal fun validateEndpoint(endpoint: String, allowSelfHostedHttp: Boolean = true): String {
        val requireHttps = !(allowSelfHostedHttp && isSelfHostedLanHost(endpoint))
        return io.github.hakunm.deepseekharness.local.NetworkSafety
            .validateSafeHttpUrl(endpoint, requireHttps = requireHttps)
            .toString()
    }

    data class SynthesizedAudio(
        val bytes: ByteArray,
        val isWav24k: Boolean,
    )

    suspend fun synthesizeSpeech(
        text: String,
        voice: VoiceProfile,
        settings: LiveVoiceSettings,
        apiKey: String,
        referenceAudioBytes: ByteArray? = null,
        lowLatency: Boolean = true,
    ): SynthesizedAudio = withContext(Dispatchers.IO) {
        val trimmed = text.trim()
        require(trimmed.isNotEmpty()) { "空文本无法合成语音" }
        val token = apiKey.trim()
        val baseUrl = settings.effectiveTtsBaseUrl.trimEnd('/')
        val model = settings.effectiveTtsModel
        val speed = settings.speechRate.toDouble().coerceIn(0.75, 1.40)

        when (settings.ttsEngine) {
            TtsEngineKind.SYSTEM,
            TtsEngineKind.ON_DEVICE_KOKORO,
            TtsEngineKind.ON_DEVICE_ZIPVOICE,
            -> error("Local engine does not use HTTP client")

            TtsEngineKind.FISH_AUDIO -> {
                val isCloud = isFishCloudHost(baseUrl)
                if (isCloud && token.isEmpty()) throw ExpressiveTtsHttpException(401, "尚未配置 Fish Audio API Key")
                val rawEndpoint = when {
                    baseUrl.endsWith("/v1/tts") -> baseUrl
                    baseUrl.endsWith("/v1") -> "$baseUrl/tts"
                    else -> "$baseUrl/v1/tts"
                }
                val endpoint = validateEndpoint(rawEndpoint, allowSelfHostedHttp = !isCloud)
                val refId = voice.resolvedVoiceId(TtsEngineKind.FISH_AUDIO, model)
                val latencyMode = if (lowLatency) "low" else "balanced"
                val fishText = if (model.equals("s1", ignoreCase = true)) LiveEmotionCue.stripCues(trimmed) else trimmed

                // Inline zero-shot MessagePack cloning when no cloud reference_id exists or mode is "inline"
                if ((refId.isEmpty() || refId == "inline") && referenceAudioBytes != null && referenceAudioBytes.isNotEmpty()) {
                    val payload = MiniMsgPack.encodeFishInlineTts(
                        text = fishText,
                        referenceAudio = referenceAudioBytes,
                        referenceText = voice.referenceTranscript.orEmpty(),
                        format = "wav",
                        sampleRate = 24_000,
                        latency = latencyMode,
                        speed = speed,
                        normalize = true,
                        temperature = 0.75,
                    )
                    val reqBuilder = Request.Builder()
                        .url(endpoint)
                        .post(payload.toRequestBody("application/msgpack".toMediaType()))
                    if (token.isNotEmpty()) reqBuilder.header("Authorization", "Bearer $token")
                    if (model.isNotEmpty()) reqBuilder.header("model", model)
                    return@withContext SynthesizedAudio(executeWithRetry(reqBuilder.build()), isWav24k = true)
                }

                val bodyJson = buildJsonObject {
                    put("text", fishText)
                    put("format", "wav")
                    put("sample_rate", 24_000)
                    put("latency", latencyMode)
                    put("normalize", true)
                    put("temperature", 0.75)
                    put("prosody", buildJsonObject {
                        put("speed", speed)
                        put("volume", 0)
                    })
                    if (refId.isNotEmpty() && refId != "inline") {
                        put("reference_id", refId)
                    }
                }.toString()

                val reqBuilder = Request.Builder()
                    .url(endpoint)
                    .post(bodyJson.toRequestBody("application/json".toMediaType()))
                if (token.isNotEmpty()) reqBuilder.header("Authorization", "Bearer $token")
                if (model.isNotEmpty()) reqBuilder.header("model", model)
                SynthesizedAudio(executeWithRetry(reqBuilder.build()), isWav24k = true)
            }

            TtsEngineKind.MINIMAX -> {
                if (token.isEmpty()) throw ExpressiveTtsHttpException(401, "尚未配置 MiniMax API Key")
                val endpoint = validateEndpoint(
                    if (baseUrl.endsWith("/t2a_v2")) baseUrl else "$baseUrl/t2a_v2",
                    allowSelfHostedHttp = false,
                )
                val voiceId = voice.resolvedVoiceId(TtsEngineKind.MINIMAX, model).ifEmpty { "female-shaonv" }
                val cleanText = LiveEmotionCue.stripCues(trimmed)
                val bodyJson = buildJsonObject {
                    put("model", model)
                    put("text", cleanText)
                    put("stream", false)
                    put("voice_setting", buildJsonObject {
                        put("voice_id", voiceId)
                        put("speed", speed)
                        put("vol", 1.0)
                        put("pitch", 0)
                    })
                    put("audio_setting", buildJsonObject {
                        put("sample_rate", 32_000)
                        put("bitrate", 128_000)
                        put("format", "mp3")
                        put("channel", 1)
                    })
                }.toString()
                val req = Request.Builder()
                    .url(endpoint)
                    .header("Authorization", "Bearer $token")
                    .post(bodyJson.toRequestBody("application/json".toMediaType()))
                    .build()
                val raw = executeWithRetry(req)
                val obj = runCatching { json.parseToJsonElement(raw.toString(Charsets.UTF_8)).jsonObject }.getOrNull()
                if (obj != null) {
                    val baseResp = obj["base_resp"] as? JsonObject
                    val statusCode = baseResp?.get("status_code")?.jsonPrimitive?.intOrNull ?: 0
                    if (statusCode != 0) {
                        val msg = baseResp?.get("status_msg")?.jsonPrimitive?.contentOrNull ?: "status $statusCode"
                        throw ExpressiveTtsHttpException(statusCode, msg)
                    }
                    val hexAudio = (obj["data"] as? JsonObject)?.get("audio")?.jsonPrimitive?.contentOrNull
                    val decoded = hexAudio?.takeIf { it.isNotBlank() }?.let(::decodeHex)
                    if (decoded != null && decoded.size > 128) {
                        return@withContext SynthesizedAudio(decoded, isWav24k = false)
                    }
                    throw ExpressiveTtsHttpException(502, "MiniMax 未返回有效音频数据")
                }
                SynthesizedAudio(raw, isWav24k = false)
            }

            TtsEngineKind.SILICON_FLOW, TtsEngineKind.OPENAI_COMPATIBLE -> {
                val isSelfHosted = isSelfHostedLanHost(baseUrl)
                if (!isSelfHosted && token.isEmpty()) throw ExpressiveTtsHttpException(401, "尚未配置 ${settings.ttsEngine.shortLabelZh} API Key")
                val endpoint = validateEndpoint(
                    if (baseUrl.endsWith("/audio/speech")) baseUrl else "$baseUrl/audio/speech",
                    allowSelfHostedHttp = true,
                )
                val voiceId = voice.resolvedVoiceId(settings.ttsEngine, model).ifEmpty { "coral" }
                val cleanText = LiveEmotionCue.stripCues(trimmed)
                val bodyJson = buildJsonObject {
                    put("model", model)
                    put("input", cleanText)
                    put("voice", voiceId)
                    put("response_format", "mp3")
                    put("speed", speed)
                }.toString()
                val reqBuilder = Request.Builder()
                    .url(endpoint)
                    .post(bodyJson.toRequestBody("application/json".toMediaType()))
                if (token.isNotEmpty()) reqBuilder.header("Authorization", "Bearer $token")
                SynthesizedAudio(executeWithRetry(reqBuilder.build()), isWav24k = false)
            }
        }
    }

    /**
     * Registers a custom reference audio file with Fish Audio `POST /model`,
     * gracefully falling back to `"inline"` zero-shot MessagePack mode when the API key lacks `models:write` (HTTP 403).
     */
    suspend fun registerCustomVoice(
        displayName: String,
        transcript: String,
        audioBytes: ByteArray,
        fileName: String,
        mimeType: String,
        settings: LiveVoiceSettings,
        apiKey: String,
    ): String = withContext(Dispatchers.IO) {
        val token = apiKey.trim()
        val baseUrl = settings.effectiveTtsBaseUrl.trimEnd('/')
        when (settings.ttsEngine) {
            TtsEngineKind.FISH_AUDIO -> {
                val isCloud = isFishCloudHost(baseUrl)
                if (!isCloud) return@withContext "inline"
                if (token.isEmpty()) throw ExpressiveTtsHttpException(401, "尚未配置 Fish Audio API Key")
                val fishRoot = baseUrl.removeSuffix("/v1")
                val modelEndpoint = validateEndpoint("$fishRoot/model", allowSelfHostedHttp = false)
                val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("visibility", "private")
                    .addFormDataPart("type", "tts")
                    .addFormDataPart("title", displayName)
                    .addFormDataPart("train_mode", "fast")
                    .addFormDataPart("enhance_audio_quality", "true")
                    .apply {
                        if (transcript.isNotBlank()) addFormDataPart("texts", transcript.trim())
                    }
                    .addFormDataPart("voices", fileName, audioBytes.toRequestBody(mimeType.toMediaType()))
                    .build()
                val req = Request.Builder()
                    .url(modelEndpoint)
                    .header("Authorization", "Bearer $token")
                    .post(multipart)
                    .build()
                http.newCall(req).execute().use { resp ->
                    val bodyText = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val obj = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
                        val id = obj?.get("_id")?.jsonPrimitive?.contentOrNull
                            ?: obj?.get("id")?.jsonPrimitive?.contentOrNull
                        if (!id.isNullOrBlank()) return@withContext id
                    }
                    val low = bodyText.lowercase(Locale.ROOT)
                    val scopeOrPlan = resp.code == 403 &&
                        (low.contains("models:write") || low.contains("scope") || low.contains("quota") || low.contains("plan"))
                    if (scopeOrPlan || resp.code == 404 || resp.code == 405) {
                        return@withContext "inline"
                    }
                    throw ExpressiveTtsHttpException(resp.code, bodyText)
                }
            }
            else -> "local"
        }
    }

    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    internal suspend fun executeWithRetry(request: Request, http: OkHttpClient = this.http): ByteArray {
        var attempt = 0
        while (true) {
            val call = http.newCall(request)
            // 在取消开始时中断阻塞读取，等待 Job 完成才取消会被 execute 卡住。
            val cancellation = currentCoroutineContext().job.invokeOnCompletion(onCancelling = true) { cause ->
                if (cause != null) call.cancel()
            }
            val (code, contentType, bodyBytes) = try {
                call.execute().use { resp ->
                    val bytes = io.github.hakunm.deepseekharness.local.NetworkSafety.readBoundedBytes(
                        resp,
                        maxBytes = MAX_AUDIO_RESPONSE_BYTES,
                        failOnExceed = true,
                    )
                    Triple(resp.code, resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT), bytes)
                }
            } finally {
                cancellation.dispose()
            }
            if (code == 429 && attempt < 2) {
                attempt++
                delay(280L * attempt)
                continue
            }
            if (code !in 200..299) {
                throw ExpressiveTtsHttpException(code, bodyBytes.toString(Charsets.UTF_8))
            }
            if (contentType.contains("text/html")) {
                throw ExpressiveTtsHttpException(502, "语音服务返回了 HTML 页面而非音频数据")
            }
            if (bodyBytes.size <= 128) {
                throw ExpressiveTtsHttpException(500, "语音服务未返回有效音频数据")
            }
            return bodyBytes
        }
    }

    private fun decodeHex(hex: String): ByteArray? {
        val clean = hex.trim()
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val b = clean.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
            out[i] = b.toByte()
        }
        return out
    }
}

/** Chunk-scanning WAV parser + silence trimmer + fade + RMS envelope for gapless Android AudioTrack streaming. */
object PcmAudioTools {
    fun parsePcm16MonoWav(data: ByteArray, expectedRate: Int = 24_000): ShortArray? {
        if (data.size <= 44) return null
        if (data[0].toInt() != 0x52 || data[1].toInt() != 0x49 || data[2].toInt() != 0x46 || data[3].toInt() != 0x46) return null
        if (data[8].toInt() != 0x57 || data[9].toInt() != 0x41 || data[10].toInt() != 0x56 || data[11].toInt() != 0x45) return null
        fun u16(o: Int): Int = (data[o].toInt() and 0xFF) or ((data[o + 1].toInt() and 0xFF) shl 8)
        fun u32(o: Int): Long = (data[o].toLong() and 0xFF) or
            ((data[o + 1].toLong() and 0xFF) shl 8) or
            ((data[o + 2].toLong() and 0xFF) shl 16) or
            ((data[o + 3].toLong() and 0xFF) shl 24)

        var offset = 12
        var channels = 0
        var rate = 0
        var bits = 0
        while (offset + 8 <= data.size) {
            val size = u32(offset + 4)
            val isFmt = data[offset].toInt() == 0x66 && data[offset + 1].toInt() == 0x6D && data[offset + 2].toInt() == 0x74 && data[offset + 3].toInt() == 0x20
            val isData = data[offset].toInt() == 0x64 && data[offset + 1].toInt() == 0x61 && data[offset + 2].toInt() == 0x74 && data[offset + 3].toInt() == 0x61
            if (isFmt && offset + 24 <= data.size) {
                channels = u16(offset + 10)
                rate = u32(offset + 12).toInt()
                bits = u16(offset + 22)
            }
            if (isData) {
                if (channels != 1 || rate != expectedRate || bits != 16) return null
                val start = offset + 8
                val available = data.size - start
                val len = if (size <= 0L || size > available) available else size.toInt()
                val count = len / 2
                if (count <= 0) return null
                val out = ShortArray(count)
                for (i in 0 until count) {
                    val lo = data[start + i * 2].toInt() and 0xFF
                    val hi = data[start + i * 2 + 1].toInt()
                    out[i] = ((hi shl 8) or lo).toShort()
                }
                return out
            }
            if (size < 0 || size > data.size) return null
            val step = 8 + size.toInt() + (size.toInt() and 1)
            if (step <= 0) return null
            offset += step
        }
        return null
    }

    /** Trims leading/trailing near-silence (keeping natural breath padding) and applies short click-free fades. */
    fun trimSilenceAndFade(input: ShortArray, sampleRate: Int = 24_000): ShortArray {
        if (input.size <= (sampleRate * 0.12).toInt()) return input
        val threshold = 196 // ~0.006 of 32768
        var first = 0
        while (first < input.size && abs(input[first].toInt()) < threshold) first++
        var last = input.size - 1
        while (last > first && abs(input[last].toInt()) < threshold) last--
        if (last <= first) return input

        val leadPad = (sampleRate * 0.025).toInt()
        val tailPad = (sampleRate * 0.11).toInt()
        val s = (first - leadPad).coerceAtLeast(0)
        val e = (last + 1 + tailPad).coerceAtMost(input.size)
        val out = input.copyOfRange(s, e)

        val fadeIn = min(out.size / 4, (sampleRate * 0.006).toInt())
        val fadeOut = min(out.size / 4, (sampleRate * 0.012).toInt())
        for (i in 0 until fadeIn) {
            out[i] = (out[i] * (i.toFloat() / fadeIn)).toInt().toShort()
        }
        for (i in 0 until fadeOut) {
            val idx = out.size - 1 - i
            out[idx] = (out[idx] * (i.toFloat() / fadeOut)).toInt().toShort()
        }
        return out
    }

    fun computeRmsEnergy(samples: ShortArray, start: Int, count: Int): Float {
        if (count <= 0) return 0.16f
        val end = (start + count).coerceAtMost(samples.size)
        var sumSq = 0.0
        for (i in start until end) {
            val norm = samples[i] / 32768.0
            sumSq += norm * norm
        }
        val rms = sqrt(sumSq / (end - start).coerceAtLeast(1))
        return (0.16f + (rms * 4.5).toFloat()).coerceIn(0.16f, 1.0f)
    }
}
