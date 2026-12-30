package io.github.hakunm.deepseekharness.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.hakunm.deepseekharness.voice.AndroidLiveVoiceEngine
import io.github.hakunm.deepseekharness.voice.LiveDetectedLanguage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun CompletionStatus(elapsedMillis: Long?) {
    elapsedMillis?.let { millis ->
        val seconds = (millis / 1000).coerceAtLeast(1).toInt()
        Text(
            stringResource(R.string.message_completed, stringResource(R.string.duration_seconds, seconds)),
            color = DswTheme.colors.labelSecondary,
            fontSize = 12.sp,
        )
    }
}

@Composable
internal fun ProcessingStatus() {
    var seconds by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = android.os.SystemClock.elapsedRealtime()
        while (true) {
            seconds = (android.os.SystemClock.elapsedRealtime() - start) / 1000
            delay(1000)
        }
    }
    Text(stringResource(R.string.message_waiting, seconds), color = DswTheme.colors.labelSecondary, fontSize = 13.sp)
}

/**
 * Gemini-parity uncluttered monochrome assistant action bar:
 * `[Copy] [Share] [Speak] [👍] [👎] [⋯]` + subtle disclaimer beneath the latest reply.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MessageActions(
    text: String, assistant: Boolean, timestampMillis: Long? = null, tokens: Long? = null,
    taskTotal: Boolean = false, feedback: String? = null, onFeedback: ((String) -> Unit)? = null,
    onEdit: (() -> Unit)? = null, enabled: Boolean = true, latestReply: Boolean = assistant,
    usage: io.github.hakunm.deepseekharness.local.ReplyUsage? = null, usageIdentity: String = text,
    actionsVisible: Boolean = true,
    onShareCard: (() -> Unit)? = null,
    onRegenerate: (() -> Unit)? = null,
    onModifyStyle: ((io.github.hakunm.deepseekharness.ui.chat.ResponseModifyStyle) -> Unit)? = null,
    onReplay: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shareUnavailable = stringResource(R.string.message_share_unavailable)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val colors = DswTheme.colors
    val iconTint = if (colors.isLight) Color(0xFF1F2937).copy(alpha = 0.84f) else Color.White.copy(alpha = 0.76f)
    val activeTint = colors.accent
    var copiedFlash by remember(text) { mutableStateOf(false) }
    var notice by remember(text) { mutableStateOf<String?>(null) }
    var speaking by remember(usageIdentity) { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var ttsInstance by remember { mutableStateOf<TextToSpeech?>(null) }
    var neuralSpeakJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var neuralTrack by remember { mutableStateOf<AudioTrack?>(null) }

    LaunchedEffect(copiedFlash) {
        if (copiedFlash) {
            delay(1500L)
            copiedFlash = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            neuralSpeakJob?.cancel()
            io.github.hakunm.deepseekharness.voice.OnDeviceNeuralTtsEngine.cancelCurrentSynthesis()
            runCatching { neuralTrack?.stop(); neuralTrack?.release() }
            neuralTrack = null
            runCatching { ttsInstance?.stop(); ttsInstance?.shutdown() }
            ttsInstance = null
        }
    }

    fun toggleSpeak() {
        if (speaking) {
            neuralSpeakJob?.cancel()
            neuralSpeakJob = null
            io.github.hakunm.deepseekharness.voice.OnDeviceNeuralTtsEngine.cancelCurrentSynthesis()
            runCatching { neuralTrack?.pause(); neuralTrack?.flush(); neuralTrack?.stop(); neuralTrack?.release() }
            neuralTrack = null
            runCatching { ttsInstance?.stop() }
            speaking = false
            return
        }
        val clean = AndroidLiveVoiceEngine.stripMarkdownForSpeech(text).take(3500)
        if (clean.isBlank()) return

        // Prefer on-device Kokoro neural TTS when installed (zero API key, natural studio voice!)
        val voiceStore = io.github.hakunm.deepseekharness.voice.LiveVoiceSettingsStore.get(context)
        val settings = voiceStore.current
        val useKokoro = io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackManager.isInstalled(
            context,
            io.github.hakunm.deepseekharness.voice.OnDeviceTtsPackId.KOKORO_ZH_EN,
        ) && (settings.ttsEngine == io.github.hakunm.deepseekharness.voice.TtsEngineKind.ON_DEVICE_KOKORO ||
            settings.ttsEngine == io.github.hakunm.deepseekharness.voice.TtsEngineKind.SYSTEM)

        if (useKokoro) {
            speaking = true
            neuralSpeakJob = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                var track: AudioTrack? = null
                try {
                    val (chunks, _) = AndroidLiveVoiceEngine.extractReadySpeechChunks(clean, 0, flushAll = true)
                    for (chunk in chunks) {
                        val pcmResult = io.github.hakunm.deepseekharness.voice.OnDeviceNeuralTtsEngine.synthesize(
                            context = context,
                            engine = io.github.hakunm.deepseekharness.voice.TtsEngineKind.ON_DEVICE_KOKORO,
                            text = chunk,
                            voice = settings.activeVoice,
                            speed = settings.speechRate,
                        )
                        val audio = pcmResult.getOrNull() ?: continue
                        if (audio.samples.isEmpty()) continue
                        if (track == null) {
                            val minBuf = AudioTrack.getMinBufferSize(
                                audio.sampleRate,
                                AudioFormat.CHANNEL_OUT_MONO,
                                AudioFormat.ENCODING_PCM_16BIT,
                            )
                            track = AudioTrack.Builder()
                                .setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_MEDIA)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                        .build(),
                                )
                                .setAudioFormat(
                                    AudioFormat.Builder()
                                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                        .setSampleRate(audio.sampleRate)
                                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                        .build(),
                                )
                                .setBufferSizeInBytes((minBuf * 2).coerceAtLeast(8192))
                                .setTransferMode(AudioTrack.MODE_STREAM)
                                .build()
                            neuralTrack = track
                            track.play()
                        }
                        var pos = 0
                        while (pos < audio.samples.size) {
                            val count = (audio.samples.size - pos).coerceAtMost(2400)
                            val written = track.write(audio.samples, pos, count, AudioTrack.WRITE_BLOCKING)
                            if (written <= 0) break
                            pos += written
                        }
                    }
                    delay(120L)
                } finally {
                    runCatching { track?.stop(); track?.release() }
                    if (neuralTrack === track) neuralTrack = null
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        speaking = false
                    }
                }
            }
            return
        }

        val lang = LiveDetectedLanguage.detectFromTranscript(clean)
        val existing = ttsInstance
        if (existing != null) {
            speaking = true
            runCatching {
                existing.language = lang.ttsLocale
                existing.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "msg-$usageIdentity")
            }
        } else {
            var created: TextToSpeech? = null
            created = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    created?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) { speaking = false }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { speaking = false }
                    })
                    speaking = true
                    runCatching {
                        created?.language = lang.ttsLocale
                        created?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "msg-$usageIdentity")
                    }
                }
            }
            ttsInstance = created
        }
    }

    Column(if (assistant) Modifier.fillMaxWidth() else Modifier.wrapContentWidth()) {
        Row(
            modifier = (if (assistant) Modifier.fillMaxWidth() else Modifier.wrapContentWidth())
                .padding(top = if (assistant) 10.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (actionsVisible) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 1. Copy (morphs to green checkmark for 1.5s matching iOS ChatMessageRow!)
                    SfActionIcon(
                        systemName = if (copiedFlash) "checkmark" else "doc.on.doc",
                        label = stringResource(R.string.message_copy),
                        enabled = text.isNotBlank(),
                        selected = copiedFlash,
                        tint = iconTint,
                        activeTint = Color(0xFF22C55E),
                    ) {
                        scope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", text)))
                            copiedFlash = true
                        }
                    }
                    // 2. Share (System Share or Share Card)
                    if (assistant) {
                        SfActionIcon(
                            systemName = "square.and.arrow.up",
                            label = stringResource(R.string.message_share),
                            enabled = text.isNotBlank(),
                            tint = iconTint,
                            activeTint = activeTint,
                        ) {
                            if (onShareCard != null) {
                                onShareCard()
                            } else {
                                try {
                                    context.startActivity(
                                        Intent.createChooser(
                                            Intent(Intent.ACTION_SEND).setType("text/plain")
                                                .putExtra(Intent.EXTRA_TEXT, text),
                                            null,
                                        ),
                                    )
                                } catch (_: ActivityNotFoundException) {
                                    notice = shareUnavailable
                                }
                            }
                        }
                        // 3. Speak Aloud
                        SfActionIcon(
                            systemName = if (speaking) "stop.circle.fill" else "speaker.wave.2",
                            label = if (speaking) "停止朗读" else "朗读回复",
                            enabled = text.isNotBlank(),
                            selected = speaking,
                            tint = iconTint,
                            activeTint = activeTint,
                            onClick = ::toggleSpeak,
                        )
                    }
                    // 4 & 5. Thumbs Up / Thumbs Down (dislike tints orange matching iOS!)
                    if (assistant && onFeedback != null) {
                        SfActionIcon(
                            systemName = if (feedback == "like") "hand.thumbsup.fill" else "hand.thumbsup",
                            label = stringResource(R.string.message_like),
                            enabled = enabled,
                            selected = feedback == "like",
                            tint = iconTint,
                            activeTint = activeTint,
                        ) { onFeedback("like") }
                        SfActionIcon(
                            systemName = if (feedback == "dislike") "hand.thumbsdown.fill" else "hand.thumbsdown",
                            label = stringResource(R.string.message_dislike),
                            enabled = enabled,
                            selected = feedback == "dislike",
                            tint = iconTint,
                            activeTint = Color(0xFFF59E0B),
                        ) { onFeedback("dislike") }
                    }
                    // 6. More (⋯) — houses Regenerate, Modify Style, Replay & Token/Speed stats cleanly!
                    if (assistant) {
                        Box {
                            SfActionIcon(
                                systemName = "ellipsis",
                                label = "更多操作",
                                enabled = text.isNotBlank(),
                                tint = iconTint,
                                activeTint = activeTint,
                            ) { moreOpen = true }
                            DropdownMenu(
                                expanded = moreOpen,
                                onDismissRequest = { moreOpen = false },
                                shape = RoundedCornerShape(18.dp),
                                containerColor = if (DswTheme.colors.isLight) Color(0xFFFCFDFE) else Color(0xFF182030),
                                tonalElevation = 0.dp,
                                shadowElevation = 14.dp,
                            ) {
                                if (onRegenerate != null) {
                                    DropdownMenuItem(
                                        text = { Text("重新生成") },
                                        leadingIcon = { Icon(Icons.Outlined.Refresh, null, Modifier.size(16.dp)) },
                                        onClick = { moreOpen = false; onRegenerate() },
                                    )
                                }
                                if (onModifyStyle != null) {
                                    val isZh = io.github.hakunm.deepseekharness.AppLocale.isChinese(context)
                                    io.github.hakunm.deepseekharness.ui.chat.ResponseModifyStyle.entries.forEach { style ->
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.message_refine_prefix, style.label(isZh))) },
                                            leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp)) },
                                            onClick = { moreOpen = false; onModifyStyle(style) },
                                        )
                                    }
                                }
                                if (onReplay != null) {
                                    DropdownMenuItem(
                                        text = { Text("回放思考过程") },
                                        leadingIcon = { Icon(Icons.Outlined.PlayCircleOutline, null, Modifier.size(16.dp)) },
                                        onClick = { moreOpen = false; onReplay() },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("复制纯文本") },
                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp)) },
                                    onClick = {
                                        moreOpen = false
                                        scope.launch {
                                            clipboard.setClipEntry(
                                                ClipEntry(ClipData.newPlainText("", AndroidLiveVoiceEngine.stripMarkdownForSpeech(text))),
                                            )
                                            copiedFlash = true
                                        }
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("系统文本分享") },
                                    leadingIcon = { Icon(Icons.Outlined.Share, null, Modifier.size(16.dp)) },
                                    onClick = {
                                        moreOpen = false
                                        runCatching {
                                            context.startActivity(
                                                Intent.createChooser(
                                                    Intent(Intent.ACTION_SEND).setType("text/plain")
                                                        .putExtra(Intent.EXTRA_TEXT, text),
                                                    null,
                                                ),
                                            )
                                        }.onFailure { notice = shareUnavailable }
                                    },
                                )
                                val statSummary = buildString {
                                    timestampMillis?.takeIf { it > 0L }?.let {
                                        append(SimpleDateFormat("HH:mm", locale).format(Date(it)))
                                    }
                                    val tok = usage?.total ?: tokens
                                    if (tok != null && tok > 0L) {
                                        if (isNotEmpty()) append(" · ")
                                        append("${compactTokens(tok)} tok")
                                    }
                                    val outTok = usage?.output
                                    val ms = usage?.requestMillis
                                    if (outTok != null && outTok > 0L && ms != null && ms > 200L) {
                                        val tps = outTok * 1000.0 / ms
                                        if (isNotEmpty()) append(" · ")
                                        append(String.format(Locale.US, "%.1f tok/s", tps))
                                    }
                                }
                                if (statSummary.isNotBlank()) {
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text(statSummary, fontSize = 11.sp, color = colors.labelTertiary) },
                                        enabled = false,
                                        onClick = {},
                                    )
                                }
                            }
                        }
                    }
                    if (onEdit != null) {
                        ActionIcon(
                            Icons.Outlined.Edit,
                            stringResource(R.string.message_edit),
                            enabled,
                            tint = iconTint,
                            activeTint = activeTint,
                            onClick = onEdit,
                        )
                    }
                }
            }
            if (assistant) Spacer(Modifier.weight(1f))
        }
        notice?.takeIf { actionsVisible }?.let {
            Text(
                it,
                Modifier.padding(top = 2.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = activeTint,
                fontSize = 11.sp,
            )
        }
        if (assistant && latestReply && actionsVisible) {
            Text(
                text = stringResource(R.string.ai_disclaimer),
                color = colors.labelSecondary.copy(alpha = 0.72f),
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun SfActionIcon(
    systemName: String,
    label: String,
    enabled: Boolean,
    selected: Boolean = false,
    tint: Color,
    activeTint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics {
                this.contentDescription = label
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        io.github.neoruaa.glasmio.icons.SfIcon(
            systemName = systemName,
            contentDescription = label,
            size = 16.dp,
            tint = when {
                !enabled -> tint.copy(alpha = 0.35f)
                selected -> activeTint
                else -> tint
            },
        )
    }
}

@Composable
private fun ActionIcon(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    selected: Boolean = false,
    tint: Color,
    activeTint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics {
                this.contentDescription = label
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            modifier = Modifier.size(17.dp),
            tint = when {
                !enabled -> tint.copy(alpha = 0.35f)
                selected -> activeTint
                else -> tint
            },
        )
    }
}

internal fun compactTokens(tokens: Long): String {
    fun decimal(value: Double) = String.format(Locale.US, "%.1f", value).removeSuffix(".0")
    return when {
        tokens >= 999_950L -> decimal(tokens / 1_000_000.0) + "M"
        tokens >= 1_000L -> decimal(tokens / 1_000.0) + "K"
        else -> tokens.toString()
    }
}
