package io.github.hakunm.deepseekharness.ui.workspace

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import io.github.hakunm.deepseekharness.data.AndroidPlatformBridge
import io.github.hakunm.deepseekharness.shared.workspace.DeepSeekChatImporter
import io.github.hakunm.deepseekharness.shared.workspace.ImportedConversation
import io.github.hakunm.deepseekharness.shared.workspace.WorkspaceOrganizationState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Persists workspace pinning & group tags via cross-platform `:shared-core` state.
 */
class WorkspaceOrganizerStore private constructor(context: Context) {
    private val vault = AndroidPlatformBridge.preferencesVault(context, "dsh_workspace_org_v1")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutable = MutableStateFlow(load())
    val state: StateFlow<WorkspaceOrganizationState> = mutable.asStateFlow()

    private fun load(): WorkspaceOrganizationState {
        val raw = vault.getString(KEY) ?: return WorkspaceOrganizationState()
        return runCatching { json.decodeFromString<WorkspaceOrganizationState>(raw) }
            .getOrDefault(WorkspaceOrganizationState())
    }

    private fun save(next: WorkspaceOrganizationState) {
        mutable.value = next
        vault.putString(KEY, json.encodeToString(next))
    }

    fun togglePin(workspace: String) = save(mutable.value.togglePin(workspace))
    fun setGroup(workspace: String, group: String) = save(mutable.value.setGroup(workspace, group))

    companion object {
        private const val KEY = "state_json"
        @Volatile private var instance: WorkspaceOrganizerStore? = null
        fun get(context: Context): WorkspaceOrganizerStore =
            instance ?: synchronized(this) {
                instance ?: WorkspaceOrganizerStore(context.applicationContext).also { instance = it }
            }
    }
}

/**
 * Reads either a raw JSON file or a DeepSeek export ZIP archive containing `conversations.json`.
 */
object DeepSeekArchiveReader {
    fun readFromUri(context: Context, uri: Uri): List<ImportedConversation> {
        val mime = context.contentResolver.getType(uri).orEmpty()
        val isZip = mime.contains("zip") || uri.toString().endsWith(".zip", ignoreCase = true)
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val rawJson = if (isZip) {
                var found: String? = null
                ZipInputStream(stream).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (!entry.isDirectory && entry.name.endsWith(".json", ignoreCase = true)) {
                            found = zip.readBytes().toString(Charsets.UTF_8)
                            if (entry.name.contains("conversation", ignoreCase = true)) break
                        }
                    }
                }
                found ?: error("ZIP 包中未找到 conversations.json")
            } else {
                stream.readBytes().toString(Charsets.UTF_8)
            }
            return DeepSeekChatImporter.parseJson(rawJson)
        } ?: error("无法读取所选文件")
    }
}

/**
 * Renders a Liquid Glass styled shareable conversation snapshot PNG and launches Android Share Sheet.
 */
object SnapshotShareExporter {
    data class TurnPair(val role: String, val text: String)

    fun shareSnapshotCard(
        context: Context,
        title: String,
        turns: List<TurnPair>,
        dark: Boolean,
    ): Result<Unit> = runCatching {
        val visibleTurns = turns.filter { it.text.isNotBlank() }.takeLast(6)
        require(visibleTurns.isNotEmpty()) { "当前会话暂无可分享的对话内容" }

        val width = 1080
        val pad = 56f
        val innerWidth = (width - pad * 2 - 48f).toInt()

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFFF4F8FF.toInt() else 0xFF0D1320.toInt()
            textSize = 44f
            isFakeBoldText = true
        }
        val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFF9BB4D8.toInt() else 0xFF536682.toInt()
            textSize = 26f
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xFFE8F0FC.toInt() else 0xFF141C2B.toInt()
            textSize = 31f
        }
        val userPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 31f
        }

        val layouts = visibleTurns.map { turn ->
            val preview = turn.text.trim().take(420) + if (turn.text.length > 420) "…" else ""
            val p = if (turn.role == "user") userPaint else bodyPaint
            turn to StaticLayout.Builder.obtain(preview, 0, preview.length, p, innerWidth - 40)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(8f, 1.0f)
                .build()
        }

        val totalHeight = (240 + layouts.sumOf { it.second.height + 76 } + 110).coerceIn(520, 4096)
        val bitmap = Bitmap.createBitmap(width, totalHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Liquid Glass ambient gradient backdrop
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), totalHeight.toFloat(),
                if (dark) intArrayOf(0xFF0A0E17.toInt(), 0xFF14243E.toInt(), 0xFF0C1220.toInt())
                else intArrayOf(0xFFEAF2FF.toInt(), 0xFFF7FAFF.toInt(), 0xFFE7EFFD.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), totalHeight.toFloat(), bgPaint)

        // Outer glass card frame
        val cardRect = RectF(pad, pad, width - pad, totalHeight - pad)
        val cardFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) 0xCC162134.toInt() else 0xDEFFFFFF.toInt()
        }
        val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = if (dark) 0x55DCEBFF.toInt() else 0xCCFFFFFF.toInt()
        }
        canvas.drawRoundRect(cardRect, 40f, 40f, cardFill)
        canvas.drawRoundRect(cardRect, 40f, 40f, cardBorder)

        // Header
        canvas.drawText(title.ifBlank { "DSHarness Go 对话快照" }.take(28), pad + 36f, pad + 78f, titlePaint)
        canvas.drawText("DSHarness Go · Liquid Glass Snapshot", pad + 36f, pad + 118f, subtitlePaint)

        var y = pad + 160f
        layouts.forEach { (turn, layout) ->
            val isUser = turn.role == "user"
            val bubbleRect = RectF(pad + 28f, y, width - pad - 28f, y + layout.height + 44f)
            val bubbleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = when {
                    isUser -> 0xE62D6BFF.toInt()
                    dark -> 0xB81E2C45.toInt()
                    else -> 0xFFF1F5FC.toInt()
                }
            }
            canvas.drawRoundRect(bubbleRect, 26f, 26f, bubbleFill)
            canvas.save()
            canvas.translate(pad + 50f, y + 22f)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height + 68f
        }

        val dir = File(context.cacheDir, "snapshots").apply { mkdirs() }
        val file = File(dir, "dsh-snapshot-${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 96, it) }
        bitmap.recycle()

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享对话快照"))
    }
}
