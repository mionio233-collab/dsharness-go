package io.github.hakunm.deepseekharness.local

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** One process-wide context. The lease includes callbacks, snapshots and cancellation writer join. */
internal object ResidentInferenceSession {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idle: Job? = null
    private var current: Lease? = null
    private var preferences: android.content.SharedPreferences? = null
    private var appContext: android.content.Context? = null
    private var unsafeStartup = false
    private const val IDLE_MS = 600_000L

    @Synchronized fun initialize(context: Context) {
        if (preferences != null) return
        appContext = context.applicationContext
        preferences = context.applicationContext.getSharedPreferences("local_inference", Context.MODE_PRIVATE)
        unsafeStartup = preferences!!.getBoolean("gpu_starting", false)
        context.applicationContext.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() { release() }
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) release()
            }
        })
    }

    data class Lease(val key: String, val cancellation: Long, var ptr: Long = 0,
                     var owner: Any? = null, var projector: String? = null, var loadMs: Long = 0)

    private fun dispose() {
        current?.let {
            if (it.ptr != 0L) LlamaCppBridge.freeModel(it.ptr)
            LlamaCppBridge.freeCancellation(it.cancellation)
        }
        current = null
    }

    fun release() { scope.launch { mutex.withLock { dispose() } } }

    /** Blocking release used before native image generation; avoids racing SD allocation with a 5GB model free. */
    fun releaseNow() {
        kotlinx.coroutines.runBlocking { mutex.withLock { dispose() } }
    }

    /** Large-memory phones keep the chat model resident while generating an image. */
    fun releaseForImage() {
        val ctx = appContext ?: return release()
        val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            ?: return release()
        val info = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        if (info.totalMem < 10L * 1024 * 1024 * 1024) release()
    }

    suspend fun <T> use(model: LocalModel, owner: Any, block: suspend (Lease) -> T): T = mutex.withLock {
        idle?.cancel()
        val file = File(model.path)
        val cpu = model.cpuOnly || unsafeStartup
        val key = "${file.canonicalPath}:${file.length()}:${file.lastModified()}:${model.contextSize}:${model.nThreads}:$cpu"
        if (SessionReusePolicy.replaceResident(current?.key, key)) dispose()
        val lease = current ?: Lease(key, LlamaCppBridge.createCancellation()).also {
            check(it.cancellation != 0L) { "Cannot allocate cancellation handle" }
            current = it
        }
        // Reset before starting the writer; resetting after launch could erase a cancellation.
        if (lease.ptr != 0L) LlamaCppBridge.beginRequest(lease.ptr, SessionReusePolicy.clearPrefix(lease.owner, owner))
        lease.owner = owner
        lease.loadMs = 0
        try {
            coroutineScope {
                val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { LlamaCppBridge.cancelInference(lease.cancellation) }
                }
                try {
                    ensureActive()
                    if (lease.ptr == 0L) {
                        val start = System.nanoTime()
                        // Synchronous commit survives a driver crash during native startup.
                        if (!cpu) preferences?.edit()?.putBoolean("gpu_starting", true)?.commit()
                        lease.ptr = LlamaCppBridge.loadModel(model.path, model.contextSize, model.nThreads, lease.cancellation, cpu)
                        check(lease.ptr != 0L) { "Native model load returned no context" }
                        preferences?.edit()?.putBoolean("gpu_starting", false)?.commit()
                        lease.loadMs = (System.nanoTime() - start) / 1_000_000
                    }
                    ensureActive()
                    val result = block(lease)
                    ensureActive() // An aborted native prefill can return normally; never retain its partial KV.
                    result
                } finally {
                    withContext(NonCancellable) { watcher.cancelAndJoin() }
                }
            }
        } catch (e: Throwable) {
            // Failed/aborted decode may leave partial ubatches in KV memory. Never reuse it.
            dispose()
            preferences?.edit()?.putBoolean("gpu_starting", false)?.commit()
            throw e
        } finally {
            idle = scope.launch { delay(IDLE_MS); mutex.withLock { dispose() } }
        }
    }
}
