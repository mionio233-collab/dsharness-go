package io.github.hakunm.deepseekharness.voice

import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hakunm.deepseekharness.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Hardware on-device verification test for SenseVoice INT8 via sherpa-onnx JNI.
 * Requires the SenseVoice pack to be installed on the test device and optional
 * 16kHz PCM16 mono WAV fixtures in externalCacheDir (`sv_zh.wav`, `sv_en.wav`).
 */
@RunWith(AndroidJUnit4::class)
class SenseVoiceDeviceTest {

    private fun readWavPcm16MonoAsFloat(file: File): FloatArray {
        val bytes = file.readBytes()
        require(bytes.size > 44) { "Invalid WAV size: ${bytes.size}" }
        // Locate "data" chunk (supports standard 44-byte or extended headers like macOS `say` FLLR chunks)
        var offset = 12
        var dataOffset = -1
        var dataSize = 0
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        while (offset + 8 <= bytes.size) {
            val tag = String(bytes, offset, 4, Charsets.US_ASCII)
            val size = bb.getInt(offset + 4)
            if (tag == "data") {
                dataOffset = offset + 8
                dataSize = size.coerceAtMost(bytes.size - dataOffset)
                break
            }
            val step = 8 + size + (size and 1)
            if (step <= 8) break
            offset += step
        }
        require(dataOffset > 0 && dataSize > 0) { "WAV data chunk not found in ${file.name}" }
        val sampleCount = dataSize / 2
        val out = FloatArray(sampleCount)
        var p = dataOffset
        for (i in 0 until sampleCount) {
            val s = bb.getShort(p)
            out[i] = s / 32768f
            p += 2
        }
        return out
    }

    @Test
    fun senseVoiceOnDeviceInference_transcribesRealChineseAndEnglishSpeech() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(
            "SenseVoice model pack must be installed before running hardware ASR test",
            SenseVoiceModelManager.isInstalled(ctx),
        )

        val cacheDir = ctx.externalCacheDir ?: ctx.cacheDir
        val zhFile = File(cacheDir, "sv_zh.wav")
        val enFile = File(cacheDir, "sv_en.wav")
        assertTrue("Missing zh test WAV at ${zhFile.absolutePath}", zhFile.isFile)

        val zhPcm = readWavPcm16MonoAsFloat(zhFile)
        val t0 = System.nanoTime()
        val zhResult = OnDeviceSenseVoiceRecognizer.transcribe(ctx, zhPcm)
        val zhWarmMs = (System.nanoTime() - t0) / 1_000_000L
        Log.i(
            "SenseVoiceDeviceTest",
            "ZH cold+decode=${zhWarmMs}ms text='${zhResult?.text}' lang='${zhResult?.rawLangTag}'",
        )
        assertTrue(
            "Expected non-empty Chinese recognition containing 你好 or 天气, got: $zhResult",
            zhResult != null && (zhResult.text.contains("你好") || zhResult.text.contains("天气")),
        )

        // Second warm call measures pure steady-state ONNX inference speed
        val t1 = System.nanoTime()
        val zhWarmResult = OnDeviceSenseVoiceRecognizer.transcribe(ctx, zhPcm)
        val zhSteadyMs = (System.nanoTime() - t1) / 1_000_000L
        Log.i(
            "SenseVoiceDeviceTest",
            "ZH steady-state=${zhSteadyMs}ms text='${zhWarmResult?.text}'",
        )
        assertTrue("Expected steady-state text non-empty", !zhWarmResult?.text.isNullOrBlank())

        if (enFile.isFile) {
            val enPcm = readWavPcm16MonoAsFloat(enFile)
            val t2 = System.nanoTime()
            val enResult = OnDeviceSenseVoiceRecognizer.transcribe(ctx, enPcm)
            val enMs = (System.nanoTime() - t2) / 1_000_000L
            Log.i(
                "SenseVoiceDeviceTest",
                "EN steady-state=${enMs}ms text='${enResult?.text}' lang='${enResult?.rawLangTag}'",
            )
            assertTrue(
                "Expected English recognition containing hello or weather, got: $enResult",
                enResult != null && (
                    enResult.text.contains("hello", ignoreCase = true) ||
                        enResult.text.contains("weather", ignoreCase = true)
                    ),
            )
        }
    }

    /**
     * Ultimate hardware closed-loop test on real ARM64 Android:
     * 1. Synthesizes studio Chinese ("星澜", sid=3) and English ("Nova", sid=0) via On-Device Kokoro INT8.
     * 2. Verifies non-empty 24kHz PCM audio & real synthesis latency.
     * 3. Resamples Kokoro's 24kHz PCM -> 16kHz and feeds it straight into On-Device SenseVoice ASR,
     *    proving the synthesized speech is crystal-clear and human-intelligible offline with ZERO API key!
     */
    @Test
    fun kokoroOnDeviceTts_synthesizesChineseAndEnglishAndRoundTripsWithSenseVoice() {
        // Keep foreground Activity alive so OEM background cgroup freezers (e.g. vivo OriginOS) never freeze the test process
        ActivityScenario.launch(MainActivity::class.java).use {
            runBlocking {
                val ctx = InstrumentationRegistry.getInstrumentation().targetContext
                assertTrue(
                    "Kokoro model pack must be installed before running Kokoro hardware TTS test",
                    OnDeviceTtsPackManager.isInstalled(ctx, OnDeviceTtsPackId.KOKORO_ZH_EN),
                )
                assertTrue(
                    "SenseVoice model pack must be installed for closed-loop ASR round-trip test",
                    SenseVoiceModelManager.isInstalled(ctx),
                )

                val xinglan = VoiceProfile.builtInPresets.first { it.id == "preset-xinglan" }
                val nova = VoiceProfile.builtInPresets.first { it.id == "preset-nova" }

                val zhSynth = OnDeviceNeuralTtsEngine.synthesize(
                    context = ctx,
                    engine = TtsEngineKind.ON_DEVICE_KOKORO,
                    text = "你好呀，今天北京天气真不错，非常适合出门散步。",
                    voice = xinglan,
                    speed = 1.0f,
                ).getOrThrow()
                val zhDurMs = zhSynth.samples.size * 1000L / zhSynth.sampleRate
                Log.i("SenseVoiceDeviceTest", "Kokoro ZH audio=${zhDurMs}ms synth=${zhSynth.elapsedMs}ms sr=${zhSynth.sampleRate}")
                assertTrue("Expected Kokoro ZH duration >= 1200ms, got ${zhDurMs}ms", zhDurMs >= 1200L)

                // Feed Kokoro's synthesized Chinese directly into SenseVoice ASR!
                val zhFloat24k = FloatArray(zhSynth.samples.size) { zhSynth.samples[it] / 32768f }
                val zhFloat16k = AudioReferenceDecoder.resampleLinear(zhFloat24k, zhSynth.sampleRate, 16_000)
                val zhHeard = OnDeviceSenseVoiceRecognizer.transcribe(ctx, zhFloat16k)
                Log.i("SenseVoiceDeviceTest", "Kokoro->SenseVoice ZH round-trip='${zhHeard?.text}' lang='${zhHeard?.rawLangTag}'")
                assertTrue(
                    "Expected SenseVoice to recognize Kokoro ZH speech (天气 / 北京 / 散步), got: $zhHeard",
                    zhHeard != null && (zhHeard.text.contains("天气") || zhHeard.text.contains("北京") || zhHeard.text.contains("散步")),
                )

                val enSynth = OnDeviceNeuralTtsEngine.synthesize(
                    context = ctx,
                    engine = TtsEngineKind.ON_DEVICE_KOKORO,
                    text = "Hello! I am Nova, ready for a natural voice conversation.",
                    voice = nova,
                    speed = 1.0f,
                ).getOrThrow()
                val enDurMs = enSynth.samples.size * 1000L / enSynth.sampleRate
                Log.i("SenseVoiceDeviceTest", "Kokoro EN audio=${enDurMs}ms synth=${enSynth.elapsedMs}ms sr=${enSynth.sampleRate}")
                assertTrue("Expected Kokoro EN duration >= 1200ms, got ${enDurMs}ms", enDurMs >= 1200L)

                val enFloat24k = FloatArray(enSynth.samples.size) { enSynth.samples[it] / 32768f }
                val enFloat16k = AudioReferenceDecoder.resampleLinear(enFloat24k, enSynth.sampleRate, 16_000)
                val enHeard = OnDeviceSenseVoiceRecognizer.transcribe(ctx, enFloat16k)
                Log.i("SenseVoiceDeviceTest", "Kokoro->SenseVoice EN round-trip='${enHeard?.text}' lang='${enHeard?.rawLangTag}'")
                assertTrue(
                    "Expected SenseVoice to recognize Kokoro EN speech (hello / voice / conversation), got: $enHeard",
                    enHeard != null && (
                        enHeard.text.contains("hello", ignoreCase = true) ||
                            enHeard.text.contains("voice", ignoreCase = true) ||
                            enHeard.text.contains("conversation", ignoreCase = true)
                        ),
                )
            }
        }
    }
}
