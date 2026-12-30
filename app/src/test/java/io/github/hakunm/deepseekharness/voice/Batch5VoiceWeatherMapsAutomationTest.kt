package io.github.hakunm.deepseekharness.voice

import io.github.hakunm.deepseekharness.local.LocalMessage
import io.github.hakunm.deepseekharness.local.forOutgoingRequest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch5VoiceWeatherMapsAutomationTest {

    @Test
    fun emotionCueStripsRealCuesButPreservesCommonEnglishBracketWords() {
        assertEquals("Keep [in] mind [short] and [long] [clear] [voice] [background] [pause] text",
            LiveEmotionCue.stripCues("Keep [in] mind [short] and [long] [clear] [voice] [background] [pause] text"))

        assertEquals("你好啊", LiveEmotionCue.stripCues("[sad] 你好啊"))
        assertEquals("Oh no haha okay", LiveEmotionCue.stripCues("Oh no [laughing] haha [break] okay"))
        assertEquals("Wait a moment", LiveEmotionCue.stripCues("[long-break] Wait a moment"))
        assertEquals("真的吗", LiveEmotionCue.stripCues("[voice breaking] 真的吗"))
        assertEquals("委屈", LiveEmotionCue.stripCues("[aggrieved, holding back tears] 委屈"))
    }

    @Test
    fun weatherDetectorRejectsNonWeatherTemperatureQueries() {
        for (nonWeather in listOf(
            "发烧38.5度怎么办",
            "体温37.8度算高吗",
            "GPU 温度 85 度正常吗",
            "CPU 温度太高了",
            "烤箱温度怎么设定",
            "烧开水沸点是多少度",
            "水温太烫了",
            "空调设定26度合适吗",
        )) {
            assertNull("Must NOT detect weather for: $nonWeather", LiveWeatherQueryDetector.detect(nonWeather))
        }
        val real = LiveWeatherQueryDetector.detect("明天北京天气怎么样")
        assertNotNull(real)
        assertEquals("北京", real!!.cityQuery)
        assertTrue(real.asksTomorrow)
    }

    @Test
    fun mainlandChinaGcj02BoundaryExcludesHkMacauTaiwanKoreaJapan() {
        // Mainland China cities MUST be true
        assertTrue("Beijing", MapNavigationUriBuilder.isLikelyMainlandChina(39.9042, 116.4074))
        assertTrue("Shanghai", MapNavigationUriBuilder.isLikelyMainlandChina(31.2304, 121.4737))
        assertTrue("Shenzhen Futian", MapNavigationUriBuilder.isLikelyMainlandChina(22.5431, 114.0579))
        assertTrue("Xiamen", MapNavigationUriBuilder.isLikelyMainlandChina(24.4555, 118.0819))
        assertTrue("Harbin", MapNavigationUriBuilder.isLikelyMainlandChina(45.8038, 126.5349))

        // Outside mainland China MUST be false
        assertFalse("Hong Kong Central", MapNavigationUriBuilder.isLikelyMainlandChina(22.2819, 114.1588))
        assertFalse("Hong Kong Kowloon", MapNavigationUriBuilder.isLikelyMainlandChina(22.3193, 114.1694))
        assertFalse("Macau", MapNavigationUriBuilder.isLikelyMainlandChina(22.1987, 113.5439))
        assertFalse("Taipei", MapNavigationUriBuilder.isLikelyMainlandChina(25.0330, 121.5654))
        assertFalse("Seoul", MapNavigationUriBuilder.isLikelyMainlandChina(37.5665, 126.9780))
        assertFalse("Tokyo", MapNavigationUriBuilder.isLikelyMainlandChina(35.6762, 139.6503))
        assertFalse("Fukuoka", MapNavigationUriBuilder.isLikelyMainlandChina(33.5902, 130.4017))
        assertFalse("Okinawa", MapNavigationUriBuilder.isLikelyMainlandChina(26.2124, 127.6809))
    }

    @Test
    fun geoUriEncodesSpacesAndParenthesesSafely() {
        val place = PlaceCardItem(
            name = "Blue Bottle (Shinjuku)",
            address = "Tokyo",
            latitude = 35.6895,
            longitude = 139.7004,
            isGCJ02 = false,
        )
        val uri = MapNavigationUriBuilder.buildUriString(place, AndroidMapAppKind.GOOGLE)
        assertTrue(uri, uri.contains("Blue%20Bottle%20%28Shinjuku%29"))
        assertFalse(uri, uri.contains("+"))
    }

    @Test
    fun localMessagePersistsWeatherCardAndStripsOnOutgoingRequest() {
        val snapshot = LiveWeatherCardSnapshot(
            locationHeader = "星期四 · 北京",
            cityDisplayName = "北京",
            currentTempC = 22,
            highTempC = 26,
            lowTempC = 14,
            precipProbability = 10,
            conditionText = "晴朗",
            iconKind = WeatherIconKind.SUN,
            hourlySlots = listOf(
                LiveWeatherHourlySlot("2026-12-30T10:00", "10时", 20, 5, 12, WeatherIconKind.SUN),
            ),
            spokenSummary = "北京今天晴朗",
        )
        val msg = LocalMessage(role = "assistant", content = "北京今天晴朗", weatherCard = snapshot)
        val encoded = Json.encodeToString(msg)
        val decoded = Json.decodeFromString<LocalMessage>(encoded)
        assertEquals(snapshot, decoded.weatherCard)
        assertNull(decoded.forOutgoingRequest().weatherCard)
    }

    @Test
    fun expressiveTtsHostValidationRejectsSpoofedFishHostAndSsrfMetadata() {
        assertTrue(ExpressiveTtsClient.isFishCloudHost("https://api.fish.audio/v1"))
        assertTrue(ExpressiveTtsClient.isFishCloudHost("https://fish.audio/v1"))
        assertFalse(ExpressiveTtsClient.isFishCloudHost("https://evilfish.audio/v1"))
        assertFalse(ExpressiveTtsClient.isFishCloudHost("https://example.com/fish.audio"))

        val ssrfErr = runCatching {
            ExpressiveTtsClient.validateEndpoint("http://169.254.169.254/latest/meta-data/", allowSelfHostedHttp = true)
        }.exceptionOrNull()
        assertNotNull("SSRF metadata endpoint must be rejected", ssrfErr)

        val plainHttpCloudErr = runCatching {
            ExpressiveTtsClient.validateEndpoint("http://api.fish.audio/v1/tts", allowSelfHostedHttp = false)
        }.exceptionOrNull()
        assertNotNull("Plain HTTP cloud TTS endpoint must be rejected", plainHttpCloudErr)

        // Self-hosted LAN HTTP is allowed
        val lan = ExpressiveTtsClient.validateEndpoint("http://192.168.1.50:8080/v1/audio/speech", allowSelfHostedHttp = true)
        assertEquals("http://192.168.1.50:8080/v1/audio/speech", lan)
    }
}
