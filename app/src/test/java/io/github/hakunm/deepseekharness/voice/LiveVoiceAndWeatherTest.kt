package io.github.hakunm.deepseekharness.voice

import io.github.hakunm.deepseekharness.local.LocalProtocol
import io.github.hakunm.deepseekharness.local.LocalProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveVoiceAndWeatherTest {

    @Test
    fun flashRouterScansAllKeyedProvidersAndPicksFastestFlash() {
        val deepseek = LocalProvider(
            id = "ds",
            name = "DeepSeek",
            protocol = LocalProtocol.OpenAI,
            baseUrl = "https://api.deepseek.com",
            apiKey = "sk-ds-123",
            models = listOf("deepseek-reasoner"),
            defaultModel = "deepseek-reasoner",
        )
        val gemini = LocalProvider(
            id = "gem",
            name = "Google",
            protocol = LocalProtocol.OpenAI,
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            apiKey = "sk-gem-123",
            models = listOf("gemini-2.5-pro", "gemini-2.5-flash-lite", "imagen-3.0"),
            defaultModel = "gemini-2.5-pro",
        )
        val unconfigured = LocalProvider(
            id = "empty",
            name = "Empty",
            protocol = LocalProtocol.OpenAI,
            baseUrl = "https://api.example.com",
            apiKey = "",
            models = listOf("super-flash-lite"),
        )

        val settings = LiveVoiceSettings(routingMode = LiveVoiceRoutingMode.AUTO_FASTEST_FLASH)
        val route = LiveVoiceModelRouter.resolveRoute(
            providers = listOf(deepseek, gemini, unconfigured),
            activeProvider = deepseek,
            activeModelId = "deepseek-reasoner",
            settings = settings,
        )
        assertNotNull(route)
        assertEquals("gem", route!!.provider.id)
        assertEquals("gemini-2.5-flash-lite", route.modelId)
        assertTrue(route.isFlashTier)

        val ranked = LiveVoiceModelRouter.rankedCandidates(listOf(deepseek, gemini, unconfigured), "ds")
        assertTrue(ranked.any { it.modelId == "deepseek-chat" })
        assertFalse(ranked.any { it.modelId == "imagen-3.0" })
        assertFalse(ranked.any { it.provider.id == "empty" })
    }

    @Test
    fun languageDetectionAndSystemPromptEnforceTurnMatching() {
        assertEquals(LiveDetectedLanguage.ZH, LiveDetectedLanguage.detectFromTranscript("厦门今天天气怎么样"))
        assertEquals(LiveDetectedLanguage.EN, LiveDetectedLanguage.detectFromTranscript("Tell me a quick joke about coffee"))
        assertEquals(LiveDetectedLanguage.JA, LiveDetectedLanguage.detectFromTranscript("今日の東京の天気はどうですか"))
        assertEquals(LiveDetectedLanguage.KO, LiveDetectedLanguage.detectFromTranscript("오늘 서울 날씨 어때요"))

        val prompt = LiveVoiceSettings().buildLiveVoiceSystemPrompt(LiveDetectedLanguage.JA)
        assertTrue(prompt.contains("Japanese"))
        assertTrue(prompt.contains("without long internal deliberation"))
        assertTrue(prompt.contains("NEVER use Markdown"))
    }

    @Test
    fun clauseChunkerEmitsImmediateFirstClauseForLowLatencyTts() {
        val text = "今天天气很好，适合出门散步。记得带件薄外套！"
        val (chunks, nextCursor) = AndroidLiveVoiceEngine.extractReadySpeechChunks(text, 0, flushAll = true)
        assertEquals(2, chunks.size)
        assertEquals("今天天气很好，", chunks[0])
        assertEquals("适合出门散步。记得带件薄外套！", chunks[1])
        assertEquals(text.length, nextCursor)

        // Emotion cues with inner commas must NEVER be split mid-bracket
        val cued = "[sad] 你怎么能这么说我呀，[aggrieved, holding back tears] 我真的有在很认真地帮你。"
        val (cChunks, _) = AndroidLiveVoiceEngine.extractReadySpeechChunks(cued, 0, flushAll = true)
        assertEquals(listOf("[sad] 你怎么能这么说我呀，", "[aggrieved, holding back tears] 我真的有在很认真地帮你。"), cChunks)

        val cleaned = AndroidLiveVoiceEngine.stripMarkdownForSpeech("## 标题\n**加粗**内容和[链接](https://example.com)")
        assertEquals("标题 加粗内容和链接", cleaned)
    }

    @Test
    fun emotionCuesMsgPackWavParserAndLeadingEchoStripWork() {
        assertEquals(
            "你怎么能这么说我呀……我真的有在努力。",
            LiveEmotionCue.stripCues("[sad] 你怎么能这么说我呀…… [sobbing] 我真的有在努力。"),
        )
        assertEquals("委屈", LiveEmotionCue.stripCues("[aggrieved, holding back tears] 委屈"))
        assertEquals("Oh no haha okay", LiveEmotionCue.stripCues("Oh no [laughing] haha [break] okay"))
        assertEquals(
            "正则 [a-z] 和引用 [1] 以及 [x] 还有 [链接](https://a.b)",
            LiveEmotionCue.stripCues("正则 [a-z] 和引用 [1] 以及 [x] 还有 [链接](https://a.b)"),
        )

        val fishSettings = LiveVoiceSettings(ttsEngine = TtsEngineKind.FISH_AUDIO)
        assertTrue(fishSettings.supportsInlineEmotionCues)
        assertTrue(fishSettings.buildLiveVoiceSystemPrompt(LiveDetectedLanguage.ZH).contains("EMOTIONAL VOICE ACTING"))
        assertFalse(LiveVoiceSettings().buildLiveVoiceSystemPrompt(LiveDetectedLanguage.ZH).contains("EMOTIONAL VOICE ACTING"))

        val packed = MiniMsgPack.encodeFishInlineTts(
            text = "[happy] 你好",
            referenceAudio = byteArrayOf(0x52, 0x49, 0x46, 0x46),
            referenceText = "参考",
        )
        assertEquals(0x88.toByte(), packed[0])
        val packedStr = String(packed, Charsets.ISO_8859_1)
        assertTrue(packedStr.contains("normalize"))
        assertTrue(packedStr.contains("temperature"))
        assertTrue(packedStr.contains("references"))

        // Leading echo stripping ("我刚刚。" -> dropped; "我刚刚等一下我问你个问题" -> "等一下我问你个问题")
        val aiSaid = "你怎么能这么说我呀……我刚刚一直在认真听你说话的。"
        assertEquals("", LiveVoiceBargeInFilter.stripLeadingEcho("我刚刚。", aiSaid))
        assertEquals("等一下我问你个问题", LiveVoiceBargeInFilter.stripLeadingEcho("我刚刚等一下我问你个问题", aiSaid))
        assertEquals("今天天气怎么样", LiveVoiceBargeInFilter.stripLeadingEcho("今天天气怎么样", aiSaid))
    }

    @Test
    fun weatherDetectorAndGeocodingHandleXiamenAndPolyphonesAccurately() {
        val complaint = LiveWeatherQueryDetector.detect("今天我问的是厦门的天气怎么还给我冬天的天气")
        assertNotNull(complaint)
        assertEquals("厦门", complaint!!.cityQuery)
        assertFalse(complaint.asksTomorrow)

        val candidates = LiveWeatherService.geocodingCandidates("厦门")
        assertEquals(listOf("厦门市", "Xiamen", "厦门"), candidates)

        val chongqing = LiveWeatherService.geocodingCandidates("重庆")
        assertEquals(listOf("重庆市", "Chongqing", "重庆"), chongqing)

        val english = LiveWeatherQueryDetector.detect("What's the weather in Tokyo tomorrow?")
        assertNotNull(english)
        assertEquals("Tokyo", english!!.cityQuery)
        assertTrue(english.asksTomorrow)

        assertNull(LiveWeatherQueryDetector.detect("请帮我调一下 LLM temperature=0.7 的代码参数"))

        val sources = LiveSourceExtractor.extractSources("参考 https://www.open-meteo.com/en/docs 和 https://example.org/a")
        assertEquals(listOf("open-meteo.com", "example.org"), sources.map { it.domain })
    }

    @Test
    fun bilingualReplyDirectiveHonorsUserLanguageOverridesAcrossTurns() {
        val turn1 = LiveReplyLanguageDirective.resolve("我说中文，你说英文", LiveDetectedLanguage.ZH, null)
        assertEquals(LiveReplyLanguageDirective.LockReplyLanguage(LiveDetectedLanguage.EN), turn1.directive)
        assertEquals(LiveDetectedLanguage.EN, turn1.nextSessionOverride)
        assertEquals(LiveDetectedLanguage.EN, turn1.effectiveReplyLanguage)
        assertTrue(turn1.isUserLocked)

        val turn2 = LiveReplyLanguageDirective.resolve("今天中午吃什么好呢", LiveDetectedLanguage.ZH, turn1.nextSessionOverride)
        assertEquals(LiveDetectedLanguage.EN, turn2.nextSessionOverride)
        assertEquals(LiveDetectedLanguage.EN, turn2.effectiveReplyLanguage)
        assertTrue(turn2.isUserLocked)

        val turn3 = LiveReplyLanguageDirective.resolve("以后用日语回答我", LiveDetectedLanguage.ZH, turn2.nextSessionOverride)
        assertEquals(LiveDetectedLanguage.JA, turn3.nextSessionOverride)

        val turn4 = LiveReplyLanguageDirective.resolve("我说什么语言你就说什么", LiveDetectedLanguage.ZH, turn3.nextSessionOverride)
        assertEquals(LiveReplyLanguageDirective.ResetToAutoMatch, turn4.directive)
        assertNull(turn4.nextSessionOverride)
        assertEquals(LiveDetectedLanguage.ZH, turn4.effectiveReplyLanguage)
        assertFalse(turn4.isUserLocked)

        val translate = LiveReplyLanguageDirective.resolve("苹果用英文怎么说？", LiveDetectedLanguage.ZH, null)
        assertEquals(LiveReplyLanguageDirective.OneTurnFlexible, translate.directive)
        assertNull(translate.nextSessionOverride)
        assertNull(translate.effectiveReplyLanguage)

        assertEquals(LiveReplyLanguageDirective.None, LiveReplyLanguageDirective.detect("我只会说中文"))
        assertEquals(
            LiveReplyLanguageDirective.LockReplyLanguage(LiveDetectedLanguage.EN),
            LiveReplyLanguageDirective.detect("I speak Chinese, you speak English"),
        )
        // Tolerate optional ASR particle "的" ("我说英语我说中文你说的英语") -> lock EN!
        assertEquals(
            LiveReplyLanguageDirective.LockReplyLanguage(LiveDetectedLanguage.EN),
            LiveReplyLanguageDirective.detect("接下来我说英语我说中文你说的英语"),
        )
        assertTrue(LiveDetectedLanguage.matchesExpectedLanguage("近くでおすすめのスポットを見つけました。", LiveDetectedLanguage.JA))
        assertFalse(LiveDetectedLanguage.matchesExpectedLanguage("为您找到附近几家不错的景点。", LiveDetectedLanguage.JA))
        assertTrue(LiveDetectedLanguage.matchesExpectedLanguage("Found 4 great spots nearby.", LiveDetectedLanguage.EN))
        assertFalse(LiveDetectedLanguage.matchesExpectedLanguage("附近有几家奶茶店。", LiveDetectedLanguage.EN))
    }

    @Test
    fun interruptPreambleSanitizerPlaceDetectionAndMapDeepLinksWork() {
        assertEquals("附近的奶茶店在哪", LiveUtteranceSanitizer.stripInterruptPreamble("好了不要说了附近的奶茶店在哪"))
        assertEquals("今天的天气怎么样", LiveUtteranceSanitizer.stripInterruptPreamble("停一下，今天的天气怎么样"))

        val milkTea = LivePlaceQueryDetector.detect("好了不要说了附近的奶茶店在哪")
        assertNotNull(milkTea)
        assertNull(milkTea!!.locationQuery)
        assertTrue(milkTea.isNearbyQuery)
        assertEquals("奶茶店", milkTea.searchKeyword)

        val kfc = LivePlaceQueryDetector.detect("附近的肯德基在哪里")
        assertNotNull(kfc)
        assertNull(kfc!!.locationQuery)
        assertEquals("肯德基", kfc.searchKeyword)

        val shinjuku = LivePlaceQueryDetector.detect("新宿有什么好玩的")
        assertNotNull(shinjuku)
        assertEquals("新宿", shinjuku!!.locationQuery)
        assertFalse(shinjuku.isNearbyQuery)

        val weatherInterrupt = LiveWeatherQueryDetector.detect("停一下今天的天气怎么样")
        assertNotNull(weatherInterrupt)
        assertNull(weatherInterrupt!!.cityQuery)

        // GCJ-02 / WGS-84 deep-link verification
        val xiamenPlace = PlaceCardItem(
            name = "肯德基(中山路店)",
            address = "厦门市思明区中山路",
            latitude = 24.4555,
            longitude = 118.0819,
            isGCJ02 = false,
        )
        val amapUri = MapNavigationUriBuilder.buildUriString(xiamenPlace, AndroidMapAppKind.AMAP)
        val baiduUri = MapNavigationUriBuilder.buildUriString(xiamenPlace, AndroidMapAppKind.BAIDU)
        val tencentUri = MapNavigationUriBuilder.buildUriString(xiamenPlace, AndroidMapAppKind.TENCENT)
        val googleUri = MapNavigationUriBuilder.buildUriString(xiamenPlace, AndroidMapAppKind.GOOGLE)
        assertTrue(amapUri.startsWith("androidamap://viewMap"))
        assertTrue(amapUri.contains("dev=0"))
        assertTrue(baiduUri.startsWith("baidumap://map/marker"))
        assertTrue(baiduUri.contains("coord_type=gcj02"))
        assertTrue(tencentUri.startsWith("qqmap://map/marker"))
        assertTrue(googleUri.startsWith("geo:24.455500,118.081900"))
    }
}
