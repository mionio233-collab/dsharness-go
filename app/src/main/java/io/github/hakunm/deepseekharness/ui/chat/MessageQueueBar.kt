package io.github.hakunm.deepseekharness.ui.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Queue
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.plugins.GoComposerChip
import io.github.hakunm.deepseekharness.shared.chat.ChatQueueState
import io.github.hakunm.deepseekharness.shared.chat.QueueDispatchMode
import io.github.hakunm.deepseekharness.shared.chat.QueuedPrompt
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.glass.DswGlassBadge
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Shared reactive controller for per-session queued follow-up prompts.
 * Backed by pure-Kotlin `:shared-core` [ChatQueueState].
 */
object ChatQueueController {
    data class QueuedPayload(
        val rawText: String = "",
        val attachments: List<io.github.hakunm.deepseekharness.local.LocalAttachment> = emptyList(),
        val attachedFormulas: List<io.github.hakunm.deepseekharness.markdown.AttachedFormula> = emptyList(),
    )

    private val mutable = MutableStateFlow(ChatQueueState())
    private val payloadsByPromptId = java.util.concurrent.ConcurrentHashMap<String, QueuedPayload>()
    val state: StateFlow<ChatQueueState> = mutable.asStateFlow()

    fun enqueue(
        sessionKey: String,
        text: String,
        attachmentCount: Int = 0,
        attachments: List<io.github.hakunm.deepseekharness.local.LocalAttachment> = emptyList(),
        attachedFormulas: List<io.github.hakunm.deepseekharness.markdown.AttachedFormula> = emptyList(),
    ): Boolean {
        val trimmed = text.trim()
        val totalAttachments = maxOf(attachmentCount, attachments.size + attachedFormulas.size)
        if (trimmed.isEmpty() && totalAttachments == 0) return false
        val id = UUID.randomUUID().toString()
        payloadsByPromptId[id] = QueuedPayload(
            rawText = trimmed,
            attachments = attachments,
            attachedFormulas = attachedFormulas,
        )
        val item = QueuedPrompt(
            id = id,
            sessionKey = sessionKey,
            text = trimmed.ifEmpty {
                if (attachedFormulas.isNotEmpty()) "[公式 ×${attachedFormulas.size}]" else "[附件 ×${attachments.size}]"
            },
            createdAtMillis = System.currentTimeMillis(),
            attachmentCount = totalAttachments,
            mode = QueueDispatchMode.QUEUE,
        )
        mutable.update { it.enqueue(item) }
        return true
    }

    fun remove(sessionKey: String, promptId: String) {
        payloadsByPromptId.remove(promptId)
        mutable.update { it.remove(sessionKey, promptId) }
    }

    fun moveUp(sessionKey: String, promptId: String) {
        mutable.update { it.moveUp(sessionKey, promptId) }
    }

    fun moveToFront(sessionKey: String, promptId: String) {
        mutable.update { current ->
            val items = current.forSession(sessionKey)
            val idx = items.indexOfFirst { it.id == promptId }
            if (idx <= 0) return@update current
            var updated = current
            repeat(idx) { updated = updated.moveUp(sessionKey, promptId) }
            updated
        }
    }

    fun migrateSession(fromKey: String, toKey: String) {
        if (fromKey == toKey) return
        mutable.update { current ->
            val sourceItems = current.forSession(fromKey)
            if (sourceItems.isEmpty()) return@update current
            var next = current
            for (item in sourceItems) {
                next = next.remove(fromKey, item.id)
                next = next.enqueue(item.copy(sessionKey = toKey))
            }
            next
        }
    }

    fun peekNext(sessionKey: String): QueuedPrompt? = mutable.value.forSession(sessionKey).firstOrNull()

    fun peekPayload(promptId: String): QueuedPayload? = payloadsByPromptId[promptId]

    fun popNext(sessionKey: String): QueuedPrompt? {
        var popped: QueuedPrompt? = null
        mutable.update { current ->
            val (first, rest) = current.popNext(sessionKey)
            popped = first
            rest
        }
        return popped
    }

    fun takePayload(promptId: String): QueuedPayload =
        payloadsByPromptId.remove(promptId) ?: QueuedPayload()
}

@Composable
internal fun MessageQueueBar(
    items: List<QueuedPrompt>,
    onMoveUp: (String) -> Unit,
    onRemove: (String) -> Unit,
    onSendNow: ((QueuedPrompt) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    DswGlassSurface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        tier = GlassTier.CARD,
        variant = GlassVariant.TINTED,
        cornerRadius = 18.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Queue, null, Modifier.size(15.dp), tint = DswTheme.colors.accent)
                Text(
                    text = stringResource(R.string.queue_pending_header, items.size),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = DswTheme.colors.labelPrimary,
                )
            }
            items.forEachIndexed { index, item ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DswGlassBadge(text = "#${index + 1}", contentColor = DswTheme.colors.accent)
                    io.github.hakunm.deepseekharness.ui.markdown.MathRichText(
                        text = item.text,
                        inkColor = DswTheme.colors.labelPrimary,
                        modifier = Modifier.weight(1f),
                        baseFontSizeSp = 12f,
                        lineHeight = 16.sp,
                        interpretMarkdown = false,
                        detectBareLaTeX = true,
                        compactDisplayMath = true,
                    )
                    if (index > 0) {
                        IconButton(onClick = { onMoveUp(item.id) }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Outlined.ArrowUpward, "上移", Modifier.size(15.dp), tint = DswTheme.colors.labelSecondary)
                        }
                    }
                    if (onSendNow != null) {
                        DswGlassButton(
                            onClick = { onSendNow(item) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(stringResource(R.string.queue_chime_in), fontSize = 11.sp)
                        }
                    }
                    IconButton(onClick = { onRemove(item.id) }, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Outlined.Close, "移除", Modifier.size(15.dp), tint = DswTheme.colors.labelTertiary)
                    }
                }
            }
        }
    }
}

/**
 * Renders schemaVersion = 2 plugin `composerChips` as refractive quick-action capsules above the Composer.
 */
@Composable
internal fun ComposerPluginChipsRow(
    chips: List<GoComposerChip>,
    onSelect: (GoComposerChip) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (chips.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { chip ->
            val icon = when (chip.icon) {
                "code" -> Icons.Outlined.Code
                "terminal" -> Icons.Outlined.Terminal
                "search" -> Icons.Outlined.Search
                "summary" -> Icons.Outlined.Description
                "translate" -> Icons.Outlined.Translate
                "fix" -> Icons.Outlined.Build
                "plan" -> Icons.Outlined.EditNote
                else -> Icons.Outlined.AutoAwesome
            }
            DswGlassButton(
                onClick = { onSelect(chip) },
                variant = GlassVariant.CLEAR,
                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = DswTheme.colors.accent)
                Text(chip.label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
