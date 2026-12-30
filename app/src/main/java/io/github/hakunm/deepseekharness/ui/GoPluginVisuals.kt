package io.github.hakunm.deepseekharness.ui

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.plugins.*
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Provided by scrollable containers (like Plugin Hub) to pause animated sprites during active flings. */
internal val LocalPauseSpriteAnimations = compositionLocalOf { false }

/**
 * Bounded 24 MiB decoded-bitmap cache with in-flight coalescing, content-tag SHA-256 keys,
 * `inSampleSize` downsampling, `ComponentCallbacks2` memory pressure eviction, and per-plugin invalidation.
 */
internal object PluginBitmapCache {
    private const val MAX_CACHE_BYTES = 24 * 1024 * 1024

    private val lru = object : LruCache<String, ImageBitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1024)
    }
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<ImageBitmap?>>()
    private val keysByPlugin = ConcurrentHashMap<String, MutableSet<String>>()
    private val callbacksRegistered = AtomicBoolean(false)

    private fun ensureMemoryCallbacks(context: Context) {
        if (!callbacksRegistered.compareAndSet(false, true)) return
        val app = context.applicationContext ?: return
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Suppress("DEPRECATION")
            override fun onLowMemory() {
                lru.evictAll()
                keysByPlugin.clear()
            }
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                when {
                    level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                        lru.evictAll()
                        keysByPlugin.clear()
                    }
                    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                        lru.trimToSize(MAX_CACHE_BYTES / 2)
                    }
                }
            }
        })
    }

    private fun contentTag(encoded: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val prefix = if (encoded.length > 65536) encoded.substring(0, 65536) else encoded
        digest.update(prefix.toByteArray(Charsets.UTF_8))
        digest.update(encoded.length.toString().toByteArray(Charsets.UTF_8))
        return digest.digest().take(12).joinToString("") { "%02x".format(it) }
    }

    fun invalidatePluginAssets(pluginId: String) {
        val keys = keysByPlugin.remove(pluginId) ?: return
        synchronized(keys) {
            keys.forEach { lru.remove(it) }
        }
    }

    suspend fun decode(
        context: Context,
        encoded: String,
        maxPixelEdge: Int = 960,
        pluginId: String? = null,
    ): ImageBitmap? {
        ensureMemoryCallbacks(context)
        val cacheKey = withContext(Dispatchers.Default) {
            "${contentTag(encoded)}@$maxPixelEdge"
        }
        lru.get(cacheKey)?.let { hit ->
            if (pluginId != null) {
                keysByPlugin.computeIfAbsent(pluginId) { java.util.Collections.synchronizedSet(mutableSetOf()) }.add(cacheKey)
            }
            return hit
        }
        val created = CompletableDeferred<ImageBitmap?>()
        val existing = inFlight.putIfAbsent(cacheKey, created)
        if (existing != null) {
            return existing.await()
        }
        return try {
            val decoded = withContext(Dispatchers.Default) {
                runCatching {
                    val bytes = GoPluginStore.imageBytes(encoded)
                    val opts = BitmapFactory.Options()
                    if (maxPixelEdge > 0) {
                        opts.inJustDecodeBounds = true
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                        val longest = maxOf(opts.outWidth, opts.outHeight)
                        var sample = 1
                        while (longest / (sample * 2) >= maxPixelEdge) {
                            sample *= 2
                        }
                        opts.inJustDecodeBounds = false
                        opts.inSampleSize = sample
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                }.getOrNull()
            }
            if (decoded != null) {
                lru.put(cacheKey, decoded)
                if (pluginId != null) {
                    keysByPlugin.computeIfAbsent(pluginId) { java.util.Collections.synchronizedSet(mutableSetOf()) }.add(cacheKey)
                }
            }
            created.complete(decoded)
            decoded
        } catch (t: Throwable) {
            created.complete(null)
            throw t
        } finally {
            inFlight.remove(cacheKey, created)
        }
    }
}

internal fun pluginColor(value: String): Color = Color(android.graphics.Color.parseColor(value))

@Composable
internal fun rememberPluginImage(
    encoded: String?,
    maxPixelEdge: Int = 960,
    pluginId: String? = null,
): ImageBitmap? {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, encoded, maxPixelEdge, pluginId) {
        value = if (encoded != null) {
            PluginBitmapCache.decode(context, encoded, maxPixelEdge = maxPixelEdge, pluginId = pluginId)
        } else null
    }
    return image
}

@Composable
internal fun GoChatBackground(
    modifier: Modifier = Modifier,
    mood: io.github.hakunm.deepseekharness.ui.glass.DshBackdropMood = io.github.hakunm.deepseekharness.ui.glass.DshBackdropMood.CHAT,
    showBottomAura: Boolean = true,
    taskWaveTrigger: Int = 0,
) {
    val env = DswTheme.glass
    val context = LocalContext.current
    val store = remember { GoPluginStore.get(context) }
    val state by store.state.collectAsState()
    val plugin = if (env.slimMode) null else state.active().firstOrNull { it.background != null }
    Box(modifier) {
        io.github.hakunm.deepseekharness.ui.glass.LiquidGlassAmbientBackdrop(
            modifier = Modifier.matchParentSize(),
            mood = mood,
            showBottomAura = showBottomAura,
            taskWaveTrigger = taskWaveTrigger,
        )
        if (plugin?.background != null) {
            PluginBackground(plugin.background, Modifier.matchParentSize(), plugin.id)
        }
    }
}

@Composable
internal fun PluginBackground(background: GoBackground?, modifier: Modifier = Modifier, pluginId: String? = null) {
    val dark = !DswTheme.colors.isLight
    val pauseAnimations = LocalPauseSpriteAnimations.current
    val color = background?.let { pluginColor(if (dark) it.darkColor else it.lightColor) } ?: DswTheme.colors.bgBase
    val bitmap = rememberPluginImage(
        encoded = if (dark) background?.imageBase64Dark ?: background?.imageBase64 else background?.imageBase64,
        maxPixelEdge = 1440,
        pluginId = pluginId,
    )
    val context = LocalContext.current
    val companion = remember { GoCompanion.get(context) }
    val companionState by companion.state.collectAsState()
    val settings = pluginId?.let { companionState.themes[it] }
    val mediaStore = remember { GoThemeMediaStore(context) }
    val media = remember(settings?.media) { mediaStore.resolve(settings?.media) }
    val opacity = settings?.opacity ?: background?.opacity ?: 0.15f
    val motion = if (DswTheme.glass.reduceMotion || DswTheme.glass.slimMode || pauseAnimations) null
        else settings?.motion?.let { if (it == "none") null else it } ?: background?.motion
    val panTimeState = if (motion != null) {
        val panTransition = rememberInfiniteTransition(label = "theme-background-pan")
        panTransition.animateFloat(
            0f,
            1f,
            infiniteRepeatable(tween(if (motion == "rain") 9000 else 14000, easing = LinearEasing)),
            label = "theme-background-pan-time",
        )
    } else null
    val panDistance = with(LocalDensity.current) { 10.dp.toPx() }
    val backgroundModifier = if (motion != null) {
        Modifier.fillMaxSize().graphicsLayer {
            val panTime = panTimeState?.value ?: 0.5f
            val wave = kotlin.math.sin(panTime * 6.2831855f)
            when (motion) {
                "rain" -> { scaleX = 1.025f; scaleY = 1.025f; translationY = (panTime - .5f) * panDistance * .8f }
                "bubbles" -> { scaleX = 1.035f; scaleY = 1.035f; translationY = wave * panDistance }
                "drift" -> { scaleX = 1.045f; scaleY = 1.045f; translationX = wave * panDistance; translationY = wave * panDistance * .45f }
            }
        }
    } else Modifier.fillMaxSize()
    Box(modifier.background(color)) {
        if (media != null) GoThemeMediaView(media, backgroundModifier, mediaStore, opacity)
        else if (bitmap != null) Image(bitmap, contentDescription = null, modifier = backgroundModifier, contentScale = ContentScale.Crop, alpha = opacity)
        GoMotionOverlay(motion, Modifier.matchParentSize())
    }
}

@Composable
internal fun GoPetOverlay(working: Boolean, waitingApproval: Boolean = false, modifier: Modifier = Modifier) {
    if (DswTheme.glass.slimMode) return
    val context = LocalContext.current
    val store = remember { GoPluginStore.get(context) }
    val state by store.state.collectAsState()
    val plugin = state.active().firstOrNull { it.pet != null } ?: return
    val companion = remember { GoCompanion.get(context) }
    val companionState by companion.state.collectAsState()
    val care = companionState.pets[plugin.id] ?: GoCare()
    val scope = rememberCoroutineScope()
    var panel by remember(plugin.id) { mutableStateOf(false) }
    var reaction by remember(plugin.id) { mutableStateOf("") }
    var wasWorking by remember(plugin.id) { mutableStateOf(false) }
    var celebrating by remember(plugin.id) { mutableStateOf(false) }
    var sleeping by remember(plugin.id) { mutableStateOf(false) }
    var dragging by remember(plugin.id) { mutableStateOf(false) }

    LaunchedEffect(working) {
        if (working) {
            wasWorking = true
            celebrating = false
            sleeping = false
        } else if (wasWorking) {
            wasWorking = false
            celebrating = true
            delay(4200L)
            celebrating = false
        }
    }
    LaunchedEffect(working, waitingApproval, celebrating, reaction, dragging) {
        if (working || waitingApproval || celebrating || reaction.isNotBlank() || dragging) {
            sleeping = false
        } else {
            delay(90_000L)
            sleeping = true
        }
    }
    val visualState = when {
        dragging -> io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState.DRAGGING
        waitingApproval -> io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState.WAITING
        working -> io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState.TYPING
        celebrating -> io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState.DONE
        sleeping -> io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState.SLEEPING
        else -> io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState.IDLE
    }
    LaunchedEffect(visualState) {
        io.github.hakunm.deepseekharness.ui.pet.DesktopPetOverlayService.pushState(context, visualState)
    }
    if (panel) GoCompanionPanel(plugin) { panel = false }
    fun pet() { scope.launch { reaction = runCatching { companion.interact(plugin.id, false); "摸摸头，亲密度 +1" }.getOrElse { it.message.orEmpty() } } }
    LaunchedEffect(reaction) { if (reaction.isNotBlank()) { delay(4000); reaction = "" } }
    if (care.hidden) {
        Box(modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomEnd) {
            TextButton(onClick = { scope.launch { runCatching { companion.care(plugin.id) { it.copy(hidden = false) } } } }) { Text("召唤${care.name.ifBlank { plugin.name }}") }
        }
        return
    }
    val foreground by io.github.hakunm.deepseekharness.agent.PhoneAgentStatus.foreground.collectAsState()
    if (!foreground) return
    key(plugin.id, plugin.version) {
        BoxWithConstraints(modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            val pet = plugin.pet!!.copy(sizeDp = care.size)
            val density = LocalDensity.current
            val width = if (pet.showDeepSeekBalance) 180.dp else pet.sizeDp.dp
            val height = pet.sizeDp.dp + 96.dp + if (pet.showDeepSeekBalance) 64.dp else 0.dp
            val limitX = with(density) { (maxWidth - width).coerceAtLeast(0.dp).toPx() }
            val limitY = with(density) { (maxHeight - height).coerceAtLeast(0.dp).toPx() }
            val prefs = remember { context.getSharedPreferences("go-pet-positions", android.content.Context.MODE_PRIVATE) }
            var offset by remember { mutableStateOf(Offset(limitX * prefs.getFloat("${plugin.id}.x", 1f), limitY * prefs.getFloat("${plugin.id}.y", 0.65f))) }
            LaunchedEffect(limitX, limitY) { offset = Offset(offset.x.coerceIn(0f, limitX), offset.y.coerceIn(0f, limitY)) }
            Column(Modifier.width(width).offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                .pointerInput(limitX, limitY) {
                    detectDragGestures(
                        onDragStart = { dragging = true },
                        onDragCancel = { dragging = false },
                        onDragEnd = {
                            dragging = false
                            if (pet.showDeepSeekBalance || pet.packAsset != null) {
                                offset = offset.copy(x = if (offset.x < limitX / 2) 0f else limitX)
                            }
                            prefs.edit().putFloat("${plugin.id}.x", if (limitX > 0) offset.x / limitX else 1f)
                                .putFloat("${plugin.id}.y", if (limitY > 0) offset.y / limitY else 0f).apply()
                        },
                    ) { change, drag ->
                        change.consume()
                        offset = Offset((offset.x + drag.x).coerceIn(0f, limitX), (offset.y + drag.y).coerceIn(0f, limitY))
                    }
                }, horizontalAlignment = Alignment.CenterHorizontally) {
                var refresh by remember { mutableIntStateOf(0) }
                if (pet.showDeepSeekBalance) WhaleBalanceBubble(refresh) { refresh++ }
                if (reaction.isNotBlank()) Text(reaction, fontSize = 11.sp, maxLines = 2)
                else Text(
                    when {
                        waitingApproval -> "等你确认…"
                        working -> "正在敲代码…"
                        celebrating -> "干完啦！"
                        sleeping -> "zzZ 睡觉中…"
                        else -> "${care.rank()} · ${care.points}"
                    },
                    fontSize = 11.sp,
                )
                if (care.live2d != null) GoLive2dView(care.live2d, working, Modifier.size(care.size.dp)) { pet(); refresh++ }
                else PetSprite(pet, working, visualState = visualState, mirrored = pet.showDeepSeekBalance && offset.x < limitX / 2, onTap = { pet(); refresh++ })
                TextButton(onClick = { panel = true }, contentPadding = PaddingValues(0.dp)) { Text(care.name.ifBlank { "陪伴 / 账本" }, maxLines = 1, fontSize = 11.sp) }
            }
        }
    }
}

@Composable
internal fun PetSprite(
    pet: GoPet,
    working: Boolean,
    modifier: Modifier = Modifier,
    visualState: io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState? = null,
    mirrored: Boolean = false,
    onTap: () -> Unit = {},
) {
    var taps by remember { mutableIntStateOf(0) }
    var reacting by remember { mutableStateOf(false) }
    LaunchedEffect(taps) { if (taps > 0) { reacting = true; delay(1800); reacting = false } }
    if (!pet.packAsset.isNullOrBlank()) {
        val resolved = when {
            reacting -> io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState.REACTING
            visualState != null -> visualState
            working -> io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState.TYPING
            else -> io.github.hakunm.deepseekharness.ui.pet.DshPetVisualState.IDLE
        }
        io.github.hakunm.deepseekharness.ui.pet.DshPetPackSprite(
            packId = pet.packAsset,
            state = resolved,
            size = pet.sizeDp.dp,
            modifier = modifier,
            onTap = { taps++; onTap() },
        )
        return
    }
    val pauseAnimations = LocalPauseSpriteAnimations.current || DswTheme.glass.reduceMotion
    val frames = when { reacting -> pet.tapped; working -> pet.working; else -> pet.idle }
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(frames, pet.frameMillis, pauseAnimations) {
        if (pauseAnimations) return@LaunchedEffect
        frame = 0
        while (true) { delay(pet.frameMillis.toLong()); frame = (frame + 1) % frames.size }
    }
    val bitmap = rememberPluginImage(pet.imageBase64, maxPixelEdge = if (pet.spriteSheet != null) 0 else 260)
    val sheet = pet.spriteSheet
    val track = sheet?.let { when { reacting -> it.tapped; working -> it.working; else -> it.idle } }
    var spriteFrame by remember { mutableIntStateOf(0) }
    LaunchedEffect(track, pauseAnimations) {
        if (pauseAnimations) return@LaunchedEffect
        spriteFrame = 0
        if (track != null) while (true) { delay(track.durations[spriteFrame % track.durations.size].toLong()); spriteFrame = (spriteFrame + 1) % track.durations.size }
    }
    val squash by animateFloatAsState(if (reacting && sheet == null) 0.9f else 1f, label = "pet-squash")
    Box(modifier.size(pet.sizeDp.dp).clickable(onClickLabel = "与宠物互动") { taps++; onTap() }, contentAlignment = Alignment.Center) {
        if (bitmap != null && sheet != null && track != null) {
            Canvas(Modifier.fillMaxSize()) {
                val cell = IntSize(bitmap.width / sheet.columns, bitmap.height / sheet.rows)
                val scale = minOf(size.width / cell.width, size.height / cell.height)
                val dest = IntSize((cell.width * scale).roundToInt(), (cell.height * scale).roundToInt())
                drawImage(bitmap, srcOffset = IntOffset((spriteFrame % track.durations.size) * cell.width, track.row * cell.height),
                    srcSize = cell, dstOffset = IntOffset(((size.width - dest.width) / 2).roundToInt(), ((size.height - dest.height) / 2).roundToInt()), dstSize = dest)
            }
        } else if (bitmap != null) {
            Image(bitmap, contentDescription = "插件宠物，点击互动，拖动移动", modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = (if (mirrored) -1f else 1f) / squash; scaleY = squash
            }, contentScale = ContentScale.Fit)
            if (working || reacting) Text(frames[frame % frames.size], Modifier.align(Alignment.TopEnd), fontSize = 20.sp)
        } else Text(frames[frame % frames.size], fontSize = (pet.sizeDp * 0.65).sp)
    }
}

@Composable
private fun WhaleBalanceBubble(refresh: Int, onRefresh: () -> Unit) {
    val context = LocalContext.current
    var label by remember { mutableStateOf("正在读取余额…") }
    LaunchedEffect(refresh) {
        // Key never enters a plugin package or Compose state. Stop polling when overlay leaves composition.
        while (true) {
            label = try {
                val providers = withContext(Dispatchers.IO) { io.github.hakunm.deepseekharness.local.LocalProviderStore(context).load() }
                GoWhaleBalance.read(providers) { account, currency, balance ->
                    GoCompanion.get(context).observeBalance(account, currency, balance)
                }.let { balanceLabel ->
                    val book = GoCompanion.get(context).state.value
                    val threshold = book.lowBalanceCny.toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO
                    val current = book.balances.lastOrNull { it.currency == "CNY" }
                    if (threshold > java.math.BigDecimal.ZERO && current != null && current.balance.toBigDecimal() < threshold) "余额偏低！$balanceLabel" else balanceLabel
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { "余额暂不可用，点击重试" }
            delay(60000)
        }
    }
    Text("DeepSeek 余额\n$label", modifier = Modifier.heightIn(max = 64.dp).background(DswTheme.colors.bgBase)
        .clickable(onClickLabel = "刷新余额", onClick = onRefresh).padding(6.dp), fontSize = 12.sp, maxLines = 3)
}
