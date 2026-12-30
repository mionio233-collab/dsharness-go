package io.github.hakunm.deepseekharness.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SenseVoiceAsrTest {

    @Test
    fun normalizeForAsr_rejectsTooShortOrPureSilence() {
        assertTrue(OnDeviceSenseVoiceRecognizer.normalizeForAsr(FloatArray(160)).isEmpty())
        assertTrue(OnDeviceSenseVoiceRecognizer.normalizeForAsr(FloatArray(16_000) { 0f }).isEmpty())
        // Constant DC offset only -> zero AC energy -> empty
        assertTrue(OnDeviceSenseVoiceRecognizer.normalizeForAsr(FloatArray(16_000) { 0.25f }).isEmpty())
    }

    @Test
    fun normalizeForAsr_boostsQuietSpeechAndSoftClips() {
        // 0.6s quiet 440Hz sine wave at amplitude 0.02 + DC bias 0.05
        val quiet = FloatArray(9_600) { i ->
            0.05f + 0.02f * sin(2.0 * PI * 440.0 * i / 16_000.0).toFloat()
        }
        val normalized = OnDeviceSenseVoiceRecognizer.normalizeForAsr(quiet)
        assertEquals(quiet.size, normalized.size)
        val peak = normalized.maxOf { abs(it) }
        assertTrue("Expected boosted peak > 0.08, got $peak", peak > 0.08f)
        assertTrue("Expected peak <= 1.0, got $peak", peak <= 1.0f)
        val mean = normalized.average()
        assertTrue("Expected DC mean near 0, got $mean", abs(mean) < 0.01)
    }

    @Test
    fun stripMetadataTagsAndParseResult_handlesMultilingualTagsAndBgmArtifacts() {
        assertEquals(
            "你好，今天天气真不错。",
            OnDeviceSenseVoiceRecognizer.stripMetadataTags(
                "<|zh|><|NEUTRAL|><|Speech|><|withitn|>你好，今天天气真不错。",
            ),
        )
        assertEquals(
            "Hello world!",
            OnDeviceSenseVoiceRecognizer.stripMetadataTags(
                "<|en|><|HAPPY|><|Speech|><|withitn|>  Hello   world! ",
            ),
        )

        val valid = OnDeviceSenseVoiceRecognizer.parseResult(
            rawText = "<|zh|><|NEUTRAL|><|Speech|><|withitn|>帮我查一下今天的天气",
            rawLang = "<|zh|>",
            rawEvent = "<|Speech|>",
            elapsedMs = 75L,
        )
        assertNotNull(valid)
        assertEquals("帮我查一下今天的天气", valid!!.text)
        assertEquals("<|zh|>", valid.rawLangTag)
        assertEquals(75L, valid.elapsedMs)

        // Short BGM/NOSPEECH hallucination should be discarded
        assertNull(
            OnDeviceSenseVoiceRecognizer.parseResult(
                rawText = "<|zh|><|BGM|>嗯",
                rawLang = "<|zh|>",
                rawEvent = "<|BGM|>",
                elapsedMs = 40L,
            ),
        )
        // Pure punctuation / empty should be discarded
        assertNull(
            OnDeviceSenseVoiceRecognizer.parseResult(
                rawText = "<|zh|><|NEUTRAL|><|Speech|>。。。",
                rawLang = "<|zh|>",
                rawEvent = "<|Speech|>",
                elapsedMs = 40L,
            ),
        )
    }

    @Test
    fun adaptiveVad_emitsSingleUtteranceWithPreRollAfterTrailingSilence() {
        val frameSize = 640 // 40ms @ 16kHz
        val vad = AdaptivePcmUtteranceVad(sampleRate = 16_000, frameSamples = frameSize)
        val quietFrame = FloatArray(frameSize) { i -> 0.002f * sin(i * 0.1).toFloat() }
        val speechFrame = FloatArray(frameSize) { i -> 0.18f * sin(2.0 * PI * 300.0 * i / 16_000.0).toFloat() }

        // 1. 400ms ambient noise -> no emission
        repeat(10) {
            val (energy, out) = vad.processFrame(quietFrame)
            assertTrue(energy < 0.15f)
            assertNull(out)
        }

        // 2. 600ms speech (15 frames) -> enters speaking state, no premature emission
        var emitted: FloatArray? = null
        repeat(15) {
            val (energy, out) = vad.processFrame(speechFrame)
            assertTrue(energy > 0.5f)
            assertNull(out)
        }
        assertTrue(vad.isSpeaking)

        // 3. 1000ms trailing silence (25 frames) -> should trigger endpoint at frame 20 (~840ms)
        var emittedAtFrame = -1
        for (f in 0 until 25) {
            val (_, out) = vad.processFrame(quietFrame)
            if (out != null) {
                emitted = out
                emittedAtFrame = f
                break
            }
        }
        val audio = requireNotNull(emitted) { "Expected VAD to emit utterance after trailing silence" }
        assertTrue("Expected emit around frame 20, got $emittedAtFrame", emittedAtFrame in 19..22)
        // Includes pre-roll (320ms) + speech (600ms) + 200ms tail >= 1.0s (16_000 samples)
        assertTrue(
            "Expected pre-roll + speech + tail >= 16000 samples, got ${audio.size}",
            audio.size >= 16_000,
        )
    }

    @Test
    fun adaptiveVad_ignoresSub240msShortClicks() {
        val frameSize = 640
        val vad = AdaptivePcmUtteranceVad(sampleRate = 16_000, frameSamples = frameSize)
        val quietFrame = FloatArray(frameSize) { 0.001f }
        val clickFrame = FloatArray(frameSize) { 0.25f }

        repeat(8) { assertNull(vad.processFrame(quietFrame).second) }
        // 3 frames (120ms) click — triggers onset, but voicedFrames=3 < 6 (240ms)
        repeat(3) { assertNull(vad.processFrame(clickFrame).second) }
        // Trailing silence should discard the short transient click without emitting
        repeat(30) {
            assertNull(vad.processFrame(quietFrame).second)
        }
    }

    @Test
    fun duckRatioVerifier_rejectsLoudspeakerEchoAndConfirmsHumanBargeIn() {
        // Loudspeaker echo collapses from 0.24 down to 0.04 after -16.5 dB soft duck -> REJECTED!
        assertTrue(
            !LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(
                preDuckRms = 0.24f,
                postDuckMedianRms = 0.04f,
                noiseFloor = 0.02f,
                sensitive = false,
            ),
        )
        // Residual loudspeaker echo (ratio 0.44 < 0.56) -> REJECTED!
        assertTrue(
            !LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(
                preDuckRms = 0.22f,
                postDuckMedianRms = 0.095f,
                noiseFloor = 0.02f,
                sensitive = false,
            ),
        )
        // Real human voice unaffected by speaker duck (0.22 -> 0.19, ratio 0.86) -> CONFIRMED!
        assertTrue(
            LiveVoiceDuckRatioVerifier.shouldConfirmHumanBargeIn(
                preDuckRms = 0.22f,
                postDuckMedianRms = 0.19f,
                noiseFloor = 0.02f,
                sensitive = false,
            ),
        )
    }

    @Test
    fun bargeInContentFilter_blocksAiOwnVoiceAndAllowsRealUserInterrupt() {
        val aiSpeaking = "今天北京天气晴朗，气温二十二度，微风拂面，非常适合出门散步。"
        // AI's own loudspeaker voice decoded by SenseVoice -> REJECTED!
        assertEquals("", LiveVoiceBargeInFilter.stripLeadingEcho("今天北京天气晴朗", aiSpeaking))
        assertTrue(!LiveVoiceBargeInFilter.shouldTriggerBargeIn("气温二十二度微风拂面", aiSpeaking))
        // Genuine human interruption -> CONFIRMED!
        assertTrue(LiveVoiceBargeInFilter.shouldTriggerBargeIn("等一下，我想问上海的天气", aiSpeaking))
        assertTrue(LiveVoiceBargeInFilter.shouldTriggerBargeIn("停一下", aiSpeaking))
    }

    @Test
    fun onDeviceTtsCatalog_andPresetKokoroSpeakers_matchIosParity() {
        assertEquals(16, OnDeviceTtsPackCatalog.kokoroZhEn.files.size)
        assertEquals(13, OnDeviceTtsPackCatalog.zipVoiceZhEn.files.size)
        assertTrue(OnDeviceTtsPackCatalog.zipVoiceZhEn.files.any { it.bundledAssetPath == "voice/zipvoice-lexicon.txt" })

        val byId = VoiceProfile.builtInPresets.associateBy { it.id }
        assertEquals(3, byId["preset-xinglan"]?.kokoroSpeakerId)
        assertEquals(58, byId["preset-chengyu"]?.kokoroSpeakerId)
        assertEquals(4, byId["preset-xiaoyue"]?.kokoroSpeakerId)
        assertEquals(59, byId["preset-chenzhou"]?.kokoroSpeakerId)
        assertEquals(5, byId["preset-qingqian"]?.kokoroSpeakerId)
        assertEquals(0, byId["preset-nova"]?.kokoroSpeakerId)

        // Resampler sanity check: 48kHz -> 24kHz halves length cleanly
        val sine48k = FloatArray(4_800) { i -> sin(2.0 * PI * 440.0 * i / 48_000.0).toFloat() }
        val resampled24k = AudioReferenceDecoder.resampleLinear(sine48k, 48_000, 24_000)
        assertEquals(2_400, resampled24k.size)
    }
}
