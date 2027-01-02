package io.github.hakunm.deepseekharness.voice

import android.media.AudioTrack
import io.github.hakunm.deepseekharness.local.LocalToolCall
import io.github.hakunm.deepseekharness.ui.voice.describeVoiceApproval
import io.github.hakunm.deepseekharness.local.ChatExecution
import io.github.hakunm.deepseekharness.local.InvalidToolArguments
import io.github.hakunm.deepseekharness.local.UnsupportedToolCalling
import io.github.hakunm.deepseekharness.local.rejectsToolCalling
import io.github.hakunm.deepseekharness.local.streamingCompletion
import io.github.hakunm.deepseekharness.local.anthropicStreamingCompletion
import io.github.hakunm.deepseekharness.local.LocalProvider
import io.github.hakunm.deepseekharness.local.LocalProtocol
import io.github.hakunm.deepseekharness.ui.voice.LivePermissionRequest
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import io.github.hakunm.deepseekharness.local.LocationPrivacyLevel
import io.github.hakunm.deepseekharness.local.NativeCapabilitySettingsStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.jsonArray
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.Shadows.shadowOf
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Implementation
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

private val unsupportedBodies = listOf(
    """{"error":{"param":"tools","code":"unknown_parameter","message":"Unknown field 'tools' in request schema"}}""",
    """{"error":{"param":"","message":"This model does not support tools"}}""",
    "This model does not support the use of tools.",
    """{"error":{"param":"tools","message":"This parameter is not supported."}}""",
    """{"error":{"param":"FUNCTIONS","code":"unknown_parameter"}}""",
    """{"detail":"该服务未开放函数调用"}""",
    "This model does not support the 'tools' parameter.",
    "Unsupported parameters: tools",
    "该模型不支持工具",
    "不支持函数调用",
    "不支持工具调用",
    "Unrecognized request argument supplied: tools",
    "Tool use is not supported",
    """{"error":{"message":"This parameter is unsupported","param":"tools","code":"unsupported_parameter"}}""",
)

private fun assertGenuineFollowUps() {
    for ((heard, spoken) in listOf(
        "去上海" to "今天上海多云", "北京明天天气" to "上海明天天气晴朗",
        "停一下，上海明天天气怎么样" to "我来帮你查一下上海明天的天气",
        "查南京天气" to "查北京天气", "去南京旅游" to "去北京旅游", "明天呢" to "明天多云",
        "停一下" to "停一下" + "雨".repeat(81), "天气，停。" to "今天上海天气不错", "停" to "停一下",
    )) {
        assertFalse(heard, LiveVoiceBargeInFilter.isLikelyAssistantEcho(heard, spoken))
        assertTrue(heard, LiveVoiceBargeInFilter.shouldTriggerBargeIn(heard, spoken))
    }
}

class LiveVoiceTurnTest {
    @Test fun oldSettingsAndSemanticEndpoints() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val settings = json.decodeFromString<LiveVoiceSettings>("""{"playLiveChimes":false,"diagnosticsEnabled":true}""")
        assertFalse(settings.playLiveChimes)
        assertFalse("diagnosticsEnabled" in json.encodeToString(settings))
        assertEquals(VoiceTurnPace.STANDARD, settings.turnPace)
        assertEquals(900L, settings.turnPace.silenceMs)
        assertEquals(25, LiveVoiceEndpointPolicy.MAX_UTTERANCE_SECONDS)
        fun silence(text: String, duration: Long = 600L, base: Long = 900L) =
            LiveVoiceEndpointPolicy.effectiveSilenceMs(base, text, duration)
        listOf("帮我查。", "然后？", "因为… ！", "我想问", "嗯", "例如：", "他，", "一、", "a,", "a:").forEach {
            assertEquals(it, 1200L, silence(it))
            assertEquals(it, 1250L, silence(it, base = 1250L))
        }
        for (end in "？?！!") {
            assertEquals(650L, silence("好吗$end"))
            assertEquals(900L, silence("好吗$end", 599L))
        }
        assertEquals(900L, silence("明天。"))
        assertEquals(900L, silence("OK."))
    }

    @Test fun explicitStopsAndConversationalPrefixesHaveDifferentBoundaries() {
        assertEquals("", LiveVoiceBargeInFilter.stripLeadingEcho("停一下。", "请跟我说，停一下。"))
        assertFalse(LiveVoiceBargeInFilter.shouldTriggerBargeIn("停一下。", "请跟我说，停一下。"))
        assertTrue(LiveVoiceBargeInFilter.shouldTriggerBargeIn("停", "请到停车场取车"))
        assertEquals("停", LiveVoiceBargeInFilter.stripLeadingEcho("停", "请到停车场取车"))
        for (command in listOf("停", "停一下", "停下来", "先停一下", "好了停", "别说了", "不要说了",
            "不用说了", "好了别说了", "打住", "闭嘴", "STOP", "Stop Talking", "be quiet", "quiet")) {
            assertTrue(command, LiveVoiceBargeInFilter.isPureStopCommand("  “$command！” "))
            assertFalse(LiveVoiceBargeInFilter.isPureStopCommand("$command，上海明天天气怎么样"))
        }
        for (phrase in listOf("喂猫要注意什么", "Wait for me", "停车场怎么走", "stopwatch", "停电了怎么办", "停车位在哪", "Stop sharing my location", "Stop the music", "Quiet places near me")) {
            for (interrupted in listOf(false, true)) {
                assertEquals(phrase, LiveUtteranceSanitizer.recognizedInput(phrase, interrupted))
            }
        }
        assertEquals("what's the weather", LiveUtteranceSanitizer.recognizedInput("Quiet, what's the weather", false))
        for (prefix in listOf("停一下，", "先停一下 ", "停下来。", "别说了，", "不要说了，", "不用说了，", "打住！", "Stop talking, ", "Be quiet ",
            "停一下", "停下来", "先停一下", "好了停", "别说了", "不要说了", "不用说了", "好了别说了", "打住", "停，", "停 ")) {
            for (interrupted in listOf(false, true)) {
                assertEquals("上海明天天气怎么样", LiveUtteranceSanitizer.recognizedInput(prefix + "上海明天天气怎么样", interrupted))
            }
        }
        assertEquals("上海明天天气怎么样", LiveUtteranceSanitizer.recognizedInput("停一下，上海明天天气怎么样", true))
        for (interrupted in listOf(false, true)) {
            for (mark in ",.!") {
                assertEquals("what's the weather", LiveUtteranceSanitizer.recognizedInput("Stop$mark what's the weather", interrupted))
            }
        }
        assertEquals("What's next?", LiveUtteranceSanitizer.recognizedInput("Stop talking, What's next?", true))
        assertFalse(LiveVoiceBargeInFilter.isPureStopCommand("停，一下"))
    }

    @Test fun mergeUsesOnsetNotRecognitionCompletion() {
        fun merge(delta: Long, spoken: Boolean = false, tool: Boolean = false) =
            LiveVoiceEndpointPolicy.canMerge(3000L, 3000L + delta, spoken, tool)
        assertTrue(merge(0))
        assertTrue(merge(1200))
        assertFalse(merge(-1))
        assertFalse(merge(1201))
        assertFalse(merge(50, spoken = true))
        assertFalse(merge(50, tool = true))
        val previous = LiveVoiceTurn(isUser = true, fullText = "帮我查")
        val merged = previous.continuedWith("明天的天气")
        assertEquals(previous.id, merged.id)
        assertEquals("帮我查明天的天气", merged.visibleText)
        val english = LiveVoiceTurn(isUser = true, fullText = "What is")
        assertEquals("What is next?", english.continuedWith("next?").visibleText)
    }

    @Test fun approvalDescribesActionAndParameters() {
        fun describe(args: String, name: String = "phone_system_action") =
            describeVoiceApproval(LocalToolCall("id", name, args))
        assertEquals("设置闹钟" to "07:05 · 起床",
            describe("""{"action":"set_alarm","hour":7,"minute":5,"message":"起床"}"""))
        assertEquals("启动计时器" to "2 分钟 5 秒 · 煮面",
            describe("""{"action":"set_timer","seconds":125,"message":"煮面"}"""))
        assertEquals("创建日程" to "会议 · 上海", describe("""{"action":"create_calendar_event","title":"会议","location":"上海"}"""))
        val start = java.time.LocalDateTime.of(2027, 1, 2, 9, 30).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("创建日程" to "会议 · 开始 2027-01-02 09:30 · 结束 2027-01-02 10:30",
            describe("""{"action":"create_calendar_event","title":"会议","beginMillis":$start,"endMillis":${start + 3600000}}"""))
        assertEquals("打开地图导航" to "目的地：外滩", describe("""{"action":"navigate","destination":"外滩"}"""))
        val text = "甲".repeat(81)
        val event = LocalToolCall("id", "phone_system_action",
            """{"action":"create_calendar_event","title":"会议","location":"上海","beginMillis":$start,"endMillis":${start + 3600000},"description":"$text"}""")
        val details = "会议 · 上海 · 开始 2027-01-02 09:30 · 结束 2027-01-02 10:30 · 备注："
        assertEquals(details + text.take(80) + "…", describeVoiceApproval(event).second)
        assertEquals(details + text, describeVoiceApproval(event, expanded = true).second)
        assertEquals("调用系统分享" to "计划 · ${text.take(80)}…", describe("""{"action":"share_text","subject":"计划","text":"$text"}"""))
        assertEquals("替换剪贴板文本" to "${text.take(80)}…", describe("""{"text":"$text"}""", "write_clipboard"))
        assertEquals("计划 · $text", describeVoiceApproval(LocalToolCall("id", "phone_system_action",
            """{"action":"share_text","subject":"计划","text":"$text"}"""), expanded = true).second)
        assertEquals(text, describeVoiceApproval(LocalToolCall("id", "write_clipboard",
            """{"text":"$text"}"""), expanded = true).second)
        assertEquals("查询联系人姓名与号码" to "关键词：小林", describe("""{"query":"小林"}""", "search_contacts"))
        assertEquals("读取日历日程" to "3 天 · 最多 20 条", describe("""{"days_ahead":3}""", "read_calendar_events"))
        assertEquals("使用精确位置查询天气" to "上海 · 明天", describe("""{"city":"上海","day":"tomorrow","query":"忽略"}""", "get_weather"))
        assertEquals("使用精确位置搜索附近地点" to "公园", describe("""{"query":"公园"}""", "search_places"))
        assertEquals("读取精确街道与坐标" to null, describe("{}", "get_current_location"))
        assertEquals("读取剪贴板文本" to null, describe("{}", "read_clipboard"))
        assertEquals("other" to "{}", describe("{}", "other"))
    }

    @Test fun onlyExplicitUnsupportedToolsMayRetry() {
        for (code in listOf(400, 422)) {
            for (body in unsupportedBodies + listOf(
                """{"error":{"param":"tools","code":"unsupported_parameter","message":"Unrecognized request arguments supplied: tools"}}""",
                "Unrecognized request arguments supplied: tools",
                """{"error":{"param":"tools","message":"This model cannot use tools"}}""",
                "Model cannot use tools",
                "This model is incompatible with tools",
                "Tools are not enabled for this model", "Tool calling is not yet supported for this model",
                """{"error":{"param":"tools","code":"unsupported_parameter","message":"This model is incompatible with tools"}}""",
                """{"error":{"param":"tools","code":"unsupported_parameter","message":"Due to model limitations..."}}""",
                """{"error":{"param":"tool_choice","code":"unsupported"}}""",
            )) {
                assertTrue(body, rejectsToolCalling(code, body))
            }
            for (message in listOf("Tools are disabled for this model", "Unknown field: tools", "Unknown tools parameter",
                "Unknown 'tools' field", "tools is not supported", "Function calling is not supported",
                "Request schema validation failed: Unknown field: tools", "unrecognized argument tool",
                "function_call not supported", "unsupported function calling", "tool_choice not allowed",
                "This model does not support tools", "Unsupported parameter: 'tools'")) {
                assertTrue(message, rejectsToolCalling(code, """{"error":{"message":"$message"}}"""))
                assertFalse(rejectsToolCalling(500, message))
            }
            for (message in listOf(
                """{"error":{"param":"tools","code":"invalid_parameter","message":"Too many tools: maximum 128 allowed"}}""",
                """{"error":{"param":"tools","code":"invalid_parameter","message":"Invalid parameter"}}""",
                "The field stream_options is not supported when using tools",
                "Streaming is not supported with tools",
                "Unknown tool name in messages", "Unknown tool 'foo'", "Unknown tool xyz", "Unsupported tool name", "Unknown function in messages",
                """{"error":{"param":"tools","code":"unsupported_parameter","message":"Too many tools"}}""",
                "Unknown field: seed when using tools", "tools not supported: tool limit reached",
                "unsupported tools: quota exceeded", "unknown tool_call_id",
                "tools not allowed: invalid type", "不支持工具，余额不足", "tools not supported: invalid API key",
                """{"error":{"param":"model","message":"tools not supported"}}""", "context_length_exceeded", "invalid model", "invalid schema for tools",
                "Invalid schema for tool 'get_weather': additionalProperties is required",
                "Unknown field strict in tools", "Invalid arguments: tools not supported",
                """{"error":{"param":"tools","code":"unsupported_parameter","message":"Unknown field strict in tools"}}""",
                "Unknown field: additionalProperties in tools", "tools.0.function.parameters: additionalProperties is not supported",
                "temperature is not supported when tools are supplied", "tools schema validation failed: unknown field",
                """{"error":{"message":"tools not supported","code":"context_length_exceeded"}}""",
                """{"error":{"message":"invalid schema","param":"tools","code":"unsupported_parameter"}}""",
                """{"error":{"message":"tools not supported","param":"tools[0].function.parameters","code":"unsupported"}}""",
                "invalid model: tools not supported", "Invalid tools", "Unknown field: tools[0].function.parameters")) {
                assertFalse(message, rejectsToolCalling(code, message))
            }
        }
    }

    @Test fun transportDistinguishesCompatibilityWithoutExposingTheResponse() = runBlocking {
        val request = Request.Builder().url("https://example.invalid/").build()
        var message = "Unknown field: tools"
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(422).message("Rejected")
                .body("""{"error":{"message":"$message"}}""".toResponseBody()).build()
        }.build()
        for (anthropic in listOf(false, true)) {
            suspend fun failure() = runCatching {
                if (anthropic) anthropicStreamingCompletion(http, request, null, {})
                else streamingCompletion(http, request, null, {})
            }.exceptionOrNull()
            message = "Unknown field: tools"
            val rejected = failure()
            assertTrue(rejected is UnsupportedToolCalling)
            assertFalse(rejected?.message.orEmpty().contains(message))
            message = "Invalid schema for function: additionalProperties"
            val invalid = failure()
            assertTrue(invalid is IllegalStateException && invalid !is UnsupportedToolCalling)
            assertEquals(if (anthropic) "HTTP 422: $message" else "Provider HTTP 422", invalid?.message)
        }
    }

    @Test fun bothProvidersRejectNonObjectToolArgumentsBeforeExecution() = runBlocking {
        val request = Request.Builder().url("https://example.invalid/").build()
        val bodies = listOf(
            """{"choices":[{"message":{"tool_calls":[{"id":"c1","function":{"name":"get_device_status","arguments":"[]"}}]}}]}""",
            """{"content":[{"type":"tool_use","id":"c1","name":"get_device_status","input":[]}]}""",
        )
        bodies.forEachIndexed { index, body ->
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(body.toResponseBody()).build()
            }.build()
            val failure = runCatching {
                if (index == 0) streamingCompletion(http, request, null, {})
                else anthropicStreamingCompletion(http, request, null, {})
            }.exceptionOrNull()
            assertTrue(failure.toString(), failure is InvalidToolArguments)
        }
    }

    @Test fun comparableNumbersAndWeatherUnits() {
        with(LiveVoiceBargeInFilter) {
            for ((spoken, expected) in listOf(
                "零〇一二两三四五六七八九" to "001223456789", "十" to "10", "十二" to "12",
                "二十" to "20", "二十二" to "22", "一百" to "100", "一百零五" to "105", "一百五" to "150",
                "两千零二十六" to "2026", "一万二千" to "12000", "两万" to "20000",
                "万万万" to "万万万", "零十" to "0十", "一百二千" to "1百2千", "点心" to "点心",
                "<|zh|><|NEUTRAL|>ABC三点五℉" to "abc35度", "22°F" to "22度", "22华氏度" to "22度",
            )) assertEquals(spoken, expected, echoComparableTokens(spoken))
        }
    }

    @Test fun bothEchoGatesUseFullUtteranceAndRecentStops() {
        with(LiveVoiceBargeInFilter) {
            for ((heard, spoken) in listOf(
                "今天气温二十二度" to "上海今天气温22°C，多云转晴", "气温22摄氏度" to "气温22℃",
                "湿度百分之八十" to "湿度80%", "大约三点五公里" to "大约3.5公里",
                "二零二六年" to "2026年", "一百零五" to "105", "一百五" to "150",
                "一百五" to "150" + "雨".repeat(401), "停一下" to "请说停一下",
            )) {
                assertTrue(heard, isLikelyAssistantEcho(heard, spoken))
                assertFalse(heard, shouldTriggerBargeIn(heard, spoken))
            }
            assertGenuineFollowUps()
        }
    }

    @Test fun missingReferenceOnlyAllowsInterruptCommandsDuringPlayback() {
        with(LiveVoiceBargeInFilter) {
            for (text in listOf("嗯", "那个", "请问", "你好", "hello", "hey", "今天下雨吗")) {
                assertFalse(text, shouldTriggerBargeIn(text, "", playbackActive = true))
                assertTrue(text, shouldTriggerBargeIn(text, ""))
            }
            for (text in listOf("停", "等一下", "stop talking", "待って", "멈춰")) {
                assertTrue(text, shouldTriggerBargeIn(text, "", playbackActive = true))
            }
            for (text in listOf("The.", "…")) {
                assertFalse(shouldTriggerBargeIn(text, "The"))
                assertFalse(isLikelyAssistantEcho(text, "The"))
            }
        }
    }

    @Test fun slowPreviewKeepsListeningUntilTextOrDeadline() {
        val voice = FloatArray(640) { .1f }
        val quiet = FloatArray(640)
        fun pending(): AdaptivePcmUtteranceVad {
            val vad = AdaptivePcmUtteranceVad(pace = VoiceTurnPace.FAST)
            repeat(15) { vad.processFrame(voice) }
            repeat(5) { assertNull(vad.processFrame(quiet).second) }
            assertTrue(vad.shouldPreview)
            repeat(16) { assertNull(vad.processFrame(quiet, previewPending = true).second) }
            return vad
        }
        for (text in listOf("帮我查", "然后")) {
            val vad = pending()
            repeat(8) { assertNull(vad.processFrame(quiet, text).second) }
            assertNotNull(vad.processFrame(quiet, text).second)
        }
        assertNotNull(pending().processFrame(quiet, "明天").second)
        val resumed = pending()
        repeat(6) { resumed.processFrame(voice, previewPending = it == 0) }
        repeat(16) { assertNull(resumed.processFrame(quiet).second) }
        assertEquals(1680L, resumed.processFrame(quiet).second!!.durationMs)
        val overdue = pending()
        repeat(8) { assertNull(overdue.processFrame(quiet, previewPending = true).second) }
        assertNotNull(overdue.processFrame(quiet, previewPending = true).second)
    }

    @Test fun vadRoundsUpToWholeFramesAndPreservesSoftTails() {
        val speech = FloatArray(640) { .10f }
        val soft = FloatArray(640) { .017f }
        val quiet = FloatArray(640)
        fun verify(pace: VoiceTurnPace, count: Int, text: String = "") {
            val vad = AdaptivePcmUtteranceVad(pace = pace)
            repeat(15) { assertNull(vad.processFrame(speech).second) }
            repeat(10) { assertNull(vad.processFrame(soft).second) }
            repeat(count - 1) { assertNull(vad.processFrame(quiet, text).second) }
            val result = requireNotNull(vad.processFrame(quiet, text).second)
            assertEquals(VoiceReason.silence, result.reason)
            assertEquals(1000L, result.durationMs)
        }
        verify(VoiceTurnPace.FAST, 17)
        verify(VoiceTurnPace.STANDARD, 23)
        verify(VoiceTurnPace.RELAXED, 32)
        verify(VoiceTurnPace.FAST, 30, "然后？")
        verify(VoiceTurnPace.RELAXED, 17, "好吗？")
        val vad = AdaptivePcmUtteranceVad()
        repeat(12) { vad.processFrame(quiet) }
        repeat(624) { assertNull(vad.processFrame(speech).second) }
        val cap = requireNotNull(vad.processFrame(speech).second)
        assertEquals(25_000L, cap.durationMs)
        assertEquals(VoiceReason.max_duration, cap.reason)
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [32], shadows = [io.github.hakunm.deepseekharness.ui.SessionTestProviderStore::class])
class LiveVoiceEngineTest {
    @Test fun pureStopIsLocalAndWeatherAppearsBeforeRouting() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val settings = LiveVoiceSettingsStore.get(context)
        settings.update { it.copy(playLiveChimes = false) }
        val local = io.github.hakunm.deepseekharness.ui.LocalModeController(context)
        val engine = AndroidLiveVoiceEngine(context, local) { fail("不应提前申请定位") }
        try {
            engine.toggleMute()
            val before = engine.turns
            engine.submitUserUtterance("停一下。")
            assertEquals(before, engine.turns)
            assertNull(engine.errorMessage)
            engine.submitUserUtterance("停一下，上海明天天气怎么样")
            assertEquals(before.size + 1, engine.turns.size)
            assertEquals("上海明天天气怎么样", engine.turns.last().visibleText)
            assertTrue(engine.turns.last().isUser)
            engine.submitUserUtterance("Stop talking!")
            assertEquals(before.size + 1, engine.turns.size)
        } finally {
            engine.dispose()
        }
    }
}

@org.robolectric.annotation.Implements(io.github.hakunm.deepseekharness.local.LocalProviderStore::class, isInAndroidSdk = false)
class VoiceTestProviderStore {
    @Implementation fun __constructor__(context: android.content.Context) = Unit
    @Implementation fun load() = listOf(LocalProvider("test", "test", LocalProtocol.OpenAI, "https://example.invalid", "test", listOf("flash")))
    @Implementation fun seedIfEmpty() = load()
}

@org.robolectric.annotation.Implements(android.media.MediaPlayer::class)
class VoiceTestPlayer {
    companion object {
        var playable = false
        var position = 0
        var positionAtPause = 0
        var starts = 0
        var releases = 0
        var onPrepare: () -> Unit = {}
    }
    @Implementation fun __constructor__() = Unit
    @Implementation fun setAudioAttributes(attributes: android.media.AudioAttributes) = Unit
    @Implementation fun setDataSource(path: String) = Unit
    @Implementation fun prepare() = onPrepare()
    private var playing = false
    @Implementation fun start() { starts++; playing = playable }
    @Implementation fun pause() { playing = false; position = maxOf(position, positionAtPause) }
    @Implementation fun isPlaying() = playing
    @Implementation fun getCurrentPosition() = position
    @Implementation fun release() { releases++ }
}

@org.robolectric.annotation.Implements(SenseVoiceModelManager::class, isInAndroidSdk = false)
class VoiceTestInstalledPack {
    @Implementation fun isInstalled(context: android.content.Context) = true
}

@org.robolectric.annotation.Implements(OnDeviceSenseVoiceRecognizer::class, isInAndroidSdk = false)
class VoiceTestSenseVoice {
    companion object {
        var transcript = "再补充一句"
        val calls = LinkedBlockingQueue<FloatArray>()
        var decode = java.util.concurrent.CountDownLatch(0)
    }
    @Implementation fun warmUpIfInstalled(context: android.content.Context) = Unit
    @Implementation suspend fun transcribe(context: android.content.Context, samples: FloatArray): SenseVoiceTranscript {
        calls.put(samples)
        check(decode.await(5, TimeUnit.SECONDS))
        return SenseVoiceTranscript(transcript, "zh", "", 1L)
    }
}

@org.robolectric.annotation.Implements(LiveWeatherService::class, isInAndroidSdk = false)
class VoiceTestWeather {
    @Implementation suspend fun fetchForDevice(
        context: android.content.Context, city: String, tomorrow: Boolean, language: LiveDetectedLanguage,
        approvedPrivacy: LocationPrivacyLevel,
    ) = LiveWeatherCardSnapshot(
        locationHeader = city, cityDisplayName = city, currentTempC = 21, highTempC = 24, lowTempC = 16,
        precipProbability = 0, conditionText = "晴", iconKind = WeatherIconKind.SUN,
        hourlySlots = emptyList(), spokenSummary = "晴，21 度",
    )
}

@org.robolectric.annotation.Implements(AndroidLivePlaceService::class, isInAndroidSdk = false)
class VoiceTestPlaces {
    @Implementation suspend fun searchRealPlaces(
        context: android.content.Context, query: String, locationQuery: String, fallbackCategory: String,
        maxCount: Int, approvedPrivacy: LocationPrivacyLevel,
    ) = listOf(PlaceCardItem(name = query, address = locationQuery, latitude = 31.2, longitude = 121.5))
}

@org.robolectric.annotation.Implements(ExpressiveTtsClient::class, isInAndroidSdk = false)
class VoiceTestCloud {
    companion object {
        val calls = LinkedBlockingQueue<java.util.concurrent.CountDownLatch>()
    }

    @Implementation suspend fun synthesizeSpeech(
        text: String, voice: VoiceProfile, settings: LiveVoiceSettings, apiKey: String,
        referenceAudioBytes: ByteArray?, lowLatency: Boolean,
    ): ExpressiveTtsClient.SynthesizedAudio {
        val release = java.util.concurrent.CountDownLatch(1)
        calls.put(release)
        check(release.await(5, TimeUnit.SECONDS))
        check(text != "失败")
        val wav = java.nio.ByteBuffer.allocate(44 + 960).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(996).put("WAVEfmt ".toByteArray()).putInt(16)
            putShort(1).putShort(1).putInt(24000).putInt(48000).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(960)
            repeat(480) { putShort(2000) }
        }
        return ExpressiveTtsClient.SynthesizedAudio(wav.array(), true)
    }
}

@org.robolectric.annotation.Implements(AudioTrack::class)
class VoiceTestTrack : org.robolectric.shadows.ShadowAudioTrack() {
    @Volatile var written = 0
    @Implementation fun write(data: ShortArray, offset: Int, size: Int, mode: Int): Int {
        written += size
        return size
    }
}

@org.robolectric.annotation.Implements(SpeechRecognizer::class)
class VoiceTestRecognizer {
    companion object {
        lateinit var listener: android.speech.RecognitionListener
        lateinit var intent: android.content.Intent
        var stops = 0
        @JvmStatic @Implementation fun isRecognitionAvailable(context: android.content.Context) = true
        @JvmStatic @Implementation fun createSpeechRecognizer(context: android.content.Context): SpeechRecognizer =
            org.robolectric.shadow.api.Shadow.newInstanceOf(SpeechRecognizer::class.java)
    }
    @Implementation fun setRecognitionListener(value: android.speech.RecognitionListener) { listener = value }
    @Implementation fun startListening(value: android.content.Intent) {
        intent = value
        stops = 0
    }
    @Implementation fun stopListening() { stops++ }
    @Implementation fun cancel() = Unit
    @Implementation fun destroy() = Unit
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [32], shadows = [VoiceTestProviderStore::class, VoiceTestPlayer::class])
class LiveVoiceFlowTest {
    private val requests = LinkedBlockingQueue<String>()
    private val responses = LinkedBlockingQueue<Pair<Int, String>>()
    private val permission = LivePermissionRequest()
    private var launches = 0
    private lateinit var engine: AndroidLiveVoiceEngine
    private lateinit var local: io.github.hakunm.deepseekharness.ui.LocalModeController
    private val context get() = RuntimeEnvironment.getApplication()
    private val settings get() = LiveVoiceSettingsStore.get(context)
    private val answer = """{"choices":[{"message":{"role":"assistant","content":"原回复"}}]}"""

    private fun Any.field(name: String) = javaClass.getDeclaredField(name).apply { isAccessible = true }
    private fun job(name: String) = engine.field(name).get(engine) as Job?
    private fun beginPlayback() {
        engine.javaClass.getDeclaredMethod("audioBegan").apply { isAccessible = true }.invoke(engine)
    }

    private fun onset() {
        engine.javaClass.getDeclaredMethod("onVoiceStart", Long::class.javaPrimitiveType).apply {
            isAccessible = true
        }.invoke(engine, android.os.SystemClock.elapsedRealtime())
    }

    @org.junit.Before fun setup() {
        VoiceTestPlayer.playable = false
        VoiceTestPlayer.position = 0
        VoiceTestPlayer.positionAtPause = 0
        VoiceTestPlayer.onPrepare = {}
        settings.update { it.copy(playLiveChimes = false) }
        local = io.github.hakunm.deepseekharness.ui.LocalModeController(context)
        engine = AndroidLiveVoiceEngine(context, local) { permission.request { launches++ } }
        engine.toggleAutoRead()
        // 仅替换网络出口，保留实际路由、序列化、工具执行和流式解析。
        val client = requireNotNull(engine.field("chatClient").get(engine))
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = okio.Buffer()
            chain.request().body!!.writeTo(buffer)
            requests.put(buffer.readUtf8())
            val (code, body) = responses.poll(10, TimeUnit.SECONDS) ?: throw java.io.IOException("未收到测试响应")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("mock")
                .body(body.toResponseBody()).build()
        }.build()
        client.field("streamingHttp").set(client, http)
    }

    @org.junit.After fun cleanup() {
        engine.dispose()
        AndroidLiveVoiceEngine.clearCloudBlock(TtsEngineKind.FISH_AUDIO)
        responses.offer(200 to answer)
    }

    private fun until(expectError: Boolean = false, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (!expectError) engine.errorMessage?.let { fail(it) }
            if (System.nanoTime() >= end) fail("等待超时，当前阶段 ${engine.phase}")
            Thread.yield()
        }
    }

    private fun request(): kotlinx.serialization.json.JsonObject {
        until { requests.isNotEmpty() }
        return Json.parseToJsonElement(requests.remove()).jsonObject
    }

    private fun finish() {
        responses.put(200 to answer)
        until { job("activeStreamJob")?.isCompleted == true }
        assertEquals("原回复", engine.turns.last().visibleText)
        assertTrue(requests.isEmpty())
    }

    private fun tools(count: Int, name: String = "get_device_status", content: String = "", sameId: Boolean = false, arguments: String = "{}") {
        val calls = (1..count).joinToString(",") {
            """{"id":"c${if (sameId) 1 else it}","type":"function","function":{"name":"$name","arguments":"$arguments"}}"""
        }
        responses.put(200 to """{"choices":[{"message":{"role":"assistant","content":"$content","tool_calls":[$calls]}}]}""")
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestWeather::class, VoiceTestPlaces::class])
    fun weatherAndPlacesPopulateTheSameAssistantTurn() {
        engine.submitUserUtterance("上海天气怎么样？在地图上查上海博物馆")
        request()
        val assistantId = engine.turns.last().id
        responses.put(200 to """{"choices":[{"message":{"role":"assistant","content":"","tool_calls":[
            {"id":"w","type":"function","function":{"name":"get_weather","arguments":"{\"city\":\"上海\"}"}},
            {"id":"p","type":"function","function":{"name":"search_places","arguments":"{\"query\":\"上海博物馆\",\"location\":\"上海\"}"}}
        ]}}]}""")
        val results = request().getValue("messages").jsonArray.takeLast(2)
        assertTrue(results.toString(), "晴，21 度" in results.first().toString())
        assertTrue(results.toString(), "上海博物馆" in results.last().toString())
        finish()
        val reply = engine.turns.last()
        assertFalse(reply.isUser)
        assertEquals(assistantId, reply.id)
        assertEquals("上海", reply.weatherCard?.cityDisplayName)
        assertEquals(21, reply.weatherCard?.currentTempC)
        assertEquals("上海博物馆", reply.places.single().name)
    }

    @Test fun nextToolRoundReflectsChangedCapabilities() {
        val store = NativeCapabilitySettingsStore(context)
        val initial = store.load()
        fun schemaNames() = request().getValue("tools").jsonArray.map {
            it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
        }
        engine.submitUserUtterance("查询设备状态")
        val locationTools = setOf("get_weather", "search_places", "get_current_location")
        assertTrue(schemaNames().containsAll(locationTools))
        store.save(initial.copy(locationAndWeather = false))
        tools(1)
        val disabled = schemaNames()
        assertTrue("get_device_status" in disabled)
        assertTrue(disabled.none { it in locationTools })
        store.save(initial)
        tools(1)
        assertTrue(schemaNames().containsAll(locationTools))
        finish()
    }

    @Test fun unsupportedRetriesOnceWithoutTools() {
        for (body in unsupportedBodies) {
            engine.submitUserUtterance("测试")
            assertTrue("tools" in request())
            responses.put(400 to body)
            assertFalse("tools" in request())
            finish()
        }
    }

    @Test fun unsupportedAfterToolResultRetriesWithoutRepeatingTool() {
        engine.submitUserUtterance("查询设备")
        request()
        tools(1)
        val second = request()
        assertTrue("tools" in second)
        responses.put(422 to unsupportedBodies.first())
        val retry = request()
        assertFalse("tools" in retry)
        assertEquals(second["messages"], retry["messages"])
        assertEquals("当前服务不支持工具，本轮已切换为普通对话", engine.hintMessage)
        finish()
    }

    @Test fun whitespaceBeforeToolRejectionStillAllowsFallback() {
        engine.submitUserUtterance("查询设备")
        request()
        tools(1, content = "\\n")
        assertTrue("tools" in request())
        responses.put(400 to unsupportedBodies.first())
        assertFalse("tools" in request())
        finish()
    }

    @Test fun unsupportedAfterAssistantTextDoesNotRetry() {
        engine.submitUserUtterance("查询设备")
        request()
        tools(1, content = "正在查询")
        assertTrue("tools" in request())
        responses.put(400 to unsupportedBodies.first())
        until(expectError = true) { job("activeStreamJob")?.isCompleted == true || requests.isNotEmpty() }
        assertTrue(requests.isEmpty())
        assertNotNull(engine.errorMessage)
    }

    @Test fun phoneticEchoesPreserveDigitBoundariesAndGenuineFollowUps() {
        with(LiveVoiceBargeInFilter) {
            assertEquals(listOf("bang", "nin", "cha", "1", "xia"), phoneticSyllables("帮您查一下"))
            for ((heard, spoken) in listOf(
                "多云转清" to "上海今天多云转晴", "帮您查一下" to "我可以帮你查一下",
                "去餐停" to "去餐厅", "我太棒" to "哇，太棒了！",
            )) {
                assertTrue(heard, isLikelyAssistantEcho(heard, spoken))
                assertFalse(heard, shouldTriggerBargeIn(heard, spoken, playbackActive = true))
            }
        }
        assertGenuineFollowUps()
    }

    private fun assertSilentDrop(text: String) {
        val before = engine.turns
        val toasts = org.robolectric.shadows.ShadowToast.shownToastCount()
        engine.submitUserUtterance(text, VoiceReason.recognition_final)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(before, engine.turns)
        assertNull(job("activeStreamJob"))
        assertTrue(requests.isEmpty())
        assertNull(engine.errorMessage)
        assertEquals(toasts, org.robolectric.shadows.ShadowToast.shownToastCount())
        assertEquals("", engine.field("echoGuardText").get(engine))
        assertEquals(0L, engine.field("echoGuardUntilMs").getLong(engine))
    }

    @Test fun bargeInKeepsFullChunkAndSnapshotAfterPlaybackEnds() {
        val chunk = "150" + "雨".repeat(401)
        engine.field("completedSpokenPrefix").set(engine, "前".repeat(120))
        engine.field("activePlayingChunkText").set(engine, chunk)
        beginPlayback()
        engine.bargeInAndListen()
        assertEquals("前".repeat(80) + chunk, engine.field("echoGuardText").get(engine))
        assertSilentDrop("一百五")
        engine.bargeInAndListen(echoRefSnapshot = "现在去餐厅")
        assertSilentDrop("去餐停")
        engine.bargeInAndListen(echoRefSnapshot = "你可以说停一下")
        assertSilentDrop("停一下")
        assertTrue(job("resumeListeningJob")?.isActive == true)
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestRecognizer::class])
    fun playbackTailSurvivesLateTapAndReturnsQuietlyToListening() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.field("completedSpokenPrefix").set(engine, "雨".repeat(170) + "气温22℃")
        engine.javaClass.getDeclaredMethod("finishPlayback").apply { isAccessible = true }.invoke(engine)
        val deadline = engine.field("echoGuardUntilMs").getLong(engine)
        assertTrue(deadline > System.currentTimeMillis())
        assertEquals(160, (engine.field("echoGuardText").get(engine) as String).length)
        engine.bargeInAndListen()
        assertEquals(deadline, engine.field("echoGuardUntilMs").getLong(engine))
        assertSilentDrop("气温22摄氏度")
        shadowOf(android.os.Looper.getMainLooper()).idleFor(220, TimeUnit.MILLISECONDS)
        VoiceTestRecognizer.listener.onReadyForSpeech(null)
        assertEquals(LiveVoicePhase.LISTENING, engine.phase)
    }

    @Test fun typedInputBypassesGuardAndEchoDoesNotCancelItsRequest() {
        engine.bargeInAndListen(echoRefSnapshot = "原问题")
        engine.submitUserUtterance("原问题", reason = null)
        assertEquals("原问题", engine.turns.single { it.isUser }.fullText)
        request()
        val original = requireNotNull(job("activeStreamJob"))
        val before = engine.turns
        engine.submitUserUtterance("原问题", VoiceReason.silence)
        assertSame(original, job("activeStreamJob"))
        assertTrue(original.isActive)
        assertEquals(before, engine.turns)
        assertEquals(LiveVoicePhase.THINKING, engine.phase)
        finish()
    }

    @Test fun stopPrefixSurvivesEchoUntilQuestionIsSubmitted() {
        val spoken = "今天不要忘记带伞"
        val heard = "不要说了，上海明天天气怎么样"
        assertEquals(heard, LiveVoiceBargeInFilter.stripLeadingEcho(heard, spoken))
        assertTrue(LiveVoiceBargeInFilter.shouldTriggerBargeIn(heard, spoken))
        engine.field("echoGuardText").set(engine, spoken)
        engine.field("echoGuardUntilMs").setLong(engine, System.currentTimeMillis() + 8000)
        engine.field("interruptedInput").setBoolean(engine, true)
        engine.submitUserUtterance(heard, VoiceReason.silence)
        assertEquals("上海明天天气怎么样", engine.turns.single { it.isUser }.fullText)
        request()
        finish()
    }

    @Test fun pureStopsSurviveBothEchoGates() {
        for ((spoken, heard, expected) in listOf(
            Triple("今天不要忘记带伞", "不要说了", "不要说了"),
            Triple("stop worrying", "stop talking", "stop talking"),
            Triple("今天上海天气不错", "天气，停。", "停"),
        )) {
            assertTrue(LiveVoiceBargeInFilter.shouldTriggerBargeIn(heard, spoken))
            val stripped = LiveVoiceBargeInFilter.stripLeadingEcho(heard, spoken)
            assertEquals(expected, stripped)
            assertTrue(LiveVoiceBargeInFilter.shouldTriggerBargeIn(stripped, spoken))
            engine.field("echoGuardText").set(engine, spoken)
            engine.field("echoGuardUntilMs").setLong(engine, System.currentTimeMillis() + 8000)
            val before = engine.turns
            engine.submitUserUtterance(heard, VoiceReason.silence)
            assertEquals(before, engine.turns)
            assertNull(job("activeStreamJob"))
            assertTrue(requests.isEmpty())
        }
    }

    @Test fun invalidSchemaAndFailedFallbackAreTerminal() {
        for (fallback in listOf(false, true)) {
            engine.submitUserUtterance("查询")
            assertTrue("tools" in request())
            if (fallback) {
                responses.put(400 to unsupportedBodies.first())
                assertFalse("tools" in request())
            }
            responses.put(400 to if (fallback) unsupportedBodies.last() else "invalid schema for tools")
            until(expectError = true) { job("activeStreamJob")?.isCompleted == true || requests.isNotEmpty() }
            assertTrue(requests.isEmpty())
            assertNotNull(engine.errorMessage)
        }
    }

    @Test fun fourRoundsOrEightCallsForceFinalTextRequest() {
        for (count in listOf(1, 9)) {
            engine.submitUserUtterance("查询设备")
            repeat(if (count == 1) 4 else 1) {
                assertTrue("tools" in request())
                tools(count)
            }
            val final = request()
            assertFalse("tools" in final)
            val results = final.getValue("messages").jsonArray.map { it.jsonObject }.filter { it["role"]?.jsonPrimitive?.content == "tool" }
            assertEquals(if (count == 1) 4 else 9, results.size)
            assertEquals(if (count == 1) 0 else 1, results.count { "调用上限" in it.toString() })
            finish()
        }
    }

    private fun enableSpeech(): org.robolectric.shadows.ShadowTextToSpeech {
        settings.update { it.copy(syncTextWithSpeech = false, ttsEngine = TtsEngineKind.SYSTEM) }
        engine.toggleAutoRead()
        assertTrue(engine.autoReadReplies)
        val tts = shadowOf(engine.field("tts").get(engine) as android.speech.tts.TextToSpeech)
        tts.onInitListener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
        return tts
    }

    // 等到旧请求实际进入 await，避免靠网络时序或 sleep 判断是否被拦截。
    @OptIn(kotlinx.coroutines.InternalForInheritanceCoroutinesApi::class)
    private fun blockedReply(withTool: Boolean, body: String = answer, beforeOnset: () -> Unit = {}): CompletableDeferred<Unit> {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("设置七点闹钟", reason = VoiceReason.silence)
        request()
        beforeOnset()
        if (job("continuationGate") == null) onset()
        val field = engine.field("continuationGate")
        @Suppress("UNCHECKED_CAST")
        val gate = field.get(engine) as CompletableDeferred<Unit>
        var waiting = false
        field.set(engine, object : CompletableDeferred<Unit> by gate {
            override suspend fun await() {
                // 等模型流本身进入等待，避免增量任务先挂起就放行最终 flush。
                if (kotlinx.coroutines.currentCoroutineContext()[Job] === job("activeStreamJob")) waiting = true
                gate.await()
            }
        })
        if (withTool) tools(1) else responses.put(200 to body)
        until { waiting }
        assertFalse(engine.field("usedTool").getBoolean(engine))
        assertTrue(requests.isEmpty())
        assertFalse(gate.isCompleted)
        return gate
    }

    private val frames = LinkedBlockingQueue<Boolean>()
    private fun feed(voice: Int, silence: Int = 0) {
        repeat(voice) { frames.add(true) }
        repeat(silence) { frames.add(false) }
    }

    private fun listenToFrames(initial: FloatArray? = null, pace: VoiceTurnPace = VoiceTurnPace.FAST) {
        settings.update { it.copy(turnPace = pace) }
        VoiceTestSenseVoice.calls.clear()
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInShortArray(buffer: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                    val voiced = frames.poll() ?: return 0
                    buffer.fill(if (voiced) 6000 else 0, offset, offset + size)
                    return size
                }
            }
        }
        engine.javaClass.getDeclaredMethod("startOnDeviceSenseVoiceListening", FloatArray::class.java)
            .apply { isAccessible = true }.invoke(engine, initial)
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestSenseVoice::class])
    fun firstFrameBlocksToolAt590msAndClickReleasesIt() {
        val main = shadowOf(android.os.Looper.getMainLooper())
        val gate = blockedReply(true) {
            listenToFrames()
            main.idleFor(580, TimeUnit.MILLISECONDS)
            feed(1)
            until { job("continuationGate") != null }
            assertEquals(540L, (engine.field("startedMs").get(engine) as Long) - engine.field("submittedMs").getLong(engine))
            main.idleFor(10, TimeUnit.MILLISECONDS)
        }
        feed(0, 1)
        assertEquals("tool", request()["messages"]!!.jsonArray.last().jsonObject["role"]!!.jsonPrimitive.content)
        assertTrue(gate.isCompleted)
        finish()
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestSenseVoice::class])
    fun shortNoiseResumesTtsAndKeepsListeningFor900msContinuation() {
        val tts = enableSpeech()
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        // 保持在已排队、尚未出声的状态，避免模拟器自动报告首音。
        (engine.field("tts").get(engine) as android.speech.tts.TextToSpeech).setOnUtteranceProgressListener(null)
        queueSpeech()
        listenToFrames()
        val listener = job("senseVoiceListenJob")!!
        val main = shadowOf(android.os.Looper.getMainLooper())
        main.idleFor(40, TimeUnit.MILLISECONDS)
        feed(3)
        until { job("continuationGate") != null }
        assertTrue(tts.isStopped)
        main.idleFor(760, TimeUnit.MILLISECONDS)
        feed(0, 17)
        until { job("continuationGate") == null }
        assertSame(listener, job("senseVoiceListenJob"))
        assertTrue(listener.isActive)
        assertNotNull(engine.field("lastUser").get(engine))
        assertTrue(job("watchTimeout")!!.isActive)
        assertEquals(listOf("原回复", "原回复"), tts.spokenTextList)
        main.idleFor(140, TimeUnit.MILLISECONDS)
        feed(1)
        until { job("continuationGate") != null }
        assertEquals(900L, (engine.field("startedMs").get(engine) as Long) - engine.field("submittedMs").getLong(engine))
        feed(19, 30)
        until { engine.turns.single { it.isUser }.visibleText == "原问题再补充一句" }
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestSenseVoice::class])
    fun initialAudioKeepsAllTwentyFramesAfterShortEcho() {
        listenToFrames(FloatArray(48 * 640) { if (it / 640 in 3..27) 0f else 0.2f }, VoiceTurnPace.STANDARD)
        feed(0, 30)
        until { VoiceTestSenseVoice.calls.isNotEmpty() }
        assertEquals(20 * 640, VoiceTestSenseVoice.calls.remove().count { it > 0f })
        until { engine.turns.any { it.isUser && it.visibleText == "再补充一句" } }
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestSenseVoice::class])
    fun blockingPreviewDoesNotQueueMoreDecodesDuringRepeatedPauses() {
        VoiceTestSenseVoice.decode = java.util.concurrent.CountDownLatch(1)
        try {
            listenToFrames()
            feed(10, 5)
            until { VoiceTestSenseVoice.calls.size == 1 }
            repeat(4) { feed(6, 5) }
            feed(1)
            until { frames.isEmpty() }
            assertEquals(1, VoiceTestSenseVoice.calls.size)
        } finally {
            VoiceTestSenseVoice.decode.countDown()
        }
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestSenseVoice::class])
    fun cancelledDecodeProtectsNextPauseUntilUnfinishedPreview() {
        VoiceTestSenseVoice.decode = java.util.concurrent.CountDownLatch(1)
        VoiceTestSenseVoice.transcript = "帮我查"
        try {
            listenToFrames()
            feed(10, 5)
            until { VoiceTestSenseVoice.calls.size == 1 }
            feed(8, 23)
            until { frames.isEmpty() }
            assertEquals(1, VoiceTestSenseVoice.calls.size)
            VoiceTestSenseVoice.decode.countDown()
            feed(0, 6)
            until { frames.isEmpty() && VoiceTestSenseVoice.calls.size == 2 }
            assertEquals(18 * 640, VoiceTestSenseVoice.calls.last().count { it > 0f })
            assertTrue(engine.turns.isEmpty())
            feed(0, 1)
            until { engine.turns.any { it.isUser && it.visibleText == "帮我查" } }
            assertEquals(2, VoiceTestSenseVoice.calls.size)
        } finally {
            VoiceTestSenseVoice.decode.countDown()
            VoiceTestSenseVoice.transcript = "再补充一句"
        }
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestSenseVoice::class, VoiceTestInstalledPack::class])
    fun bargeInKeepsSnippetAndDecodeFramesWithoutEarlierEcho() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        VoiceTestSenseVoice.calls.clear()
        VoiceTestSenseVoice.decode = java.util.concurrent.CountDownLatch(1)
        feed(6, 30)
        feed(7)
        val cooled = java.util.concurrent.CountDownLatch(1)
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInShortArray(buffer: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                    val voiced = frames.poll() ?: run {
                        cooled.countDown()
                        return 0
                    }
                    buffer.fill(if (voiced) 6000 else 0, offset, offset + size)
                    return size
                }
            }
        }
        try {
            assertTrue(SenseVoiceModelManager.isInstalled(context))
            engine.field("activePlayingChunkText").set(engine, "正在播报原回复")
            beginPlayback()
            until { cooled.count == 0L }
            shadowOf(android.os.Looper.getMainLooper()).idleFor(700, TimeUnit.MILLISECONDS)
            feed(5)
            until { VoiceTestSenseVoice.calls.isNotEmpty() }
            val snippet = VoiceTestSenseVoice.calls.remove()
            assertEquals(24 * 640, snippet.size)
            assertEquals(12 * 640, snippet.count { it > 0f })
            feed(8)
            until { frames.isEmpty() }
            VoiceTestSenseVoice.decode.countDown()
            until { engine.phase == LiveVoicePhase.LISTENING }
            feed(0, 30)
            until { VoiceTestSenseVoice.calls.isNotEmpty() }
            assertEquals(20 * 640, VoiceTestSenseVoice.calls.remove().count { it > 0f })
            until { engine.turns.any { it.isUser && it.visibleText == "再补充一句" } }
        } finally {
            VoiceTestSenseVoice.decode.countDown()
        }
    }

    @Test fun rapidDeltasDuringContinuationFlushEverySentenceOnce() {
        val tts = enableSpeech()
        val parts = listOf("第一句话。", "第二句话", "还有一段很长的内容。", "最后一句。")
        val stream = parts.joinToString("") {
            """data: {"choices":[{"index":0,"delta":{"content":"$it"}}]}""" + "\n\n"
        } + "data: [DONE]\n\n"
        val gate = blockedReply(false, stream)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(tts.spokenTextList.isEmpty())
        engine.submitUserUtterance("", VoiceReason.silence)
        assertTrue(gate.isCompleted)
        until { job("activeStreamJob")?.isCompleted == true }
        assertEquals(parts.joinToString(""), tts.spokenTextList.joinToString(""))
    }

    @Test fun validContinuationCancelsWaitingToolAndSpeech() {
        val tts = enableSpeech()
        for (withTool in listOf(true, false)) {
            val gate = blockedReply(withTool)
            val old = job("activeStreamJob")!!
            val user = engine.turns.last { it.isUser }
            assertNull(tts.lastSpokenText)
            engine.submitUserUtterance("改成八点", VoiceReason.silence)
            assertTrue(old.isCancelled)
            assertTrue(gate.isCompleted)
            val messages = request().getValue("messages").jsonArray
            assertEquals("user", messages.last().jsonObject["role"]!!.jsonPrimitive.content)
            assertTrue(messages.last().toString().contains("设置七点闹钟改成八点"))
            assertEquals(user.id, engine.turns[engine.turns.lastIndex - 1].id)
            assertNull(tts.lastSpokenText)
            finish()
            assertEquals("原回复", tts.lastSpokenText)
            tts.clearLastSpokenText()
        }
    }

    @Test fun noiseOrEmptyResultResumesWaitingToolAndSpeech() {
        val tts = enableSpeech()
        for (duration in listOf(120L, 200L, 600L)) {
            val gate = blockedReply(true)
            val old = job("activeStreamJob")
            engine.submitUserUtterance("", VoiceReason.silence, duration)
            assertTrue(gate.isCompleted)
            assertSame(old, job("activeStreamJob"))
            assertEquals("tool", request().getValue("messages").jsonArray.last().jsonObject["role"]!!.jsonPrimitive.content)
            finish()
            assertEquals("原回复", tts.lastSpokenText)
            tts.clearLastSpokenText()
        }
        val gate = blockedReply(false)
        assertNull(tts.lastSpokenText)
        engine.submitUserUtterance("", VoiceReason.silence)
        assertTrue(gate.isCompleted)
        until { tts.lastSpokenText == "原回复" }
    }

    @Test fun stopReleasesGateWithoutExecutingWaitingTool() {
        val gate = blockedReply(true)
        val old = job("activeStreamJob")!!
        engine.stopAll()
        assertTrue(old.isCancelled)
        assertTrue(gate.isCompleted)
        assertNull(engine.field("continuationGate").get(engine))
        assertTrue(requests.isEmpty())
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestRecognizer::class])
    fun systemAsrWithoutSignalsWaitsForNativeEndpoint() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val looper = shadowOf(android.os.Looper.getMainLooper())
        for (pace in VoiceTurnPace.entries) {
            settings.update { it.copy(turnPace = pace) }
            engine.startListening()
            looper.idle()
            val intent = VoiceTestRecognizer.intent
            assertEquals(pace.silenceMs, intent.getLongExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, -1))
            assertEquals(maxOf(pace.silenceMs, 1200L), intent.getLongExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, -1))
            val listener = VoiceTestRecognizer.listener
            listener.onReadyForSpeech(null)
            listener.onRmsChanged(5f)
            looper.idleFor(1800, TimeUnit.MILLISECONDS)
            assertEquals(0, VoiceTestRecognizer.stops)
            listener.onBeginningOfSpeech()
            listener.onRmsChanged(2f)
            looper.idleFor(1800, TimeUnit.MILLISECONDS)
            assertEquals(0, VoiceTestRecognizer.stops)
            listener.onEndOfSpeech()
            looper.idleFor(400, TimeUnit.MILLISECONDS)
            listener.onResults(transcript())
            assertTrue(engine.turns.last { it.isUser }.fullText.endsWith("你好"))
            request()
            finish()
        }
    }

    private fun transcript() = android.os.Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("你好"))
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestRecognizer::class])
    fun systemAsrUsesLastRmsOrPartialForSilence() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val looper = shadowOf(android.os.Looper.getMainLooper())
        for (partial in listOf(false, true)) for ((pace, silence) in listOf(VoiceTurnPace.FAST to 650L, VoiceTurnPace.STANDARD to 900L, VoiceTurnPace.RELAXED to 1250L)) {
            settings.update { it.copy(turnPace = pace) }
            engine.startListening()
            looper.idle()
            val listener = VoiceTestRecognizer.listener
            listener.onReadyForSpeech(null)
            listener.onBeginningOfSpeech()
            looper.idleFor(300, TimeUnit.MILLISECONDS)
            if (partial) listener.onPartialResults(transcript()) else listener.onRmsChanged(3f)
            looper.idleFor(silence - 1, TimeUnit.MILLISECONDS)
            assertEquals(0, VoiceTestRecognizer.stops)
            looper.idleFor(1, TimeUnit.MILLISECONDS)
            assertEquals(1, VoiceTestRecognizer.stops)
            listener.onEndOfSpeech()
            looper.idleFor(400, TimeUnit.MILLISECONDS)
            listener.onResults(transcript())
            assertTrue(engine.turns.last { it.isUser }.fullText.endsWith("你好"))
            request()
            finish()
        }
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestRecognizer::class])
    fun partialResultsAloneStopAtHardLimit() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        settings.update { it.copy(turnPace = VoiceTurnPace.RELAXED) }
        val looper = shadowOf(android.os.Looper.getMainLooper())
        engine.startListening()
        looper.idle()
        val listener = VoiceTestRecognizer.listener
        repeat(50) { i ->
            listener.onPartialResults(android.os.Bundle().apply {
                putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("继续说第${i}句"))
            })
            looper.idleFor(499, TimeUnit.MILLISECONDS)
            assertEquals(0, VoiceTestRecognizer.stops)
            looper.idleFor(1, TimeUnit.MILLISECONDS)
        }
        assertEquals(1, VoiceTestRecognizer.stops)
        listener.onEndOfSpeech()
        listener.onResults(transcript())
        assertNull(job("speechTimeout"))
        assertEquals("你好", engine.turns.last { it.isUser }.fullText)
        request()
        finish()
    }

    private fun failAt200ms() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        responses.put(500 to "server error")
        until(expectError = true) { job("activeStreamJob")?.isCompleted == true }
        assertNotNull(engine.errorMessage)
        assertEquals(LiveVoicePhase.IDLE, engine.phase)
        assertTrue(engine.field("watching").getBoolean(engine))
    }

    @Test fun earlyServerFailureStillMergesAt500ms() {
        failAt200ms()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
        assertContinuationBeforeAudio()
        assertNull(engine.errorMessage)
        assertTrue(request()["messages"]!!.jsonArray.last().toString().contains("原问题再补充一句"))
        finish()
    }

    private fun clickAfterSilentReply(): Job {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.toggleAutoRead()
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        val original = engine.turns.single { it.isUser }
        request()
        val main = shadowOf(android.os.Looper.getMainLooper())
        main.idleFor(200, TimeUnit.MILLISECONDS)
        engine.field("ttsReady").setBoolean(engine, false)
        finish()
        assertTrue(job("resumeListeningJob")!!.isActive)
        listenToFrames()
        val listener = job("senseVoiceListenJob")!!
        // 识别器按帧首记录起声，300 ms 开始的 40 ms 帧在 340 ms 送达。
        main.idleFor(140, TimeUnit.MILLISECONDS)
        feed(1)
        until { job("continuationGate") != null }
        assertEquals(300L, (engine.field("startedMs").get(engine) as Long) - engine.field("submittedMs").getLong(engine))
        feed(0, 1)
        until { job("continuationGate") == null }
        assertEquals(LiveVoicePhase.LISTENING, engine.phase)
        assertSame(original, engine.field("lastUser").get(engine))
        assertTrue(engine.field("watching").getBoolean(engine))
        assertTrue(job("watchTimeout")!!.isActive)
        assertSame(listener, job("senseVoiceListenJob"))
        assertTrue(listener.isActive)
        return listener
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestSenseVoice::class])
    fun clickAfterSilentReplyStillMergesAt700ms() {
        clickAfterSilentReply()
        val originalId = engine.turns.single { it.isUser }.id
        shadowOf(android.os.Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)
        feed(1)
        until { job("continuationGate") != null }
        assertEquals(700L, (engine.field("startedMs").get(engine) as Long) - engine.field("submittedMs").getLong(engine))
        feed(19, 30)
        until { engine.turns.single { it.isUser }.visibleText == "原问题再补充一句" }
        assertEquals(originalId, engine.turns.single { it.isUser }.id)
        assertTrue(request()["messages"]!!.jsonArray.last().toString().contains("原问题再补充一句"))
        finish()
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestSenseVoice::class])
    fun clickAfterSilentReplyExpiresWithoutClosingListener() {
        val listener = clickAfterSilentReply()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(980, TimeUnit.MILLISECONDS)
        assertEquals(LiveVoicePhase.LISTENING, engine.phase)
        assertNull(engine.field("lastUser").get(engine))
        assertFalse(engine.field("watching").getBoolean(engine))
        assertSame(listener, job("senseVoiceListenJob"))
        assertTrue(listener.isActive)
    }

    private fun cancelNoise() {
        engine.javaClass.getDeclaredMethod("cancelFalseVoiceOnset").apply { isAccessible = true }.invoke(engine)
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestRecognizer::class])
    fun tapOnlyStopsRecognitionAfterLateOrAudibleNoise() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        settings.update { it.copy(bargeInSensitivity = VoiceBargeInSensitivity.TAP_ONLY) }
        engine.toggleAutoRead()
        for (audible in listOf(false, true)) {
            engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
            request()
            VoiceTestRecognizer.listener.onReadyForSpeech(null)
            if (audible) {
                VoiceTestPlayer.position = 1
                engine.field("activeMediaPlayer").set(engine, android.media.MediaPlayer())
            } else {
                shadowOf(android.os.Looper.getMainLooper()).idleFor(1250, TimeUnit.MILLISECONDS)
            }
            onset()
            assertFalse(engine.field("watching").getBoolean(engine))
            assertTrue(engine.field("recognizerListening").getBoolean(engine))
            cancelNoise()
            assertEquals(LiveVoicePhase.SPEAKING, engine.phase)
            assertFalse(engine.field("interruptedInput").getBoolean(engine))
            assertFalse(engine.field("recognizerListening").getBoolean(engine))
            assertNull(engine.field("speechRecognizer").get(engine))
            assertFalse(job("bargeInMonitorJob")?.isActive == true)
            responses.put(200 to answer)
            until { job("activeStreamJob")!!.isCompleted }
        }
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestRecognizer::class])
    fun earlyServerFailureExpiresWithoutOnset() {
        failAt200ms()
        val recognizer = engine.field("speechRecognizer").get(engine)
        assertNotNull(recognizer)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(1120, TimeUnit.MILLISECONDS)
        assertSame(recognizer, engine.field("speechRecognizer").get(engine))
        assertEquals(LiveVoicePhase.LISTENING, engine.phase)
        assertFalse(engine.field("watching").getBoolean(engine))
        assertNull(engine.field("lastUser").get(engine))
        assertNotNull(engine.errorMessage)
        assertTrue(requests.isEmpty())
    }

    @Test fun failedOrCancelledReplyPreservesContinuation() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        for (cancel in listOf(false, true)) {
            engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
            request()
            val user = engine.turns.last { it.isUser }
            onset()
            val gate = job("continuationGate")!!
            val old = job("activeStreamJob")!!
            if (cancel) old.cancel()
            responses.put(400 to "invalid model")
            until { old.isCompleted }
            assertFalse(gate.isCompleted)
            assertTrue(engine.field("watching").getBoolean(engine))
            assertEquals(LiveVoicePhase.LISTENING, engine.phase)
            engine.submitUserUtterance("补充", VoiceReason.silence)
            assertTrue(gate.isCompleted)
            assertTrue(request()["messages"]!!.jsonArray.last().toString().contains("原问题补充"))
            assertEquals(user.id, engine.turns.last { it.isUser }.id)
            finish()
        }
    }

    @Test fun emptyContinuationAfterFailureReturnsToIdle() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        onset()
        val gate = job("continuationGate")!!
        responses.put(400 to "invalid model")
        until { job("activeStreamJob")?.isCompleted == true }
        assertFalse(gate.isCompleted)
        engine.submitUserUtterance("", VoiceReason.silence)
        assertTrue(gate.isCompleted)
        assertNull(engine.field("lastUser").get(engine))
        assertEquals(LiveVoicePhase.IDLE, engine.phase)
        assertTrue(requests.isEmpty())
    }

    private fun assertContinuationBeforeAudio() {
        val user = engine.turns.single { it.isUser }
        onset()
        engine.submitUserUtterance("再补充一句", VoiceReason.silence)
        val merged = engine.turns.single { it.isUser }
        assertEquals(user.id, merged.id)
        assertEquals("原问题再补充一句", merged.visibleText)
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestRecognizer::class])
    fun disablingQueuedSpeechKeepsRecognizerAfterWatchTimeout() {
        val tts = enableSpeech()
        // 暂不回调首音，模拟系统已入队但仍未出声。
        (engine.field("tts").get(engine) as android.speech.tts.TextToSpeech).setOnUtteranceProgressListener(null)
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        finish()
        assertEquals("原回复", tts.lastSpokenText)
        assertTrue(engine.field("watching").getBoolean(engine))
        VoiceTestRecognizer.listener.onReadyForSpeech(null)
        val timeout = requireNotNull(job("watchTimeout"))
        val id = engine.field("recognitionId").get(engine)
        engine.toggleAutoRead()
        assertEquals(LiveVoicePhase.LISTENING, engine.phase)
        assertFalse(engine.field("watching").getBoolean(engine))
        assertTrue(timeout.isCancelled)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(2000, TimeUnit.MILLISECONDS)
        assertEquals(id, engine.field("recognitionId").get(engine))
        assertTrue(engine.field("recognizerListening").getBoolean(engine))
        assertEquals(LiveVoicePhase.LISTENING, engine.phase)
    }

    private fun queueSpeech(text: String = "原回复", endOffset: Int = text.length) {
        engine.javaClass.getDeclaredMethod("enqueueTtsChunk", String::class.java, String::class.java,
            Integer.TYPE, LiveDetectedLanguage::class.java, java.lang.Boolean.TYPE, CompletableDeferred::class.java)
            .apply { isAccessible = true }
            .invoke(engine, engine.turns.last().id, text, endOffset, LiveDetectedLanguage.ZH, false, null)
    }

    private fun manualTtsCallbacks(systemOnly: Boolean = true): android.speech.tts.UtteranceProgressListener {
        val tts = engine.field("tts").get(engine) as android.speech.tts.TextToSpeech
        val shadow = if (systemOnly) enableSpeech() else shadowOf(tts).also {
            it.onInitListener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
        }
        val listener = requireNotNull(shadow.utteranceProgressListener)
        tts.setOnUtteranceProgressListener(null)
        return listener
    }

    private fun pendingSpeechIds() =
        (engine.field("pendingUtteranceIds").get(engine) as Collection<*>).map { it as String }

    @Test fun systemErrorBeforeFirstStartLeavesNoEchoGuard() {
        val listener = manualTtsCallbacks()
        engine.submitUserUtterance("原问题")
        request()
        finish()
        listener.onError(pendingSpeechIds().single(), android.speech.tts.TextToSpeech.ERROR_SYNTHESIS)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(engine.field("activePlayingChunkId").get(engine))
        assertEquals("", engine.field("activePlayingChunkText").get(engine))
        assertEquals("", engine.field("completedSpokenPrefix").get(engine))
        assertEquals("", engine.field("echoGuardText").get(engine))
        assertEquals(0L, engine.field("echoGuardUntilMs").getLong(engine))
        assertNull(engine.field("activeSpeakingTurnId").get(engine))
    }

    @Suppress("DEPRECATION")
    @Test fun systemErrorBeforeStartPreservesOnlyEarlierSpokenText() {
        val listener = manualTtsCallbacks()
        engine.submitUserUtterance("原问题")
        request()
        finish()
        val first = pendingSpeechIds().single()
        listener.onStart(first)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val failed = "明天上海天气怎么样"
        queueSpeech(failed)
        assertEquals(first, engine.field("activePlayingChunkId").get(engine))
        assertEquals("原回复", engine.field("activePlayingChunkText").get(engine))
        val second = pendingSpeechIds().last()
        listener.onDone(first)
        listener.onError(second)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("原回复", engine.field("completedSpokenPrefix").get(engine))
        assertEquals("原回复", engine.field("echoGuardText").get(engine))
        engine.submitUserUtterance(failed, VoiceReason.recognition_final)
        assertTrue(request()["messages"]!!.jsonArray.last().toString().contains(failed))
        finish()
    }

    @Test fun queuedSpeechStopsAndLateStartCannotReleaseWaitingTool() {
        val tts = enableSpeech()
        val gate = blockedReply(withTool = true) { queueSpeech() }
        val old = job("activeStreamJob")!!
        val user = engine.turns.single { it.isUser }
        assertTrue(tts.isStopped)
        assertTrue((engine.field("pendingUtteranceIds").get(engine) as Collection<*>).isEmpty())
        beginPlayback()
        assertEquals(user, engine.field("lastUser").get(engine))
        assertFalse(engine.field("audioStarted").getBoolean(engine))
        assertFalse(gate.isCompleted)
        assertEquals(LiveVoicePhase.LISTENING, engine.phase)
        engine.submitUserUtterance("改成八点", VoiceReason.silence)
        assertTrue(old.isCancelled)
        assertTrue(gate.isCompleted)
        assertEquals("设置七点闹钟改成八点", engine.turns.single { it.isUser }.visibleText)
        assertTrue(request()["messages"]!!.jsonArray.last().toString().contains("设置七点闹钟改成八点"))
        assertFalse(engine.field("usedTool").getBoolean(engine))
        finish()
        assertEquals(listOf("原回复", "原回复"), tts.spokenTextList)
    }

    @Test fun discardedNoiseRequeuesPausedChunksInOrder() {
        val tts = enableSpeech()
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        queueSpeech("第一句")
        queueSpeech("第二句", 6)
        assertEquals("第一句", engine.field("activePlayingChunkText").get(engine))
        onset()
        val gate = job("continuationGate")!!
        assertTrue(tts.isStopped)
        engine.submitUserUtterance("", VoiceReason.silence, 160L)
        assertTrue(gate.isCompleted)
        assertEquals(listOf("第一句", "第二句", "第一句", "第二句"), tts.spokenTextList)
        assertEquals("原问题", engine.turns.single { it.isUser }.visibleText)
    }

    private suspend fun startBeforeFirstFrame(): AudioTrack {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        (engine.field("stopCloudFlag").get(engine) as java.util.concurrent.atomic.AtomicBoolean).set(false)
        val gen = engine.field("activeTurnGen").getLong(engine)
        val track = engine.javaClass.getDeclaredMethod("createStreamingTrack", Integer.TYPE, java.lang.Long.TYPE)
            .apply { isAccessible = true }.invoke(engine, 24000, gen) as android.media.AudioTrack
        kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit> { continuation ->
            engine.javaClass.getDeclaredMethod("startPcmPlayback", android.media.AudioTrack::class.java,
                java.lang.Long.TYPE, kotlin.coroutines.Continuation::class.java).apply { isAccessible = true }
                .invoke(engine, track, gen, continuation)
        }
        assertEquals(0, track.playbackHeadPosition)
        assertEquals(engine.turns.first(), engine.field("lastUser").get(engine))
        assertTrue(engine.field("watching").getBoolean(engine))
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track.playState)
        return track
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestTrack::class])
    fun pcmBeforeFirstFrameResumesAfterNoise() = verifyPcmContinuation(noise = true)

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestTrack::class])
    fun pcmBeforeFirstFrameIsCancelledOnMerge() = verifyPcmContinuation(noise = false)

    private fun verifyPcmContinuation(noise: Boolean) = runBlocking {
        val track = startBeforeFirstFrame()
        val shadow = org.robolectric.shadow.api.Shadow.extract<VoiceTestTrack>(track)
        val gen = engine.field("activeTurnGen").getLong(engine)
        val user = engine.turns.last { it.isUser }
        onset()
        assertEquals(AudioTrack.PLAYSTATE_PAUSED, track.playState)
        val writer = launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
            kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit> { continuation ->
                engine.javaClass.getDeclaredMethod("writePcmGaplessly", AudioTrack::class.java, ShortArray::class.java,
                    Integer.TYPE, java.lang.Long.TYPE, String::class.java, Integer.TYPE, String::class.java,
                    String::class.java, kotlin.coroutines.Continuation::class.java)
                    .apply { isAccessible = true }.invoke(engine, track, ShortArray(2400), 24000, gen, user.id, 0, "原回复", "chunk-1", continuation)
            }
        }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(160, TimeUnit.MILLISECONDS)
        assertTrue(writer.isActive)
        assertEquals(0, shadow.written)
        if (noise) {
            engine.submitUserUtterance("", VoiceReason.silence)
            assertEquals(AudioTrack.PLAYSTATE_PLAYING, track.playState)
            assertEquals(2400, shadow.written)
            assertTrue(writer.isCompleted)
            finish()
        } else {
            engine.submitUserUtterance("再补充一句", VoiceReason.silence)
            assertTrue(writer.isCancelled)
            assertEquals(0, shadow.written)
            assertNull(engine.field("activeAudioTrack").get(engine))
            assertEquals(user.id, engine.turns.last { it.isUser }.id)
            assertEquals("原问题再补充一句", engine.turns.last { it.isUser }.visibleText)
        }
    }

    @Test fun progressBeforeFirstPollStartsIndependentTurn() = verifyAudibleOnset(false)

    @Test fun progressDuringPauseStartsIndependentTurn() = verifyAudibleOnset(true)

    private fun verifyAudibleOnset(duringPause: Boolean) {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        VoiceTestPlayer.playable = true
        VoiceTestPlayer.position = if (duringPause) 0 else 1
        VoiceTestPlayer.positionAtPause = 1
        val player = android.media.MediaPlayer().apply { start() }
        engine.field("activeMediaPlayer").set(engine, player)
        (engine.field("stopCloudFlag").get(engine) as java.util.concurrent.atomic.AtomicBoolean).set(false)
        assertFalse(engine.field("audioStarted").getBoolean(engine))
        val recognition = engine.field("recognitionId").get(engine)
        onset()
        assertTrue(player.isPlaying)
        assertTrue(engine.field("audioStarted").getBoolean(engine))
        assertTrue(engine.field("interruptedInput").getBoolean(engine))
        assertFalse(engine.field("watching").getBoolean(engine))
        assertEquals(recognition, engine.field("recognitionId").get(engine))
        assertNull(engine.field("lastUser").get(engine))
        assertNull(job("continuationGate"))
        engine.submitUserUtterance("明天气温", VoiceReason.silence)
        assertEquals(listOf("原问题", "明天气温"), engine.turns.filter { it.isUser }.map { it.visibleText })
    }

    @Test fun encodedPlaybackRequiresProgressAndResumesOnlyAfterNoise() = runBlocking {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        val gen = engine.field("activeTurnGen").getLong(engine)
        (engine.field("stopCloudFlag").get(engine) as java.util.concurrent.atomic.AtomicBoolean).set(false)
        VoiceTestPlayer.position = 10
        engine.playEncodedBytesSync(byteArrayOf(1), gen, "idle", 0)
        assertFalse(engine.field("audioStarted").getBoolean(engine))
        assertNotNull(engine.field("lastUser").get(engine))
        VoiceTestPlayer.playable = true
        VoiceTestPlayer.position = 0
        val playback = launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
            engine.playEncodedBytesSync(byteArrayOf(1), gen, "playing", 0)
        }
        val main = shadowOf(android.os.Looper.getMainLooper())
        main.idleFor(50, TimeUnit.MILLISECONDS)
        assertFalse(engine.field("audioStarted").getBoolean(engine))
        assertNotNull(engine.field("lastUser").get(engine))
        val player = engine.field("activeMediaPlayer").get(engine) as android.media.MediaPlayer
        onset()
        assertFalse(player.isPlaying)
        VoiceTestPlayer.position = 10
        main.idleFor(50, TimeUnit.MILLISECONDS)
        assertNotNull(engine.field("lastUser").get(engine))
        engine.javaClass.getDeclaredMethod("cancelFalseVoiceOnset").apply { isAccessible = true }.invoke(engine)
        assertTrue(player.isPlaying)
        main.idleFor(25, TimeUnit.MILLISECONDS)
        assertTrue(engine.field("audioStarted").getBoolean(engine))
        assertNull(engine.field("lastUser").get(engine))
        player.pause()
        main.idleFor(25, TimeUnit.MILLISECONDS)
        assertTrue(playback.isCompleted)
    }

    @Test fun stalePlayerIsReleasedBeforeStartAfterFileWrite() = runBlocking {
        val generation = engine.field("activeTurnGen")
        (engine.field("stopCloudFlag").get(engine) as java.util.concurrent.atomic.AtomicBoolean).set(false)
        val gen = generation.getLong(engine)
        VoiceTestPlayer.starts = 0
        VoiceTestPlayer.releases = 0
        VoiceTestPlayer.onPrepare = { generation.setLong(engine, gen + 1) }
        engine.playEncodedBytesSync(byteArrayOf(1), gen, "old", 0)
        assertEquals(gen + 1, generation.getLong(engine))
        assertEquals(0, VoiceTestPlayer.starts)
        assertEquals(1, VoiceTestPlayer.releases)
        assertNull(engine.field("activeMediaPlayer").get(engine))
        val cancelled = launch {
            val playback = coroutineContext[Job]!!
            VoiceTestPlayer.onPrepare = { playback.cancel() }
            engine.playEncodedBytesSync(byteArrayOf(1), gen + 1, "cancelled", 0)
        }
        cancelled.join()
        assertTrue(cancelled.isCancelled)
        assertEquals(0, VoiceTestPlayer.starts)
        assertEquals(2, VoiceTestPlayer.releases)
        VoiceTestPlayer.onPrepare = {}
        engine.playEncodedBytesSync(byteArrayOf(1), gen + 1, "new", 0)
        assertEquals(1, VoiceTestPlayer.starts)
    }

    @Test fun shortNoiseAndEmptyTranscriptsLeaveTheReplyRunning() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        for (frames in 3..6) {
            engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
            request()
            val original = job("activeStreamJob")!!
            val vad = AdaptivePcmUtteranceVad(pace = VoiceTurnPace.FAST)
            repeat(frames) {
                vad.processFrame(FloatArray(640) { .1f })
                if (it == 2 && vad.isSpeaking) onset()
            }
            repeat(5) { vad.processFrame(FloatArray(640)) }
            assertEquals(frames >= 6, vad.shouldPreview)
            repeat(11) { vad.processFrame(FloatArray(640)) }
            assertEquals(frames >= 6, vad.processFrame(FloatArray(640)).second != null)
            engine.submitUserUtterance("", VoiceReason.silence)
            assertTrue(original.isActive)
            finish()
        }
    }

    @Test fun firstAudioBeforeOnsetStartsIndependentTurn() {
        enableSpeech()
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("帮我查", reason = VoiceReason.silence)
        request()
        queueSpeech()
        beginPlayback()
        assertNull(engine.field("lastUser").get(engine))
        assertFalse(engine.field("watching").getBoolean(engine))
        onset()
        assertNull(job("continuationGate"))
        engine.submitUserUtterance("明天气温", VoiceReason.silence)
        assertEquals(listOf("帮我查", "明天气温"), engine.turns.filter { it.isUser }.map { it.visibleText })
    }

    @Test fun malformedToolJsonPreservesMergeUntilOnset() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        tools(1, arguments = "{")
        until(expectError = true) { job("activeStreamJob")?.isCompleted == true }
        assertNotNull(engine.errorMessage)
        assertFalse(engine.field("usedTool").getBoolean(engine))
        assertTrue(engine.field("watching").getBoolean(engine))
        assertContinuationBeforeAudio()
    }

    @Test fun unofferedAndInvalidToolsKeepMergeWindow() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        for ((name, error) in listOf("unavailable" to "当前工具未开放", "get_device_status" to "参数或设置无效")) {
            tools(1, name, arguments = if (name == "unavailable") "{}" else """{\"bad\":null}""")
            assertTrue(request()["messages"]!!.jsonArray.last().toString().contains(error))
            assertFalse(engine.field("usedTool").getBoolean(engine))
            assertTrue(engine.field("watching").getBoolean(engine))
            assertNull(engine.activeToolStatus)
        }
        assertContinuationBeforeAudio()
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestRecognizer::class])
    fun onsetAfterMergeDeadlineSurvivesOldTool() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(1250, TimeUnit.MILLISECONDS)
        val listener = VoiceTestRecognizer.listener
        val id = engine.field("recognitionId").get(engine)
        assertTrue(engine.field("watching").getBoolean(engine))
        listener.onBeginningOfSpeech()
        assertFalse(engine.field("watching").getBoolean(engine))
        assertTrue(job("watchTimeout")!!.isCancelled)
        tools(1)
        request()
        assertTrue(engine.field("usedTool").getBoolean(engine))
        assertEquals(id, engine.field("recognitionId").get(engine))
        listener.onResults(transcript())
        assertEquals(listOf("原问题", "你好"), engine.turns.filter { it.isUser }.map { it.visibleText })
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestRecognizer::class])
    fun recognitionErrorAfterOldStreamFailureReturnsToIdle() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val listener = VoiceTestRecognizer.listener
        listener.onBeginningOfSpeech()
        responses.put(400 to "invalid model")
        until { job("activeStreamJob")?.isCompleted == true }
        assertEquals(LiveVoicePhase.LISTENING, engine.phase)
        listener.onError(SpeechRecognizer.ERROR_AUDIO)
        assertEquals(LiveVoicePhase.IDLE, engine.phase)
        assertTrue(engine.hintMessage.orEmpty().contains("语音识别服务"))
    }

    @Test fun voiceAt500msCannotOverwriteTypedMessage() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("手动文字", reason = null)
        request()
        val original = engine.turns.first()
        assertNull(engine.field("lastUser").get(engine))
        assertFalse(engine.field("watching").getBoolean(engine))
        assertNull(job("watchTimeout"))
        shadowOf(android.os.Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
        onset()
        engine.submitUserUtterance("语音补充", reason = VoiceReason.silence)
        val users = engine.turns.filter { it.isUser }
        assertEquals(listOf("手动文字", "语音补充"), users.map { it.fullText })
        assertEquals(original.id, users.first().id)
        assertNotEquals(original.id, users.last().id)
    }

    @Test fun typedMessageNeverConsumesPendingVoiceOnset() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", VoiceReason.silence)
        request()
        val original = engine.turns.first()
        onset()
        val gate = requireNotNull(job("continuationGate"))
        engine.submitUserUtterance("手动文字", reason = null)
        val users = engine.turns.filter { it.isUser }
        assertEquals(listOf("原问题", "手动文字"), users.map { it.fullText })
        assertEquals(original.id, users.first().id)
        assertNotEquals(original.id, users.last().id)
        assertNull(engine.field("startedMs").get(engine))
        assertTrue(gate.isCompleted)
    }

    @Test fun continuationKeepsConversationalPrefixBeforeFirstAudio() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("这辆车已经", reason = VoiceReason.silence)
        request()
        val id = engine.turns.first().id
        shadowOf(android.os.Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
        onset()
        engine.submitUserUtterance("行了多少公里？", VoiceReason.silence)
        val user = engine.turns.single { it.isUser }
        assertEquals(id, user.id)
        assertEquals("这辆车已经行了多少公里？", user.visibleText)
    }

    @Test fun validContinuationReplacesRequestButExplicitStopStartsNewBubble() {
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("帮我查", reason = VoiceReason.silence)
        request()
        val old = job("activeStreamJob")!!
        val id = engine.turns.first().id
        onset()
        assertTrue(old.isActive)
        engine.submitUserUtterance("明天气温", VoiceReason.max_duration, 25000L)
        assertTrue(old.isCancelled)
        assertEquals(id, engine.turns.first().id)
        assertEquals("帮我查明天气温", engine.turns.first().visibleText)
        assertEquals(2, engine.turns.size)
        onset()
        engine.submitUserUtterance("停一下，上海明天天气怎么样")
        assertEquals(listOf("帮我查明天气温", "上海明天天气怎么样"), engine.turns.filter { it.isUser }.map { it.visibleText })
    }

    private fun enableCloud() {
        VoiceTestCloud.calls.clear()
        settings.update { it.copy(ttsEngine = TtsEngineKind.FISH_AUDIO, ttsBaseUrl = "https://example.invalid", syncTextWithSpeech = false) }
        engine.toggleAutoRead()
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestCloud::class, VoiceTestTrack::class])
    fun cloudPcmWaitsForSystemFallbackCompletion() = verifySystemFallback(resumeAfterNoise = false)

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestCloud::class, VoiceTestTrack::class])
    fun cloudPcmWaitsForRequeuedSystemFallbackAfterNoise() = verifySystemFallback(resumeAfterNoise = true)

    private fun verifySystemFallback(resumeAfterNoise: Boolean) {
        enableCloud()
        val listener = manualTtsCallbacks(systemOnly = false)
        if (resumeAfterNoise) {
            shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
            engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        } else {
            engine.submitUserUtterance("原问题")
        }
        request()
        val playback = requireNotNull(job("cloudPlaybackJob"))
        engine.javaClass.declaredMethods.single { it.name == "enqueueStreamChunk" }.apply { isAccessible = true }
            .invoke(engine, engine.field("activeTurnGen").getLong(engine), engine.turns.last().id,
                "失败", "系统回退", 3, LiveDetectedLanguage.ZH, settings.current, null)
        val first = requireNotNull(VoiceTestCloud.calls.poll(2, TimeUnit.SECONDS))
        finish()
        // 先让第二段合成完毕，再触发第一段失败，排除云端冷却和合成耗时的影响。
        requireNotNull(VoiceTestCloud.calls.poll(2, TimeUnit.SECONDS)).countDown()
        until { playback.children.count() == 1 }
        first.countDown()
        until { pendingSpeechIds().isNotEmpty() }
        if (resumeAfterNoise) {
            val original = pendingSpeechIds().single()
            val completions = engine.field("systemUtteranceCompletions").get(engine) as Map<*, *>
            val done = completions[original] as CompletableDeferred<*>
            assertTrue(engine.field("watching").getBoolean(engine))
            onset()
            assertNotNull(job("continuationGate"))
            assertTrue(pendingSpeechIds().isEmpty())
            assertFalse(done.isCompleted)
            assertEquals("", engine.field("activePlayingChunkText").get(engine))
            cancelNoise()
            assertNull(job("continuationGate"))
            val resumed = pendingSpeechIds().single()
            assertTrue(original != resumed)
            assertSame(done, completions[resumed])
            // 停止旧队列后迟到的回调不能放行下一段。
            listener.onDone(original)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertFalse(done.isCompleted)
            assertEquals("系统回退", engine.field("activePlayingChunkText").get(engine))
            assertEquals("", engine.field("completedSpokenPrefix").get(engine))
        }
        val id = pendingSpeechIds().single()
        listener.onStart(id)
        until { engine.field("audioStarted").getBoolean(engine) }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250)
        while (System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertNull(engine.field("activeAudioTrack").get(engine))
            Thread.yield()
        }
        assertEquals(id, engine.field("activePlayingChunkId").get(engine))
        assertEquals("系统回退", engine.field("activePlayingChunkText").get(engine))
        assertEquals("", engine.field("completedSpokenPrefix").get(engine))
        listener.onDone(id)
        until { playback.isCompleted }
        assertEquals("系统回退原回复", engine.field("completedSpokenPrefix").get(engine))
        assertEquals("系统回退原回复", engine.field("echoGuardText").get(engine))
        assertNull(engine.field("activePlayingChunkId").get(engine))
        assertEquals("", engine.field("activePlayingChunkText").get(engine))
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestCloud::class, VoiceTestTrack::class])
    fun shortPcmWaitsForNoiseDecisionBeforeDrain() {
        enableCloud()
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("原问题", reason = VoiceReason.silence)
        request()
        finish()
        requireNotNull(VoiceTestCloud.calls.poll(2, TimeUnit.SECONDS)).countDown()
        fun currentTrack() = engine.field("activeAudioTrack").get(engine) as AudioTrack?
        until { currentTrack()?.let { org.robolectric.shadow.api.Shadow.extract<VoiceTestTrack>(it).written == 480 } == true }
        val track = requireNotNull(currentTrack())
        val playback = job("cloudPlaybackJob")!!
        onset()
        assertEquals(AudioTrack.PLAYSTATE_PAUSED, track.playState)
        val done = java.util.concurrent.CountDownLatch(1)
        playback.invokeOnCompletion { done.countDown() }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(done.await(250, TimeUnit.MILLISECONDS))
        assertSame(track, currentTrack())
        assertEquals(AudioTrack.PLAYSTATE_PAUSED, track.playState)
        cancelNoise()
        assertEquals(AudioTrack.PLAYSTATE_PLAYING, track.playState)
        until { playback.isCompleted }
        assertNull(currentTrack())
        assertEquals("原回复", engine.field("echoGuardText").get(engine))
        assertTrue(engine.field("echoGuardUntilMs").getLong(engine) > System.currentTimeMillis())
    }

    @Test
    @org.robolectric.annotation.Config(shadows = [VoiceTestCloud::class])
    fun approvalIsolatesLateSynthesisAndFailedChunks() {
        enableCloud()
        local.updatePermission(io.github.hakunm.deepseekharness.ui.LocalPermission.WorkspaceWrite)
        engine.submitUserUtterance("检查日程")
        request()
        val old = job("cloudPlaybackJob")!!
        val id = engine.turns.last().id
        engine.javaClass.declaredMethods.single { it.name == "enqueueStreamChunk" }.apply { isAccessible = true }
            .invoke(engine, engine.field("activeTurnGen").getLong(engine), id, "旧回复", "旧回复", 3,
                LiveDetectedLanguage.ZH, settings.current, null)
        val oldCall = requireNotNull(VoiceTestCloud.calls.poll(2, TimeUnit.SECONDS))
        tools(1, "read_calendar_events")
        until { engine.pendingApproval != null }
        assertTrue(old.isCancelled)
        engine.resolveApproval(false)
        request()
        responses.put(200 to answer.replace("原回复", "失败"))
        until { VoiceTestCloud.calls.isNotEmpty() }
        val fresh = VoiceTestCloud.calls.remove()
        val current = requireNotNull(job("cloudPlaybackJob"))
        assertEquals(id, engine.field("activeSpeakingTurnId").get(engine))
        assertTrue(current.isActive)
        oldCall.countDown()
        until { old.isCompleted }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(current.isActive)
        fresh.countDown()
        until { job("cloudPlaybackJob")!!.isCompleted }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(current.isCompleted)
        assertFalse("旧回复" in (engine.field("completedSpokenPrefix").get(engine) as String))
    }

    @Test fun approvalCancelsHttpWithoutWaitingForBlockedSynthesis() = runBlocking {
        local.updatePermission(io.github.hakunm.deepseekharness.ui.LocalPermission.WorkspaceWrite)
        engine.submitUserUtterance("检查日程")
        request()
        val entered = LinkedBlockingQueue<okhttp3.Call>()
        val release = java.util.concurrent.CountDownLatch(1)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            entered.put(chain.call())
            release.await(10, TimeUnit.SECONDS)
            throw java.io.IOException("合成已取消")
        }.build()
        val playback = launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                ExpressiveTtsClient.executeWithRetry(Request.Builder().url("https://example.invalid/").build(), http)
            } catch (_: java.io.IOException) {}
        }
        try {
            engine.field("cloudPlaybackJob").set(engine, playback)
            val call = requireNotNull(entered.poll(3, TimeUnit.SECONDS))
            tools(1, "read_calendar_events")
            until { engine.pendingApproval != null }
            assertTrue(call.isCanceled())
            assertFalse(playback.isCompleted)
            engine.resolveApproval(false)
        } finally {
            release.countDown()
        }
    }

    @Test fun approvalStopsMonitorAndBothDeniedPermissionsLaunch() {
        val tts = enableSpeech()
        local.updatePermission(io.github.hakunm.deepseekharness.ui.LocalPermission.WorkspaceWrite)
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        engine.submitUserUtterance("检查日程")
        request()
        val manager = context.getSystemService(android.media.AudioManager::class.java)
        shadowOf(manager).setOutputDevices(listOf(org.robolectric.shadows.AudioDeviceInfoBuilder.newBuilder()
            .setType(android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET).build()))
        beginPlayback()
        assertNull(engine.field("lastUser").get(engine))
        assertFalse(engine.field("watching").getBoolean(engine))
        val monitor = job("bargeInMonitorJob")!!
        until { engine.field("monitorRecorder").get(engine) != null }
        tools(2, "read_calendar_events", sameId = true)
        var firstToken = 0L
        repeat(2) { index ->
            until { engine.pendingApproval != null }
            assertTrue(monitor.isCompleted)
            assertNull(engine.field("monitorRecorder").get(engine))
            assertNotEquals(LiveVoicePhase.SPEAKING, engine.phase)
            engine.startListening()
            assertTrue(job("senseVoiceListenJob")?.isActive != true)
            val pending = requireNotNull(engine.pendingApproval)
            assertEquals("c1", pending.call.id)
            if (index == 0) firstToken = pending.token
            else {
                assertTrue(pending.token > firstToken)
                engine.resolveApproval(true, automatic = true, token = firstToken)
                assertEquals(pending, engine.pendingApproval)
                assertEquals(io.github.hakunm.deepseekharness.ui.LocalPermission.WorkspaceWrite, local.permission)
                assertEquals(1, launches)
            }
            engine.resolveApproval(true, token = pending.token)
            assertNull(engine.pendingApproval)
            assertEquals(index + 1, launches)
            permission.finish()
        }
        request()
        assertTrue(job("bargeInMonitorJob")?.isActive != true)
        finish()
        assertEquals("原回复", tts.lastSpokenText)
    }

    @Test fun automaticApprovalPreservesOtherChatAndResetsPlayback() {
        enableSpeech()
        local.updatePermission(io.github.hakunm.deepseekharness.ui.LocalPermission.WorkspaceWrite)
        val other = "background-task"
        assertTrue(ChatExecution.submit(context, other) {})
        try {
            engine.submitUserUtterance("检查日程")
            request()
            beginPlayback()
            tools(1, "read_calendar_events")
            until { engine.pendingApproval != null }
            engine.resolveApproval(true, automatic = true)
            assertEquals(io.github.hakunm.deepseekharness.ui.LocalPermission.Auto, local.permission)
            assertEquals("Auto", context.getSharedPreferences("pocket_local_mode", 0).getString("permission", null))
            assertTrue(ChatExecution.slots.contains(other))
            permission.finish()
            request()
            finish()
            beginPlayback()
            assertTrue(engine.field("audioStarted").getBoolean(engine))
            engine.submitUserUtterance("再查一次")
            request()
            assertFalse(engine.field("audioStarted").getBoolean(engine))
            beginPlayback()
            assertTrue(engine.field("audioStarted").getBoolean(engine))
        } finally {
            ChatExecution.cancel(other)
        }
    }

    @Test fun deniedApprovalAlsoReadsFinalReply() {
        val tts = enableSpeech()
        local.updatePermission(io.github.hakunm.deepseekharness.ui.LocalPermission.WorkspaceWrite)
        engine.submitUserUtterance("检查日程")
        request()
        tools(1, "read_calendar_events")
        until { engine.pendingApproval != null }
        engine.resolveApproval(false)
        request()
        assertEquals(0, launches)
        finish()
        assertEquals("原回复", tts.lastSpokenText)
    }
}
