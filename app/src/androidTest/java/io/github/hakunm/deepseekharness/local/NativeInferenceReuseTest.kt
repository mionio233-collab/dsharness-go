package io.github.hakunm.deepseekharness.local

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in, existing local weights only. Does not download models or contact providers. */
class NativeInferenceReuseTest {
    @Test fun deterministicPrefixReuseAndCancellationLifetime() {
        val args = InstrumentationRegistry.getArguments()
        val path = args.getString("localModelPath") ?: ""
        assumeTrue("Supply readable localModelPath", File(path).isFile)
        assertTrue(LlamaCppBridge.available)
        val cancellation = LlamaCppBridge.createCancellation()
        var ptr = 0L
        try {
            ptr = LlamaCppBridge.loadModel(path, 512, 2, cancellation, args.getString("gpu") != "true")
            assertTrue(ptr != 0L)
            val prompt = "<|im_start|>user\nSay hello.<|im_end|>\n<|im_start|>assistant\n"
            fun run(clear: Boolean): Pair<String, IntArray> {
                LlamaCppBridge.beginRequest(ptr, clear)
                val pieces = StringBuilder()
                val text = LlamaCppBridge.doCompletion(ptr, prompt, 8, 0f) { pieces.append(it); true }
                assertEquals(text, pieces.toString())
                return text to LlamaCppBridge.tokenCounts(ptr)
            }
            val cold = run(true)
            val warm = run(false)
            assertEquals(cold.first, warm.first)
            assertEquals(0, cold.second[2])
            assertEquals(warm.second[0] - 1, warm.second[2])
            val otherSession = run(true)
            assertEquals(0, otherSession.second[2])
            assertEquals(cold.first, otherSession.first)
            LlamaCppBridge.beginRequest(ptr, true)
            LlamaCppBridge.cancelInference(cancellation)
            assertEquals("", LlamaCppBridge.doCompletion(ptr, prompt, 8, 0f) { true })
            assertEquals(-1, LlamaCppBridge.tokenCounts(ptr)[0])
            assertEquals(cold.first, run(true).first)
            Log.i("DshOptimizationTest", "backend=${LlamaCppBridge.backendInfo(ptr)} cold=${cold.second.toList()} warm=${warm.second.toList()} timings=${LlamaCppBridge.timings(ptr).toList()}")
        } finally {
            if (ptr != 0L) LlamaCppBridge.freeModel(ptr)
            LlamaCppBridge.freeCancellation(cancellation)
        }
    }
}
