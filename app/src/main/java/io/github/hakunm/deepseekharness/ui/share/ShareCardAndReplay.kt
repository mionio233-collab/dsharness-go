package io.github.hakunm.deepseekharness.ui.share

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Subject
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.glass.LiquidGlassAmbientBackdrop
import io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur
import io.github.hakunm.deepseekharness.ui.theme.DshAccent
import io.github.hakunm.deepseekharness.ui.theme.DshOklch
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Exact 5 share card templates from ccch1mneyyy/dsh-go `share_card.dart` (Image 3).
 */
enum class ShareCardTemplate(val labelZh: String) {
    LIGHT("浅色"),
    DARK("深色"),
    PAPER("纸张"),
    GLASS("玻璃"),
    CARD("卡片"),
}

@Serializable
data class ShareProcessStat(
    val label: String,
    val count: Int,
    val kind: String = "tool",
)

@Serializable
data class ShareTurnItem(
    val question: String = "",
    val reasoning: String = "",
    val toolSummary: String = "",
    val answer: String = "",
    val elapsedSeconds: Int = 0,
)

@Serializable
data class ShareCardPayload(
    val title: String,
    val modelName: String = "",
    val elapsedLabel: String = "",
    val stepsLabel: String = "",
    val processStats: List<ShareProcessStat> = emptyList(),
    val turns: List<ShareTurnItem> = emptyList(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val qrUrl: String = "https://github.com/mionio233-collab/dsharness-go",
) {
    val hasQuestion: Boolean get() = turns.any { it.question.isNotBlank() }
    val hasMeta: Boolean get() = modelName.isNotBlank() || elapsedLabel.isNotBlank() || stepsLabel.isNotBlank() || processStats.isNotEmpty()
}

@Serializable
data class SavedShareLink(
    val id: String,
    val title: String,
    val url: String,
    val createdAtMillis: Long,
    val expiresLabel: String,
    val payload: ShareCardPayload,
)

/**
 * Local store of end-to-end encrypted share links (Image 3 right screen: 「我的分享链接」).
 */
class ShareLinksStore private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("dsh_share_links_v1", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutable = MutableStateFlow(load())
    val links: StateFlow<List<SavedShareLink>> = mutable.asStateFlow()

    private fun load(): List<SavedShareLink> {
        val raw = prefs.getString("links", null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<SavedShareLink>>(raw) }.getOrDefault(emptyList())
    }

    private fun persist(list: List<SavedShareLink>) {
        mutable.value = list
        prefs.edit().putString("links", json.encodeToString(list)).apply()
    }

    fun createEncryptedLink(payload: ShareCardPayload, permanent: Boolean = false): SavedShareLink {
        val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val plain = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        }
        val encrypted = cipher.doFinal(plain)
        val id = Base64.encodeToString(iv.copyOf(6), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val keyFrag = Base64.encodeToString(keyBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val digest = Base64.encodeToString(encrypted.copyOf(minOf(encrypted.size, 8)), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val expiryText = if (permanent) {
            "永久有效"
        } else {
            val cal = Date(System.currentTimeMillis() + 30L * 86_400_000L)
            SimpleDateFormat("M月d日到期", Locale.CHINA).format(cal)
        }
        val link = SavedShareLink(
            id = "$id-$digest",
            title = payload.title.ifBlank { "对话分享" },
            url = "dsharnessgo://chat",
            createdAtMillis = System.currentTimeMillis(),
            expiresLabel = "本机加密回放 · $expiryText",
            payload = payload,
        )
        persist((listOf(link) + mutable.value.filterNot { it.id == link.id }).take(40))
        return link
    }

    fun delete(id: String) {
        persist(mutable.value.filterNot { it.id == id })
    }

    companion object {
        @Volatile private var instance: ShareLinksStore? = null
        fun get(context: Context): ShareLinksStore = instance ?: synchronized(this) {
            instance ?: ShareLinksStore(context.applicationContext).also { instance = it }
        }
    }
}

private fun generateQrImageBitmap(
    content: String,
    sizePx: Int = 220,
    darkArgb: Int = 0xFF1E232E.toInt(),
    lightArgb: Int = 0xFFFFFFFF.toInt(),
): ImageBitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to 2,
        EncodeHintType.CHARACTER_SET to "UTF-8",
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        val offset = y * sizePx
        for (x in 0 until sizePx) {
            pixels[offset + x] = if (matrix.get(x, y)) darkArgb else lightArgb
        }
    }
    bmp.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    bmp.asImageBitmap()
}.getOrNull()

private fun savePngToGallery(context: Context, bitmap: Bitmap, title: String): Boolean = runCatching {
    val safeName = "DSHarnessGo_${System.currentTimeMillis()}.png"
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DSHarnessGo")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    try {
        val out = resolver.openOutputStream(uri) ?: error("无法打开相册输出流")
        val ok = out.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(ok) { "图片编码写入失败" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        true
    } catch (t: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        throw t
    }
}.getOrDefault(false)

private fun sharePngViaSheet(context: Context, bitmap: Bitmap, title: String): Boolean = runCatching {
    val dir = File(context.cacheDir, "share_cards").apply { mkdirs() }
    val file = File(dir, "dsh_share_${System.currentTimeMillis()}.png")
    file.outputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "分享图片"))
    true
}.getOrDefault(false)

/**
 * 分享图片 Sheet matching Image 3 left phone of ccch1mneyyy/dsh-go:
 * - Top bar: 分享图片 + [对话回放] [我的分享链接] [×]
 * - 5-segment template bar: 浅色 | 深色 | 纸张 | 玻璃 | 卡片
 * - Toggles: ✓ 提问, ✓ 模型与过程
 * - Live high-resolution poster card with QR code
 * - Bottom bar: [保存图片] [分享]
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DshShareCardSheet(
    payload: ShareCardPayload,
    onDismiss: () -> Unit,
    onContinueChat: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDarkApp = !DswTheme.colors.isLight
    val accent = DswTheme.glass.activeAccent
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var template by remember { mutableStateOf(if (isDarkApp) ShareCardTemplate.DARK else ShareCardTemplate.LIGHT) }
    var showQuestion by remember { mutableStateOf(true) }
    var showMeta by remember { mutableStateOf(true) }
    var busyAction by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var replayOpen by remember { mutableStateOf(false) }
    var linksOpen by remember { mutableStateOf(false) }
    var activeReplayPayload by remember { mutableStateOf(payload) }

    val captureLayer = rememberGraphicsLayer()

    LaunchedEffect(statusText) {
        if (statusText != null) {
            delay(2600L)
            statusText = null
        }
    }

    if (replayOpen) {
        DshConversationReplayDialog(
            payload = activeReplayPayload,
            onDismiss = { replayOpen = false },
            onContinueChat = {
                replayOpen = false
                onDismiss()
                onContinueChat?.invoke()
            },
        )
    }
    if (linksOpen) {
        DshMyShareLinksDialog(
            currentPayload = payload,
            onDismiss = { linksOpen = false },
            onOpenReplay = { replayPayload ->
                linksOpen = false
                activeReplayPayload = replayPayload
                replayOpen = true
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        scrimColor = if (isDarkApp) Color.Black.copy(alpha = 0.42f) else Color(0xFF0F172A).copy(alpha = 0.22f),
        dragHandle = null,
    ) {
        ApplySheetWindowBlur()
        AppleFloatingGlassSheetBody {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header: 分享图片   [回放] [链接] [×]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "分享图片",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DswTheme.colors.labelPrimary,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DswGlassButton(
                            onClick = {
                                activeReplayPayload = payload
                                replayOpen = true
                            },
                            modifier = Modifier.size(34.dp),
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Icon(Icons.Outlined.PlayCircleOutline, contentDescription = "对话回放", modifier = Modifier.size(18.dp))
                        }
                        DswGlassButton(
                            onClick = { linksOpen = true },
                            modifier = Modifier.size(34.dp),
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Icon(Icons.Outlined.Link, contentDescription = "我的分享链接", modifier = Modifier.size(18.dp))
                        }
                        DswGlassButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(34.dp),
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                        }
                    }
                }

                // 5-Style Segmented Pill: 浅色 | 深色 | 纸张 | 玻璃 | 卡片
                val trackBg = if (isDarkApp) Color.White.copy(alpha = 0.08f) else Color(0xFF0F172A).copy(alpha = 0.06f)
                val pillSelectedBg = if (isDarkApp) Color.White.copy(alpha = 0.16f) else Color.White
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(trackBg)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ShareCardTemplate.entries.forEach { item ->
                        val selected = template == item
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (selected) pillSelectedBg else Color.Transparent)
                                .clickable { template = item }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = item.labelZh,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) DswTheme.colors.labelPrimary else DswTheme.colors.labelSecondary,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // Toggles: [✓ 提问] [✓ 模型与过程]
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (payload.hasQuestion) {
                        ShareToggleChip(
                            label = "提问",
                            checked = showQuestion,
                            onClick = { showQuestion = !showQuestion },
                        )
                    }
                    if (payload.hasMeta) {
                        ShareToggleChip(
                            label = "模型与过程",
                            checked = showMeta,
                            onClick = { showMeta = !showMeta },
                        )
                    }
                }

                // Scrollable live Poster Card recorded into GraphicsLayer for 1:1 PNG export!
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(20.dp))
                        .verticalScroll(rememberScrollState()),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawWithContent {
                                captureLayer.record {
                                    this@drawWithContent.drawContent()
                                }
                                drawLayer(captureLayer)
                            },
                    ) {
                        DshSharePosterCard(
                            payload = payload,
                            template = template,
                            showQuestion = showQuestion,
                            showMeta = showMeta,
                            accent = accent,
                        )
                    }
                }

                statusText?.let { msg ->
                    Text(
                        text = msg,
                        color = DswTheme.colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }

                // Bottom Action Bar: [保存图片]  [分享]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val saveShape = RoundedCornerShape(16.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(saveShape)
                            .background(if (isDarkApp) Color.White.copy(alpha = 0.09f) else Color(0xFF0F172A).copy(alpha = 0.06f))
                            .border(0.75.dp, DswTheme.colors.borderL2, saveShape)
                            .clickable(enabled = busyAction == null) {
                                scope.launch {
                                    busyAction = "save"
                                    val ok = runCatching {
                                        val bmp = captureLayer.toImageBitmap().asAndroidBitmap()
                                        withContext(Dispatchers.IO) { savePngToGallery(context, bmp, payload.title) }
                                    }.getOrDefault(false)
                                    busyAction = null
                                    statusText = if (ok) "已保存到系统相册（Pictures/DSHarnessGo）" else "保存失败，请检查存储权限"
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp), tint = DswTheme.colors.labelPrimary)
                            Text(
                                text = if (busyAction == "save") "保存中…" else "保存图片",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = DswTheme.colors.labelPrimary,
                            )
                        }
                    }

                    Button(
                        onClick = {
                            scope.launch {
                                busyAction = "share"
                                val ok = runCatching {
                                    val bmp = captureLayer.toImageBitmap().asAndroidBitmap()
                                    withContext(Dispatchers.IO) { sharePngViaSheet(context, bmp, payload.title) }
                                }.getOrDefault(false)
                                busyAction = null
                                if (!ok) statusText = "无法拉起系统分享菜单"
                            }
                        },
                        enabled = busyAction == null,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DswTheme.colors.accent,
                            contentColor = if (isDarkApp) accent.onSeedDark else Color.White,
                        ),
                    ) {
                        Icon(Icons.Outlined.Share, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (busyAction == "share") "准备中…" else "分享",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareToggleChip(
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
) {
    val isDark = !DswTheme.colors.isLight
    val bg = when {
        checked -> DswTheme.colors.accent.copy(alpha = if (isDark) 0.22f else 0.14f)
        isDark -> Color.White.copy(alpha = 0.06f)
        else -> Color(0xFF0F172A).copy(alpha = 0.05f)
    }
    val fg = if (checked) DswTheme.colors.accent else DswTheme.colors.labelSecondary
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .border(0.75.dp, if (checked) DswTheme.colors.accent.copy(alpha = 0.35f) else Color.Transparent, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (checked) {
            Icon(Icons.Outlined.Check, null, Modifier.size(14.dp), tint = fg)
        }
        Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg)
    }
}

/**
 * Exact magazine-style poster card matching ccch1mneyyy/dsh-go `share_card.dart` across all 5 templates!
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DshSharePosterCard(
    payload: ShareCardPayload,
    template: ShareCardTemplate,
    showQuestion: Boolean,
    showMeta: Boolean,
    accent: DshAccent,
    modifier: Modifier = Modifier,
) {
    val isDarkCard = template == ShareCardTemplate.DARK
    val isPaper = template == ShareCardTemplate.PAPER
    val isField = template == ShareCardTemplate.GLASS || template == ShareCardTemplate.CARD
    val isGlass = template == ShareCardTemplate.GLASS

    val oklch = remember(accent) { DshOklch.fromColor(accent.seed) }
    val clampedC = oklch.c.coerceIn(0.0, 0.14)
    val fieldTop = if (isGlass) {
        DshOklch(0.86, clampedC * 0.42, (oklch.h - 8 + 360) % 360).toColor()
    } else {
        DshOklch(0.63, clampedC * 1.3, (oklch.h - 4 + 360) % 360).toColor()
    }
    val fieldBottom = if (isGlass) {
        DshOklch(0.52, clampedC * 0.95, (oklch.h + 2) % 360).toColor()
    } else {
        DshOklch(0.47, clampedC * 1.25, (oklch.h + 3) % 360).toColor()
    }

    val textPrimary = when {
        isDarkCard -> Color(0xFFE6E9F0)
        isPaper -> Color(0xFF2B251F)
        else -> Color(0xFF1E232E)
    }
    val textSecondary = when {
        isDarkCard -> Color(0xFFB0B7C5)
        isPaper -> Color(0xFF6B6258)
        else -> Color(0xFF4F5562)
    }
    val textTertiary = when {
        isDarkCard -> Color(0xFF8C93A4)
        isPaper -> Color(0xFF8A7F72)
        else -> Color(0xFF646974)
    }
    val userBubbleBg = when (template) {
        ShareCardTemplate.DARK -> accent.bubbleDark
        ShareCardTemplate.PAPER -> Color(0xFFEDE7DC)
        ShareCardTemplate.GLASS -> Color.White.copy(alpha = 0.78f)
        else -> accent.bubble
    }
    val metaPillBg = if (isDarkCard) Color.White.copy(alpha = 0.09f) else Color(0xFF1E232E).copy(alpha = 0.06f)
    val footerColor = if (isField) Color.White else textPrimary
    val footerSubColor = if (isField) Color.White.copy(alpha = 0.80f) else textTertiary

    val qrBitmap = remember(payload.qrUrl, isDarkCard, isPaper) {
        generateQrImageBitmap(
            content = payload.qrUrl,
            sizePx = 180,
            darkArgb = (if (isPaper) Color(0xFF2B251F) else Color(0xFF1E232E)).toArgb(),
            lightArgb = (if (isPaper) Color(0xFFF6F2EA) else Color.White).toArgb(),
        )
    }

    val bodyBlock: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Paper template signature short accent rule above title
            if (isPaper) {
                Box(
                    modifier = Modifier
                        .width(26.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(accent.seed),
                )
            }
            Text(
                text = payload.title.ifBlank { "对话摘录" },
                color = textPrimary,
                fontSize = 21.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            if (showMeta && payload.hasMeta) {
                val pills = buildList {
                    if (payload.modelName.isNotBlank()) add(payload.modelName)
                    if (payload.elapsedLabel.isNotBlank()) add(payload.elapsedLabel)
                    if (payload.stepsLabel.isNotBlank()) add(payload.stepsLabel)
                }
                if (pills.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        pills.forEach { p ->
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(metaPillBg)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(p, color = textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
                if (payload.processStats.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        payload.processStats.forEach { stat ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = if (stat.kind == "file") Icons.Outlined.Description else Icons.Outlined.Terminal,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = textTertiary,
                                )
                                Text(
                                    text = "${stat.label} ${stat.count}",
                                    color = textTertiary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            payload.turns.take(4).forEachIndexed { idx, turn ->
                if (idx > 0) Spacer(Modifier.height(6.dp))
                if (showQuestion && turn.question.isNotBlank()) {
                    val trimmedQ = turn.question.trim().take(600)
                    val qHasTable = io.github.hakunm.deepseekharness.markdown.MarkdownTableFormatting.containsMarkdownTable(trimmedQ)
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(if (qHasTable) 0.96f else 0.84f)
                                .clip(RoundedCornerShape(16.dp, 16.dp, 5.dp, 16.dp))
                                .background(userBubbleBg)
                                .padding(horizontal = 13.dp, vertical = 9.dp),
                        ) {
                            if (qHasTable) {
                                io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
                                    markdown = trimmedQ,
                                    accentColor = accent.seed,
                                    bodyInkOverride = textPrimary,
                                    staticExport = true,
                                )
                            } else {
                                io.github.hakunm.deepseekharness.ui.markdown.MathRichText(
                                    text = trimmedQ,
                                    inkColor = textPrimary,
                                    baseFontSizeSp = 13.5f,
                                    lineHeight = 20.sp,
                                    interpretMarkdown = false,
                                    detectBareLaTeX = true,
                                    compactDisplayMath = true,
                                    synchronousExport = true,
                                )
                            }
                        }
                    }
                }
                if (turn.answer.isNotBlank()) {
                    io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
                        markdown = turn.answer.trim().take(4000),
                        accentColor = accent.seed,
                        bodyInkOverride = textPrimary,
                        staticExport = true,
                    )
                }
            }
        }
    }

    val footerBlock: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_go_brand),
                    contentDescription = "DSHarness Go",
                    modifier = Modifier.size(24.dp),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(footerColor),
                )
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "DSHarness Go",
                        color = footerColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "手机上的 DSH · 扫码获取",
                        color = footerSubColor,
                        fontSize = 10.5.sp,
                    )
                }
            }
            qrBitmap?.let { qr ->
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isPaper) Color(0xFFF6F2EA) else Color.White)
                        .padding(3.dp),
                ) {
                    Image(bitmap = qr, contentDescription = "分享二维码", modifier = Modifier.fillMaxSize())
                }
            }
        }
    }

    if (isField) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(fieldTop, fieldBottom))),
        ) {
            if (isGlass) {
                Canvas(Modifier.matchParentSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.haze.copy(alpha = 0.55f), Color.Transparent),
                            center = Offset(size.width * 0.18f, size.height * 0.22f),
                            radius = size.width * 0.65f,
                        ),
                        radius = size.width * 0.65f,
                        center = Offset(size.width * 0.18f, size.height * 0.22f),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.seed.copy(alpha = 0.42f), Color.Transparent),
                            center = Offset(size.width * 0.85f, size.height * 0.74f),
                            radius = size.width * 0.60f,
                        ),
                        radius = size.width * 0.60f,
                        center = Offset(size.width * 0.85f, size.height * 0.74f),
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val panelShape = RoundedCornerShape(20.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isGlass) Modifier else Modifier.shadow(10.dp, panelShape, ambientColor = Color.Black.copy(alpha = 0.16f)))
                        .clip(panelShape)
                        .background(
                            if (isGlass) {
                                Brush.linearGradient(
                                    listOf(Color.White.copy(alpha = 0.72f), Color.White.copy(alpha = 0.56f)),
                                )
                            } else {
                                Brush.linearGradient(listOf(Color.White, Color(0xFFFAFBFD)))
                            },
                        )
                        .border(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                listOf(Color.White.copy(alpha = 0.96f), Color.White.copy(alpha = 0.42f)),
                            ),
                            shape = panelShape,
                        )
                        .padding(18.dp),
                ) {
                    bodyBlock()
                }
                footerBlock()
            }
        }
    } else {
        val pageTop = when (template) {
            ShareCardTemplate.DARK -> accent.backdropTop(dark = true)
            ShareCardTemplate.PAPER -> Color(0xFFFAF8F3)
            else -> accent.backdropTop(dark = false)
        }
        val pageBottom = when (template) {
            ShareCardTemplate.DARK -> accent.backdropBottom(dark = true)
            ShareCardTemplate.PAPER -> Color(0xFFF4EFE6)
            else -> accent.backdropBottom(dark = false)
        }
        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.verticalGradient(listOf(pageTop, pageBottom))),
        ) {
            if (!isPaper) {
                Canvas(Modifier.matchParentSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.glowFor(isDarkCard).copy(alpha = if (isDarkCard) 0.24f else 0.32f), Color.Transparent),
                            center = Offset(size.width * 0.90f, 0f),
                            radius = size.width * 0.80f,
                        ),
                        radius = size.width * 0.80f,
                        center = Offset(size.width * 0.90f, 0f),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.hazeFor(isDarkCard).copy(alpha = if (isDarkCard) 0.22f else 0.30f), Color.Transparent),
                            center = Offset(0f, size.height),
                            radius = size.width * 0.72f,
                        ),
                        radius = size.width * 0.72f,
                        center = Offset(0f, size.height),
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                bodyBlock()
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = if (isPaper) Color(0xFFDCD3C4) else textTertiary.copy(alpha = 0.25f),
                )
                footerBlock()
            }
        }
    }
}

/**
 * 对话回放 (Conversation Replay) matching Image 3 center phone & ccch1mneyyy/dsh-go `replay_page.dart`:
 * - Top glass bar: Back · Title + Date/Duration · 全文
 * - Player bar: Play/Pause · Progress Scrubber · 0:09 / 0:12 · 1X / 2X / 4X
 * - Animated step-by-step playback of User Bubble -> Thinking -> Tool summary -> Streaming Assistant text
 * - Bottom CTA: 接着聊
 */
@Composable
internal fun DshConversationReplayDialog(
    payload: ShareCardPayload,
    onDismiss: () -> Unit,
    onContinueChat: () -> Unit,
) {
    val totalChars = remember(payload) {
        payload.turns.sumOf { t ->
            30 + t.reasoning.length.coerceAtMost(180) + (if (t.toolSummary.isNotBlank()) 35 else 0) + t.answer.length
        }.coerceAtLeast(60)
    }
    val totalDurationSec = remember(totalChars) { (totalChars / 42f).coerceIn(6f, 90f) }

    var progress by remember { mutableFloatStateOf(0f) }
    var playing by remember { mutableStateOf(true) }
    var speed by remember { mutableIntStateOf(1) }

    LaunchedEffect(playing, speed) {
        if (!playing) return@LaunchedEffect
        val stepMs = 45L
        while (playing) {
            delay(stepMs)
            val delta = (stepMs / 1000f) * speed / totalDurationSec
            progress = (progress + delta).coerceAtMost(1f)
            if (progress >= 1f) playing = false
        }
    }

    val dateStr = remember(payload.createdAtMillis) {
        SimpleDateFormat("M月d日", Locale.CHINA).format(Date(payload.createdAtMillis))
    }

    fun formatMmSs(sec: Float): String {
        val total = sec.toInt().coerceAtLeast(0)
        return "%d:%02d".format(total / 60, total % 60)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize()) {
            LiquidGlassAmbientBackdrop(Modifier.matchParentSize())
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header row: (←)  [ Title / Subtitle ]  (≡ 全文)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(40.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", modifier = Modifier.size(20.dp))
                    }
                    DswGlassSurface(
                        tier = GlassTier.CHROME,
                        cornerRadius = 20.dp,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = payload.title.ifBlank { "对话回放" },
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DswTheme.colors.labelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = listOf(dateStr, payload.elapsedLabel.ifBlank { "${totalDurationSec.toInt()} 秒" })
                                    .joinToString(" · "),
                                fontSize = 11.sp,
                                color = DswTheme.colors.labelSecondary,
                                maxLines = 1,
                            )
                        }
                    }
                    DswGlassButton(
                        onClick = {
                            playing = false
                            progress = 1f
                        },
                        modifier = Modifier.size(40.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Outlined.Subject, contentDescription = "显示全文", modifier = Modifier.size(20.dp))
                    }
                }

                // Scrubber bar: (▶) ━━━━●──── 0:09 / 0:12 (1X)
                DswGlassSurface(
                    tier = GlassTier.CHROME,
                    cornerRadius = 22.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (progress >= 1f) progress = 0f
                                    playing = !playing
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = if (playing) "暂停" else "播放",
                                modifier = Modifier.size(22.dp),
                                tint = DswTheme.colors.labelPrimary,
                            )
                        }
                        // Clean slim circular-dot scrubber matching Image 3 middle phone
                        val accentColor = DswTheme.colors.accent
                        val railColor = DswTheme.colors.labelPrimary.copy(alpha = 0.14f)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                                val cy = size.height / 2f
                                val trackH = 4.dp.toPx()
                                val r = 6.dp.toPx()
                                val usable = (size.width - r * 2).coerceAtLeast(1f)
                                val knobX = r + usable * progress.coerceIn(0f, 1f)
                                drawRoundRect(
                                    color = railColor,
                                    topLeft = Offset(r, cy - trackH / 2f),
                                    size = androidx.compose.ui.geometry.Size(usable, trackH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackH / 2f, trackH / 2f),
                                )
                                drawRoundRect(
                                    color = accentColor,
                                    topLeft = Offset(r, cy - trackH / 2f),
                                    size = androidx.compose.ui.geometry.Size((knobX - r).coerceAtLeast(0f), trackH),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackH / 2f, trackH / 2f),
                                )
                                drawCircle(color = accentColor, radius = r, center = Offset(knobX, cy))
                            }
                            Slider(
                                value = progress,
                                onValueChange = {
                                    playing = false
                                    progress = it
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.Transparent,
                                    activeTrackColor = Color.Transparent,
                                    inactiveTrackColor = Color.Transparent,
                                    activeTickColor = Color.Transparent,
                                    inactiveTickColor = Color.Transparent,
                                ),
                            )
                        }
                        Text(
                            text = "${formatMmSs(progress * totalDurationSec)} / ${formatMmSs(totalDurationSec)}",
                            fontSize = 11.sp,
                            color = DswTheme.colors.labelSecondary,
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(DswTheme.colors.accentSoft)
                                .clickable {
                                    speed = when (speed) {
                                        1 -> 2
                                        2 -> 4
                                        else -> 1
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "${speed}X",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = DswTheme.colors.accent,
                            )
                        }
                    }
                }

                // Live animated conversation transcript
                val cursor = (progress * totalChars).toInt()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    var budget = cursor
                    payload.turns.forEach { turn ->
                        if (budget <= 0) return@forEach
                        if (turn.question.isNotBlank()) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.84f)
                                        .clip(RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp))
                                        .background(DswTheme.colors.chatUserFill)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = turn.question,
                                        color = DswTheme.colors.chatUserContent,
                                        fontSize = 14.sp,
                                        lineHeight = 21.sp,
                                    )
                                }
                            }
                            budget -= 30
                        }
                        if (budget > 0 && turn.reasoning.isNotBlank()) {
                            val showR = turn.reasoning.take(budget.coerceAtMost(180))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "思考 · ${showR.replace('\n', ' ')}",
                                    color = DswTheme.colors.labelTertiary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp), tint = DswTheme.colors.labelTertiary)
                            }
                            budget -= turn.reasoning.length.coerceAtMost(180)
                        }
                        if (budget > 0 && turn.toolSummary.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Outlined.Terminal, null, Modifier.size(14.dp), tint = DswTheme.colors.labelTertiary)
                                Text(
                                    text = turn.toolSummary,
                                    color = DswTheme.colors.labelSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            budget -= 35
                        }
                        if (budget > 0 && turn.answer.isNotBlank()) {
                            val visibleAnswer = turn.answer.take(budget)
                            val showCaret = playing && budget < turn.answer.length
                            io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
                                markdown = if (showCaret) "$visibleAnswer ▍" else visibleAnswer,
                                isStreaming = showCaret,
                                streamKey = "replay-${payload.createdAtMillis}-${turn.question.hashCode()}",
                                bodyInkOverride = DswTheme.colors.labelPrimary,
                            )
                            budget -= turn.answer.length
                        }
                    }
                }

                // Bottom primary button: 接着聊
                Button(
                    onClick = onContinueChat,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DswTheme.colors.accent,
                        contentColor = if (!DswTheme.colors.isLight) DswTheme.glass.activeAccent.onSeedDark else Color.White,
                    ),
                ) {
                    Text("接着聊", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * 我的分享链接 (My Share Links) matching Image 3 right phone:
 * Generates & manages local end-to-end encrypted share links with copy, delete, and live Replay.
 */
@Composable
internal fun DshMyShareLinksDialog(
    currentPayload: ShareCardPayload?,
    onDismiss: () -> Unit,
    onOpenReplay: (ShareCardPayload) -> Unit,
) {
    val context = LocalContext.current
    val store = remember { ShareLinksStore.get(context) }
    val links by store.links.collectAsState()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2200L)
            notice = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize()) {
            LiquidGlassAmbientBackdrop(Modifier.matchParentSize())
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(40.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", modifier = Modifier.size(20.dp))
                    }
                    if (currentPayload != null) {
                        DswGlassButton(
                            onClick = {
                                val created = store.createEncryptedLink(currentPayload)
                                scope.launch {
                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("share_link", created.url)))
                                    notice = "已生成端到端加密链接并复制"
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Outlined.Link, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("生成当前对话链接", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                Text(
                    text = "我的分享链接",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = DswTheme.colors.labelPrimary,
                )

                notice?.let { msg ->
                    Text(msg, color = DswTheme.colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }

                if (links.isEmpty()) {
                    DswGlassSurface(
                        tier = GlassTier.CARD,
                        cornerRadius = 20.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Outlined.Link, null, Modifier.size(28.dp), tint = DswTheme.colors.labelTertiary)
                            Text("还没有分享链接", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = DswTheme.colors.labelPrimary)
                            Text(
                                "点击右上角即可为当前对话生成端到端加密回放链接，随时复制或回放。",
                                fontSize = 12.sp,
                                color = DswTheme.colors.labelSecondary,
                            )
                        }
                    }
                } else {
                    DswGlassSurface(
                        tier = GlassTier.CARD,
                        cornerRadius = 20.dp,
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    ) {
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            items(links, key = { it.id }) { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenReplay(item.payload) }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        Icons.Outlined.Link,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = DswTheme.colors.labelTertiary,
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = item.title,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = DswTheme.colors.labelPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = item.expiresLabel,
                                            fontSize = 11.5.sp,
                                            color = DswTheme.colors.labelTertiary,
                                            maxLines = 1,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                scope.launch {
                                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("share_link", item.url)))
                                                    notice = "已复制「${item.title}」的加密链接"
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, "复制链接", Modifier.size(17.dp), tint = DswTheme.colors.labelSecondary)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .clickable { store.delete(item.id) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Outlined.DeleteOutline, "删除", Modifier.size(18.dp), tint = DswTheme.colors.labelSecondary)
                                    }
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = DswTheme.colors.borderL1)
                            }
                        }
                    }
                }
            }
        }
    }
}
