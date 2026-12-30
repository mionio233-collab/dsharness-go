package io.github.hakunm.deepseekharness.ui.pet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Runtime loader & nearest-neighbor pixel-art renderer for ccch1mneyyy/dsh-go pet packs
 * (`assets/pets/deepy-whale/pack.json` and `assets/pets/whale-girl/pack.json`).
 */
internal data class DshPetBox(val x: Float, val y: Float, val w: Float, val h: Float)
internal data class DshPetFrameSpec(val index: Int, val ms: Int)
internal data class DshPetAnimSpec(
    val name: String,
    val sheet: String,
    val frameW: Int,
    val frameH: Int,
    val cols: Int,
    val box: DshPetBox,
    val loop: Boolean,
    val frames: List<DshPetFrameSpec>,
)

internal data class DshPetPackSpec(
    val id: String,
    val name: String,
    val pixelArt: Boolean,
    val canvasW: Float,
    val canvasH: Float,
    val animations: Map<String, DshPetAnimSpec>,
) {
    fun resolveAnim(state: DshPetVisualState): DshPetAnimSpec? {
        val candidates = when (state) {
            DshPetVisualState.TYPING -> listOf("typing", "building", "thinking", "idle")
            DshPetVisualState.DONE -> listOf("happy", "thumbs-up", "smile-hearts", "idle")
            DshPetVisualState.WAITING -> listOf("notification", "thinking", "idle")
            DshPetVisualState.SLEEPING -> listOf("sleeping", "idle")
            DshPetVisualState.REACTING -> listOf("react-double", "tickle", "happy", "idle")
            DshPetVisualState.DRAGGING -> listOf("react-drag", "drag", "idle")
            DshPetVisualState.IDLE -> listOf("idle", "idle-look")
        }
        return candidates.firstNotNullOfOrNull { animations[it] } ?: animations.values.firstOrNull()
    }
}

enum class DshPetVisualState(val labelZh: String) {
    TYPING("敲代码"),
    DONE("完成"),
    WAITING("等你确认"),
    SLEEPING("睡觉"),
    IDLE("待机"),
    REACTING("互动"),
    DRAGGING("拎起"),
}

internal object DshPetPackCache {
    private val specs = HashMap<String, DshPetPackSpec>()
    private val sheetCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun loadSpec(context: Context, packId: String): DshPetPackSpec? {
        synchronized(specs) {
            specs[packId]?.let { return it }
        }
        val parsed = runCatching {
            val raw = context.assets.open("pets/$packId/pack.json").bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            val canvas = root.getJSONObject("canvas")
            val animsObj = root.getJSONObject("animations")
            val anims = LinkedHashMap<String, DshPetAnimSpec>()
            val keys = animsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = animsObj.getJSONObject(key)
                val b = obj.getJSONObject("box")
                val framesArr = obj.getJSONArray("frames")
                val frames = ArrayList<DshPetFrameSpec>(framesArr.length())
                for (f in 0 until framesArr.length()) {
                    val fo = framesArr.getJSONObject(f)
                    frames += DshPetFrameSpec(
                        index = fo.getInt("i"),
                        ms = fo.optInt("ms", 100).coerceAtLeast(30),
                    )
                }
                anims[key] = DshPetAnimSpec(
                    name = key,
                    sheet = obj.getString("sheet"),
                    frameW = obj.getInt("frameW"),
                    frameH = obj.getInt("frameH"),
                    cols = obj.getInt("cols").coerceAtLeast(1),
                    box = DshPetBox(
                        x = b.getDouble("x").toFloat(),
                        y = b.getDouble("y").toFloat(),
                        w = b.getDouble("w").toFloat(),
                        h = b.getDouble("h").toFloat(),
                    ),
                    loop = obj.optBoolean("loop", true),
                    frames = frames,
                )
            }
            DshPetPackSpec(
                id = root.optString("id", packId),
                name = root.optString("name", packId),
                pixelArt = root.optBoolean("pixelArt", true),
                canvasW = canvas.getDouble("w").toFloat().coerceAtLeast(1f),
                canvasH = canvas.getDouble("h").toFloat().coerceAtLeast(1f),
                animations = anims,
            )
        }.getOrNull() ?: return null
        synchronized(specs) {
            specs[packId] = parsed
        }
        return parsed
    }

    fun loadSheet(context: Context, packId: String, sheetName: String): Bitmap? {
        val key = "$packId/$sheetName"
        sheetCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        val bmp = runCatching {
            val opts = BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.assets.open("pets/$packId/$sheetName").use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }.getOrNull() ?: return null
        sheetCache.put(key, bmp)
        return bmp
    }
}

/**
 * Renders an animated pixel-art pet from `assets/pets/<packId>/pack.json` in exact logical canvas coordinates.
 */
@Composable
internal fun DshPetPackSprite(
    packId: String,
    state: DshPetVisualState,
    size: Dp = 84.dp,
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val pack by produceState<DshPetPackSpec?>(null, packId) {
        value = withContext(Dispatchers.IO) { DshPetPackCache.loadSpec(context, packId) }
    }
    val anim = remember(pack, state) { pack?.resolveAnim(state) }
    val imageBitmap by produceState<ImageBitmap?>(null, packId, anim?.sheet) {
        val sheet = anim?.sheet ?: return@produceState
        value = withContext(Dispatchers.IO) {
            DshPetPackCache.loadSheet(context, packId, sheet)?.asImageBitmap()
        }
    }

    val pauseAnimations = io.github.hakunm.deepseekharness.ui.LocalPauseSpriteAnimations.current || DswTheme.glass.reduceMotion
    var frameCursor by remember(packId, anim?.name) { mutableIntStateOf(0) }
    LaunchedEffect(packId, anim, pauseAnimations) {
        if (pauseAnimations) return@LaunchedEffect
        val spec = anim ?: return@LaunchedEffect
        if (spec.frames.isEmpty()) return@LaunchedEffect
        frameCursor = 0
        while (true) {
            val current = spec.frames[frameCursor % spec.frames.size]
            delay(current.ms.toLong())
            if (frameCursor + 1 >= spec.frames.size) {
                if (spec.loop) frameCursor = 0 else break
            } else {
                frameCursor++
            }
        }
    }

    val clickMod = if (onTap != null) Modifier.clickable(onClick = onTap) else Modifier
    Box(
        modifier = modifier.size(size).then(clickMod),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = imageBitmap
        val spec = pack
        val a = anim
        if (bmp != null && spec != null && a != null && a.frames.isNotEmpty()) {
            val frameIndex = a.frames[frameCursor % a.frames.size].index
            val col = frameIndex % a.cols
            val row = frameIndex / a.cols
            Canvas(Modifier.fillMaxSize()) {
                val scale = minOf(this.size.width / spec.canvasW, this.size.height / spec.canvasH)
                val originX = (this.size.width - spec.canvasW * scale) / 2f
                val originY = (this.size.height - spec.canvasH * scale) / 2f
                val dstX = (originX + a.box.x * scale).roundToInt()
                val dstY = (originY + a.box.y * scale).roundToInt()
                val dstW = (a.box.w * scale).roundToInt().coerceAtLeast(1)
                val dstH = (a.box.h * scale).roundToInt().coerceAtLeast(1)
                val srcX = col * a.frameW
                val srcY = row * a.frameH
                if (srcX + a.frameW <= bmp.width && srcY + a.frameH <= bmp.height) {
                    drawImage(
                        image = bmp,
                        srcOffset = IntOffset(srcX, srcY),
                        srcSize = IntSize(a.frameW, a.frameH),
                        dstOffset = IntOffset(dstX, dstY),
                        dstSize = IntSize(dstW, dstH),
                        filterQuality = if (spec.pixelArt) FilterQuality.None else FilterQuality.Medium,
                    )
                }
            }
        }
    }
}

/**
 * 4-state live animated showcase card grid matching Image 2 of ccch1mneyyy/dsh-go:
 * 敲代码 · 完成 · 等你确认 · 睡觉
 */
@Composable
internal fun DshPetFourStateShowcase(
    packId: String,
    selectedState: DshPetVisualState? = null,
    onSelectState: ((DshPetVisualState) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val states = remember {
        listOf(
            DshPetVisualState.TYPING,
            DshPetVisualState.DONE,
            DshPetVisualState.WAITING,
            DshPetVisualState.SLEEPING,
        )
    }
    val isLight = DswTheme.colors.isLight
    val tileBg = if (isLight) Color(0xFF161B26).copy(alpha = 0.92f) else Color(0xFF171B24)
    val tileBorder = Color.White.copy(alpha = 0.08f)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        states.forEach { st ->
            val active = selectedState == st
            val shape = RoundedCornerShape(16.dp)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(tileBg)
                    .border(
                        width = if (active) 1.5.dp else 0.75.dp,
                        color = if (active) DswTheme.colors.accent else tileBorder,
                        shape = shape,
                    )
                    .then(
                        if (onSelectState != null) Modifier.clickable { onSelectState(st) } else Modifier,
                    )
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DshPetPackSprite(
                    packId = packId,
                    state = st,
                    size = 64.dp,
                )
                Text(
                    text = st.labelZh,
                    color = if (active) Color.White else Color(0xFF9CA3AF),
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}
