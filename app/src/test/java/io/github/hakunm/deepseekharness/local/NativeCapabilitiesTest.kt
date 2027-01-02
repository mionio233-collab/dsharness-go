package io.github.hakunm.deepseekharness.local

import android.Manifest
import android.content.Context
import io.github.hakunm.deepseekharness.voice.AndroidLivePlaceService
import io.github.hakunm.deepseekharness.voice.AndroidLiveVoiceEngine
import io.github.hakunm.deepseekharness.voice.LiveDetectedLanguage
import io.github.hakunm.deepseekharness.voice.LivePlaceQueryDetector
import io.github.hakunm.deepseekharness.voice.PlaceCardItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import io.github.hakunm.deepseekharness.automation.AutomationTask
import io.github.hakunm.deepseekharness.automation.automationToolAllowed
import io.github.hakunm.deepseekharness.ui.LocalModeController
import io.github.hakunm.deepseekharness.voice.LiveWeatherQueryDetector
import io.github.hakunm.deepseekharness.voice.LiveWeatherService
import io.github.hakunm.deepseekharness.ui.LocalPermission
import io.github.hakunm.deepseekharness.voice.LiveWeatherService.DeviceLocationHint
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class NativeCapabilitiesTest {
    private val defaults = NativeCapabilitySettings()

    @Test fun defaultsAndPartialRecords() {
        assertEquals(NativeCapabilitySettings(true, LocationPrivacyLevel.CITY, true, true, true, false, false), defaults)
        assertEquals(defaults, NativeCapabilitySettingsStore.decode(null))
        assertEquals(defaults.copy(deviceStatus = false), NativeCapabilitySettingsStore.decode(
            """{"deviceStatus":false,"legacy":true,"locationPrivacy":"old"}"""))
    }

    @Test fun locationFieldsAreAllowlisted() {
        val hint = DeviceLocationHint(12.123, 45.456, "厦门市", "福建省", "中国", "思明区", "某街道某社区")
        assertEquals("中国 福建省 厦门市 思明区", defaults.redactLocation(hint))
        assertNull(defaults.copy(locationPrivacy = LocationPrivacyLevel.OFF).redactLocation(hint))
        val precise = defaults.copy(locationPrivacy = LocationPrivacyLevel.PRECISE)
        assertEquals("中国 福建省 厦门市 思明区 某街道某社区 12.123, 45.456", precise.redactLocation(hint))
        assertNull(precise.copy(locationAndWeather = false).redactLocation(hint))
        assertEquals(LocationPrivacyLevel.OFF, precise.copy(locationAndWeather = false).effectiveLocationPrivacy)
    }

    @Test fun schemaReevaluatesEveryRound() {
        fun offered(s: NativeCapabilitySettings, mode: LocalPermission = LocalPermission.Full) =
            LocalTaskScope.offered(LocalTaskMode.Smart, mode, true, false, placesReady = true, settings = s)
        val all = defaults.copy(contacts = true, clipboard = true)
        val first = offered(all)
        assertTrue(first.containsAll(LocalTaskScope.nativeTools + "search_places"))
        val off = NativeCapabilitySettings(false, LocationPrivacyLevel.PRECISE, false, false, false)
        assertTrue(offered(off).intersect(LocalTaskScope.nativeTools + "search_places").isEmpty())
        for (name in LocalTaskScope.nativeTools) {
            assertFalse(LocalTaskScope.canExecute(name, first, LocalTaskMode.Smart, LocalPermission.Full, true, false, settings = off))
        }
        val noGps = offered(defaults.copy(locationPrivacy = LocationPrivacyLevel.OFF))
        assertTrue("get_weather" in noGps && "search_places" in noGps && "get_current_location" !in noGps)
        val precise = offered(defaults.copy(locationPrivacy = LocationPrivacyLevel.PRECISE), LocalPermission.ReadOnly)
        assertTrue("search_places" in precise && "get_current_location" !in precise)
    }

    @Test fun sensitiveReadsAndChangesStayOutOfAutomation() {
        val task = AutomationTask(title = "", prompt = "", providerId = "", model = "", permission = "Full",
            allowWrite = true, allowNetwork = true)
        for (name in LocalTaskScope.nativeTools + "search_places") {
            assertFalse(automationToolAllowed(task, name, LocalPermission.Full))
        }
        for (name in LocalTaskScope.nativeTools + setOf("search_places", "web_search")) {
            for (precise in if (name in setOf("get_current_location", "get_weather", "search_places")) listOf(false, true) else listOf(false)) {
                val sensitive = precise || name in setOf("read_calendar_events", "search_contacts", "read_clipboard", "write_clipboard", "phone_system_action")
                assertEquals(!sensitive && name != "web_search", LocalPermission.ReadOnly.allows(name, precise))
                assertEquals(name != "web_search", LocalPermission.WorkspaceWrite.allows(name, precise))
                assertEquals(sensitive, LocalPermission.WorkspaceWrite.needsConfirmation(name, precise))
                for (level in listOf(LocalPermission.Auto, LocalPermission.Full)) {
                    assertTrue(level.allows(name, precise))
                    assertFalse(level.needsConfirmation(name, precise))
                }
            }
        }
    }

    @Test fun placeDistanceAndCoordinatesStayOnDevice() {
        val place = io.github.hakunm.deepseekharness.voice.PlaceCardItem(name = "公园", address = "中山路",
            latitude = 24.123, longitude = 118.123, distanceMeters = 1234.0, subtitleHint = "距你 1.2km")
        val text = placeSummary(listOf(place))
        assertTrue(text.contains("公园") && text.contains("中山路"))
        assertFalse(text.contains("km") || text.contains("123") || text.contains("距你"))
        assertTrue(LocalMessage("assistant", "", deliveredPlaces = listOf(place)).forOutgoingRequest().deliveredPlaces.isEmpty())
    }

    @Test fun providersRejectExplicitNullInsteadOfRunningAParameterlessTool() {
        val openAi = """{"choices":[{"message":{"tool_calls":[{"id":"1","function":{"name":"read_clipboard","arguments":null}}]}}]}"""
        val anthropic = """{"content":[{"type":"tool_use","id":"1","name":"read_clipboard","input":null}]}"""
        assertThrows(IllegalArgumentException::class.java) {
            OpenAiAssembler {}.acceptJson(kotlinx.serialization.json.Json.parseToJsonElement(openAi) as kotlinx.serialization.json.JsonObject)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AnthropicAssembler {}.acceptJson(kotlinx.serialization.json.Json.parseToJsonElement(anthropic) as kotlinx.serialization.json.JsonObject)
        }
    }

    @Test fun explicitNullIsNotAnEmptyLlamaRequest() {
        val response = """<tool_call>{"name":"read_clipboard","arguments":null}</tool_call>"""
        assertTrue(LlamaToolProtocol.parse(response, "id").calls.isEmpty())
    }

    @Test fun objectArgumentsSurviveBothOpenAiFormats() {
        fun arguments(raw: String, key: String): String {
            val root = Json.parseToJsonElement(
                """{"choices":[{"$key":{"tool_calls":[{"index":0,"id":"1","function":{"name":"get_weather","arguments":$raw}}]},"finish_reason":"tool_calls"}]}"""
            ).jsonObject
            val assembler = OpenAiAssembler {}
            if (key == "delta") assembler.accept(root) else assembler.acceptJson(root)
            return assembler.result().toolCalls.single().arguments
        }
        for (key in listOf("message", "delta")) {
            val city = """{"city":"北京","day":"tomorrow"}"""
            assertEquals(city, arguments(city, key))
            for (bad in listOf("[]", "false", "123"))
                assertThrows(IllegalArgumentException::class.java) { arguments(bad, key) }
        }
    }

    @Test fun sensitiveResultsOnlyReachCurrentLoop() {
        val names = listOf("get_current_location", "search_contacts", "read_clipboard", "read_calendar_events")
        val calls = names.mapIndexed { i, name -> LocalToolCall("$i", name, "{}") }
        fun assistant(batch: List<LocalToolCall>) = LocalMessage("assistant", "", toolCallsJson = LlamaToolProtocol.toolCallsJson(batch))
        val working = listOf(assistant(calls)) + calls.map { LocalMessage("tool", "secret", it.id) } +
            assistant(listOf(LocalToolCall("0", "get_weather", "{}"))) + LocalMessage("tool", "晴", "0")
        val history = phoneStorageMessages(working)
        assertEquals(4, working.count { it.content == "secret" })
        assertEquals(4, history.count { it.content == "[redacted sensitive local tool result]" })
        assertEquals("晴", history.last().content)
        assertEquals(working.map { it.toolCallId }, history.map { it.toolCallId })
    }

    @Test fun onlyAccessibilityToolsTakePhoneLease() {
        assertFalse(LocalPermission.requiresPhoneLease(setOf("phone_system_action", "get_weather")))
        for (name in LocalPermission.PHONE_TOOLS) assertTrue(LocalPermission.requiresPhoneLease(setOf(name)))
    }

    @Test fun reconnectCannotGrantPhoneToolsWithoutLease() {
        val connected = LocalPermission.PHONE_TOOLS + "phone_system_action"
        assertEquals(setOf("phone_system_action"), LocalModeController.toolsForLease(connected, false))
        assertEquals(connected, LocalModeController.toolsForLease(connected, true))
    }

    @Test fun onlyGeneratorsDeliverMedia() {
        assertEquals(setOf("generate_image", "generate_music", "generate_video"), LocalModeController.mediaTools)
        assertFalse("read_clipboard" in LocalModeController.mediaTools)
    }

    @Test fun weatherChecksEachSendBeforeProceeding() {
        var allowed = true
        val client = LiveWeatherService.deviceWeatherClient { allowed }
        assertFalse(client.retryOnConnectionFailure)
        // 用内存响应跑同一个拦截器，避免真实联网。
        val probe = okhttp3.OkHttpClient.Builder().addInterceptor(client.networkInterceptors.single())
            .addInterceptor { okhttp3.Response.Builder().request(it.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(204).message("OK").body("".toResponseBody()).build() }.build()
        fun send() = probe.newCall(okhttp3.Request.Builder().url("https://example.invalid").build()).execute().close()
        send()
        allowed = false
        assertThrows(java.io.IOException::class.java) { send() }
    }

    @Test fun contactsStopReadingAtTen() {
        val matches = (1..11).asSequence().map { check(it <= 10); "联系人$it" }
        assertEquals(10, contactSummary(matches).lines().size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], manifest = Config.NONE)
class NativeDeviceBoundaryTest {
    private val context get() = RuntimeEnvironment.getApplication() as Context
    private val store get() = NativeCapabilitySettingsStore(context)
    private val all = NativeCapabilitySettings(contacts = true, clipboard = true)

    @Before fun reset() { store.save(all) }

    @Test fun preciseWeatherAndCoarseUpgrade() = runBlocking {
        org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        val weather = GetWeatherTool(context)
        assertEquals(Manifest.permission.ACCESS_COARSE_LOCATION, weather.prepare("{}").permission)
        store.save(all.copy(locationPrivacy = LocationPrivacyLevel.PRECISE))
        val explicit = weather.prepare("""{"city":"北京"}""")
        assertFalse(explicit.preciseRead)
        assertNull(explicit.permission)
        val precise = weather.prepare("{}")
        assertTrue(precise.preciseRead)
        assertEquals(Manifest.permission.ACCESS_FINE_LOCATION, precise.permission)
        assertArrayEquals(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            runtimePermissions(requireNotNull(precise.permission)))
        assertTrue(precise.run().contains("精确位置权限"))
        assertTrue(GetCurrentLocationTool(context).execute("{}").contains("精确位置权限"))
        for (name in listOf("get_weather", "search_places")) {
            for (level in LocalPermission.selectable) {
                assertEquals(level == LocalPermission.Auto || level == LocalPermission.Full,
                    level.allowsWithoutConfirmation(name, precise.preciseRead))
            }
        }
    }

    @Test fun cityVoicePromptOnlyForDeviceQueriesWithoutCoarsePermission() {
        val app = org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication())
        app.denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        fun prompt(device: Boolean) = AndroidLiveVoiceEngine.locationPrompt(context, all.locationPrivacy, device, LiveDetectedLanguage.ZH)
        for (query in listOf("当前位置天气", "这里的天气怎么样", "今天会下雨吗")) {
            val city = requireNotNull(LiveWeatherQueryDetector.detect(query)).cityQuery
            assertNull(query, city)
            assertTrue(query, prompt(city.isNullOrBlank())?.contains("大致位置权限") == true)
        }
        assertEquals("上海", LiveWeatherQueryDetector.detect("上海天气")?.cityQuery)
        assertEquals("北京", LiveWeatherQueryDetector.detect("北京明天天气怎么样")?.cityQuery)
        val message = requireNotNull(prompt(true))
        assertTrue(message.contains("大致位置权限") && message.contains("城市"))
        assertNull(prompt(false))
        app.grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        assertNull(prompt(true))
    }

    @Test fun preciseVoicePromptOnlyForDeviceQueriesWithoutFinePermission() {
        val app = org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication())
        app.grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        fun prompt(device: Boolean, privacy: LocationPrivacyLevel = LocationPrivacyLevel.PRECISE) =
            AndroidLiveVoiceEngine.locationPrompt(context, privacy, device, LiveDetectedLanguage.ZH)
        val message = requireNotNull(prompt(true))
        assertTrue(message.contains("精确位置") && message.contains("城市"))
        assertNull(prompt(false))
        assertNull(prompt(true, LocationPrivacyLevel.CITY))
        assertNull(prompt(true, LocationPrivacyLevel.OFF))
        app.grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertNull(prompt(true))
    }

    @Test fun preciseLocationRecheckedBetweenRequests() {
        val app = org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication())
        app.grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val precise = all.copy(locationPrivacy = LocationPrivacyLevel.PRECISE)
        val settings = store
        fun allowed() = AndroidLivePlaceService.locationStillAllowed(context, settings, precise.locationPrivacy)
        for (changed in listOf(precise.copy(locationAndWeather = false), all, all.copy(locationPrivacy = LocationPrivacyLevel.OFF))) {
            settings.save(precise)
            assertTrue(allowed())
            settings.save(changed)
            assertFalse(allowed())
        }
        settings.save(precise)
        app.denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertFalse(allowed())
    }

    @Test fun recheckAfterLocationWaitBeforeFallback() {
        val approved = store.load().effectiveLocationPrivacy
        val allowed = { store.load().effectiveLocationPrivacy == approved }
        val fix = android.location.Location("gps")
        assertSame(fix, AndroidLivePlaceService.afterLocationWait(null, allowed) { fix })
        for (changed in listOf(all.copy(locationAndWeather = false), all.copy(locationPrivacy = LocationPrivacyLevel.PRECISE))) {
            store.save(changed)
            assertNull(AndroidLivePlaceService.afterLocationWait(null, allowed) { error("禁止读取缓存") })
            assertNull(AndroidLivePlaceService.afterLocationWait(fix, allowed) { error("禁止回退") })
        }
    }

    @Test fun voiceIntroNeverUsesDeviceDistance() {
        val place = PlaceCardItem(name = "公园", address = "", latitude = 1.0, longitude = 2.0, distanceMeters = 1234.0)
        for (language in LiveDetectedLanguage.entries) {
            for (intro in listOf(null, "公园距你约1.2km")) {
                val text = AndroidLivePlaceService.buildUnifiedIntroMentioningTopPlace(
                    intro, place, place.name, null, "景点", 1, language)
                assertTrue(text.contains(place.name))
                assertFalse(text.contains("距你") || text.contains("1.2") || text.contains("km"))
            }
        }
    }

    @Test fun mapBanRemovesNavigationAndRejectsForgedCalls() {
        val allowed = !LivePlaceQueryDetector.isMapToolExplicitlyDisallowed("不要调用地图")
        val action = AndroidToolProvider(context).tools(all, {}, {}, allowed).single { it.name == "phone_system_action" }
        assertFalse(action.parametersJson.contains("navigate"))
        assertTrue(action.parametersJson.contains("set_timer"))
        assertThrows(IllegalArgumentException::class.java) {
            action.prepare("""{"action":"navigate","destination":"公园"}""")
        }
    }

    @Test fun persistenceAndActionSchemas() {
        val provider = AndroidToolProvider(context)
        fun actions() = provider.tools(store.load(), {}, {}).first { it.name == "phone_system_action" }.parametersJson
        store.save(all.copy(calendarAndReminders = false))
        assertFalse(actions().contains("create_calendar_event"))
        store.save(all.copy(systemActions = false))
        assertEquals(all.copy(systemActions = false), store.load())
        assertFalse(actions().contains("navigate"))
        assertTrue(actions().contains("create_calendar_event"))
    }

    @Test fun rejectInvalidCallsBeforeApproval() {
        val tools = AndroidToolProvider(context).tools(all, {}, {}).associateBy { it.name }
        fun invalid(name: String, raw: String) {
            assertThrows(IllegalArgumentException::class.java) { tools.getValue(name).prepare(raw) }
        }
        tools.keys.forEach { invalid(it, """{"query":null}""") }
        listOf("search_contacts", "write_clipboard", "phone_system_action", "search_places").forEach { invalid(it, "{}") }
        invalid("get_weather", """{"city":null}""")
        invalid("get_weather", """{"day":"yesterday"}""")
        invalid("read_calendar_events", """{"days_ahead":91}""")
        invalid("read_calendar_events", """{"days_ahead":"7"}""")
        invalid("read_calendar_events", """{"start_iso":"bad"}""")
        invalid("search_contacts", """{"query":"%_"}""")
        invalid("write_clipboard", """{"text":" "}""")
        invalid("phone_system_action", """{"action":"set_timer","seconds":null}""")
        invalid("phone_system_action", """{"action":"navigate"}""")
        store.save(all.copy(systemActions = false))
        invalid("phone_system_action", """{"action":"share_text","text":"ok"}""")
        store.save(all.copy(locationPrivacy = LocationPrivacyLevel.OFF))
        invalid("get_weather", "{}")
        invalid("search_places", """{"query":"咖啡","location":"附近"}""")
        assertNull(tools.getValue("get_weather").prepare("""{"city":"北京"}""").permission)
    }

    @Test fun precisionCannotIncreaseAfterApproval() = runBlocking {
        val places = SearchPlacesTool(context)
        val city = places.prepare("""{"query":"咖啡"}""")
        assertFalse(city.preciseRead)
        store.save(all.copy(locationPrivacy = LocationPrivacyLevel.PRECISE))
        assertTrue(city.run().startsWith("error:"))
        assertTrue(GetCurrentLocationTool(context).prepare("{}").preciseRead)
        assertTrue(places.prepare("""{"query":"咖啡"}""").preciseRead)
        assertFalse(places.prepare("""{"query":"咖啡","location":"上海"}""").preciseRead)
    }

    @Test fun clipboardAndCalendarChangesInvalidatePreparedCalls() = runBlocking {
        val clipboard = WriteClipboardTool(context).prepare("""{"text":"test"}""")
        val event = PhoneSystemActionTool(context).prepare("""{"action":"create_calendar_event","title":"test"}""")
        store.save(all.copy(clipboard = false, calendarAndReminders = false))
        assertTrue(clipboard.run().startsWith("error:"))
        assertTrue(event.run().startsWith("error:"))
        assertTrue(ReadClipboardTool(context).execute("{}").startsWith("error:"))
    }

    @Test fun deniedPermissionsReturnErrors() = runBlocking {
        assertTrue(ReadCalendarEventsTool(context).execute("{}").contains("授权"))
        assertTrue(SearchContactsTool(context).execute("""{"query":"王"}""").contains("授权"))
        assertTrue(GetCurrentLocationTool(context).execute("{}").contains("授权"))
        val revoked = object : DeviceNativeTool(context, "read_calendar_events", "") {
            override fun parse(args: kotlinx.serialization.json.JsonObject, settings: NativeCapabilitySettings) =
                NativeInvocation { throw SecurityException() }
        }
        assertTrue(revoked.execute("{}").contains("权限不足"))
    }
}
