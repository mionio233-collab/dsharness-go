package io.github.hakunm.deepseekharness.ui

import android.net.Uri
import io.github.hakunm.deepseekharness.local.modelLabel
import io.github.hakunm.deepseekharness.local.reasoningEfforts
import io.github.hakunm.deepseekharness.data.modelLabel
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.BlurredEdgeTreatment
import com.kyant.capsule.ContinuousRoundedRectangle
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import io.github.hakunm.deepseekharness.local.LocalToolCall
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.produceState
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.ModelTraining
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SettingsSuggest
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.data.remoteConversationItems
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.data.tokenUsage
import io.github.hakunm.deepseekharness.local.localDisplayItems
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.ApprovalUiState
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.ChatDisplayItem
import io.github.hakunm.deepseekharness.data.ChatItemKind
import io.github.hakunm.deepseekharness.data.ChatSession
import io.github.hakunm.deepseekharness.data.ChatWorkspace
import io.github.hakunm.deepseekharness.data.RemoteDeliveredFile
import io.github.hakunm.deepseekharness.data.AgentPreset
import io.github.hakunm.deepseekharness.data.ConversationStats
import io.github.hakunm.deepseekharness.data.conversationStats
import io.github.hakunm.deepseekharness.data.sessionStats
import io.github.hakunm.deepseekharness.local.localConversationStats
import io.github.hakunm.deepseekharness.data.CommandDescriptor
import io.github.hakunm.deepseekharness.data.ModelSelection
import io.github.hakunm.deepseekharness.data.ModelView
import io.github.hakunm.deepseekharness.data.PendingApproval
import io.github.hakunm.deepseekharness.data.PendingQuestion
import io.github.hakunm.deepseekharness.data.UserQuestionAnswerItem
import io.github.hakunm.deepseekharness.data.PermissionSelect
import io.github.hakunm.deepseekharness.data.ProcessEntry
import io.github.hakunm.deepseekharness.data.ProcessEntryKind
import io.github.hakunm.deepseekharness.data.TodoItem
import io.github.hakunm.deepseekharness.data.displayItems
import io.github.hakunm.deepseekharness.data.permissionSelect
import io.github.hakunm.deepseekharness.local.LocalTaskMode
import io.github.hakunm.deepseekharness.local.LocalAttachment
import io.github.hakunm.deepseekharness.local.LocalAttachmentStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.CancellationException
import io.github.hakunm.deepseekharness.data.todoItems

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalPhoneSetup(local: LocalModeController, onClose: () -> Unit) {
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val issue = local.taskModeIssue(LocalTaskMode.Phone)
    val isReady = issue == null
    val cardShape = RoundedCornerShape(20.dp)
    val cardBg = if (isLight) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.06f)
    val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.10f)

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.36f),
        dragHandle = null,
    ) {
        io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur()
        io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 6.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.PhoneAndroid, null, Modifier.size(22.dp), tint = accent)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    stringResource(R.string.task_phone),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = DswTheme.colors.labelPrimary,
                                )
                                GlassStatusChip(
                                    text = if (isReady) "已就绪" else "待配置",
                                    ok = isReady,
                                )
                            }
                            Text(
                                stringResource(issue ?: R.string.task_phone_ready),
                                style = MaterialTheme.typography.bodySmall,
                                color = DswTheme.colors.labelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                        onClick = onClose,
                        modifier = Modifier.size(34.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                    }
                }

                // Consent Glass Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(cardBg)
                        .border(0.75.dp, cardBorder, cardShape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                stringResource(R.string.task_phone_consent),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = DswTheme.colors.labelPrimary,
                            )
                            Text(
                                stringResource(R.string.task_phone_safety),
                                style = MaterialTheme.typography.bodySmall,
                                color = DswTheme.colors.labelSecondary,
                                lineHeight = 18.sp,
                            )
                        }
                        io.github.hakunm.deepseekharness.ui.glass.DshSwitch(
                            checked = local.phoneAgentEnabled,
                            onCheckedChange = { local.enablePhoneAgent(it) },
                            enabled = !local.busy || local.phoneAgentEnabled,
                        )
                    }
                    if (local.busy) {
                        io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                            onClick = { local.cancel() },
                            modifier = Modifier.fillMaxWidth().height(42.dp),
                        ) {
                            Text(stringResource(R.string.stop_generating), fontSize = 13.sp)
                        }
                    }
                    if (isReady && local.taskMode != LocalTaskMode.Phone) {
                        io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                            onClick = {
                                local.updateTaskMode(LocalTaskMode.Phone)
                                onClose()
                            },
                            variant = io.github.hakunm.deepseekharness.shared.design.GlassVariant.TINTED,
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                        ) {
                            Text("立即进入手机控制模式", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else if (local.taskMode == LocalTaskMode.Phone) {
                        io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                            onClick = {
                                local.updateTaskMode(LocalTaskMode.Smart)
                                onClose()
                            },
                            modifier = Modifier.fillMaxWidth().height(42.dp),
                        ) {
                            Text("切回普通聊天模式", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                // Liquid Glass Phone Control Controls
                PhoneControlSection(
                    onServiceStatusChanged = local::refreshPhoneStatus,
                    visualAllowed = local.visualAllowed,
                )
            }
        }
    }
}

@Composable
private fun LocalApprovalBanner(
    call: LocalToolCall,
    workspaceName: String,
    onDeny: () -> Unit,
    onAllow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val haptic = LocalHapticFeedback.current
    val normalized = call.name.trim().lowercase(Locale.ROOT)
    val isHighRisk = normalized == "delete_file" || normalized.startsWith("phone_")
    val badgeTint = if (isHighRisk) Color(0xFFEF4444) else accent
    val title = when (normalized) {
        "write_file" -> "写入工作区文件"
        "delete_file" -> "删除工作区文件"
        "create_office_document" -> "生成 Office 交付文档"
        "phone_action", "phone_gesture" -> "执行手机操控动作"
        else -> "工具执行确认 · ${call.name}"
    }
    val icon = when (normalized) {
        "delete_file" -> Icons.Outlined.DeleteOutline
        "create_office_document" -> Icons.Outlined.Description
        "phone_action", "phone_gesture" -> Icons.Outlined.PhoneAndroid
        else -> Icons.Outlined.Edit
    }
    val targetPath = remember(call.arguments) {
        runCatching {
            val obj = Json.parseToJsonElement(call.arguments).jsonObject
            (obj["path"] ?: obj["file_path"] ?: obj["filename"] ?: obj["target"])?.jsonPrimitive?.content
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }
    val detailPreview = remember(call.arguments) {
        call.arguments.replace('\n', ' ').trim().take(220)
    }

    io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
        modifier = modifier,
        tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.FLOATING,
        cornerRadius = 24.dp,
        backdropScope = io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope.FOREGROUND,
        drawShadow = true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(badgeTint.copy(alpha = if (isLight) 0.12f else 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = badgeTint)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = title,
                        color = DswTheme.colors.labelPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "询问模式 · 需你授权后继续",
                        color = DswTheme.colors.labelSecondary,
                        fontSize = 11.5.sp,
                    )
                }
                if (isHighRisk) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFFEF4444).copy(alpha = if (isLight) 0.12f else 0.22f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text("高危", color = Color(0xFFEF4444), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (workspaceName.isNotBlank() || !targetPath.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isLight) Color(0xFF0F172A).copy(alpha = 0.045f) else Color.White.copy(alpha = 0.07f))
                        .padding(horizontal = 11.dp, vertical = 7.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(14.dp), tint = accent)
                    Text(
                        text = workspaceName,
                        color = DswTheme.colors.labelPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    if (!targetPath.isNullOrBlank()) {
                        Text("/", color = DswTheme.colors.labelTertiary, fontSize = 12.sp)
                        Text(
                            text = targetPath,
                            color = DswTheme.colors.labelPrimary.copy(alpha = 0.86f),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (detailPreview.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isLight) Color(0xFF0F172A).copy(alpha = 0.036f) else Color.White.copy(alpha = 0.06f))
                        .border(
                            0.7.dp,
                            DswTheme.colors.labelPrimary.copy(alpha = if (isLight) 0.06f else 0.09f),
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 11.dp, vertical = 8.5.dp),
                ) {
                    Text(
                        text = detailPreview,
                        color = DswTheme.colors.labelPrimary.copy(alpha = 0.84f),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (isLight) Color(0xFF0F172A).copy(alpha = 0.065f) else Color.White.copy(alpha = 0.11f))
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDeny()
                        }
                        .padding(vertical = 10.5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.deny),
                        color = if (isHighRisk) Color(0xFFEF4444) else DswTheme.colors.labelPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(badgeTint)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onAllow()
                        }
                        .padding(vertical = 10.5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "允许本次",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun AttachmentChips(attachments: List<LocalAttachment>, onRemove: ((LocalAttachment) -> Unit)? = null) {
    if (attachments.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        attachments.forEach { attachment ->
            Surface(shape = RoundedCornerShape(12.dp), color = DswTheme.colors.selectorFill) {
                Row(Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Description, null, Modifier.size(18.dp))
                    Text(attachment.name, Modifier.widthIn(max = 180.dp).padding(horizontal = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                    if (onRemove != null) {
                        IconButton(onClick = { onRemove(attachment) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.Close, stringResource(R.string.attachment_remove, attachment.name), Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

/** 官方 formatTokens：大数按 K/M 缩写。 */
private fun formatTokens(value: Long): String = when {
    value >= 1_000_000L -> String.format(java.util.Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000L -> String.format(java.util.Locale.US, "%.1fK", value / 1_000.0)
    else -> value.toString()
}

@Composable
fun ChatScreen(
    state: HarnessState,
    viewModel: HarnessViewModel,
    wide: Boolean,
    newSessionRequest: Int = 0,
    onOpenSettings: () -> Unit = {},
    onOpenAppearanceSettings: () -> Unit = onOpenSettings,
    onOpenMultimodalSettings: () -> Unit = onOpenSettings,
    onOpenFiles: () -> Unit = {},
    onOpenPlugins: () -> Unit = {},
    local: LocalModeController? = null,
    onOpenLocalConfig: () -> Unit = {},
    onConnect: () -> Unit,
    /** 联机模式下头像菜单的“切回本地 API 模式”；本地界面不传。 */
    onSwitchToLocal: (() -> Unit)? = null,
    /** 仅手机本地模式下显示的实时语音入口；电脑端联机模式不传。 */
    onOpenLiveVoice: (() -> Unit)? = null,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(local, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            local?.observePhoneReadiness()
        }
    }
    var showAutomation by remember { mutableStateOf(false) }
    var showDesktopPlugins by remember { mutableStateOf(false) }
    var showGoPlugins by remember { mutableStateOf(false) }
    var sidebarOpen by remember { mutableStateOf(false) }
    val openPlugins = { if (local == null && state.connected) showGoPlugins = true else onOpenPlugins() }
    if (showGoPlugins) {
        io.github.hakunm.deepseekharness.ui.glass.LiquidGlassSceneHost(
            baseColor = DswTheme.colors.bgBase,
            enabled = DswTheme.glass.isLiquidGlassActive && !DswTheme.glass.reduceTransparency,
            ambientBackdrop = {
                io.github.hakunm.deepseekharness.ui.glass.LiquidGlassAmbientBackdrop(Modifier.fillMaxSize())
            },
            sceneContent = {
                CommunityPluginsScreen(onBack = { showGoPlugins = false }, onOpenDesktop = { showGoPlugins = false; showDesktopPlugins = true })
            },
        )
        return
    }
    if (local == null && state.connected && (showAutomation || showDesktopPlugins)) {
        io.github.hakunm.deepseekharness.ui.glass.LiquidGlassSceneHost(
            baseColor = DswTheme.colors.bgBase,
            enabled = DswTheme.glass.isLiquidGlassActive && !DswTheme.glass.reduceTransparency,
            ambientBackdrop = {
                io.github.hakunm.deepseekharness.ui.glass.LiquidGlassAmbientBackdrop(Modifier.fillMaxSize())
            },
            sceneContent = {
                Box(Modifier.fillMaxSize()) {
                    DesktopFeaturesScreen(viewModel, if (showDesktopPlugins) "plugins" else "automations",
                        onBack = { showAutomation = false; showDesktopPlugins = false },
                        onMenu = { sidebarOpen = true },
                        onOpenSession = { id -> viewModel.selectSession(id); showAutomation = false; showDesktopPlugins = false })
                    if (sidebarOpen) SidebarDrawer(
                        state, viewModel,
                        onCreate = { viewModel.selectSession(null); showAutomation = false; showDesktopPlugins = false; sidebarOpen = false },
                        onManageWorkspaces = { showAutomation = false; showDesktopPlugins = false; sidebarOpen = false },
                        onOpenSettings = { sidebarOpen = false; onOpenSettings() },
                        onOpenFiles = { sidebarOpen = false; onOpenFiles() },
                        onOpenPlugins = { sidebarOpen = false; showAutomation = false; showDesktopPlugins = false; showGoPlugins = true },
                        onOpenAutomation = { sidebarOpen = false; showDesktopPlugins = false; showAutomation = true },
                        onConnect = onConnect, onSwitchToLocal = onSwitchToLocal,
                        onClose = { sidebarOpen = false },
                        onSessionSelected = { sidebarOpen = false; showAutomation = false; showDesktopPlugins = false },
                    )
                }
            },
        )
        androidx.activity.compose.BackHandler(sidebarOpen) { sidebarOpen = false }
        return
    }
    if (showAutomation && local != null) {
        io.github.hakunm.deepseekharness.ui.glass.LiquidGlassSceneHost(
            baseColor = DswTheme.colors.bgBase,
            enabled = DswTheme.glass.isLiquidGlassActive && !DswTheme.glass.reduceTransparency,
            ambientBackdrop = {
                io.github.hakunm.deepseekharness.ui.glass.LiquidGlassAmbientBackdrop(Modifier.fillMaxSize())
            },
            sceneContent = {
                AutomationTasksScreen(local, onBack = { showAutomation = false }, onOpenChat = { showAutomation = false })
            },
        )
        return
    }
    var workspaceSheet by remember { mutableStateOf(false) }
    var rightInspectorOpen by rememberSaveable { mutableStateOf(false) }
    var workbenchNotice by remember { mutableStateOf<String?>(null) }
    var activeSharePayload by remember { mutableStateOf<io.github.hakunm.deepseekharness.ui.share.ShareCardPayload?>(null) }
    val chatContext = LocalContext.current
    val chatScope = rememberCoroutineScope()
    val deepSeekImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            chatScope.launch {
                val res = runCatching {
                    val parsed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        io.github.hakunm.deepseekharness.ui.workspace.DeepSeekArchiveReader.readFromUri(chatContext, uri)
                    }
                    val targetLocal = local ?: LocalModeController.get(chatContext.applicationContext)
                    targetLocal.importConversations(parsed)
                }
                workbenchNotice = res.fold(
                    onSuccess = { count -> if (count > 0) "已导入 $count 个 DeepSeek 对话" else "未在文件中找到可导入的对话" },
                    onFailure = { err -> "导入失败：${err.message}" },
                )
            }
        }
    }
    LaunchedEffect(workbenchNotice) {
        if (workbenchNotice != null) {
            delay(3200)
            workbenchNotice = null
        }
    }
    androidx.activity.compose.BackHandler(rightInspectorOpen) { rightInspectorOpen = false }
    androidx.activity.compose.BackHandler(sidebarOpen) { sidebarOpen = false }
    val selected = state.selectedSessionId.takeUnless { local != null && (local.active || !state.connected) }
    val activeSubagents = remember(state.sessions, selected) {
        state.sessions
            .filter { it.origin == "subagent" || (selected != null && it.parentSessionId == selected) }
            .map {
                io.github.hakunm.deepseekharness.shared.chat.SubagentNode(
                    sessionId = it.id,
                    title = it.title.orEmpty(),
                    parentSessionId = it.parentSessionId,
                    running = it.running,
                    updatedAtMillis = it.updatedAt,
                )
            }
    }
    val activeTimelineEvents = remember(local?.active, local?.messages, local?.busy, local?.toolEvents, state.history, state.liveChat, selected) {
        val localMode = local != null && (local.active || !state.connected)
        buildList {
            if (localMode) {
                val msgs = local.messages
                msgs.forEachIndexed { idx, msg ->
                    when (msg.role) {
                        "user" -> add(
                            io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineEvent(
                                id = "lu-$idx",
                                kind = io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.USER,
                                title = "用户提问",
                                detail = msg.content.trim().take(120),
                                timestampMillis = msg.timestampMillis,
                            ),
                        )
                        "assistant" -> {
                            val r = msg.reasoningContent?.trim().orEmpty()
                            if (r.isNotBlank()) {
                                add(
                                    io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineEvent(
                                        id = "lr-$idx",
                                        kind = io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.THINKING,
                                        title = "深度思考推理",
                                        detail = r.lineSequence().firstOrNull { it.isNotBlank() }?.take(100) ?: r.take(100),
                                        timestampMillis = msg.timestampMillis,
                                        statusBadge = "共 ${r.length} 字推理链路",
                                        active = local.busy && idx == msgs.lastIndex && msg.content.isBlank(),
                                    ),
                                )
                            }
                            msg.toolCallsJson?.let { raw ->
                                runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonArray }.getOrNull()?.forEachIndexed { tIdx, el ->
                                    val fn = el.jsonObject["function"]?.jsonObject
                                    val name = fn?.get("name")?.jsonPrimitive?.contentOrNull ?: "tool"
                                    val args = fn?.get("arguments")?.jsonPrimitive?.contentOrNull.orEmpty()
                                    add(
                                        io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineEvent(
                                            id = "lt-$idx-$tIdx",
                                            kind = io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.TOOL,
                                            title = "工具调用 · $name",
                                            detail = args.replace('\n', ' ').take(100),
                                            timestampMillis = msg.timestampMillis,
                                        ),
                                    )
                                }
                            }
                            if (msg.attachments.isNotEmpty()) {
                                add(
                                    io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineEvent(
                                        id = "lf-$idx",
                                        kind = io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.FILE,
                                        title = "交付了 ${msg.attachments.size} 个文件",
                                        detail = msg.attachments.joinToString(" · ") { it.name },
                                        timestampMillis = msg.timestampMillis,
                                    ),
                                )
                            }
                            if (msg.content.isNotBlank() || msg.interrupted || msg.runStatus != null) {
                                val tok = msg.usage?.total ?: msg.usageTokens
                                val statusStr = buildString {
                                    append(
                                        when {
                                            local.busy && idx == msgs.lastIndex -> "生成中"
                                            msg.interrupted || msg.runStatus == "stopped" -> "已中断"
                                            else -> "已完成"
                                        },
                                    )
                                    if (tok != null && tok > 0L) append(" · ${formatTokens(tok)} tok")
                                }
                                add(
                                    io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineEvent(
                                        id = "la-$idx",
                                        kind = if (msg.interrupted) io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.ERROR else io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.REPLY,
                                        title = if (msg.interrupted) "回复中断" else "助手回复",
                                        detail = msg.content.trim().take(120),
                                        timestampMillis = msg.timestampMillis,
                                        durationMillis = msg.elapsedMillis,
                                        statusBadge = statusStr,
                                        active = local.busy && idx == msgs.lastIndex,
                                    ),
                                )
                            }
                        }
                    }
                }
            } else {
                val remoteItems = (state.history?.displayItems().orEmpty() +
                    state.liveChat?.takeIf { it.sessionId == selected }?.displayItems().orEmpty())
                remoteItems.forEachIndexed { idx, item ->
                    val kind = when (item.kind) {
                        ChatItemKind.USER -> io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.USER
                        ChatItemKind.REASONING -> io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.THINKING
                        ChatItemKind.TOOL -> io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.TOOL
                        ChatItemKind.ASSISTANT -> io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.REPLY
                        else -> io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineKind.REPLY
                    }
                    add(
                        io.github.hakunm.deepseekharness.ui.shell.WorkbenchTimelineEvent(
                            id = "rm-$idx-${item.id}",
                            kind = kind,
                            title = item.title?.ifBlank { null } ?: when (item.kind) {
                                ChatItemKind.USER -> "用户提问"
                                ChatItemKind.REASONING -> "深度思考推理"
                                ChatItemKind.TOOL -> "工具调用"
                                else -> "助手回复"
                            },
                            detail = item.body.trim().take(120),
                            timestampMillis = item.timestampMillis,
                            active = item.streaming,
                        ),
                    )
                }
            }
        }
    }
    val activeWorkspaceLabel = if (local != null && (local.active || !state.connected)) {
        local.activeWorkspace
    } else {
        state.sessions.find { it.id == selected }?.workspaceTitle
            ?: state.chatWorkspaces.firstOrNull()?.title
    }
    val isCurrentDark = !DswTheme.colors.isLight
    val shareCurrentSnapshot: () -> Unit = {
        val localMode = local != null && (local.active || !state.connected)
        val title = if (localMode) local.currentTitle.ifBlank { "对话分享" }
        else state.sessions.find { it.id == selected }?.title?.ifBlank { null } ?: "对话分享"
        val modelLabel = if (localMode) {
            local.localModel?.name ?: local.model.orEmpty()
        } else {
            state.history?.displayItems().orEmpty().lastOrNull { !it.turnUsage?.model.isNullOrBlank() }?.turnUsage?.model.orEmpty()
        }
        val turns = buildList {
            if (localMode) {
                var pendingQ = ""
                var pendingReasoning = ""
                var pendingTools = 0
                local.messages.forEach { m ->
                    when (m.role) {
                        "user" -> {
                            pendingQ = m.content
                            pendingReasoning = ""
                            pendingTools = 0
                        }
                        "assistant" -> {
                            if (!m.reasoningContent.isNullOrBlank()) pendingReasoning = m.reasoningContent
                            val cleanAnswer = io.github.hakunm.deepseekharness.local.deliveredReplyText(m)
                            if (cleanAnswer.isNotBlank()) {
                                add(
                                    io.github.hakunm.deepseekharness.ui.share.ShareTurnItem(
                                        question = pendingQ,
                                        reasoning = pendingReasoning,
                                        toolSummary = if (pendingTools > 0) "执行了 $pendingTools 次工具调用" else "",
                                        answer = cleanAnswer,
                                        elapsedSeconds = ((m.elapsedMillis ?: 0L) / 1000L).toInt(),
                                    ),
                                )
                                pendingQ = ""
                                pendingReasoning = ""
                                pendingTools = 0
                            }
                        }
                        "tool" -> pendingTools++
                    }
                }
            } else {
                var pendingQ = ""
                var pendingReasoning = ""
                var pendingTools = 0
                state.history?.displayItems().orEmpty().forEach { item ->
                    when (item.kind) {
                        ChatItemKind.USER -> {
                            pendingQ = item.body
                            pendingReasoning = ""
                            pendingTools = 0
                        }
                        ChatItemKind.REASONING -> pendingReasoning = item.body
                        ChatItemKind.TOOL -> pendingTools++
                        ChatItemKind.ASSISTANT -> if (item.body.isNotBlank()) {
                            add(
                                io.github.hakunm.deepseekharness.ui.share.ShareTurnItem(
                                    question = pendingQ,
                                    reasoning = item.reasoningBody ?: pendingReasoning,
                                    toolSummary = if (pendingTools > 0) "执行了 $pendingTools 次工具调用" else "",
                                    answer = item.body,
                                ),
                            )
                            pendingQ = ""
                            pendingReasoning = ""
                            pendingTools = 0
                        }
                        else -> {}
                    }
                }
            }
        }
        if (turns.isEmpty()) {
            workbenchNotice = "当前会话暂无可分享内容"
        } else {
            val totalSec = turns.sumOf { it.elapsedSeconds }
            val toolCount = if (localMode) local.messages.count { it.role == "tool" }
            else state.history?.displayItems().orEmpty().count { it.kind == ChatItemKind.TOOL }
            val fileCount = if (localMode) local.messages.sumOf { it.attachments.size } else 0
            val stats = buildList {
                if (toolCount > 0) add(io.github.hakunm.deepseekharness.ui.share.ShareProcessStat("运行命令", toolCount, "tool"))
                if (fileCount > 0) add(io.github.hakunm.deepseekharness.ui.share.ShareProcessStat("查看文件", fileCount, "file"))
            }
            activeSharePayload = io.github.hakunm.deepseekharness.ui.share.ShareCardPayload(
                title = title,
                modelName = modelLabel,
                elapsedLabel = if (totalSec > 0) "$totalSec 秒" else "",
                stepsLabel = if (turns.size + toolCount > 1) "${turns.size + toolCount} 步" else "",
                processStats = stats,
                turns = turns,
            )
        }
    }
    val openWorkbench = { rightInspectorOpen = !rightInspectorOpen }
    val chatRootFocusManager = LocalFocusManager.current
    val chatRootKeyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(sidebarOpen) {
        if (sidebarOpen) {
            chatRootFocusManager.clearFocus()
            chatRootKeyboard?.hide()
        }
    }
    // Narrow conversation view: system back opens the session drawer instead of leaving the app.
    androidx.activity.compose.BackHandler(enabled = !wide && !sidebarOpen && !rightInspectorOpen && selected != null) { sidebarOpen = true }
    LaunchedEffect(newSessionRequest) {
        if (newSessionRequest > 0) {
            if (local != null && (local.active || !state.connected)) local.newSession()
            else viewModel.selectSession(null)
        }
    }
    Box(Modifier.fillMaxSize()) {
    GoChatBackground(Modifier.matchParentSize())
    if (wide) {
        Row(Modifier.fillMaxSize()) {
            SessionPane(
                state,
                viewModel,
                {
                    if (local != null && (local.active || !state.connected)) local.newSession()
                    else viewModel.selectSession(null)
                },
                { workspaceSheet = true },
                Modifier.width(288.dp).fillMaxHeight(),
                onOpenSettings = onOpenSettings,
                onOpenFiles = onOpenFiles,
                onOpenPlugins = openPlugins,
                onOpenAutomation = { showAutomation = true },
                onConnect = onConnect,
                onSwitchToLocal = onSwitchToLocal,
                local = local,
            )
            VerticalDivider(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant)
            if (selected == null) {
                HeroScreen(state, viewModel, null, { workspaceSheet = true }, Modifier.weight(1f).fillMaxHeight(), local = local, onOpenLocalConfig = onOpenLocalConfig, onOpenWorkbench = openWorkbench, onOpenLiveVoice = onOpenLiveVoice)
            } else {
                ChatDetail(state, viewModel, null, Modifier.weight(1f).fillMaxHeight(), onOpenWorkbench = openWorkbench)
            }
            AnimatedVisibility(visible = rightInspectorOpen) {
                Row(Modifier.fillMaxHeight()) {
                    VerticalDivider(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant)
                    io.github.hakunm.deepseekharness.ui.shell.RightInspectorPane(
                        workspaceName = activeWorkspaceLabel,
                        remoteConnected = selected != null && state.connected,
                        subagents = activeSubagents,
                        timelineEvents = activeTimelineEvents,
                        onClose = { rightInspectorOpen = false },
                        onOpenFiles = onOpenFiles,
                        onOpenPlugins = openPlugins,
                        onOpenAppearanceSettings = onOpenAppearanceSettings,
                        onShareSnapshot = shareCurrentSnapshot,
                        onImportDeepSeekChat = { deepSeekImporter.launch(arrayOf("application/json", "application/zip", "*/*")) },
                        onSendRemoteTerminalCommand = if (selected != null && state.connected) ({ cmd -> viewModel.sendMessage(cmd, false) }) else null,
                        onSelectSubagent = if (state.connected) ({ sid -> viewModel.selectSession(sid) }) else null,
                        modifier = Modifier.width(332.dp).fillMaxHeight(),
                    )
                }
            }
        }
    } else {
        // Exact iOS MainShellView full-screen interactive push-card drawer (`44dp` rounded main card + edge swipe)!
        val inspectorBlurred = rightInspectorOpen && !DswTheme.glass.reduceTransparency
        val inspectorBlurRadius by animateDpAsState(
            targetValue = if (inspectorBlurred) 12.dp else 0.dp,
            animationSpec = tween(200),
            label = "inspector-blur",
        )
        val inspectorScale by animateFloatAsState(
            targetValue = if (inspectorBlurred && !DswTheme.glass.reduceMotion) 0.985f else 1f,
            animationSpec = tween(200),
            label = "inspector-scale",
        )
        Box(Modifier.fillMaxSize()) {
            io.github.hakunm.deepseekharness.ui.shell.DshPushCardDrawerHost(
                isOpen = sidebarOpen,
                onOpenChange = { sidebarOpen = it },
                gesturesEnabled = !rightInspectorOpen && !workspaceSheet,
                drawerContent = {
                    io.github.hakunm.deepseekharness.ui.shell.DshFullScreenDrawerContent(
                        state = state,
                        viewModel = viewModel,
                        onCreate = {
                            if (local != null && (local.active || !state.connected)) local.newSession()
                            else viewModel.selectSession(null)
                        },
                        onManageWorkspaces = { workspaceSheet = true },
                        onOpenSettings = onOpenSettings,
                        onOpenFiles = onOpenFiles,
                        onOpenPlugins = openPlugins,
                        onOpenAutomation = { showAutomation = true },
                        onOpenMultimodal = onOpenMultimodalSettings,
                        onConnect = onConnect,
                        onSwitchToLocal = onSwitchToLocal,
                        onClose = { sidebarOpen = false },
                        local = local,
                    )
                },
                mainContent = {
                    val contentMod = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = inspectorScale
                            scaleY = inspectorScale
                        }
                        .then(
                            if (inspectorBlurRadius > 0.5.dp) Modifier.blur(inspectorBlurRadius, BlurredEdgeTreatment.Rectangle)
                            else Modifier,
                        )
                    if (selected == null) {
                        HeroScreen(
                            state = state,
                            viewModel = viewModel,
                            onOpenSidebar = { sidebarOpen = true },
                            onManageWorkspaces = { workspaceSheet = true },
                            modifier = contentMod,
                            local = local,
                            onOpenLocalConfig = onOpenLocalConfig,
                            onOpenWorkbench = openWorkbench,
                            onOpenAutomation = { showAutomation = true },
                            onOpenLiveVoice = onOpenLiveVoice,
                        )
                    } else {
                        ChatDetail(
                            state = state,
                            viewModel = viewModel,
                            onOpenSidebar = { sidebarOpen = true },
                            modifier = contentMod,
                            onOpenWorkbench = openWorkbench,
                        )
                    }
                },
            )
            if (rightInspectorOpen) {
                io.github.hakunm.deepseekharness.ui.shell.RightInspectorOverlay(
                    workspaceName = activeWorkspaceLabel,
                    remoteConnected = selected != null && state.connected,
                    subagents = activeSubagents,
                    timelineEvents = activeTimelineEvents,
                    onClose = { rightInspectorOpen = false },
                    onOpenFiles = onOpenFiles,
                    onOpenPlugins = openPlugins,
                    onOpenAppearanceSettings = onOpenAppearanceSettings,
                    onShareSnapshot = shareCurrentSnapshot,
                    onImportDeepSeekChat = { deepSeekImporter.launch(arrayOf("application/json", "application/zip", "*/*")) },
                    onSendRemoteTerminalCommand = if (selected != null && state.connected) ({ cmd -> viewModel.sendMessage(cmd, false) }) else null,
                    onSelectSubagent = if (state.connected) ({ sid -> viewModel.selectSession(sid) }) else null,
                )
            }
        }
    }
    workbenchNotice?.let { note ->
        io.github.hakunm.deepseekharness.ui.glass.DswGlassBadge(
            text = note,
            dotColor = DswTheme.colors.accent,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp),
        )
    }
    if (!sidebarOpen && !rightInspectorOpen && !workspaceSheet) GoPetOverlay(
        working = local?.busy == true || state.liveChat != null || state.sessions.any { it.running },
        waitingApproval = local?.pendingApproval != null || state.approvalState is ApprovalUiState.Pending || state.pendingQuestions.isNotEmpty(),
        modifier = Modifier.matchParentSize(),
    )
    }
    activeSharePayload?.let { payload ->
        io.github.hakunm.deepseekharness.ui.share.DshShareCardSheet(
            payload = payload,
            onDismiss = { activeSharePayload = null },
            onContinueChat = { activeSharePayload = null },
        )
    }
    if (workspaceSheet) {
        if (local != null && (local.active || !state.connected)) {
            LocalWorkspaceSheet(local) { workspaceSheet = false }
        } else WorkspaceManagementSheet(state, viewModel) { workspaceSheet = false }
    }
}

/**
 * 官方 Hero：鱼形标记（34px，裸字形）+ hero.headline「探索未至之境」+ hero.preview「预览版」徽标，
 * 下方 heroWorkspaceRow（工作区 chip + Agent 预设 chip），底部为官方 Composer。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun HeroScreen(
    state: HarnessState,
    viewModel: HarnessViewModel,
    onOpenSidebar: (() -> Unit)?,
    onManageWorkspaces: () -> Unit,
    modifier: Modifier,
    local: LocalModeController? = null,
    onOpenLocalConfig: () -> Unit = {},
    onOpenWorkbench: () -> Unit = {},
    onOpenAutomation: () -> Unit = {},
    onOpenLiveVoice: (() -> Unit)? = null,
) {
    val colors = DswTheme.colors
    val radius = DswTheme.radius
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val openAccount = LocalAccountNavigation.current
    val signedInAccount by io.github.hakunm.deepseekharness.data.AccountStore.current.collectAsState()
    val isTemporaryChat = local?.isTemporaryChat == true
    var composerFocused by remember { mutableStateOf(false) }
    val draftKey = local?.draftKey() ?: "remote_hero"
    var remotePrompt by remember { mutableStateOf("") }
    val currentDraft = local?.draftFor(draftKey)
    val prompt = currentDraft?.text ?: remotePrompt
    val attachments = currentDraft?.attachments.orEmpty()
    val attachedFormulas = currentDraft?.attachedFormulas.orEmpty()
    val editIndex = currentDraft?.editIndex
    fun updatePrompt(newText: String) {
        if (local != null) local.updateDraft(draftKey) { it.copy(text = newText) }
        else remotePrompt = newText
    }
    fun updateAttachments(newAttachments: List<LocalAttachment>) {
        if (local != null) local.updateDraft(draftKey) { it.copy(attachments = newAttachments) }
    }
    var inspectingFormula by remember { mutableStateOf<io.github.hakunm.deepseekharness.markdown.AttachedFormula?>(null) }
    var selectedPlace by remember { mutableStateOf<io.github.hakunm.deepseekharness.voice.PlaceCardItem?>(null) }
    var replayPayload by remember { mutableStateOf<io.github.hakunm.deepseekharness.ui.share.ShareCardPayload?>(null) }
    var workspaceMenu by remember { mutableStateOf(false) }
    var presetMenu by remember { mutableStateOf(false) }
    var showModelPopover by remember { mutableStateOf(false) }
    var modelSheet by remember { mutableStateOf(false) }
    var newModelSheet by remember { mutableStateOf(false) }
    var topRightBlurPulse by remember { mutableStateOf(false) }
    var localWorkspaceSheet by remember { mutableStateOf(false) }
    var phoneSetup by remember { mutableStateOf(false) }
    var permissionSetup by remember { mutableStateOf(false) }
    var newWorkspaceDialog by remember { mutableStateOf(false) }
    var heroThemeSheet by remember { mutableStateOf(false) }
    var workspaceId by remember(state.chatWorkspaces) {
        mutableStateOf(state.chatWorkspaces.firstOrNull()?.id.orEmpty())
    }
    var presetId by remember(state.agentPresets) {
        mutableStateOf(state.agentPresets.firstOrNull { it.isDefault && it.available }?.id.orEmpty())
    }
    val catalog = state.modelCatalog
    val permissionCatalog = state.permissionCatalog
    val firstCatalogGroup = catalog?.groups?.firstOrNull()
    var selectedModel by remember(catalog) {
        mutableStateOf(catalog?.current ?: firstCatalogGroup?.models?.firstOrNull()?.let { model ->
            ModelSelection(firstCatalogGroup.id, model.id, model.reasoning?.defaultEffort)
        })
    }
    var selectedPermission by remember(permissionCatalog) {
        mutableStateOf(permissionCatalog?.defaultPreset)
    }
    LaunchedEffect(local, state.connected, catalog, permissionCatalog) {
        if (local == null && state.connected && (catalog == null || permissionCatalog == null)) {
            viewModel.refreshNewSessionCatalogs()
        }
    }
    val workspace = state.chatWorkspaces.find { it.id == workspaceId }
    val preset = state.agentPresets.find { it.id == presetId }
    val canWrite = "chat.write" in state.device?.scopes.orEmpty()
    val canStart = workspace != null && prompt.isNotBlank() && !state.busy && canWrite
    val selectedModelView = selectedModel?.let { selection ->
        catalog?.groups?.firstOrNull { it.id == selection.provider }
            ?.models?.firstOrNull { it.id == selection.model }
    }

    val showHeroCopy = local?.active != true || local.messages.isEmpty()
    val localListState = rememberLazyListState()
    val localScope = rememberCoroutineScope()
    val scrolledUnder by remember(showHeroCopy, localListState) {
        derivedStateOf {
            !showHeroCopy && (localListState.firstVisibleItemIndex > 0 || localListState.firstVisibleItemScrollOffset > 8)
        }
    }
    val canScrollForwardLocal by remember(localListState) {
        derivedStateOf { localListState.canScrollForward }
    }
    var localBottomDockHeightPx by remember { mutableIntStateOf(0) }
    val localDensity = LocalDensity.current
    val navBottomInsets = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val localDynamicBottomPad = with(localDensity) {
        if (localBottomDockHeightPx > 0) localBottomDockHeightPx.toDp() + 18.dp else navBottomInsets + 104.dp
    }

    // Default pinned to the very bottom unless user manually drags upward!
    var localAutoFollowBottom by remember(local?.currentId) { mutableStateOf(true) }
    val localUserScrollGuard = remember(local?.currentId) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
            ): androidx.compose.ui.geometry.Offset {
                if (source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput && available.y > 2f) {
                    localAutoFollowBottom = false
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    LaunchedEffect(localListState.isScrollInProgress, localListState.canScrollForward) {
        if (!localListState.isScrollInProgress && !localListState.canScrollForward) {
            localAutoFollowBottom = true
        }
    }
    val localLastMsg = local?.messages?.lastOrNull()
    val localFollowSignature = remember(
        local?.messages?.size,
        localLastMsg?.content?.length,
        localLastMsg?.reasoningContent?.length,
        localLastMsg?.attachments?.size,
        local?.busy,
        local?.toolEvents?.size,
        local?.error,
    ) {
        listOf(
            local?.messages?.size ?: 0,
            localLastMsg?.content?.length ?: 0,
            localLastMsg?.reasoningContent?.length ?: 0,
            localLastMsg?.attachments?.size ?: 0,
            if (local?.busy == true) 1 else 0,
            local?.toolEvents?.size ?: 0,
            if (local?.error != null) 1 else 0,
        )
    }
    LaunchedEffect(local?.currentId, showHeroCopy) {
        if (!showHeroCopy) {
            localAutoFollowBottom = true
            localListState.snapToVeryBottom()
        }
    }
    LaunchedEffect(localFollowSignature, localAutoFollowBottom, showHeroCopy) {
        if (!showHeroCopy && localAutoFollowBottom) {
            localListState.snapToVeryBottom()
        }
    }

    val headerBrand = remember(local?.localModel, local?.provider, local?.model, selectedModel, selectedModelView) {
        if (local != null && (local.active || !state.connected)) {
            local.localModel?.let { BrandResolver.forModel(it.id, it.name, providerName = it.template) }
                ?: BrandResolver.forModel(
                    modelId = local.model,
                    modelName = local.provider?.modelLabel(local.model.orEmpty())?.name,
                    providerId = local.provider?.id.orEmpty(),
                    providerName = local.provider?.name.orEmpty(),
                    endpoint = local.provider?.baseUrl.orEmpty(),
                )
        } else {
            BrandResolver.forModel(
                modelId = selectedModel?.model,
                modelName = selectedModelView?.name,
                providerId = selectedModel?.provider.orEmpty(),
            )
        }
    }
    val headerModelShort = remember(local?.localModel, local?.provider, local?.model, selectedModel, selectedModelView) {
        if (local != null && (local.active || !state.connected)) {
            local.localModel?.name
                ?: local.model?.takeIf { it.isNotBlank() }?.let { io.github.hakunm.deepseekharness.ui.chat.shortModelDisplayName(local.provider?.modelLabel(it)?.name ?: it) }
                ?: "选择模型"
        } else {
            selectedModelView?.name?.let { io.github.hakunm.deepseekharness.ui.chat.shortModelDisplayName(it) }
                ?: selectedModel?.model?.let { io.github.hakunm.deepseekharness.ui.chat.shortModelDisplayName(it) }
                ?: "选择模型"
        }
    }
    val headerEffortShort = remember(local?.localModel, local?.effort, selectedModel) {
        if (local != null && (local.active || !state.connected)) {
            if (local.localModel != null || local.model.isNullOrBlank()) null
            else io.github.hakunm.deepseekharness.ui.chat.reasoningStopFor(local.effort).shortLabel
        } else {
            selectedModel?.reasoningEffort?.takeIf { it.isNotBlank() }?.let {
                io.github.hakunm.deepseekharness.ui.chat.reasoningStopFor(it).shortLabel
            }
        }
    }
    val headerTitle = when {
        local?.active == true && local.messages.isNotEmpty() -> local.currentTitle.ifBlank { "本机对话" }
        else -> ""
    }
    val headerStatusText = when {
        local?.busy == true -> "生成中"
        local != null && (local.active || !state.connected) -> "本机"
        state.connected -> "已连接"
        else -> "离线"
    }
    val headerStatusDot = when {
        local?.busy == true -> colors.accent
        local != null && (local.active || !state.connected) -> Color(0xFF22C55E)
        state.connected -> colors.accent
        else -> colors.warning
    }
    val openModelSelector: () -> Unit = {
        if (local != null) modelSheet = true else newModelSheet = true
    }
    var replySharePayload by remember { mutableStateOf<io.github.hakunm.deepseekharness.ui.share.ShareCardPayload?>(null) }
    replySharePayload?.let { payload ->
        io.github.hakunm.deepseekharness.ui.share.DshShareCardSheet(
            payload = payload,
            onDismiss = { replySharePayload = null },
            onContinueChat = { replySharePayload = null },
        )
    }
    replayPayload?.let { payload ->
        io.github.hakunm.deepseekharness.ui.share.DshConversationReplayDialog(
            payload = payload,
            onDismiss = { replayPayload = null },
            onContinueChat = { replayPayload = null },
        )
    }
    selectedPlace?.let { place ->
        io.github.hakunm.deepseekharness.ui.voice.PlaceNavigationBottomSheet(
            place = place,
            dark = !DswTheme.colors.isLight,
            onDismiss = { selectedPlace = null },
        )
    }
    inspectingFormula?.let { formula ->
        io.github.hakunm.deepseekharness.ui.markdown.FormulaInspectSheet(
            formula = formula,
            onDismiss = { inspectingFormula = null },
            onRemove = { local?.removePendingFormula(draftKey, formula.id) },
        )
    }

    val heroContext = LocalContext.current
    val reduceMotion = DswTheme.glass.reduceMotion
    val resolvedLanguage = remember(io.github.hakunm.deepseekharness.AppLocale.revision) {
        io.github.hakunm.deepseekharness.AppLocale.resolvedLanguage(heroContext)
    }
    var starterPrompts by remember {
        mutableStateOf(
            io.github.hakunm.deepseekharness.ui.chat.ChatStarterPromptEngine.sample(
                count = 3,
                language = resolvedLanguage,
            ),
        )
    }
    var lastStarterRefreshMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var taskWaveTrigger by remember { mutableIntStateOf(0) }
    var heroLogoPulse by remember { mutableStateOf(false) }
    var showMentionHintPlaceholder by remember { mutableStateOf(false) }
    val heroLogoScale by animateFloatAsState(
        targetValue = if (heroLogoPulse) 1.09f else 1f,
        animationSpec = spring(dampingRatio = 0.64f, stiffness = 420f),
        label = "hero-logo-scale",
    )
    val heroLogoRotation by animateFloatAsState(
        targetValue = if (heroLogoPulse) 8f else 0f,
        animationSpec = spring(dampingRatio = 0.64f, stiffness = 420f),
        label = "hero-logo-rotation",
    )

    fun refreshStarterPrompts(avoidPrevious: Boolean = true) {
        val excluded = if (avoidPrevious) starterPrompts.map { it.id }.toSet() else emptySet()
        starterPrompts = io.github.hakunm.deepseekharness.ui.chat.ChatStarterPromptEngine.sample(
            count = 3,
            language = resolvedLanguage,
            excludingIds = excluded,
        )
        lastStarterRefreshMs = System.currentTimeMillis()
    }

    fun triggerModeSwitchMotion(enteringTask: Boolean) {
        if (enteringTask) taskWaveTrigger++
        if (!reduceMotion) {
            heroLogoPulse = true
            topRightBlurPulse = true
            localScope.launch {
                kotlinx.coroutines.delay(220L)
                heroLogoPulse = false
                topRightBlurPulse = false
            }
        }
    }

    LaunchedEffect(local?.currentId, showHeroCopy) {
        if (showHeroCopy) {
            refreshStarterPrompts(avoidPrevious = true)
            if (local?.taskMode == LocalTaskMode.Workspace) taskWaveTrigger++
        }
    }
    LaunchedEffect(resolvedLanguage) {
        refreshStarterPrompts(avoidPrevious = false)
    }
    LaunchedEffect(local?.taskMode, showHeroCopy) {
        if (showHeroCopy && local?.taskMode != LocalTaskMode.Workspace && local?.taskMode != LocalTaskMode.Phone) {
            refreshStarterPrompts(avoidPrevious = true)
        }
    }
    LaunchedEffect(showHeroCopy, local?.taskMode, composerFocused, state.connected, reduceMotion) {
        showMentionHintPlaceholder = false
        if (!showHeroCopy || state.connected || composerFocused || local?.taskMode == LocalTaskMode.Workspace || local?.taskMode == LocalTaskMode.Phone || reduceMotion) {
            return@LaunchedEffect
        }
        while (true) {
            kotlinx.coroutines.delay(4200L)
            if (prompt.isEmpty() && !composerFocused) {
                showMentionHintPlaceholder = !showMentionHintPlaceholder
            }
        }
    }
    val heroLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(heroLifecycleOwner, showHeroCopy, resolvedLanguage) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME &&
                showHeroCopy &&
                System.currentTimeMillis() - lastStarterRefreshMs > 20_000L
            ) {
                refreshStarterPrompts(avoidPrevious = true)
            }
        }
        heroLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { heroLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val heroBackdropMood = when {
        local?.taskMode == LocalTaskMode.Workspace -> io.github.hakunm.deepseekharness.ui.glass.DshBackdropMood.TASK
        else -> io.github.hakunm.deepseekharness.ui.glass.DshBackdropMood.CHAT
    }

    io.github.hakunm.deepseekharness.ui.glass.LiquidGlassSceneHost(
        baseColor = colors.bgBase,
        modifier = modifier
            .imePadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                focusManager.clearFocus()
                keyboardController?.hide()
            },
        enabled = DswTheme.glass.isLiquidGlassActive && !DswTheme.glass.reduceTransparency,
        ambientBackdrop = {
            GoChatBackground(
                modifier = Modifier.fillMaxSize(),
                mood = heroBackdropMood,
                showBottomAura = showHeroCopy,
                taskWaveTrigger = taskWaveTrigger,
            )
        },
        sceneContent = {
            if (showHeroCopy) {
                val hideHero = attachments.isNotEmpty() || attachedFormulas.isNotEmpty() || prompt.isNotBlank()
                val isTaskHero = local?.taskMode == LocalTaskMode.Workspace
                val isChatStarterMode = !state.connected && !isTemporaryChat &&
                    !isTaskHero && local?.taskMode != LocalTaskMode.Phone
                val heroGreeting = when {
                    isTemporaryChat -> "临时对话，不保存记录"
                    local?.taskMode == LocalTaskMode.Phone -> "需要我帮你操作手机吗"
                    isTaskHero -> "让我们完成一个待办事项吧"
                    else -> io.github.hakunm.deepseekharness.ui.chat.ChatStarterPromptEngine.heroGreeting(
                        nickname = signedInAccount?.user?.nickname,
                        language = resolvedLanguage,
                    )
                }
                val heroBottomClearance = maxOf(
                    localDynamicBottomPad + 8.dp,
                    if (local != null && local.selectableModels().isEmpty() && local.localModels().isEmpty()) 184.dp else 142.dp,
                )
                Column(
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(top = 56.dp, bottom = heroBottomClearance),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Exact iOS 1 : 2 golden vertical rhythm placing BrandLogo + Greeting at ~33% optical height!
                    Spacer(Modifier.weight(1f))

                    AnimatedVisibility(
                        visible = !hideHero,
                        enter = fadeIn(tween(240)) + scaleIn(tween(240), initialScale = 0.965f),
                        exit = fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 0.965f),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(if (composerFocused) 11.dp else 14.dp),
                        ) {
                            DshHeroBrandEmblem(
                                size = if (composerFocused) 34.dp else 38.dp,
                                isTaskMode = isTaskHero,
                                isDesktopMode = state.connected && local == null,
                                modifier = Modifier.graphicsLayer {
                                    scaleX = heroLogoScale
                                    scaleY = heroLogoScale
                                    rotationZ = heroLogoRotation
                                },
                            )
                            AnimatedContent(
                                targetState = heroGreeting,
                                transitionSpec = {
                                    (fadeIn(tween(280)) + scaleIn(tween(280), initialScale = 0.965f)) togetherWith
                                        (fadeOut(tween(220)) + scaleOut(tween(220), targetScale = 0.965f))
                                },
                                label = "hero-greeting-blur-dissolve",
                            ) { headline ->
                                val dissolveBlur by animateDpAsState(
                                    targetValue = if (topRightBlurPulse && !reduceMotion && !DswTheme.glass.reduceTransparency) 6.dp else 0.dp,
                                    animationSpec = tween(220),
                                    label = "hero-greeting-blur",
                                )
                                Text(
                                    text = headline,
                                    color = colors.labelPrimary.copy(alpha = 0.94f),
                                    fontSize = if (composerFocused) 24.sp else 26.sp,
                                    lineHeight = if (composerFocused) 30.sp else 34.sp,
                                    letterSpacing = (-0.2).sp,
                                    fontWeight = FontWeight.Normal,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .padding(horizontal = 20.dp)
                                        .then(
                                            if (dissolveBlur > 0.25.dp) Modifier.blur(dissolveBlur, BlurredEdgeTreatment.Unbounded)
                                            else Modifier,
                                        ),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.weight(if (composerFocused) 1f else 1.85f))

                    // Fig. 1 Chat Mode ONLY: 3 borderless left-aligned starter prompt rows with 35ms staggered cascade
                    // Smoothly collapse when keyboard/composer is focused so they NEVER overlap the floating mode pill!
                    val showStartersNow = isChatStarterMode && !composerFocused
                    if (!hideHero && !state.connected && !isTemporaryChat && local?.taskMode != LocalTaskMode.Phone) {
                        AnimatedVisibility(
                            visible = showStartersNow,
                            enter = fadeIn(tween(220)),
                            exit = fadeOut(tween(150)),
                        ) {
                            io.github.hakunm.deepseekharness.ui.chat.DshHeroSuggestionsList(
                                items = starterPrompts,
                                hotBadgeLabel = io.github.hakunm.deepseekharness.ui.chat.ChatStarterPromptEngine.hotBadgeLabel(resolvedLanguage),
                                compact = false,
                                visible = showStartersNow,
                                onPick = { suggested -> updatePrompt(suggested) },
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                            )
                        }
                    }

                    if (local == null || state.connected) Row(
                        Modifier.fillMaxWidth().padding(top = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    ) {
                        Box {
                            Surface(
                                onClick = {
                                    if (local != null && (local.active || !state.connected)) {
                                        localWorkspaceSheet = true
                                    } else if (state.chatWorkspaces.isEmpty()) {
                                        onManageWorkspaces()
                                    } else {
                                        workspaceMenu = true
                                    }
                                },
                                enabled = local != null && (local.active || !state.connected) || !state.busy,
                                shape = RoundedCornerShape(radius.s),
                                color = Color.Transparent,
                                modifier = Modifier.heightIn(min = 28.dp),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        if (workspace == null) Icons.Outlined.Folder else Icons.Outlined.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = colors.labelPrimary,
                                    )
                                    Text(
                                        if (local != null && (local.active || !state.connected)) {
                                            local.activeWorkspace ?: stringResource(R.string.local_sandbox)
                                        } else {
                                            workspace?.title ?: stringResource(R.string.choose_workspace)
                                        },
                                        color = colors.labelPrimary,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Icon(Icons.Outlined.ExpandMore, null, Modifier.size(12.dp), tint = colors.labelSecondary)
                                }
                            }
                            DropdownMenu(expanded = workspaceMenu, onDismissRequest = { workspaceMenu = false }) {
                                state.chatWorkspaces.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(option.title)
                                                Text(option.path, color = colors.labelTertiary, fontSize = 12.sp, lineHeight = 17.sp)
                                            }
                                        },
                                        onClick = { workspaceId = option.id; workspaceMenu = false },
                                    )
                                }
                            }
                        }
                        if (state.agentPresets.isNotEmpty()) {
                            Box {
                                Surface(
                                    onClick = { presetMenu = true },
                                    enabled = state.agentPresets.any { it.available } && !state.busy,
                                    shape = RoundedCornerShape(radius.s),
                                    color = Color.Transparent,
                                    modifier = Modifier.heightIn(min = 28.dp),
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(Icons.Outlined.ModelTraining, null, Modifier.size(16.dp), tint = colors.labelPrimary)
                                        Text(
                                            listOfNotNull(stringResource(R.string.task_server_modes), preset?.name).joinToString(" · "),
                                            color = colors.labelPrimary,
                                            fontSize = 13.sp,
                                            lineHeight = 20.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(12.dp), tint = colors.labelSecondary)
                                    }
                                }
                                DropdownMenu(expanded = presetMenu, onDismissRequest = { presetMenu = false }) {
                                    state.agentPresets.filter { it.available }.forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(option.name) },
                                            onClick = { presetId = option.id; presetMenu = false },
                                        )
                                    }
                                }
                            }
                        } else {
                            Box {
                                Surface(
                                    onClick = { presetMenu = true },
                                    shape = RoundedCornerShape(radius.s),
                                    color = Color.Transparent,
                                    modifier = Modifier.heightIn(min = 28.dp),
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(Icons.Outlined.ModelTraining, null, Modifier.size(16.dp), tint = colors.labelSecondary)
                                        Text(
                                            stringResource(R.string.task_server_modes),
                                            color = colors.labelSecondary,
                                            fontSize = 13.sp,
                                            lineHeight = 20.sp,
                                        )
                                        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(12.dp), tint = colors.labelSecondary)
                                    }
                                }
                                DropdownMenu(expanded = presetMenu, onDismissRequest = { presetMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.agent_presets_empty), fontSize = 13.sp) },
                                        enabled = false,
                                        onClick = { presetMenu = false },
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (local?.active == true) {
                val localPresented = remember(local.messages, local.busy, local.activeTurnIndex) {
                    local.messages.localDisplayItems(local.busy, local.activeTurnIndex)
                }
                val latestLocalUserIndex = remember(local.messages) {
                    local.messages.indexOfLast { it.role == "user" }
                }
                val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = localListState,
                        modifier = Modifier.fillMaxSize().nestedScroll(localUserScrollGuard),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = statusTop + 82.dp,
                            bottom = localDynamicBottomPad,
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val presented = localPresented
                        val latest = presented.lastOrNull { it.message.role == "assistant" }?.index
                        presented.forEach { reply ->
                            val index = reply.index
                            val message = reply.message
                            val isUser = message.role == "user"
                            item(
                                key = "${local.currentId}:${reply.key}",
                                contentType = if (isUser) "local_user" else "local_assistant",
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                                ) {
                                if (isUser && message.attachedFormulas.isNotEmpty()) {
                                    Column(
                                        modifier = Modifier.padding(bottom = 6.dp),
                                        horizontalAlignment = Alignment.End,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        message.attachedFormulas.forEach { formula ->
                                            io.github.hakunm.deepseekharness.ui.markdown.UserMessageFormulaCard(
                                                formula = formula,
                                                isDark = !DswTheme.colors.isLight,
                                            )
                                        }
                                    }
                                }
                                val isLatestLocalUser = isUser && index == latestLocalUserIndex
                                var userBubbleMenu by remember(local.currentId, index) { mutableStateOf(false) }
                                val userClipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                                Box {
                                MessageBubble(
                                    isUser = isUser,
                                    onLongClick = if (isUser) ({ userBubbleMenu = true }) else null,
                                ) {
                                    Column {
                                        // 思考/过程摘要放在正文上方（对标 dsh-Go / iOS ChatMessageRow）
                                        if (!isUser && reply.process.isNotBlank()) {
                                            AssistantReasoning(
                                                reply.process, reply.streaming, "${local.currentId}:$index",
                                                preview = reasoningPreviewLine(reply.latestReasoning, reply.streaming, message.content.isNotBlank()),
                                                header = io.github.hakunm.deepseekharness.local.runHeader(
                                                    message.runStatus,
                                                    if (message.runStatus == "running") local.liveStats?.elapsedMillis ?: message.elapsedMillis
                                                    else message.elapsedMillis,
                                                ),
                                                entries = reply.processEntries,
                                            )
                                        }
                                        if (!isUser && message.bufferedResponse) {
                                            Text("服务商返回完整响应（非实时流式）", color = DswTheme.colors.labelTertiary, fontSize = 12.sp)
                                        }
                                        if (message.content.isNotBlank()) {
                                            val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
                                            if (isUser) {
                                                val hasTable = remember(message.content) {
                                                    io.github.hakunm.deepseekharness.markdown.MarkdownTableFormatting.containsMarkdownTable(message.content)
                                                }
                                                if (hasTable) {
                                                    io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
                                                        markdown = message.content,
                                                        isStreaming = false,
                                                        bodyInkOverride = DswTheme.colors.chatUserContent,
                                                        onOpenLink = { inAppViewer.openUrl(it) },
                                                    )
                                                } else {
                                                    io.github.hakunm.deepseekharness.ui.markdown.MathRichText(
                                                        text = message.content,
                                                        inkColor = DswTheme.colors.chatUserContent,
                                                        baseFontSizeSp = 16.5f,
                                                        lineHeight = 24.sp,
                                                        interpretMarkdown = false,
                                                        detectBareLaTeX = true,
                                                        onOpenLink = { inAppViewer.openUrl(it) },
                                                    )
                                                }
                                            } else {
                                                val hasImageAttachment = message.attachments.any { it.isImage }
                                                val displayMarkdown = remember(message.content, message.attachments, hasImageAttachment) {
                                                    stripInlineDataUriImagesForDisplay(
                                                        imageReplyText(
                                                            io.github.hakunm.deepseekharness.local.deliveredReplyText(message),
                                                            hasImageAttachment,
                                                        ),
                                                    )
                                                }
                                                if (displayMarkdown.isNotBlank()) {
                                                    io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
                                                        markdown = displayMarkdown,
                                                        isStreaming = reply.streaming,
                                                        streamKey = "${local.currentId}:${reply.key}",
                                                        workspaceDir = local.activeWorkspaceDir(),
                                                        onOpenLink = { inAppViewer.openUrl(it) },
                                                    )
                                                }
                                                val hasReplyImages = remember(message.content, hasImageAttachment) {
                                                    !hasImageAttachment && imageUrlsInReply(message.content).isNotEmpty()
                                                }
                                                if (hasReplyImages) {
                                                    RemoteImagePreviews(
                                                        content = message.content,
                                                        workspaceDir = local.activeWorkspaceDir(),
                                                        allowRemoteFetch = local.permission != LocalPermission.ReadOnly && local.taskMode != io.github.hakunm.deepseekharness.local.LocalTaskMode.ChatOnly,
                                                    )
                                                }
                                            }
                                        }
                                        if (!isUser && message.deliveredPlaces.isNotEmpty()) {
                                            Spacer(Modifier.height(6.dp))
                                            io.github.hakunm.deepseekharness.ui.voice.ChatCompactPlacesBar(
                                                places = message.deliveredPlaces,
                                                dark = !DswTheme.colors.isLight,
                                                onSelectPlace = { selectedPlace = it },
                                            )
                                        }
                                        val imagePrompt = remember(local.messages, index) {
                                            var prompt = ""
                                            for (i in index.coerceAtMost(local.messages.lastIndex) downTo 0) {
                                                if (local.messages[i].role == "user") {
                                                    prompt = local.messages[i].content
                                                    break
                                                }
                                            }
                                            prompt
                                        }
                                        ConversationAttachments(message.attachments.map { attachment ->
                                            if (!isUser && attachment.isImage) attachment.copy(name = imageDisplayName(attachment.name, imagePrompt)) else attachment
                                        })
                                        if (!isUser) {
                                            val buildTurnPayload: () -> io.github.hakunm.deepseekharness.ui.share.ShareCardPayload = {
                                                val elapsedSec = ((message.elapsedMillis ?: 0L) / 1000L).toInt()
                                                val toolEntries = reply.processEntries.count { it.kind != io.github.hakunm.deepseekharness.data.ProcessEntryKind.THINK }
                                                val deliveredCount = message.attachments.size
                                                val cleanAnswer = io.github.hakunm.deepseekharness.local.deliveredReplyText(message)
                                                val stats = buildList {
                                                    if (toolEntries > 0) add(io.github.hakunm.deepseekharness.ui.share.ShareProcessStat("运行命令", toolEntries, "tool"))
                                                    if (deliveredCount > 0) add(io.github.hakunm.deepseekharness.ui.share.ShareProcessStat("交付文件", deliveredCount, "file"))
                                                }
                                                io.github.hakunm.deepseekharness.ui.share.ShareCardPayload(
                                                    title = local.currentTitle.ifBlank { imagePrompt.take(28).ifBlank { "对话分享" } },
                                                    modelName = message.usage?.model?.takeIf { it.isNotBlank() } ?: local.localModel?.name ?: local.model.orEmpty(),
                                                    elapsedLabel = if (elapsedSec > 0) "$elapsedSec 秒" else "",
                                                    stepsLabel = if (toolEntries > 0) "${toolEntries + 1} 步" else "",
                                                    processStats = stats,
                                                    turns = listOf(
                                                        io.github.hakunm.deepseekharness.ui.share.ShareTurnItem(
                                                            question = imagePrompt,
                                                            reasoning = reply.latestReasoning.orEmpty(),
                                                            toolSummary = if (toolEntries > 0) "执行了 $toolEntries 次工具调用" else "",
                                                            answer = cleanAnswer.ifBlank { message.content },
                                                            elapsedSeconds = elapsedSec,
                                                        ),
                                                    ),
                                                    createdAtMillis = message.timestampMillis ?: System.currentTimeMillis(),
                                                )
                                            }
                                            MessageActions(
                                                message.content, true,
                                                actionsVisible = reply.actionsVisible,
                                                timestampMillis = message.timestampMillis,
                                                usage = if (!reply.streaming) message.usage ?: io.github.hakunm.deepseekharness.local.ReplyUsage(total = message.usageTokens) else null,
                                                usageIdentity = "${local.currentId}:$index",
                                                feedback = message.feedback, latestReply = index == latest,
                                                onFeedback = { value ->
                                                    val end = (index + 1 until local.messages.size).firstOrNull { local.messages[it].role == "user" } ?: local.messages.size
                                                    val target = (index + 1 until end).lastOrNull { local.messages[it].role == "assistant" }
                                                    if (target != null) local.feedback(target, value)
                                                },
                                                enabled = !local.busy,
                                                onShareCard = { replySharePayload = buildTurnPayload() },
                                                onRegenerate = if (index == latest && !local.busy) ({ local.regenerateLatest() }) else null,
                                                onModifyStyle = if (index == latest && !local.busy) ({ style -> local.modifyLatestResponse(style) }) else null,
                                                onReplay = if (!reply.streaming) ({ replayPayload = buildTurnPayload() }) else null,
                                            )
                                        }
                                    }
                                }
                                if (isUser) {
                                    DropdownMenu(
                                        expanded = userBubbleMenu,
                                        onDismissRequest = { userBubbleMenu = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("复制") },
                                            leadingIcon = { Icon(Icons.Outlined.Description, null, Modifier.size(16.dp)) },
                                            onClick = {
                                                userBubbleMenu = false
                                                userClipboard.setText(androidx.compose.ui.text.AnnotatedString(message.content))
                                            },
                                        )
                                        if (isLatestLocalUser && !local.busy) {
                                            DropdownMenuItem(
                                                text = { Text("编辑并重发") },
                                                leadingIcon = { Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp)) },
                                                onClick = {
                                                    userBubbleMenu = false
                                                    local.updateDraft(draftKey) { cur ->
                                                        val saveText = if (cur.editIndex == null) cur.text else cur.savedText
                                                        val saveAtts = if (cur.editIndex == null) cur.attachments else cur.savedAttachments
                                                        val saveFormulas = if (cur.editIndex == null) cur.attachedFormulas else cur.savedFormulas
                                                        cur.copy(
                                                            text = message.content,
                                                            attachments = message.attachments,
                                                            attachedFormulas = message.attachedFormulas,
                                                            editIndex = index,
                                                            savedText = saveText,
                                                            savedAttachments = saveAtts,
                                                            savedFormulas = saveFormulas,
                                                        )
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }
                                }
                                }
                            }
                        }
                        // Only render ExecutionTimelineBar inline when real tool steps or approvals exist
                        // (avoids duplicating SeekingStatus, timer, and composer Stop button during normal streaming)
                        if (local.toolEvents.isNotEmpty() || local.pendingApproval != null) {
                            item(key = "local:timeline") {
                                val localTimeline = io.github.hakunm.deepseekharness.shared.chat.ExecutionTimelineSnapshot(
                                    phase = when {
                                        local.pendingApproval != null -> io.github.hakunm.deepseekharness.shared.chat.TimelinePhase.WAITING_APPROVAL
                                        local.busy -> io.github.hakunm.deepseekharness.shared.chat.TimelinePhase.TOOL_RUNNING
                                        else -> io.github.hakunm.deepseekharness.shared.chat.TimelinePhase.COMPLETED
                                    },
                                    headline = when {
                                        local.pendingApproval != null -> "等待工具执行确认"
                                        local.busy -> local.toolEvents.lastOrNull() ?: "正在执行工具…"
                                        else -> "已完成 ${local.toolEvents.size} 项工具步骤"
                                    },
                                    elapsedMillis = local.liveStats?.elapsedMillis ?: 0L,
                                    entries = local.toolEvents.mapIndexed { idx, ev ->
                                        io.github.hakunm.deepseekharness.shared.chat.TimelineEntry(
                                            id = "lt-$idx",
                                            kind = io.github.hakunm.deepseekharness.shared.chat.TimelineEntryKind.TOOL_CALL,
                                            title = ev,
                                            active = local.busy && idx == local.toolEvents.lastIndex,
                                        )
                                    },
                                    pendingApprovals = if (local.pendingApproval != null) 1 else 0,
                                )
                                io.github.hakunm.deepseekharness.ui.chat.ExecutionTimelineBar(
                                    snapshot = localTimeline,
                                    onStop = null,
                                )
                            }
                        }
                        // Context-aware follow-up suggestion chips after the latest completed assistant turn
                        val latestCompletedReply = presented.lastOrNull { it.message.role == "assistant" && !it.streaming }?.message?.content
                        if (!local.busy && !latestCompletedReply.isNullOrBlank()) {
                            val followUps = io.github.hakunm.deepseekharness.ui.chat.ChatFollowUpAdvisor.suggestions(
                                latestCompletedReply,
                                resolvedLanguage,
                            )
                            if (followUps.isNotEmpty()) {
                                item(key = "local:followups:${local.messages.size}") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(top = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        followUps.forEach { chipText ->
                                            val isLight = DswTheme.colors.isLight
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(if (isLight) Color(0xFF0F172A).copy(alpha = 0.05f) else Color.White.copy(alpha = 0.09f))
                                                    .border(
                                                        0.6.dp,
                                                        if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f),
                                                        CircleShape,
                                                    )
                                                    .clickable {
                                                        localAutoFollowBottom = true
                                                        local.send(chipText)
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Icon(
                                                    Icons.Outlined.AutoFixHigh,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(13.dp),
                                                    tint = colors.accent,
                                                )
                                                Text(
                                                    text = chipText,
                                                    color = colors.labelPrimary,
                                                    fontSize = 12.5.sp,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        // SeekingStatus flows naturally below the live streaming reply so it NEVER overlaps messages
                        if (local.busy) {
                            item(key = "local:seeking") {
                                SeekingStatus(
                                    "${local.currentId}:${local.activeTurnIndex}",
                                    elapsedMillis = local.liveStats?.elapsedMillis,
                                )
                            }
                        }
                        local.error?.let { errMsg ->
                            item(key = "local:error") {
                                val isPhoneBlock = local.taskMode == LocalTaskMode.Phone &&
                                    local.taskModeIssue(LocalTaskMode.Phone) != null
                                val cardShape = RoundedCornerShape(20.dp)
                                val isLight = DswTheme.colors.isLight
                                val cardBg = if (isLight) Color.White.copy(alpha = 0.78f) else Color(0xFF1F1720).copy(alpha = 0.84f)
                                val borderColor = colors.danger.copy(alpha = if (isLight) 0.28f else 0.40f)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(cardShape)
                                        .background(cardBg)
                                        .border(1.dp, borderColor, cardShape)
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            Icons.Outlined.WarningAmber,
                                            contentDescription = null,
                                            modifier = Modifier.padding(top = 1.dp).size(18.dp),
                                            tint = colors.danger,
                                        )
                                        Text(
                                            text = errMsg,
                                            color = colors.labelPrimary,
                                            fontSize = 13.sp,
                                            lineHeight = 20.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (isPhoneBlock) {
                                            io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                                                onClick = { phoneSetup = true },
                                                variant = io.github.hakunm.deepseekharness.shared.design.GlassVariant.TINTED,
                                                modifier = Modifier.weight(1f).height(38.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp),
                                            ) {
                                                Text("配置手机操控", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                            io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                                                onClick = {
                                                    local.updateTaskMode(LocalTaskMode.Smart)
                                                    local.clearError()
                                                },
                                                modifier = Modifier.weight(1f).height(38.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp),
                                            ) {
                                                Text("切回聊天模式", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                            }
                                        } else {
                                            io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                                                onClick = { local.clearError() },
                                                modifier = Modifier.height(34.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp),
                                            ) {
                                                Text("知道了", fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    ConversationScrollbar(
                        state = localListState,
                        ticks = remember(localPresented) {
                            localPresented.mapIndexedNotNull { index, reply ->
                                if (reply.message.role == "user") ConversationTick(index, reply.message.content) else null
                            }
                        },
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().statusBarsPadding().navigationBarsPadding().padding(top = 68.dp, bottom = 96.dp),
                    )
                }
            }
        },
        overlayChrome = {
            // Top Serene Gemini/Apple Liquid Glass Header
            io.github.hakunm.deepseekharness.ui.chat.DshFloatingChatHeader(
                title = headerTitle,
                statusText = headerStatusText,
                statusDotColor = headerStatusDot,
                modelBrand = headerBrand,
                modelShortLabel = headerModelShort,
                reasoningShortLabel = headerEffortShort,
                onOpenSidebar = onOpenSidebar,
                onTitleClick = onOpenWorkbench,
                onModelClick = {
                    if (local != null) showModelPopover = !showModelPopover
                    else openModelSelector()
                },
                onTrailingAction = onOpenWorkbench,
                trailingIsNewChat = local?.active == true && local.messages.isNotEmpty(),
                onSecondaryTrailingAction = { heroThemeSheet = true },
                scrolledUnder = scrolledUnder,
                isTemporaryChat = isTemporaryChat,
                onToggleTemporaryChat = {
                    local?.toggleTemporaryChat()
                },
                onOpenAccount = openAccount,
                onNewChatAction = {
                    if (local?.active == true) local.newSession() else viewModel.selectSession(null)
                },
                workspacePillLabel = local?.takeIf {
                    it.active && it.taskMode == LocalTaskMode.Workspace
                }?.let { it.activeWorkspace ?: "默认沙箱" },
                onWorkspacePillClick = if (local != null && (local.active || !state.connected)) ({ localWorkspaceSheet = true }) else null,
                isTaskEmpty = showHeroCopy && local?.taskMode == LocalTaskMode.Workspace,
                topRightBlurPulse = topRightBlurPulse,
                modelPopoverExpanded = showModelPopover,
                extraLeading = if (local?.active == true && local.taskMode == LocalTaskMode.Phone) ({
                    val phoneReady = local.phoneReadiness.ready
                    io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                        onClick = { phoneSetup = true },
                        enabled = !local.busy,
                        tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.CHROME,
                        modifier = Modifier.size(40.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(
                            Icons.Outlined.PhoneAndroid,
                            contentDescription = stringResource(if (phoneReady) R.string.phone_control_ready else R.string.phone_control_not_ready),
                            modifier = Modifier.size(18.dp),
                            tint = if (phoneReady) Color(0xFF22C55E) else colors.danger,
                        )
                    }
                }) else null,
                modifier = Modifier.align(Alignment.TopCenter),
            )

            // iOS Fig. 7 Floating Translucent Model Quick-Switcher Popover anchored beneath top-left header
            if (local != null) {
                val quickPopoverItems = remember(local.providers, local.provider, local.model, local.localModel) {
                    val allPairs = local.selectableModels()
                    val activeProvId = local.provider?.id
                    val ordered = allPairs.filter { it.first.id == activeProvId } +
                        allPairs.filter { it.first.id != activeProvId }
                    ordered.take(4).map { (prov, mId) ->
                        val label = prov.modelLabel(mId)
                        val isChosen = local.localModel == null && local.provider?.id == prov.id && local.model == mId
                        val brand = BrandResolver.forModel(mId, label.name, prov.id, prov.name, prov.baseUrl)
                        io.github.hakunm.deepseekharness.ui.chat.QuickModelPopoverItem(
                            id = mId,
                            providerId = prov.id,
                            providerName = prov.name,
                            title = io.github.hakunm.deepseekharness.ui.chat.shortModelDisplayName(label.name),
                            subtitle = if (allPairs.map { it.first.id }.distinct().size > 1) "${prov.name} · $mId" else mId,
                            brand = brand,
                            selected = isChosen,
                            onSelect = { local.select(prov, mId) },
                        )
                    }
                }
                val effortLabelZh = io.github.hakunm.deepseekharness.ui.chat.reasoningStopFor(local.effort).label
                io.github.hakunm.deepseekharness.ui.chat.DshFloatingModelPopoverOverlay(
                    visible = showModelPopover,
                    items = quickPopoverItems,
                    effortLabel = effortLabelZh,
                    onDismiss = { showModelPopover = false },
                    onOpenFullThinkingSheet = { modelSheet = true },
                    onOpenConfigureApi = onOpenLocalConfig,
                )
            }

            // Centered animated Liquid Glass Scroll-to-Bottom droplet (Point 2!)
            io.github.hakunm.deepseekharness.ui.chat.DshScrollToBottomButton(
                visible = !showHeroCopy && canScrollForwardLocal,
                streaming = local?.busy == true,
                onClick = {
                    localAutoFollowBottom = true
                    localScope.launch { localListState.animateToVeryBottom() }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = localDynamicBottomPad - 2.dp),
            )

            // Bottom Floating Dock (measured dynamically so LazyColumn NEVER collides with dock content)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { localBottomDockHeightPx = it.height }
                    .background(
                        if (showHeroCopy) {
                            androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                        } else {
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Transparent,
                                    0.45f to Color.Transparent,
                                    0.85f to colors.bgBase.copy(alpha = 0.72f),
                                    1.0f to colors.bgBase.copy(alpha = 0.94f),
                                ),
                            )
                        },
                    )
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (local != null && !state.connected && local.taskMode == LocalTaskMode.Phone) {
                    val phoneReady = local.phoneReadiness.ready
                    val okGreen = Color(0xFF22C55E)
                    io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
                        modifier = Modifier.padding(bottom = 8.dp),
                        tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.PILL,
                        cornerRadius = 100.dp,
                        backdropScope = io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope.FOREGROUND,
                        drawShadow = true,
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { phoneSetup = true }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    Icons.Outlined.PhoneAndroid,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = if (phoneReady) okGreen else colors.danger,
                                )
                                Text(
                                    text = if (phoneReady) "手机控制中 · 无障碍已就绪" else "手机控制 · 点击开启无障碍",
                                    color = colors.labelPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (colors.isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f),
                                    )
                                    .clickable { local.updateTaskMode(LocalTaskMode.Smart) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "退出手机控制",
                                    modifier = Modifier.size(13.dp),
                                    tint = colors.labelSecondary,
                                )
                            }
                        }
                    }
                }
                // Exact iOS ChatView.swift:741-764: sleek 1-line frosted glass Missing API Key CTA above composer
                if (local != null && !state.connected && local.selectableModels().isEmpty() && local.localModels().isEmpty()) {
                    val missingKey = local.providers.none { it.apiKey.isNotBlank() }
                    io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp)
                            .padding(bottom = 8.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onOpenLocalConfig),
                        tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.PILL,
                        cornerRadius = 100.dp,
                        backdropScope = io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope.FOREGROUND,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            io.github.neoruaa.glasmio.icons.SfIcon(
                                systemName = if (missingKey) "key" else "cpu",
                                contentDescription = null,
                                size = 13.dp,
                                tint = if (!colors.isLight) Color(0xFF93C5FD) else colors.accent,
                            )
                            Text(
                                text = stringResource(
                                    if (missingKey) R.string.chat_setup_missing_key else R.string.chat_setup_missing_model,
                                ),
                                color = colors.labelPrimary.copy(alpha = 0.88f),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            io.github.neoruaa.glasmio.icons.SfIcon(
                                systemName = "chevron.right",
                                contentDescription = null,
                                size = 11.dp,
                                tint = colors.labelSecondary,
                            )
                        }
                    }
                }
                if (showHeroCopy && local != null && !state.connected) {
                    val modeIdx = when (local.taskMode) {
                        LocalTaskMode.Workspace -> 1
                        LocalTaskMode.Phone -> -1
                        else -> 0
                    }
                    io.github.hakunm.deepseekharness.ui.chat.DshFloatingModePill(
                        options = listOf(stringResource(R.string.chat_mode_chat), stringResource(R.string.chat_mode_task)),
                        selectedIndex = modeIdx,
                        onSelect = { idx ->
                            if (idx == 0) {
                                val wasTask = local.taskMode == LocalTaskMode.Workspace
                                local.updateTaskMode(LocalTaskMode.Smart)
                                if (wasTask) triggerModeSwitchMotion(enteringTask = false)
                            } else {
                                val wasChat = local.taskMode != LocalTaskMode.Workspace
                                local.updateTaskMode(LocalTaskMode.Workspace)
                                if (wasChat) triggerModeSwitchMotion(enteringTask = true)
                                if (local.activeWorkspace.isNullOrBlank()) {
                                    // Match iOS 460ms delay so the Lime-Emerald Halftone Dot-Matrix Wave plays cleanly first!
                                    localScope.launch {
                                        if (wasChat && !reduceMotion) kotlinx.coroutines.delay(460L)
                                        if (local.taskMode == LocalTaskMode.Workspace && local.activeWorkspace.isNullOrBlank()) {
                                            localWorkspaceSheet = true
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                val localQueueState by io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.state.collectAsState()
                val localQueueKey = "local:${local?.currentId ?: "draft"}"
                var previousLocalQueueKey by remember { mutableStateOf(localQueueKey) }
                LaunchedEffect(localQueueKey) {
                    if (previousLocalQueueKey == "local:draft" && localQueueKey != "local:draft") {
                        io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.migrateSession("local:draft", localQueueKey)
                    }
                    previousLocalQueueKey = localQueueKey
                }
                val localQueuedItems = localQueueState.forSession(localQueueKey)
                var wasLocalBusy by remember(localQueueKey) { mutableStateOf(false) }
                var pendingChimeInDispatch by remember(localQueueKey) { mutableStateOf(false) }
                LaunchedEffect(local?.busy, localQueueKey, localQueuedItems.size, pendingChimeInDispatch) {
                    val nowBusy = local?.busy == true
                    val shouldDispatch = ((wasLocalBusy && !nowBusy) || pendingChimeInDispatch) && !nowBusy
                    if (shouldDispatch && local?.active == true && localQueuedItems.isNotEmpty()) {
                        val next = io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.peekNext(localQueueKey)
                        if (next != null) {
                            val payload = io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.peekPayload(next.id)
                            val sendText = payload?.rawText ?: next.text
                            var sent = false
                            for (attempt in 0 until 5) {
                                sent = local.send(
                                    sendText,
                                    payload?.attachments.orEmpty(),
                                    attachedFormulas = payload?.attachedFormulas.orEmpty(),
                                )
                                if (sent) break
                                kotlinx.coroutines.delay(120L)
                            }
                            if (sent) {
                                io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.remove(localQueueKey, next.id)
                                pendingChimeInDispatch = false
                            } else {
                                pendingChimeInDispatch = false
                            }
                        } else {
                            pendingChimeInDispatch = false
                        }
                    }
                    wasLocalBusy = nowBusy
                }
                io.github.hakunm.deepseekharness.ui.chat.MessageQueueBar(
                    items = localQueuedItems,
                    onMoveUp = { id -> io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.moveUp(localQueueKey, id) },
                    onRemove = { id -> io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.remove(localQueueKey, id) },
                    onSendNow = if (local?.active == true) ({ item ->
                        io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.moveToFront(localQueueKey, item.id)
                        if (local.busy) {
                            pendingChimeInDispatch = true
                            local.cancel()
                        } else {
                            val payload = io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.peekPayload(item.id)
                            val sendText = payload?.rawText ?: item.text
                            if (local.send(sendText, payload?.attachments.orEmpty(), attachedFormulas = payload?.attachedFormulas.orEmpty())) {
                                io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.remove(localQueueKey, item.id)
                            } else {
                                pendingChimeInDispatch = true
                            }
                        }
                    }) else null,
                )
                local?.videoProgress?.let { progress ->
                    io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.FLOATING,
                        cornerRadius = 18.dp,
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("正在生成视频…", Modifier.weight(1f), color = colors.labelPrimary, fontSize = 13.sp)
                                Text("$progress%", color = colors.labelSecondary, fontSize = 13.sp)
                            }
                            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                            Text("视频生成通常需要 1～5 分钟，请勿退出当前会话", Modifier.padding(top = 6.dp), color = colors.labelTertiary, fontSize = 12.sp)
                        }
                    }
                }
                local?.pendingApproval?.let { call ->
                    LocalApprovalBanner(
                        call = call,
                        workspaceName = local.activeWorkspace ?: stringResource(R.string.local_sandbox),
                        onDeny = { local.denyTool() },
                        onAllow = { local.approveTool() },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
                if (editIndex != null && local != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.message_edit_notice), Modifier.weight(1f), color = colors.labelSecondary, fontSize = 12.sp)
                        TextButton(enabled = !local.busy, onClick = {
                            local.updateDraft(draftKey) { cur ->
                                cur.copy(
                                    text = cur.savedText,
                                    attachments = cur.savedAttachments,
                                    attachedFormulas = cur.savedFormulas,
                                    editIndex = null,
                                    savedText = "",
                                    savedAttachments = emptyList(),
                                    savedFormulas = emptyList(),
                                )
                            }
                        }) { Text(stringResource(R.string.message_edit_cancel)) }
                        TextButton(enabled = !local.busy && (prompt.isNotBlank() || attachments.isNotEmpty() || attachedFormulas.isNotEmpty()), onClick = {
                            if (local.send(prompt, attachments, editIndex, attachedFormulas)) {
                                local.clearDraft(draftKey)
                            }
                        }) { Text(stringResource(R.string.message_resubmit)) }
                    }
                }
                Composer(
                    value = prompt,
                    onValueChange = ::updatePrompt,
                    attachments = attachments,
                    onAttachmentsChange = ::updateAttachments,
                    attachedFormulas = attachedFormulas,
                    onConfirmFormula = local?.let { ctrl -> { ctrl.confirmComposerFormula(draftKey) } },
                    onRemoveFormula = local?.let { ctrl -> { id -> ctrl.removePendingFormula(draftKey, id) } },
                    onInspectFormula = { inspectingFormula = it },
                    targetSessionKey = draftKey,
                    onAppendAttachmentsForSession = local?.let { ctrl -> { key, imported -> ctrl.appendAttachmentsToSession(key, imported) } },
                    isTaskMode = local?.taskMode == LocalTaskMode.Workspace,
                    autoExecuteEnabled = local?.permission == LocalPermission.Auto || local?.permission == LocalPermission.Full,
                    onToggleAutoExecute = local?.let { ctrl ->
                        { enabled -> ctrl.updatePermission(if (enabled) LocalPermission.Auto else LocalPermission.WorkspaceWrite) }
                    },
                    onOpenAutomation = onOpenAutomation,
                    isEditing = editIndex != null,
                    onQuickPrompt = { snippet ->
                        val trimmed = prompt.trimEnd()
                        updatePrompt(if (trimmed.isEmpty()) snippet else "$trimmed $snippet")
                    },
                    localActive = local?.active == true,
                    showPluginChips = false,
                    state = state,
                    placeholder = when (local?.taskMode) {
                        LocalTaskMode.Phone -> "描述要执行的手机操作…"
                        LocalTaskMode.Workspace -> "描述任务…"
                        else -> if (showHeroCopy && !state.connected && showMentionHintPlaceholder) {
                            io.github.hakunm.deepseekharness.ui.chat.ChatStarterPromptEngine.mentionHintPlaceholder(resolvedLanguage)
                        } else if (!showHeroCopy) {
                            "接下来做什么？"
                        } else {
                            "问问 DSH…"
                        }
                    },
                    onModelClick = openModelSelector,
                    modelEnabled = true,
                    modelLabel = buildString {
                        append(headerModelShort)
                        if (!headerEffortShort.isNullOrBlank()) append(" · $headerEffortShort")
                    },
                    localBusy = local?.busy == true,
                    onStop = { local?.cancel() },
                    onOpenWorkbench = onOpenWorkbench,
                    onNewChat = if (!showHeroCopy && local?.active == true) ({ local.newSession() }) else null,
                    onOpenLiveVoice = if (local?.active == true && !state.connected) onOpenLiveVoice else null,
                    composerFocused = composerFocused,
                    onComposerFocusChange = { composerFocused = it },
                    onOpenWorkspace = {
                        if (local != null && (local.active || !state.connected)) localWorkspaceSheet = true
                        else onManageWorkspaces()
                    },
                    onOpenThemePicker = { heroThemeSheet = true },
                    onOpenPermissionSheet = {
                        if (local != null) permissionSetup = true
                    },
                    phoneControlActive = local?.taskMode == LocalTaskMode.Phone,
                    phoneControlReady = local?.phoneReadiness?.ready == true,
                    phoneControlSummary = local?.takeIf { !state.connected }?.let { ctrl ->
                        val ready = ctrl.phoneReadiness.ready
                        when {
                            ctrl.taskMode == LocalTaskMode.Phone && ready -> "已进入手机控制模式 · 无障碍已连接（点击退出）"
                            ctrl.taskMode == LocalTaskMode.Phone -> "已进入手机控制模式 · 需开启无障碍权限"
                            ready -> "无障碍已就绪 · 点击切换为手机控制模式"
                            else -> "需开启无障碍权限 · 点击前往配置与启用"
                        }
                    },
                    onTogglePhoneControl = local?.takeIf { !state.connected }?.let { ctrl ->
                        {
                            if (ctrl.taskMode == LocalTaskMode.Phone) {
                                ctrl.updateTaskMode(LocalTaskMode.Smart)
                            } else {
                                val issue = ctrl.taskModeIssue(LocalTaskMode.Phone)
                                if (issue == null) {
                                    ctrl.updateTaskMode(LocalTaskMode.Phone)
                                } else {
                                    phoneSetup = true
                                }
                            }
                        }
                    },
                    onOpenPhoneControlSetup = local?.takeIf { !state.connected }?.let {
                        { phoneSetup = true }
                    },
                    workspaceLabel = if (local != null && (local.active || !state.connected)) {
                        local.activeWorkspace ?: stringResource(R.string.local_sandbox)
                    } else {
                        workspace?.title ?: "工作区"
                    },
                    statsRow = {
                        ConversationStatsRow(if (local?.active == true) local.conversationStats else state.history.sessionStats())
                    },
                    selectors = {
                        if (local != null && !state.connected) LocalTaskModeSelector(
                            mode = local.taskMode, busy = local.busy,
                            workspaceLabel = local.activeWorkspace ?: stringResource(R.string.local_sandbox),
                            issue = local::taskModeIssue, onSelect = local::updateTaskMode,
                            onWorkspace = { localWorkspaceSheet = true },
                            onConfigure = { _, issue -> when (issue) {
                                R.string.task_need_provider -> onOpenLocalConfig()
                                R.string.task_need_permission -> permissionSetup = true
                                R.string.task_need_workspace -> localWorkspaceSheet = true
                                else -> phoneSetup = true
                            } },
                        )
                    },
                    localPermission = local?.takeIf { it.active }?.permission,
                    onLocalPermissionSelect = { local?.updatePermission(it) },
                    permissionOverride = permissionCatalog?.let {
                        PermissionSelect(it.options, selectedPermission ?: it.defaultPreset)
                    },
                    onPermissionSelect = { selectedPermission = it },
                    onSteer = {},
                    onQueue = if (local?.active == true) ({
                        if (io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.enqueue(
                                sessionKey = localQueueKey,
                                text = prompt,
                                attachmentCount = attachments.size + attachedFormulas.size,
                                attachments = attachments,
                                attachedFormulas = attachedFormulas,
                            )
                        ) {
                            local.clearDraft(draftKey)
                        }
                    }) else null,
                    onSend = {
                        localAutoFollowBottom = true
                        if (local?.active == true) {
                            if (!local.busy && (prompt.isNotBlank() || attachments.isNotEmpty() || attachedFormulas.isNotEmpty())) {
                                if (local.send(prompt, attachments, editIndex, attachedFormulas)) {
                                    local.clearDraft(draftKey)
                                }
                            }
                        } else if (canStart) {
                            val sent = prompt.trim()
                            remotePrompt = ""
                            viewModel.createSessionAndSend(
                                workspace.id,
                                presetId,
                                sent,
                                selectedModel,
                                selectedPermission,
                                onResult = { ok ->
                                    if (!ok && remotePrompt.isBlank()) remotePrompt = sent
                                },
                            )
                        }
                    },
                )
            }
        },
    )

    if (permissionSetup && local != null) {
        val isLight = DswTheme.colors.isLight
        val accent = DswTheme.colors.accent
        ModalBottomSheet(
            onDismissRequest = { permissionSetup = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color.Transparent,
            scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.36f),
            dragHandle = null,
        ) {
            io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur()
            io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 6.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.Lock, null, Modifier.size(19.dp), tint = accent)
                            Text(
                                stringResource(R.string.task_need_permission),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = DswTheme.colors.labelPrimary,
                            )
                        }
                        io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                            onClick = { permissionSetup = false },
                            modifier = Modifier.size(34.dp),
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                        }
                    }
                    LocalPermission.selectable.forEach { option ->
                        val isCurrent = local.permission == option
                        val shape = RoundedCornerShape(16.dp)
                        val rowBg = when {
                            isCurrent && isLight -> Color(0xFFE7F0FF)
                            isCurrent && !isLight -> Color(0xFF1D2D49)
                            isLight -> Color.White.copy(alpha = 0.72f)
                            else -> Color.White.copy(alpha = 0.06f)
                        }
                        val rowBorder = if (isCurrent) accent
                        else if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.10f)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(rowBg)
                                .border(if (isCurrent) 1.5.dp else 0.75.dp, rowBorder, shape)
                                .clickable(enabled = !local.busy) {
                                    local.updatePermission(option)
                                    permissionSetup = false
                                }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                stringResource(option.labelRes),
                                color = DswTheme.colors.labelPrimary,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                            )
                            if (isCurrent) {
                                Box(
                                    Modifier.size(18.dp).clip(CircleShape).background(accent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Check, null, Modifier.size(12.dp), tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (phoneSetup && local != null) LocalPhoneSetup(local) { phoneSetup = false }
    if (localWorkspaceSheet && local != null) {
        LocalWorkspaceSheet(local) { localWorkspaceSheet = false }
    }
    if (modelSheet && local != null) {
        io.github.hakunm.deepseekharness.ui.chat.DshLocalModelPickerSheet(
            local = local,
            onDismiss = { modelSheet = false },
            onOpenLocalConfig = onOpenLocalConfig,
        )
    }
    if (heroThemeSheet) {
        io.github.hakunm.deepseekharness.ui.theme.DswThemePickerSheet(
            onDismiss = { heroThemeSheet = false },
        )
    }
    if (newModelSheet) {
        NewSessionModelSheet(
            catalog = state.modelCatalog,
            currentSelection = selectedModel,
            onSelect = { selectedModel = it },
            onClose = { newModelSheet = false },
        )
    }

    // 权限升级对话框：当 Auto 模式检测到需要手机操控工具时弹出
    if (local?.pendingUpgradeTool != null) {
        AlertDialog(
            onDismissRequest = { local.denyPermissionUpgrade() },
            icon = {
                Icon(
                    Icons.Outlined.PhoneAndroid,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = colors.accent
                )
            },
            title = {
                Text(stringResource(R.string.perm_upgrade_title))
            },
            text = {
                Text(stringResource(R.string.perm_upgrade_message))
            },
            confirmButton = {
                Button(
                    onClick = { local.approvePermissionUpgrade() },
                    shape = RoundedCornerShape(radius.pill)
                ) {
                    Text(stringResource(R.string.perm_upgrade_allow))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { local.denyPermissionUpgrade() },
                    shape = RoundedCornerShape(radius.pill)
                ) {
                    Text(stringResource(R.string.perm_upgrade_deny))
                }
            }
        )
    }
}

/** 本机模型弹层的一行入口：左标题、右当前值 + 箭头（官方「模型 / 推理等级」形态）。 */
@Composable
private fun LocalMenuRow(
    label: String,
    value: String,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            color = DswTheme.colors.labelPrimary,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (value.isNotBlank()) {
            Text(
                value,
                color = DswTheme.colors.labelSecondary,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = DswTheme.colors.accent)
        } else {
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp), tint = DswTheme.colors.labelTertiary)
        }
    }
}

/** 账号操作表的单行：图标 + 文案，44dp 高。 */
@Composable
private fun AccountAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp), tint = DswTheme.colors.accent)
        Text(label, color = DswTheme.colors.labelPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SidebarQuickSquircle(
    icon: ImageVector,
    label: String,
    bg: Color,
    border: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .height(62.dp)
            .clip(shape)
            .background(bg)
            .border(0.75.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp), tint = DswTheme.colors.labelPrimary)
        Text(
            text = label,
            color = DswTheme.colors.labelPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 窄屏侧栏：抽屉形态（min(300dp, 屏宽 80%)），右侧保留主区 + 遮罩，底部为设置/文件入口。 */
internal val LocalSessionDrawerSelected = androidx.compose.runtime.staticCompositionLocalOf<() -> Unit> { {} }

@Composable
internal fun SidebarDrawer(
    state: HarnessState,
    viewModel: HarnessViewModel,
    onCreate: () -> Unit,
    onManageWorkspaces: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenPlugins: () -> Unit = {},
    onOpenAutomation: () -> Unit = {},
    onConnect: () -> Unit,
    onSwitchToLocal: (() -> Unit)? = null,
    onClose: () -> Unit,
    local: LocalModeController? = null,
    onSessionSelected: () -> Unit = onClose,
) {
    val isLight = DswTheme.colors.isLight
    androidx.compose.runtime.CompositionLocalProvider(LocalSessionDrawerSelected provides onSessionSelected) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val drawerWidth = minOf(312.dp, maxWidth * 0.84f)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (isLight) Color(0xFF0F172A).copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.30f))
                    .clickable(onClick = onClose),
            )
            io.github.hakunm.deepseekharness.ui.shell.AppleFloatingGlassDrawerShell(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(top = 8.dp, bottom = 8.dp, start = 10.dp)
                    .width(drawerWidth)
                    .fillMaxHeight(),
                cornerRadius = 28.dp,
                glowAtLeft = true,
            ) {
                SessionPane(
                    state,
                    viewModel,
                    onCreate,
                    onManageWorkspaces,
                    Modifier.fillMaxSize(),
                    onOpenSettings = onOpenSettings,
                    onOpenFiles = onOpenFiles,
                    onOpenPlugins = onOpenPlugins,
                    onOpenAutomation = onOpenAutomation,
                    onConnect = onConnect,
                    onSwitchToLocal = onSwitchToLocal,
                    local = local,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SessionPane(
    state: HarnessState,
    viewModel: HarnessViewModel,
    onCreate: () -> Unit,
    onManageWorkspaces: () -> Unit,
    modifier: Modifier,
    onOpenSettings: () -> Unit = {},
    onOpenFiles: () -> Unit = {},
    onOpenPlugins: () -> Unit = {},
    onOpenAutomation: () -> Unit = {},
    onConnect: () -> Unit,
    onSwitchToLocal: (() -> Unit)? = null,
    local: LocalModeController? = null,
) {
    val sessionSelected = LocalSessionDrawerSelected.current
    val colors = DswTheme.colors
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var newWsSheet by remember { mutableStateOf(false) }
    var renameWorkspace by remember { mutableStateOf<String?>(null) }
    var groupMode by rememberSaveable { mutableStateOf("workspace") }
    var orderMode by rememberSaveable { mutableStateOf("updated") }
    var viewMenuOpen by remember { mutableStateOf(false) }
    var panelNotice by remember { mutableStateOf<String?>(null) }
    var localSessionMenu by remember { mutableStateOf<LocalSession?>(null) }
    var onlineMenu by remember { mutableStateOf<ChatSession?>(null) }
    var onlineRename by remember { mutableStateOf<ChatSession?>(null) }
    var confirmDeleteSession by remember { mutableStateOf<LocalSession?>(null) }
    var renameSession by remember { mutableStateOf<LocalSession?>(null) }
    val connectionMode = io.github.hakunm.deepseekharness.ConnectionMode.derive(state.connected, local?.hasUsableApi == true)
    val context = LocalContext.current
    val expandedWorkspaces = remember { mutableStateMapOf<String, Boolean>() }
    val canWrite = "chat.write" in state.device?.scopes.orEmpty()
    val noWorkspace = stringResource(R.string.ungrouped)
    val normalizedQuery = query.trim().lowercase()
    val filtered = state.sessions.filter { session ->
        // Official sessionVisible: sub-agent child sessions are never listed, and a blank
        // session only appears while it is the current one. Archived sessions are already
        // filtered by the desktop bridge, so no archived field is needed here.
        session.origin != "subagent" &&
            (!session.blank || session.id == state.selectedSessionId) &&
            (normalizedQuery.isBlank() || listOfNotNull(session.title, session.workspaceTitle, session.cwd, session.id)
                .any { it.contains(normalizedQuery, ignoreCase = true) })
    }
    val ordered = if (orderMode == "updated") filtered.sortedByDescending { it.updatedAt } else filtered
    val grouped = ordered.groupBy { session ->
        session.workspaceTitle ?: state.chatWorkspaces.firstOrNull { it.id == session.workspaceId }?.title ?: noWorkspace
    }
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val tileBg = if (isLight) Color(0xFF0F172A).copy(alpha = 0.055f) else Color.White.copy(alpha = 0.065f)
    val tileBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.09f)

    Column(
        modifier = modifier
            .background(if (DswTheme.glass.isLiquidGlassActive) Color.Transparent else colors.sidebarFill)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        // 1. Apple-refined Brand Header + Frosted Circular Settings Button
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GoBrandMark(Modifier.size(26.dp), tint = colors.labelPrimary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                GoBrandTitle()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (connectionMode == io.github.hakunm.deepseekharness.ConnectionMode.ONLINE) Color(0xFF22C55E) else accent),
                    )
                    Text(
                        stringResource(connectionMode.labelRes),
                        color = colors.labelSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(tileBg)
                    .clickable(onClick = onOpenSettings)
                    .semantics { contentDescription = "设置" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Settings, stringResource(R.string.settings), Modifier.size(19.dp), tint = colors.labelPrimary)
            }
        }

        Spacer(Modifier.height(14.dp))

        // 2. Soft Accent-Tinted Primary New Session Capsule (NO harsh wireframe box!)
        val newChatEnabled = if (local != null && (local.active || !state.connected)) true else !state.busy && canWrite
        val newChatShape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(newChatShape)
                .background(accent.copy(alpha = if (isLight) 0.13f else 0.18f))
                .border(0.75.dp, accent.copy(alpha = 0.34f), newChatShape)
                .clickable(enabled = newChatEnabled) {
                    if (local != null && (local.active || !state.connected)) local.newSession() else onCreate()
                    sessionSelected()
                }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp), tint = accent)
            Text(
                stringResource(R.string.new_session),
                color = accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }

        Spacer(Modifier.height(12.dp))

        // 3. Compact 3-Column Squircle Quick Navigation Dock (文件 / 插件 / 自动化)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SidebarQuickSquircle(
                icon = Icons.Outlined.FolderOpen,
                label = stringResource(R.string.files),
                bg = tileBg,
                border = tileBorder,
                onClick = onOpenFiles,
                modifier = Modifier.weight(1f),
            )
            SidebarQuickSquircle(
                icon = Icons.Outlined.Extension,
                label = stringResource(R.string.sidebar_panel_plugins),
                bg = tileBg,
                border = tileBorder,
                onClick = { panelNotice = null; onOpenPlugins() },
                modifier = Modifier.weight(1f),
            )
            SidebarQuickSquircle(
                icon = Icons.Outlined.Schedule,
                label = "自动化",
                bg = tileBg,
                border = tileBorder,
                onClick = onOpenAutomation,
                modifier = Modifier.weight(1f),
            )
        }

        panelNotice?.let { notice ->
            Text(
                notice,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                color = colors.labelTertiary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        // 官方 sectionHeader：搜索只有点击图标后才展开输入框，默认不占用一行。
        if (searchOpen) {
            // 官方 searchExpanded：30px、radius-md、.5px border-l4。
            Surface(
                modifier = Modifier.fillMaxWidth().height(30.dp),
                shape = RoundedCornerShape(DswTheme.radius.m),
                color = Color.Transparent,
                border = BorderStroke(0.5.dp, colors.borderL4),
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Outlined.Search, null, Modifier.size(14.dp), tint = colors.labelTertiary)
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                stringResource(R.string.search_placeholder),
                                color = colors.labelTertiary,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.labelPrimary, fontSize = 13.sp),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
                        )
                    }
                    IconButton(onClick = { query = ""; searchOpen = false }, modifier = Modifier.size(20.dp)) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.clear_search), Modifier.size(13.dp), tint = colors.labelSecondary)
                    }
                }
            }
        }
        val localWorkspaceMode = local != null && (local.active || !state.connected)
        // Local folders remain usable without an API configuration.
        if (local != null && localWorkspaceMode) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.workspaces),
                    Modifier.weight(1f).padding(start = 4.dp),
                    color = colors.labelTertiary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                // 本机列表补齐与联机模式一致的搜索 / 筛选入口。
                IconButton(onClick = { searchOpen = true }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Outlined.Search, stringResource(R.string.search_sessions), Modifier.size(16.dp), tint = colors.labelSecondary)
                }
                Box {
                    IconButton(onClick = { viewMenuOpen = true }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Sort, stringResource(R.string.view_options), Modifier.size(16.dp), tint = colors.labelSecondary)
                    }
                    DropdownMenu(expanded = viewMenuOpen, onDismissRequest = { viewMenuOpen = false }) {
                        SessionViewMenuItems(
                            groupMode = groupMode,
                            orderMode = orderMode,
                            manageWorkspaces = null,
                            onGroup = { groupMode = it; viewMenuOpen = false },
                            onOrder = { orderMode = it; viewMenuOpen = false },
                        )
                    }
                }
                IconButton(onClick = { newWsSheet = true }, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Outlined.CreateNewFolder,
                        stringResource(R.string.local_new_workspace),
                        Modifier.size(17.dp),
                        tint = colors.labelSecondary,
                    )
                }
            }
            HorizontalDivider(color = colors.borderL2)
            val localSessions = local.sessions.filterNot { it.archived }
                .filter { session ->
                    normalizedQuery.isBlank() || listOfNotNull(session.title, session.workspace)
                        .any { value -> value.contains(normalizedQuery, ignoreCase = true) }
                }
                .sortedWith(compareByDescending<LocalSession> { it.pinned }.thenByDescending { it.id })
            val localRow: @Composable (LocalSession) -> Unit = { session ->
                val isCurrent = session.id == local.currentId
                val generating = session.id in local.runningSessionIds
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .clip(RoundedCornerShape(DswTheme.radius.m))
                        .clickable { local.switchSession(session.id) }
                        .background(if (isCurrent) colors.interactiveHover else Color.Transparent)
                        // 和在线会话行一致：左侧固定 20dp 状态槽，标题仍从 28dp 起。
                        .padding(start = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 固定 20dp 状态槽（16dp spinner + 4dp 间距）：只有正在生成时画环，
                    // 槽位本身始终占位，生成开始/结束时标题宽度不抖动。
                    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                        if (generating) {
                            RunningStateDot(colors.labelPrimary)
                        }
                    }
                    Text(
                        session.title,
                        modifier = Modifier.weight(1f),
                        color = colors.labelPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box {
                        IconButton(onClick = { localSessionMenu = session }, enabled = !local.busy, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Outlined.MoreVert, stringResource(R.string.session_actions), Modifier.size(17.dp), tint = colors.labelTertiary)
                        }
                        DropdownMenu(
                            expanded = localSessionMenu?.id == session.id,
                            onDismissRequest = { localSessionMenu = null },
                        ) {
                            DropdownMenuItem(text = { Text(stringResource(if (session.pinned) R.string.unpin_session else R.string.pin_session)) }, onClick = { local.togglePinned(session.id); localSessionMenu = null })
                            DropdownMenuItem(text = { Text(stringResource(R.string.rename_session)) }, onClick = { renameSession = session; localSessionMenu = null })
                            DropdownMenuItem(text = { Text(stringResource(R.string.fork_session)) }, onClick = { local.forkSession(session.id); localSessionMenu = null })
                            DropdownMenuItem(text = { Text(stringResource(R.string.archive_session)) }, enabled = !local.busy, onClick = { local.archiveSession(session.id); localSessionMenu = null })
                            DropdownMenuItem(text = { Text(stringResource(R.string.delete_session)) }, onClick = { confirmDeleteSession = session; localSessionMenu = null })
                        }
                    }
                }
            }
            if (localSessions.isEmpty() && local.workspaces.isEmpty()) {
                Text(
                    stringResource(R.string.no_sessions),
                    modifier = Modifier.padding(start = 8.dp, top = 10.dp, bottom = 6.dp),
                    color = colors.labelTertiary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
            } else if (groupMode == "flat") {
                localSessions.forEach { session -> localRow(session) }
            } else {
                // 按工作区（文件夹）分组，对齐官方侧栏 + 支持置顶工作区排前。
                val orgStore = remember(context) { io.github.hakunm.deepseekharness.ui.workspace.WorkspaceOrganizerStore.get(context) }
                val orgState by orgStore.state.collectAsState()
                val sessionGroups = localSessions.groupBy { it.workspace ?: "" }
                val orderedWorkspaces = orgState.ordered((local.workspaces + sessionGroups.keys).distinct())
                orderedWorkspaces.forEach { workspaceName ->
                    val list = sessionGroups[workspaceName].orEmpty()
                    val isPinned = workspaceName.isNotBlank() && orgState.isPinned(workspaceName)
                    Row(
                        Modifier.fillMaxWidth().height(34.dp)
                            .clickable(enabled = workspaceName.isNotBlank() && !local.busy) { local.selectWorkspace(workspaceName) }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            if (isPinned) Icons.Outlined.PushPin else Icons.Outlined.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = if (isPinned) colors.accent else colors.labelTertiary,
                        )
                        Text(
                            workspaceName.ifBlank { stringResource(R.string.ungrouped) },
                            modifier = Modifier.weight(1f),
                            color = if (isPinned) colors.labelPrimary else colors.labelSecondary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (workspaceName.isNotBlank()) {
                            IconButton(onClick = { orgStore.togglePin(workspaceName) }, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    Icons.Outlined.PushPin,
                                    stringResource(if (isPinned) R.string.workspace_unpin else R.string.workspace_pin),
                                    Modifier.size(15.dp),
                                    tint = if (isPinned) colors.accent else colors.labelTertiary,
                                )
                            }
                            IconButton(onClick = { renameWorkspace = workspaceName }, enabled = !local.busy, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.Edit, stringResource(R.string.local_edit), Modifier.size(15.dp))
                            }
                        }
                    }
                    list.forEach { session -> localRow(session) }
                }
            }
            Spacer(Modifier.height(10.dp))
            }
        }
        // 本机模式下隐藏「工作区」块：会话本身已经绑定沙箱目录，再显示一份只会出现两个"暂无会话"。
        if (!localWorkspaceMode) {
        // 官方 sectionHeader：36px、label-tertiary、右侧图标 gap 4px。
        Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.workspaces), Modifier.weight(1f), color = colors.labelTertiary, fontSize = 13.sp, lineHeight = 20.sp)
            IconButton(onClick = { searchOpen = true }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Outlined.Search, stringResource(R.string.search_sessions), Modifier.size(16.dp), tint = colors.labelSecondary)
            }
            Box {
                IconButton(onClick = { viewMenuOpen = true }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Outlined.Sort, stringResource(R.string.view_options), Modifier.size(16.dp), tint = colors.labelSecondary)
                }
                DropdownMenu(expanded = viewMenuOpen, onDismissRequest = { viewMenuOpen = false }) {
                    SessionViewMenuItems(
                        groupMode = groupMode,
                        orderMode = orderMode,
                        manageWorkspaces = if (!state.busy && canWrite) onManageWorkspaces else null,
                        onGroup = { groupMode = it; viewMenuOpen = false },
                        onOrder = { orderMode = it; viewMenuOpen = false },
                    )
                }
            }
            IconButton(onClick = onCreate, enabled = !state.busy && canWrite, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Outlined.CreateNewFolder, stringResource(R.string.add_workspace), Modifier.size(17.dp), tint = colors.labelSecondary)
            }
        }
        HorizontalDivider(color = colors.borderL2)
        if (ordered.isEmpty()) {
            EmptyState(
                Icons.Outlined.ChatBubbleOutline,
                if (normalizedQuery.isBlank()) stringResource(R.string.no_sessions) else stringResource(R.string.no_search_results),
                Modifier.weight(1f).fillMaxWidth(),
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
            ) {
                if (normalizedQuery.isNotBlank()) {
                    items(ordered, key = { "s:${it.id}" }) { session ->
                        SearchResultRow(session, state.selectedSessionId == session.id) { viewModel.selectSession(session.id); sessionSelected() }
                    }
                } else if (groupMode == "flat") {
                    val expanded = expandedWorkspaces["flat"] ?: false
                    val visible = if (expanded) ordered else ordered.take(COLLAPSED_SESSION_LIMIT)
                    items(visible, key = { it.id }) { session ->
                        SidebarSessionRow(
                            session,
                            state.selectedSessionId == session.id,
                            !state.busy,
                            viewModel,
                            menuExpanded = onlineMenu?.id == session.id,
                            onMenu = { onlineMenu = session },
                            onDismissMenu = { onlineMenu = null },
                            onRename = { onlineRename = session; onlineMenu = null },
                            onFork = { viewModel.forkSession(session.id); onlineMenu = null },
                            onArchive = { viewModel.archiveSession(session.id); onlineMenu = null },
                        )
                    }
                    if (expanded || ordered.size > visible.size) {
                        item(key = "more:flat") {
                            OverflowRow(ordered.size - visible.size, expanded) { expandedWorkspaces["flat"] = !expanded }
                        }
                    }
                } else {
                    grouped.forEach { (workspace, sessions) ->
                        val expanded = expandedWorkspaces[workspace] ?: false
                        val visible = if (expanded) sessions else sessions.take(COLLAPSED_SESSION_LIMIT)
                        item(key = "w:$workspace") {
                            WorkspaceRow(workspace, sessions.size, expanded) { expandedWorkspaces[workspace] = !expanded }
                        }
                        items(visible, key = { it.id }) { session ->
                            SidebarSessionRow(
                                session,
                                state.selectedSessionId == session.id,
                                !state.busy,
                                viewModel,
                                menuExpanded = onlineMenu?.id == session.id,
                                onMenu = { onlineMenu = session },
                                onDismissMenu = { onlineMenu = null },
                                onRename = { onlineRename = session; onlineMenu = null },
                                onFork = { viewModel.forkSession(session.id); onlineMenu = null },
                                onArchive = { viewModel.archiveSession(session.id); onlineMenu = null },
                            )
                        }
                        if (expanded || sessions.size > visible.size) {
                            item(key = "more:$workspace") {
                                OverflowRow(sessions.size - visible.size, expanded) { expandedWorkspaces[workspace] = !expanded }
                            }
                        }
                    }
                }
            }
        }
        }
        // Clean Frosted Footer Dock (只有登录账号后才开放「连接电脑端」)
        val signedInAccount by io.github.hakunm.deepseekharness.data.AccountStore.current.collectAsState()
        Spacer(Modifier.height(8.dp))
        val footerShape = RoundedCornerShape(18.dp)
        val dividerColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.08f)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(footerShape)
                .background(tileBg)
                .border(0.75.dp, tileBorder, footerShape),
        ) {
            if (connectionMode == io.github.hakunm.deepseekharness.ConnectionMode.ONLINE && onSwitchToLocal != null) {
                AccountAction(Icons.Outlined.PhoneAndroid, stringResource(R.string.switch_to_local_api), onSwitchToLocal)
                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(horizontal = 12.dp))
            } else if (signedInAccount != null) {
                AccountAction(Icons.Outlined.Link, stringResource(R.string.connect_desktop), onConnect)
                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(horizontal = 12.dp))
            }
            AccountDrawerEntry(LocalAccountNavigation.current)
        }
    }
    renameWorkspace?.let { old ->
        if (local != null) {
            var name by remember(old) { mutableStateOf(old) }
            var renameError by remember(old) { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = { renameWorkspace = null },
                title = { Text(stringResource(R.string.local_edit)) },
                text = { Column {
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.name)) })
                    renameError?.let { Text(it, color = colors.danger) }
                } },
                confirmButton = { TextButton(onClick = {
                    renameError = local.renameWorkspace(old, name)
                    if (renameError == null) renameWorkspace = null
                }) { Text(stringResource(R.string.confirm)) } },
                dismissButton = { TextButton(onClick = { renameWorkspace = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
    confirmDeleteSession?.let { session ->
        AlertDialog(onDismissRequest = { confirmDeleteSession = null }, title = { Text("删除会话？") },
            text = { Text("确定删除“${session.title}”吗？此操作无法恢复。") },
            confirmButton = { TextButton(onClick = { local?.deleteSession(session.id); confirmDeleteSession = null }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirmDeleteSession = null }) { Text("取消") } })
    }
    renameSession?.let { session ->
        var title by remember(session.id) { mutableStateOf(session.title) }
        AlertDialog(onDismissRequest = { renameSession = null }, title = { Text("重命名会话") },
            text = { OutlinedTextField(value = title, onValueChange = { title = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { local?.renameSession(session.id, title); renameSession = null }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { renameSession = null }) { Text("取消") } })
    }
    onlineRename?.let { session ->
        var title by remember(session.id) { mutableStateOf(session.title.orEmpty()) }
        AlertDialog(
            onDismissRequest = { onlineRename = null },
            title = { Text(stringResource(R.string.rename_session)) },
            text = { OutlinedTextField(value = title, onValueChange = { title = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameSession(session.id, title.ifBlank { session.title.orEmpty() })
                    onlineRename = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { onlineRename = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (newWsSheet && local != null) {
        LocalWorkspaceSheet(local) { newWsSheet = false }
    }
}

/** 官方 viewOptions 菜单：联机/本机会话列表共用分组、排序与（联机）工作区管理。 */
@Composable
private fun SessionViewMenuItems(
    groupMode: String,
    orderMode: String,
    manageWorkspaces: (() -> Unit)?,
    onGroup: (String) -> Unit,
    onOrder: (String) -> Unit,
) {
    val colors = DswTheme.colors
    Text(
        stringResource(R.string.group_by),
        Modifier.padding(start = 12.dp, top = 8.dp, bottom = 2.dp),
        color = colors.labelTertiary,
        fontSize = 11.sp,
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.group_by_workspace)) },
        trailingIcon = { if (groupMode == "workspace") Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) },
        onClick = { onGroup("workspace") },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.group_by_flat)) },
        trailingIcon = { if (groupMode == "flat") Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) },
        onClick = { onGroup("flat") },
    )
    HorizontalDivider(color = colors.borderL2)
    Text(
        stringResource(R.string.order_by),
        Modifier.padding(start = 12.dp, top = 8.dp, bottom = 2.dp),
        color = colors.labelTertiary,
        fontSize = 11.sp,
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.order_by_updated)) },
        trailingIcon = { if (orderMode == "updated") Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) },
        onClick = { onOrder("updated") },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.order_by_manual)) },
        trailingIcon = { if (orderMode == "manual") Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) },
        onClick = { onOrder("manual") },
    )
    if (manageWorkspaces != null) {
        HorizontalDivider(color = colors.borderL2)
        DropdownMenuItem(
            text = { Text(stringResource(R.string.manage_workspaces)) },
            onClick = manageWorkspaces,
        )
    }
}

/** 官方 workspace 包：每个工作区默认只露出 5 条空闲会话。 */
private const val COLLAPSED_SESSION_LIMIT = 5

/** 官方 time.* 语义：刚刚 / N分钟 / N小时 / N天。 */
@Composable
private fun relativeTimeLabel(updatedAt: Long): String {
    val diff = System.currentTimeMillis() - updatedAt
    return when {
        diff < 60_000L -> stringResource(R.string.time_just_now)
        diff < 3_600_000L -> stringResource(R.string.time_minutes, (diff / 60_000L).toInt())
        diff < 86_400_000L -> stringResource(R.string.time_hours, (diff / 3_600_000L).toInt())
        else -> stringResource(R.string.time_days, (diff / 86_400_000L).toInt())
    }
}

/**
 * 官方 StateDot 的 ongoing 形态（docs/OFFICIAL-WEB-UI-SPEC.md §4.4）：单色旋转环，
 * 轨道 25% 透明度、1.5s 一圈。官方 10px/26° 在手机上太小，这里放大到 16dp、1/4 圈；
 * 颜色由调用方传主题文字色（浅色模式近黑、深色模式近白），不再使用强调蓝。
 * 系统开启“移除动画”时退化为静止短弧，避免会话列表出现无法关闭的动画。
 */
@Composable
private fun RunningStateDot(color: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val animationsEnabled = remember {
        // 用全限定名读取，避免与 Icons.outlined.Settings 的扩展属性同名。
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) > 0f
    }
    val animatedAngle: State<Float> = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "running-state-dot")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "running-state-dot-angle",
        )
    } else {
        remember { mutableStateOf(0f) }
    }
    val runningLabel = stringResource(R.string.session_running)
    Canvas(
        modifier
            .size(16.dp)
            // 会话行本身只有标题和时间，读屏需要这个状态；纯装饰点会漏掉“正在生成”。
            .semantics { contentDescription = runningLabel },
    ) {
        val stroke = 2.dp.toPx()
        val diameter = size.minDimension - stroke
        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        // 1/4 圈比官方 26° 圆弧更醒目，手机列表里一眼能看出在加载；系统关闭动画时保留同一段静止弧。
        val sweep = 90f
        drawCircle(color = color.copy(alpha = 0.25f), radius = diameter / 2f, style = Stroke(width = stroke))
        drawArc(
            color = color,
            startAngle = animatedAngle.value - 90f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = topLeft,
            size = Size(diameter, diameter),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

/** Scroll a LazyColumn to its absolute bottom, past the last item's trailing space. */
private suspend fun LazyListState.animateToVeryBottom() {
    val last = layoutInfo.totalItemsCount - 1
    if (last < 0) return
    animateScrollToItem(last)
    animateScrollBy(1_000_000f)
}

private suspend fun LazyListState.snapToVeryBottom() {
    val last = layoutInfo.totalItemsCount - 1
    if (last < 0) return
    scrollToItem(last, 100_000)
}

private data class ConversationTick(val itemIndex: Int, val text: String)

/** Compact message navigator: one tick per user message, centered on the right.
 * Its height follows message count up to 180dp / 40% of the viewport, never the full page.
 * Taps and drags use the same inset and spacing as the painted ticks.
 */
@Composable
private fun ConversationScrollbar(
    state: LazyListState,
    ticks: List<ConversationTick>,
    modifier: Modifier = Modifier,
) {
    if (ticks.size < 2) return
    val scope = rememberCoroutineScope()
    val colors = DswTheme.colors
    val isLight = colors.isLight
    var showTurnList by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragTick by remember { mutableStateOf<ConversationTick?>(null) }
    val layout = state.layoutInfo
    val visibleItems = layout.visibleItemsInfo
    val firstVisible = visibleItems.firstOrNull()?.index ?: 0
    val scrollTick = ticks.lastOrNull { it.itemIndex <= firstVisible } ?: ticks.first()
    val highlighted = if (dragging) dragTick ?: scrollTick else scrollTick
    val visibleTickCount = ticks.size.coerceAtMost(18)

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compactHeight = (18 + visibleTickCount * 10).dp.coerceIn(56.dp, 220.dp).coerceAtMost(maxHeight * 0.45f)

        // Subtle tap-outside dismiss layer preserving vibrant Liquid Glass refraction behind the panel
        if (showTurnList) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (isLight) 0.04f else 0.16f))
                    .pointerInput(Unit) {
                        detectTapGestures { showTurnList = false; dragging = false; dragTick = null }
                    },
            )
        }

        // Pure Liquid Glass Floating Conversation List (dialogue prompts ONLY, zero header/buttons/chrome!)
        if (showTurnList || dragging) {
            val listScrollState = rememberLazyListState()
            val activeIdx = ticks.indexOf(highlighted).coerceAtLeast(0)
            LaunchedEffect(activeIdx, showTurnList, dragging) {
                runCatching { listScrollState.animateScrollToItem(activeIdx) }
            }
            io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 34.dp)
                    .width(264.dp)
                    .heightIn(max = 350.dp),
                tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.FLOATING,
                cornerRadius = 24.dp,
                backdropScope = io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope.FOREGROUND,
                drawShadow = true,
            ) {
                LazyColumn(
                    state = listScrollState,
                    contentPadding = PaddingValues(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(ticks.size) { idx ->
                        val tick = ticks[idx]
                        val selected = idx == activeIdx
                        val snippet = tick.text.replace('\n', ' ').trim().ifEmpty { "（空消息）" }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(13.dp))
                                .background(
                                    if (selected) {
                                        if (isLight) Color.Black.copy(alpha = 0.065f) else Color.White.copy(alpha = 0.15f)
                                    } else Color.Transparent,
                                )
                                .clickable {
                                    dragTick = tick
                                    showTurnList = false
                                    dragging = false
                                    scope.launch { state.animateScrollToItem(tick.itemIndex) }
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            Text(
                                text = snippet,
                                color = colors.labelPrimary,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                lineHeight = 20.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // Generous 32dp Right-Edge Horizontal Tick Rail (long-press / tap opens Liquid Glass list; drag scrubs live!)
        Canvas(
            Modifier
                .align(Alignment.CenterEnd)
                .width(32.dp)
                .height(compactHeight)
                .pointerInput(ticks) {
                    detectTapGestures(
                        onLongPress = { showTurnList = true },
                        onTap = { if (!showTurnList) showTurnList = true },
                    )
                }
                .pointerInput(ticks) {
                    fun select(y: Float) {
                        val inset = 9.dp.toPx()
                        val fraction = ((y - inset) / (size.height - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 0.9999f)
                        val index = (fraction * ticks.size).toInt().coerceIn(0, ticks.lastIndex)
                        val tick = ticks[index]
                        dragTick = tick
                        scope.launch { state.scrollToItem(tick.itemIndex) }
                    }
                    detectVerticalDragGestures(
                        onDragStart = { offset -> dragging = true; select(offset.y) },
                        onDragEnd = { dragging = false; dragTick = null },
                        onDragCancel = { dragging = false; dragTick = null },
                        onVerticalDrag = { change, _ -> select(change.position.y) },
                    )
                },
        ) {
            val topInset = 9.dp.toPx()
            val railHeight = size.height - topInset * 2
            val right = size.width - 6.dp.toPx()
            val activeIdx = ticks.indexOf(highlighted).coerceAtLeast(0)
            val mappedActive = if (visibleTickCount == ticks.size) activeIdx
            else ((activeIdx.toFloat() / (ticks.size - 1).coerceAtLeast(1)) * (visibleTickCount - 1)).roundToInt()

            for (i in 0 until visibleTickCount) {
                val active = (showTurnList || dragging) && i == mappedActive
                val y = topInset + ((i + 0.5f) / visibleTickCount) * railHeight
                val w = if (active) 18.dp.toPx() else 10.dp.toPx()
                val h = if (active) 3.dp.toPx() else 2.2.dp.toPx()
                drawRoundRect(
                    color = if (active) colors.accent else colors.labelTertiary.copy(alpha = 0.48f),
                    topLeft = Offset(right - w, y - h / 2),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(h / 2),
                )
            }
        }
    }
}

/** Interactive `ask_user_question` card forwarded from the desktop agent ("需要你拍板"). */
@Composable
private fun PendingQuestionCard(
    pending: PendingQuestion,
    onSubmit: (List<UserQuestionAnswerItem>) -> Unit,
) {
    val colors = DswTheme.colors
    var selections by remember(pending.questionId) { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var customs by remember(pending.questionId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var submitting by remember(pending.questionId) { mutableStateOf(false) }
    val ready = pending.questions.isNotEmpty() && pending.questions.all { question ->
        selections[question.id].orEmpty().isNotEmpty() || customs[question.id].orEmpty().isNotBlank()
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(DswTheme.radius.m),
        color = colors.inputFill,
        border = BorderStroke(0.5.dp, colors.borderL2),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                pending.questions.firstOrNull()?.header?.takeIf { it.isNotBlank() } ?: "需要你拍板",
                color = colors.labelPrimary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
            Column(
                Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                pending.questions.forEach { question ->
                    val chosen = selections[question.id].orEmpty()
                    val single = !question.multiSelect
                    Text(question.question, color = colors.labelPrimary, fontSize = 14.sp, lineHeight = 21.sp)
                    question.detail?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = colors.labelSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    question.options.forEach { option ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(DswTheme.radius.s))
                                .clickable {
                                    val next = when {
                                        single -> setOf(option.label)
                                        option.label in chosen -> chosen - option.label
                                        else -> chosen + option.label
                                    }
                                    selections = selections + (question.id to next)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked = option.label in chosen, onCheckedChange = null)
                            Column(Modifier.weight(1f)) {
                                Text(option.label, color = colors.labelPrimary, fontSize = 13.sp, lineHeight = 20.sp)
                                option.description?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, color = colors.labelTertiary, fontSize = 11.sp, lineHeight = 17.sp)
                                }
                            }
                        }
                    }
                    if (question.options.isEmpty()) {
                        OutlinedTextField(
                            value = customs[question.id].orEmpty(),
                            onValueChange = { customs = customs + (question.id to it) },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("输入你的答案", fontSize = 13.sp) },
                            maxLines = 3,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    enabled = ready && !submitting,
                    onClick = {
                        if (!ready || submitting) return@Button
                        submitting = true
                        onSubmit(
                            pending.questions.map { question ->
                                UserQuestionAnswerItem(
                                    id = question.id,
                                    selected = selections[question.id].orEmpty().toList(),
                                    custom = customs[question.id]?.trim()?.takeIf { it.isNotEmpty() },
                                )
                            },
                        )
                    },
                ) { Text(if (submitting) "提交中…" else "提交答案") }
            }
        }
    }
}

/** Official sessionRow：height 32px、radius-md、左侧 16×20 slot、标题 14px + 右侧相对时间。 */
@Composable
private fun SidebarSessionRow(
    session: ChatSession,
    selected: Boolean,
    enabled: Boolean,
    viewModel: HarnessViewModel,
    menuExpanded: Boolean = false,
    onMenu: () -> Unit = {},
    onDismissMenu: () -> Unit = {},
    onRename: () -> Unit = {},
    onFork: () -> Unit = {},
    onArchive: () -> Unit = {},
) {
    val sessionSelected = LocalSessionDrawerSelected.current
    val colors = DswTheme.colors
    val title = session.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.untitled)
    Row(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(DswTheme.radius.m))
            .clickable(enabled = enabled) { viewModel.selectSession(session.id); sessionSelected() }
            .background(if (selected) colors.interactiveHover else Color.Transparent)
            // 左侧固定 20dp 状态槽（16dp spinner + 4dp 间距），标题仍从 28dp 起，和原来对齐。
            .padding(start = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 官方会话行：标题与工作区名下的缩进对齐，仅运行/待审批时显示状态位。
        // 运行中显示 ongoing spinner，这样“正在生成的对话”在列表里能看出还在加载。
        // 待审批优先于运行中（spec §4.4：待处理行用 warning 点），这里是刻意顺序。
        // 单色（labelPrimary）而不是强调蓝：浅色模式近黑、深色模式近白，符合列表的黑白灰配色。
        when {
            session.pendingInteraction != null -> {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(8.dp).background(colors.warning, CircleShape))
                }
            }
            session.running -> {
                RunningStateDot(colors.labelPrimary)
                Spacer(Modifier.width(4.dp))
            }
            else -> Spacer(Modifier.width(20.dp))
        }
        Text(
            title,
            modifier = Modifier.weight(1f).padding(end = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = colors.labelPrimary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Text(relativeTimeLabel(session.updatedAt), color = colors.labelTertiary, fontSize = 12.sp, lineHeight = 18.sp)
        // 联机会话行同样提供 ⋮ 操作菜单（与本地会话行的置顶/重命名/分叉/归档/删除对齐）。
        Box {
            IconButton(onClick = onMenu, enabled = enabled, modifier = Modifier.size(24.dp)) {
                Icon(
                    Icons.Outlined.MoreVert,
                    stringResource(R.string.session_actions),
                    Modifier.size(15.dp),
                    tint = colors.labelTertiary,
                )
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = onDismissMenu) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename_session)) },
                    onClick = onRename,
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.fork_session)) },
                    onClick = onFork,
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.archive_session)) },
                    onClick = onArchive,
                )
            }
        }
    }
}

/** 官方 projectRow：height 34px、左侧文件夹 slot、会话计数。 */
@Composable
private fun WorkspaceRow(title: String, sessionCount: Int, expanded: Boolean, onToggle: () -> Unit) {
    val colors = DswTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(DswTheme.radius.m))
            .clickable(onClick = onToggle)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp, 20.dp), contentAlignment = Alignment.Center) {
            Icon(
                if (expanded) Icons.Outlined.FolderOpen else Icons.Outlined.Folder,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = colors.labelTertiary,
            )
        }
        Text(
            title,
            modifier = Modifier.weight(1f).padding(start = 4.dp, end = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = colors.labelPrimary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

/** 官方 sessions.expand / sessions.collapse 行。 */
@Composable
private fun OverflowRow(hidden: Int, expanded: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
        Text(
            if (expanded) stringResource(R.string.sessions_collapse) else stringResource(R.string.sessions_expand, maxOf(hidden, 0)),
            modifier = Modifier.padding(start = 28.dp, top = 6.dp, bottom = 8.dp),
            color = DswTheme.colors.labelTertiary,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
    }
}

/** 官方 searchResultRow：radius-lg、min-height 48px、标题 14/20 + 元信息 12/17。 */
@Composable
private fun SearchResultRow(session: ChatSession, selected: Boolean, onClick: () -> Unit) {
    val colors = DswTheme.colors
    val title = session.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.untitled)
    val meta = session.workspaceTitle?.takeIf { it.isNotBlank() } ?: session.cwd
    Surface(
        onClick = onClick,
        color = if (selected) colors.interactiveHover else Color.Transparent,
        shape = RoundedCornerShape(DswTheme.radius.l),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.labelPrimary, fontSize = 14.sp, lineHeight = 20.sp)
            if (meta.isNotBlank()) {
                Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.labelTertiary, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
    }
}

/** 官方侧栏全局面板行（sidebar.panellist）：34px 高。 */
@Composable
private fun SidebarPanelEntry(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = DswTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(DswTheme.radius.m))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.labelSecondary)
        Text(label, color = colors.labelPrimary, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SessionRow(
    session: ChatSession,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onRename: (String) -> Unit,
    onFork: () -> Unit,
    onArchive: () -> Unit,
) {
    val displayTitle = session.title ?: session.workspaceTitle ?: session.cwd.ifBlank { session.id.take(12) }
    var menuExpanded by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var archiveOpen by remember { mutableStateOf(false) }
    var titleDraft by remember(session.id, displayTitle) { mutableStateOf(displayTitle) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(36.dp),
            shape = CircleShape,
            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Icon(
                Icons.Outlined.ChatBubbleOutline,
                null,
                modifier = Modifier.padding(9.dp),
                tint = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(displayTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Row(
                Modifier.padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (session.pendingInteraction == "approval") ApprovalStatusLabel()
                else StatusLabel(
                    if (session.running) stringResource(R.string.session_running) else stringResource(R.string.session_idle),
                    session.running,
                )
                session.workspaceTitle?.takeIf { it != displayTitle }?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        Box {
            IconButton(onClick = { menuExpanded = true }, enabled = enabled) {
                Icon(Icons.Outlined.MoreVert, stringResource(R.string.session_actions))
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename_session)) },
                    leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                    onClick = { titleDraft = displayTitle; renameOpen = true; menuExpanded = false },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.fork_session)) },
                    leadingIcon = { Icon(Icons.Outlined.SubdirectoryArrowRight, null) },
                    onClick = { menuExpanded = false; onFork() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.archive_session)) },
                    leadingIcon = { Icon(Icons.Outlined.Archive, null) },
                    onClick = { archiveOpen = true; menuExpanded = false },
                )
            }
        }
    }
    if (renameOpen) RenameDialog(
        title = stringResource(R.string.rename_session),
        value = titleDraft,
        onValueChange = { titleDraft = it },
        onConfirm = { onRename(titleDraft); renameOpen = false },
        onDismiss = { renameOpen = false },
    )
    if (archiveOpen) AlertDialog(
        onDismissRequest = { archiveOpen = false },
        title = { Text(stringResource(R.string.archive_session_title)) },
        text = { Text(stringResource(R.string.archive_session_warning)) },
        confirmButton = {
            TextButton(onClick = { onArchive(); archiveOpen = false }) { Text(stringResource(R.string.archive_session)) }
        },
        dismissButton = { TextButton(onClick = { archiveOpen = false }) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun ChatDetail(
    state: HarnessState,
    viewModel: HarnessViewModel,
    onOpenSidebar: (() -> Unit)?,
    modifier: Modifier,
    onOpenWorkbench: () -> Unit = {},
) {
    val selected = state.sessions.find { it.id == state.selectedSessionId }
    if (selected == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            EmptyState(Icons.Outlined.ChatBubbleOutline, stringResource(R.string.select_session))
        }
        return
    }
    var message by remember(selected.id) { mutableStateOf("") }
    var editing by rememberSaveable(selected.id) { mutableStateOf<Int?>(null) }
    var savedDraft by rememberSaveable(selected.id) { mutableStateOf("") }
    var modelSheet by remember(selected.id) { mutableStateOf(false) }
    var tasksExpanded by rememberSaveable(selected.id) { mutableStateOf(true) }
    val liveItems = state.liveChat?.takeIf { it.sessionId == selected.id }?.displayItems().orEmpty()
    val stats = state.history.conversationStats()
    val remoteRunning = state.remoteGenerating()
    val displayItems = remember(state.history, liveItems, remoteRunning) {
        io.github.hakunm.deepseekharness.ui.chat.ChatMessageActionBarPolicy.applyToRemoteItems(
            remoteConversationItems(state.history?.displayItems().orEmpty() + liveItems),
            isCurrentlyStreaming = remoteRunning,
        )
    }
    val todos = state.history?.todoItems().orEmpty()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Default pinned to bottom unless user manually drags upward!
    var remoteAutoFollowBottom by remember(selected.id) { mutableStateOf(true) }
    LaunchedEffect(listState.isScrollInProgress, listState.canScrollForward) {
        if (!listState.isScrollInProgress && !listState.canScrollForward) {
            remoteAutoFollowBottom = true
        }
    }
    LaunchedEffect(
        selected.id,
        displayItems.size,
        displayItems.lastOrNull()?.id,
        displayItems.lastOrNull()?.body?.length,
        state.liveChat?.revision,
        remoteAutoFollowBottom,
    ) {
        if (displayItems.isNotEmpty() && remoteAutoFollowBottom && state.loadingOlderSessionId == null) {
            listState.snapToVeryBottom()
        }
    }
    var firstVisibleHistoryId by remember(selected.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(displayItems.firstOrNull()?.id) {
        val previous = firstVisibleHistoryId
        val index = displayItems.indexOfFirst { it.id == previous }
        if (previous != null && index > 0 && listState.firstVisibleItemIndex == 0) {
            listState.scrollToItem(index + if (state.history?.hasMore == true) 1 else 0)
        }
        firstVisibleHistoryId = displayItems.firstOrNull()?.id
    }
    val latestHistoryState by androidx.compose.runtime.rememberUpdatedState(state)
    val historyScroll = remember(viewModel, selected.id) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput && available.y > 2f) {
                    remoteAutoFollowBottom = false
                    if (listState.firstVisibleItemIndex == 0 && latestHistoryState.history?.hasMore == true) {
                        viewModel.loadOlderHistory()
                    }
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }

    val context = LocalContext.current
    val localController = remember { LocalModeController.get(context) }
    val scrolledUnder by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 8 }
    }
    val canScrollForwardRemote by remember(listState) {
        derivedStateOf { listState.canScrollForward }
    }
    val latestRemoteAssistantId = remember(displayItems) {
        displayItems.lastOrNull { it.kind == ChatItemKind.ASSISTANT }?.id
    }
    val latestRemoteUserId = remember(displayItems) {
        displayItems.lastOrNull { it.kind == ChatItemKind.USER }?.id
    }
    val currentSel = state.sessionModels?.current
    val currentModelView = remember(state.sessionModels, currentSel) {
        currentSel?.let { sel ->
            state.sessionModels?.groups?.firstOrNull { it.id == sel.provider }?.models?.firstOrNull { it.id == sel.model }
        }
    }
    val remoteModelBrand = remember(localController.localModel, currentSel, currentModelView) {
        localController.localModel?.let { BrandResolver.forModel(it.id, it.name, providerName = it.template) }
            ?: BrandResolver.forModel(
                modelId = currentSel?.model,
                modelName = currentModelView?.name,
                providerId = currentSel?.provider.orEmpty(),
            )
    }
    val remoteModelShort = remember(localController.localModel, currentSel, currentModelView) {
        localController.localModel?.name
            ?: currentModelView?.name?.let { io.github.hakunm.deepseekharness.ui.chat.shortModelDisplayName(it) }
            ?: currentSel?.model?.let { io.github.hakunm.deepseekharness.ui.chat.shortModelDisplayName(it) }
            ?: "选择模型"
    }
    val remoteEffortShort = remember(localController.localModel, currentSel) {
        if (localController.localModel != null) null
        else currentSel?.reasoningEffort?.takeIf { it.isNotBlank() }?.let {
            io.github.hakunm.deepseekharness.ui.chat.reasoningStopFor(it).shortLabel
        }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var remoteBottomDockHeightPx by remember { mutableIntStateOf(0) }
    val remoteDensity = LocalDensity.current
    val remoteDynamicBottomPad = with(remoteDensity) {
        if (remoteBottomDockHeightPx > 0) remoteBottomDockHeightPx.toDp() + 18.dp else navBottom + 104.dp
    }
    val childSubagents = remember(state.sessions, selected.id) {
        state.sessions
            .filter { it.parentSessionId == selected.id || (it.origin == "subagent" && it.running) }
            .map {
                io.github.hakunm.deepseekharness.shared.chat.SubagentNode(
                    sessionId = it.id,
                    title = it.title.orEmpty(),
                    parentSessionId = it.parentSessionId,
                    running = it.running,
                    updatedAtMillis = it.updatedAt,
                )
            }
    }

    io.github.hakunm.deepseekharness.ui.glass.LiquidGlassSceneHost(
        baseColor = DswTheme.colors.bgBase,
        modifier = modifier.imePadding(),
        enabled = DswTheme.glass.isLiquidGlassActive && !DswTheme.glass.reduceTransparency,
        ambientBackdrop = {
            GoChatBackground(
                modifier = Modifier.fillMaxSize(),
                mood = io.github.hakunm.deepseekharness.ui.glass.DshBackdropMood.CHAT,
                showBottomAura = false,
            )
        },
        sceneContent = {
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().nestedScroll(historyScroll),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = statusTop + 82.dp,
                        bottom = remoteDynamicBottomPad,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (state.syncFailed > 0) {
                        item(key = "sync-failed") {
                            TextButton(onClick = viewModel::retryConversationSync) {
                                Text(stringResource(R.string.remote_sync_failed, state.syncFailed))
                            }
                        }
                    }
                    if (todos.isNotEmpty()) {
                        item(key = "todo-panel") {
                            TodoPanel(todos, tasksExpanded, onToggle = { tasksExpanded = !tasksExpanded })
                        }
                    }
                    if (state.history?.hasMore == true) {
                        item(key = "older-history") {
                            TextButton(onClick = viewModel::loadOlderHistory, enabled = state.loadingOlderSessionId != selected.id, modifier = Modifier.fillMaxWidth()) {
                                if (state.loadingOlderSessionId == selected.id) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(stringResource(R.string.older_messages))
                            }
                        }
                    }
                    if (state.history != null && displayItems.isEmpty()) {
                        item {
                            EmptyState(
                                Icons.Outlined.ChatBubbleOutline,
                                stringResource(R.string.no_readable_messages),
                                Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            )
                        }
                    }
                    items(displayItems, key = { it.id }, contentType = { it.kind }) { item ->
                        Column {
                            ChatItem(
                                item,
                                "${selected.id}:${item.id}",
                                latestReply = item.id == latestRemoteAssistantId,
                                stats = if (item.id == latestRemoteAssistantId) stats else null,
                                onEdit = if (item.kind == ChatItemKind.USER && item.id == latestRemoteUserId && !selected.running && !state.busy && "chat.write" in state.device?.scopes.orEmpty()) ({
                                    if (editing == null) savedDraft = message
                                    editing = item.seq; message = item.body.replace(ATTACHMENT_IMAGE_REGEX, "").trim()
                                }) else null,
                                media = { RemoteConversationMedia(item.body, selected.id, viewModel) },
                                remoteSessionId = selected.id,
                                remoteViewModel = viewModel,
                            )
                        }
                    }
                    // Inline remote execution timeline ONLY when subagents, approvals, questions, or active tool calls exist
                    val showRemoteTimeline = state.approvalState is ApprovalUiState.Pending ||
                        state.pendingQuestions.isNotEmpty() ||
                        childSubagents.isNotEmpty() ||
                        displayItems.any { it.kind == ChatItemKind.TOOL && it.streaming }
                    if (showRemoteTimeline) {
                        item(key = "remote:timeline") {
                            val activeItems = displayItems.takeLast(6).map { item ->
                                io.github.hakunm.deepseekharness.shared.chat.TimelineEntry(
                                    id = item.id,
                                    kind = when (item.kind) {
                                        ChatItemKind.TOOL -> io.github.hakunm.deepseekharness.shared.chat.TimelineEntryKind.TOOL_CALL
                                        ChatItemKind.REASONING, ChatItemKind.ASSISTANT -> io.github.hakunm.deepseekharness.shared.chat.TimelineEntryKind.REASONING
                                        else -> io.github.hakunm.deepseekharness.shared.chat.TimelineEntryKind.SYSTEM
                                    },
                                    title = item.title?.ifBlank { null } ?: if (item.kind == ChatItemKind.ASSISTANT) "助手回复" else "步骤更新",
                                    detail = item.body.take(120),
                                    active = item.streaming,
                                )
                            }
                            val remoteTimeline = io.github.hakunm.deepseekharness.shared.chat.ExecutionTimelineSnapshot(
                                phase = when {
                                    state.approvalState is ApprovalUiState.Pending -> io.github.hakunm.deepseekharness.shared.chat.TimelinePhase.WAITING_APPROVAL
                                    state.pendingQuestions.isNotEmpty() -> io.github.hakunm.deepseekharness.shared.chat.TimelinePhase.WAITING_QUESTION
                                    remoteRunning -> io.github.hakunm.deepseekharness.shared.chat.TimelinePhase.TOOL_RUNNING
                                    else -> io.github.hakunm.deepseekharness.shared.chat.TimelinePhase.IDLE
                                },
                                headline = when {
                                    state.approvalState is ApprovalUiState.Pending -> "等待工具执行审批"
                                    state.pendingQuestions.isNotEmpty() -> "等待你的拍板回答"
                                    childSubagents.isNotEmpty() -> "子代理协作执行中（${childSubagents.size}）"
                                    else -> "正在执行工具…"
                                },
                                elapsedMillis = state.history?.activeTurnStartMillis()?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) } ?: 0L,
                                entries = activeItems,
                                subagents = childSubagents,
                                pendingApprovals = (state.approvalState as? ApprovalUiState.Pending)?.items?.size ?: 0,
                                pendingQuestions = state.pendingQuestions.size,
                            )
                            io.github.hakunm.deepseekharness.ui.chat.ExecutionTimelineBar(
                                snapshot = remoteTimeline,
                                onStop = null,
                                onSendNote = if (remoteRunning && "chat.write" in state.device?.scopes.orEmpty()) ({ note -> viewModel.sendMessage(note, true) }) else null,
                                onSelectSubagent = { sid -> viewModel.selectSession(sid) },
                            )
                        }
                    }
                    if (remoteRunning) {
                        item(key = "remote:seeking") {
                            SeekingStatus(selected.id, startedAt = state.history?.activeTurnStartMillis())
                        }
                    }
                }
                var historyLoading by remember(state.selectedSessionId) { mutableStateOf(false) }
                LaunchedEffect(state.history, state.selectedSessionId) {
                    historyLoading = false
                    if (state.history == null) {
                        delay(400)
                        if (state.history == null) historyLoading = true
                    }
                }
                if (state.history == null && historyLoading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }
                ConversationScrollbar(
                    state = listState,
                    ticks = remember(displayItems, state.history?.hasMore) {
                        val header = if (state.history?.hasMore == true) 1 else 0
                        displayItems.mapIndexedNotNull { index, item ->
                            if (item.kind == ChatItemKind.USER) ConversationTick(index + header, item.body) else null
                        }
                    },
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().statusBarsPadding().navigationBarsPadding().padding(top = 68.dp, bottom = 96.dp),
                )
            }
        },
        overlayChrome = {
            // Top Floating Multi-Island Liquid Glass Header
            io.github.hakunm.deepseekharness.ui.chat.DshFloatingChatHeader(
                title = selected.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.untitled),
                statusText = when {
                    selected.pendingInteraction == "approval" -> "等待审批"
                    remoteRunning -> "生成中"
                    state.connected -> "电脑端"
                    else -> "离线"
                },
                statusDotColor = when {
                    selected.pendingInteraction == "approval" -> DswTheme.colors.warning
                    remoteRunning -> DswTheme.colors.accent
                    state.connected -> Color(0xFF22C55E)
                    else -> DswTheme.colors.labelTertiary
                },
                modelBrand = remoteModelBrand,
                modelShortLabel = remoteModelShort,
                reasoningShortLabel = remoteEffortShort,
                onOpenSidebar = onOpenSidebar,
                onTitleClick = onOpenWorkbench,
                onModelClick = { modelSheet = true },
                onTrailingAction = onOpenWorkbench,
                trailingIsNewChat = true,
                onSecondaryTrailingAction = null,
                onOpenAccount = LocalAccountNavigation.current,
                onNewChatAction = { viewModel.selectSession(null) },
                workspacePillLabel = selected.workspaceTitle ?: state.chatWorkspaces.firstOrNull { it.id == selected.workspaceId }?.title,
                scrolledUnder = scrolledUnder,
                modifier = Modifier.align(Alignment.TopCenter),
            )

            // Centered animated Liquid Glass Scroll-to-Bottom droplet
            io.github.hakunm.deepseekharness.ui.chat.DshScrollToBottomButton(
                visible = canScrollForwardRemote,
                streaming = remoteRunning,
                onClick = {
                    remoteAutoFollowBottom = true
                    scope.launch { listState.animateToVeryBottom() }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = remoteDynamicBottomPad - 2.dp),
            )

            // Bottom Floating Dock (measured dynamically so LazyColumn NEVER collides with dock content)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { remoteBottomDockHeightPx = it.height }
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.38f to Color.Transparent,
                                0.78f to DswTheme.colors.bgBase.copy(alpha = 0.78f),
                                1.0f to DswTheme.colors.bgBase.copy(alpha = 0.96f),
                            ),
                        ),
                    )
                    .navigationBarsPadding(),
            ) {
                val remoteQueueState by io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.state.collectAsState()
                val remoteQueueKey = "remote:${selected.id}"
                val remoteQueuedItems = remoteQueueState.forSession(remoteQueueKey)
                var wasRemoteRunning by remember(remoteQueueKey) { mutableStateOf(false) }
                LaunchedEffect(remoteRunning, remoteQueueKey, remoteQueuedItems.size) {
                    if (wasRemoteRunning && !remoteRunning && !state.busy && remoteQueuedItems.isNotEmpty()) {
                        val next = io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.popNext(remoteQueueKey)
                        if (next != null) viewModel.sendMessage(next.text, false)
                    }
                    wasRemoteRunning = remoteRunning
                }
                io.github.hakunm.deepseekharness.ui.chat.MessageQueueBar(
                    items = remoteQueuedItems,
                    onMoveUp = { id -> io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.moveUp(remoteQueueKey, id) },
                    onRemove = { id -> io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.remove(remoteQueueKey, id) },
                    onSendNow = if ("chat.write" in state.device?.scopes.orEmpty()) ({ item ->
                        io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.remove(remoteQueueKey, item.id)
                        viewModel.sendMessage(item.text, true)
                    }) else null,
                )
                if (editing != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.remote_edit_notice), Modifier.weight(1f), fontSize = 12.sp)
                    TextButton(onClick = { editing = null; message = savedDraft }) { Text(stringResource(R.string.message_edit_cancel)) }
                }
                state.pendingQuestions.forEach { pending ->
                    PendingQuestionCard(pending) { answers -> viewModel.answerQuestion(pending, answers) }
                }
                when (val approvals = state.approvalState) {
                    ApprovalUiState.None -> Composer(
                        value = message,
                        onValueChange = { message = it },
                        showPluginChips = false,
                        state = state,
                        placeholder = "给 DSH 发消息…",
                        onStop = viewModel::cancelRun,
                        onModelClick = { modelSheet = true },
                        modelLabel = remoteModelShort,
                        onOpenWorkbench = onOpenWorkbench,
                        onNewChat = { viewModel.selectSession(null) },
                        statsRow = { ConversationStatsRow(state.history.sessionStats()) },
                        onPermissionSelect = viewModel::selectPermissionPreset,
                        onSteer = {
                            val seq = editing
                            val sent = message
                            if (seq == null) {
                                message = ""
                                viewModel.sendMessage(sent, true, selected.id) { ok ->
                                    if (!ok && message.isBlank()) message = sent
                                }
                            } else viewModel.editLatestMessage(seq, sent, selected.id) { editing = null; message = "" }
                        },
                        onQueue = {
                            if (io.github.hakunm.deepseekharness.ui.chat.ChatQueueController.enqueue(remoteQueueKey, message)) {
                                message = ""
                            }
                        },
                        onSend = {
                            remoteAutoFollowBottom = true
                            val seq = editing
                            val sent = message
                            if (seq == null) {
                                message = ""
                                viewModel.sendMessage(sent, false, selected.id) { ok ->
                                    if (!ok && message.isBlank()) message = sent
                                }
                            } else viewModel.editLatestMessage(seq, sent, selected.id) { editing = null; message = "" }
                        },
                    )
                    ApprovalUiState.Loading -> ApprovalLoading()
                    is ApprovalUiState.Pending -> approvals.items.firstOrNull()?.let { approval ->
                        ApprovalPanel(
                            approval = approval,
                            count = approvals.items.size,
                            deciding = false,
                            canWrite = "chat.write" in state.device?.scopes.orEmpty(),
                            onReject = { viewModel.decideApproval(approval, false) },
                            onAllowOnce = { viewModel.decideApproval(approval, true) },
                        )
                    }
                    is ApprovalUiState.Deciding -> ApprovalPanel(
                        approval = approvals.item,
                        count = approvals.items.size,
                        deciding = true,
                        canWrite = "chat.write" in state.device?.scopes.orEmpty(),
                        onReject = {},
                        onAllowOnce = {},
                    )
                }
            }
        },
    )
    if (modelSheet) ModelSheet(state, viewModel) { modelSheet = false }
}


@Composable
private fun TokenDetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = DswTheme.colors.labelSecondary, fontSize = 12.sp)
        Text(value, color = DswTheme.colors.chatAssistantContent, fontSize = 12.sp)
    }
}

@Composable
private fun ConversationHeader(
    session: ChatSession,
    state: HarnessState,
    viewModel: HarnessViewModel,
    onOpenSidebar: (() -> Unit)?,
    onOpenWorkbench: () -> Unit = {},
) {
    val headerRow: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (onOpenSidebar != null) {
                IconButton(onClick = onOpenSidebar, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Outlined.Menu,
                        stringResource(R.string.navigation),
                        Modifier.size(18.dp),
                        tint = DswTheme.colors.labelPrimary,
                    )
                }
            }
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    session.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.untitled),
                    color = DswTheme.colors.labelPrimary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (session.pendingInteraction == "approval") ApprovalStatusLabel(Modifier.padding(start = 4.dp))
            }
            IconButton(onClick = { viewModel.refreshHistory(force = true) }, enabled = !state.busy && !session.running, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Outlined.Refresh,
                    stringResource(R.string.refresh),
                    Modifier.size(17.dp),
                    tint = DswTheme.colors.labelSecondary,
                )
            }
            AnimatedVisibility(session.running, enter = fadeIn(), exit = fadeOut()) {
                IconButton(
                    onClick = viewModel::cancelRun,
                    enabled = "chat.write" in state.device?.scopes.orEmpty(),
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Outlined.Cancel,
                        stringResource(R.string.cancel_run),
                        Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
            io.github.hakunm.deepseekharness.ui.glass.DswGlassButton(
                onClick = onOpenWorkbench,
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
            ) {
                Icon(Icons.Outlined.Tune, stringResource(R.string.workbench_title), Modifier.size(15.dp))
            }
        }
    }
    if (DswTheme.glass.isLiquidGlassActive) {
        Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp)) {
            io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.CHROME,
                cornerRadius = 100.dp,
            ) {
                headerRow()
            }
        }
    } else {
        Box(Modifier.statusBarsPadding()) { headerRow() }
        HorizontalDivider(color = DswTheme.colors.borderL3)
    }
}

@Composable
private fun ApprovalStatusLabel(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            Icons.Outlined.WarningAmber,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.tertiary,
        )
        Text(
            stringResource(R.string.awaiting_approval),
            color = MaterialTheme.colorScheme.tertiary,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun ApprovalLoading() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.approval_loading), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ApprovalPanel(
    approval: PendingApproval,
    count: Int,
    deciding: Boolean,
    canWrite: Boolean,
    onReject: () -> Unit,
    onAllowOnce: () -> Unit,
) {
    val fullAccess = approval.risk == "full-access"
    var showRiskDialog by rememberSaveable(approval.id) { mutableStateOf(false) }
    var acknowledged by rememberSaveable(approval.id) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, if (fullAccess) MaterialTheme.colorScheme.tertiary else DswTheme.colors.borderL2),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (fullAccess) Icons.Outlined.WarningAmber else Icons.Outlined.Build,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (fullAccess) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                )
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.approval_required), style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (count > 1) stringResource(R.string.approval_count, approval.toolName, count)
                        else approval.toolName,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (deciding) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            approval.reason?.takeIf(String::isNotBlank)?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            approval.detail?.takeIf(String::isNotBlank)?.let { detail ->
                Text(
                    stringResource(R.string.approval_command_preview),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                )
                SelectionContainer {
                    Text(
                        detail,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 144.dp)
                            .verticalScroll(rememberScrollState())
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small)
                            .padding(8.dp),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (fullAccess) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                    Text(
                        stringResource(R.string.full_access),
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            if (fullAccess && DswTheme.glass.isLiquidGlassActive && canWrite && !deciding) {
                io.github.hakunm.deepseekharness.ui.glass.DswGlassSlideToConfirm(
                    label = stringResource(R.string.slide_confirm_full_access),
                    confirmedLabel = stringResource(R.string.confirm_allow_once),
                    onConfirmed = onAllowOnce,
                    accentColor = DswTheme.colors.warning,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                OutlinedButton(onClick = onReject, enabled = canWrite && !deciding) {
                    Text(stringResource(R.string.reject))
                }
                if (!fullAccess || !DswTheme.glass.isLiquidGlassActive) {
                    Button(
                        onClick = {
                            if (fullAccess) {
                                acknowledged = false
                                showRiskDialog = true
                            } else onAllowOnce()
                        },
                        enabled = canWrite && !deciding,
                    ) {
                        Text(stringResource(R.string.allow_once))
                    }
                }
            }
        }
    }
    if (showRiskDialog) {
        AlertDialog(
            onDismissRequest = { showRiskDialog = false; acknowledged = false },
            icon = { Icon(Icons.Outlined.WarningAmber, null, tint = MaterialTheme.colorScheme.tertiary) },
            title = { Text(stringResource(R.string.confirm_full_access)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.full_access_warning))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it })
                        Text(stringResource(R.string.full_access_ack), Modifier.padding(start = 4.dp))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showRiskDialog = false; acknowledged = false }) {
                    Text(stringResource(R.string.close))
                }
            },
            confirmButton = {
                Button(
                    onClick = { showRiskDialog = false; onAllowOnce() },
                    enabled = acknowledged,
                ) {
                    Text(stringResource(R.string.confirm_allow_once))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Composer(
    value: String,
    onValueChange: (String) -> Unit,
    state: HarnessState,
    placeholder: String = "给 DSH 发消息…",
    onModelClick: () -> Unit,
    modelEnabled: Boolean = false,
    modelLabel: String? = null,
    localBusy: Boolean = false,
    localActive: Boolean = false,
    showPluginChips: Boolean = false,
    attachments: List<LocalAttachment> = emptyList(),
    onAttachmentsChange: (List<LocalAttachment>) -> Unit = {},
    attachedFormulas: List<io.github.hakunm.deepseekharness.markdown.AttachedFormula> = emptyList(),
    onConfirmFormula: (() -> Unit)? = null,
    onRemoveFormula: ((String) -> Unit)? = null,
    onInspectFormula: ((io.github.hakunm.deepseekharness.markdown.AttachedFormula) -> Unit)? = null,
    targetSessionKey: String = "draft",
    onAppendAttachmentsForSession: ((String, List<LocalAttachment>) -> Unit)? = null,
    isTaskMode: Boolean = false,
    autoExecuteEnabled: Boolean = false,
    onToggleAutoExecute: ((Boolean) -> Unit)? = null,
    onOpenAutomation: (() -> Unit)? = null,
    isEditing: Boolean = false,
    onQuickPrompt: ((String) -> Unit)? = null,
    onStop: () -> Unit = {},
    onOpenWorkbench: (() -> Unit)? = null,
    onNewChat: (() -> Unit)? = null,
    onOpenWorkspace: (() -> Unit)? = null,
    onOpenThemePicker: (() -> Unit)? = null,
    onOpenPermissionSheet: (() -> Unit)? = null,
    onOpenLiveVoice: (() -> Unit)? = null,
    phoneControlActive: Boolean = false,
    phoneControlReady: Boolean = false,
    phoneControlSummary: String? = null,
    onTogglePhoneControl: (() -> Unit)? = null,
    onOpenPhoneControlSetup: (() -> Unit)? = null,
    composerFocused: Boolean = false,
    onComposerFocusChange: (Boolean) -> Unit = {},
    workspaceLabel: String = "工作区",
    statsRow: (@Composable () -> Unit)? = null,
    selectors: @Composable () -> Unit = {},
    localPermission: LocalPermission? = null,
    onLocalPermissionSelect: (LocalPermission) -> Unit = {},
    permissionOverride: PermissionSelect? = null,
    onPermissionSelect: (String) -> Unit,
    onSteer: () -> Unit,
    onQueue: (() -> Unit)? = null,
    onSend: () -> Unit,
) {
    val canWrite = "chat.write" in state.device?.scopes.orEmpty()
    var plusSheetOpen by remember { mutableStateOf(false) }
    var inlineThemeSheet by remember { mutableStateOf(false) }
    var previewCollapsed by remember(targetSessionKey) { mutableStateOf(false) }
    var showMathQuickBar by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val attachmentStore = remember(context) { LocalAttachmentStore(context) }
    val attachmentLimitLabel = stringResource(R.string.attachment_limit)
    val attachmentErrorLabel = stringResource(R.string.attachment_import_error)
    val importScope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var attachmentError by remember { mutableStateOf<String?>(null) }
    // Capture session key BEFORE launching external pickers so switching sessions mid-import routes safely!
    var pendingImportSessionKey by remember { mutableStateOf(targetSessionKey) }
    var pendingCameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val latestSessionKey by androidx.compose.runtime.rememberUpdatedState(targetSessionKey)
    val latestAttachments by androidx.compose.runtime.rememberUpdatedState(attachments)

    fun deliverImported(sessionKey: String, imported: List<LocalAttachment>) {
        if (imported.isEmpty()) return
        if (onAppendAttachmentsForSession != null) {
            onAppendAttachmentsForSession(sessionKey, imported)
        } else if (sessionKey == latestSessionKey) {
            onAttachmentsChange((latestAttachments + imported).distinctBy { it.id }.take(4))
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val capturedSession = pendingImportSessionKey
        if (uris.isNotEmpty() && !importing && localActive) {
            val selected = uris.distinct()
            if (selected.size + latestAttachments.size > 4) {
                attachmentError = attachmentLimitLabel
            } else {
                importing = true
                attachmentError = null
                importScope.launch {
                    try {
                        val imported = attachmentStore.importAll(selected)
                        deliverImported(capturedSession, imported)
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        attachmentError = failure.message ?: attachmentErrorLabel
                    } finally {
                        importing = false
                    }
                }
            }
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val capturedSession = pendingImportSessionKey
        val photoUri = pendingCameraUri
        pendingCameraUri = null
        if (success && photoUri != null && localActive) {
            importing = true
            attachmentError = null
            importScope.launch {
                try {
                    val imported = attachmentStore.importAll(listOf(photoUri))
                    deliverImported(capturedSession, imported)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    attachmentError = failure.message ?: attachmentErrorLabel
                } finally {
                    importing = false
                }
            }
        }
    }
    fun launchPicker(type: String) {
        plusSheetOpen = false
        pendingImportSessionKey = targetSessionKey
        try { picker.launch(arrayOf(type)) } catch (failure: Exception) {
            attachmentError = attachmentErrorLabel
        }
    }
    fun launchCamera() {
        plusSheetOpen = false
        if (attachments.size >= 4) {
            attachmentError = attachmentLimitLabel
            return
        }
        pendingImportSessionKey = targetSessionKey
        runCatching {
            val dir = java.io.File(context.cacheDir, "camera_captures").apply { mkdirs() }
            val file = java.io.File(dir, "capture-${System.currentTimeMillis()}.jpg")
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        }.onFailure {
            pendingCameraUri = null
            attachmentError = "无法启动相机：${it.message ?: "请检查相机权限"}"
        }
    }
    val generating = if (localActive) localBusy else state.remoteGenerating()
    val hasMathPreview = remember(value) {
        value.isNotBlank() && io.github.hakunm.deepseekharness.markdown.MathMarkdownParser.containsMath(
            value,
            allowUnclosedTrailing = true,
            detectBareLaTeX = true,
        )
    }
    val mentionMatches = remember(value, localActive) {
        if (localActive) io.github.hakunm.deepseekharness.ui.chat.ToolMentionOption.matchQuery(value) else emptyList()
    }
    val draftReady = (value.isNotBlank() || (localActive && (attachments.isNotEmpty() || attachedFormulas.isNotEmpty()))) && !generating && !importing && (localActive || !state.busy)
    fun sendDraft() { if (draftReady) onSend() }
    val (voiceController, requestVoicePermission) = io.github.hakunm.deepseekharness.ui.chat.rememberNativeVoiceController(
        onDraftChange = onValueChange,
    )
    val pluginState by remember(context) { io.github.hakunm.deepseekharness.plugins.GoPluginStore.get(context) }.state.collectAsState()
    val pluginChips = remember(pluginState) {
        pluginState.active().flatMap { it.composerChips.orEmpty() }.take(8)
    }
    val activeThemeName = io.github.hakunm.deepseekharness.ui.theme.activeThemeDisplayName()
    val permissionText = when {
        localPermission != null -> stringResource(localPermission.labelRes)
        else -> (permissionOverride ?: state.history?.permissionSelect())?.currentValue ?: "默认权限"
    }

    Column(Modifier.fillMaxWidth()) {
        // Show compact glass notice banner only for voice permission/error tips (live waveform lives inline inside the capsule!)
        if (!voiceController.isActive && !voiceController.notice.isNullOrBlank()) {
            io.github.hakunm.deepseekharness.ui.chat.NativeVoiceStatusBanner(controller = voiceController)
        }
        if (showPluginChips && !DswTheme.glass.slimMode && pluginChips.isNotEmpty() && !generating && !voiceController.isActive) {
            io.github.hakunm.deepseekharness.ui.chat.ComposerPluginChipsRow(
                chips = pluginChips,
                onSelect = { chip ->
                    val trimmed = value.trimEnd()
                    onValueChange(if (trimmed.isEmpty()) chip.prompt else "$trimmed\n${chip.prompt}")
                },
            )
        }
        if (!localActive) CommandSuggestions(value, state.commands, onValueChange)
        if (mentionMatches.isNotEmpty() && !generating) {
            io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.FLOATING,
                cornerRadius = 20.dp,
                backdropScope = io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope.FOREGROUND,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    mentionMatches.forEach { opt ->
                        val sfIcon = when {
                            opt.title.contains("图片") -> "photo.on.rectangle"
                            opt.title.contains("Canvas", ignoreCase = true) -> "globe"
                            opt.title.contains("Research", ignoreCase = true) -> "sparkles"
                            else -> "folder"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onValueChange(io.github.hakunm.deepseekharness.ui.chat.ToolMentionOption.applySelection(value, opt))
                                }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            io.github.neoruaa.glasmio.icons.SfIcon(
                                systemName = sfIcon,
                                contentDescription = null,
                                size = 16.dp,
                                tint = DswTheme.colors.accent,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = opt.title,
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = opt.subtitle,
                                    color = DswTheme.colors.labelSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (importing) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.attachment_importing), fontSize = 12.sp)
            }
        }
        attachmentError?.let { Text(it, color = DswTheme.colors.danger, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp) }

        val isDark = !DswTheme.colors.isLight
        val isRecordingInline = voiceController.phase == io.github.hakunm.deepseekharness.ui.chat.NativeVoicePhase.LISTENING
        val isTranscribingInline = voiceController.phase == io.github.hakunm.deepseekharness.ui.chat.NativeVoicePhase.TRANSCRIBING
        val hasAttachments = attachments.isNotEmpty() || attachedFormulas.isNotEmpty()
        // Exact iOS ChatChromeAndComposer.swift:820 — sleek single-row capsule while keyboard opens empty or dictating;
        // smoothly expands IN-PLACE into the 2-row sky-blue frosted card on media attach, math preview, or typing text!
        val isExpandedCard = !voiceController.isActive &&
            (hasAttachments || hasMathPreview || showMathQuickBar || (composerFocused && value.isNotBlank()))
        val composerFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
        val composerKeyboard = LocalSoftwareKeyboardController.current
        val showLiveVoiceButton = !generating && !draftReady && !isTaskMode && localActive && onOpenLiveVoice != null

        val plusControl: @Composable () -> Unit = {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable { plusSheetOpen = true }
                    .semantics { contentDescription = "展开工具与选项" },
                contentAlignment = Alignment.Center,
            ) {
                io.github.neoruaa.glasmio.icons.SfIcon(
                    systemName = "plus",
                    contentDescription = null,
                    size = 19.dp,
                    tint = DswTheme.colors.labelPrimary.copy(alpha = 0.84f),
                )
            }
        }

        val trailingControls: @Composable () -> Unit = {
            when {
                isRecordingInline -> {
                    io.github.hakunm.deepseekharness.ui.chat.DshInlineDictationControls(
                        isDark = isDark,
                        accent = DswTheme.colors.accent,
                        onStopAndTranscribe = { voiceController.finishListening(autoSend = false) },
                        onStopAndSend = {
                            voiceController.finishListening(autoSend = true) { _ -> onSend() }
                        },
                    )
                }
                isTranscribingInline -> {
                    io.github.hakunm.deepseekharness.ui.chat.DshDictationSpinner(
                        isDark = isDark,
                        accent = DswTheme.colors.accent,
                    )
                }
                else -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!generating) {
                            io.github.hakunm.deepseekharness.ui.chat.HoldToSpeakMicButton(
                                controller = voiceController,
                                currentDraft = value,
                                onRequestPermission = requestVoicePermission,
                            )
                        }
                        if (generating) {
                            if ((value.isNotBlank() || hasAttachments) && onQueue != null) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(DswTheme.colors.accent)
                                        .clickable(onClick = onQueue)
                                        .semantics { contentDescription = "排队发送" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    io.github.neoruaa.glasmio.icons.SfIcon(
                                        systemName = "text.append",
                                        contentDescription = null,
                                        size = 15.dp,
                                        tint = Color.White,
                                    )
                                }
                            }
                            // Exact iOS red Stop circle (#EF4444 @ 0.88)
                            val stopDesc = stringResource(R.string.stop_generating)
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFEF4444).copy(alpha = 0.88f))
                                    .clickable(enabled = localActive || canWrite, onClick = onStop)
                                    .testTag("composer_send")
                                    .semantics { contentDescription = stopDesc },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size(12.dp).background(Color.White, RoundedCornerShape(2.5.dp)))
                            }
                        } else if (draftReady) {
                            val canClickSend = canWrite || modelEnabled
                            val sendDesc = stringResource(R.string.send_message)
                            // Exact iOS periwinkle #99AEFA light / accent dark Send circle (or checkmark when editing!)
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(if (isDark) DswTheme.colors.accent else Color(0xFF99AEFA))
                                    .clickable(enabled = canClickSend, onClick = ::sendDraft)
                                    .testTag("composer_send")
                                    .semantics { contentDescription = sendDesc },
                                contentAlignment = Alignment.Center,
                            ) {
                                io.github.neoruaa.glasmio.icons.SfIcon(
                                    systemName = if (isEditing) "checkmark" else "arrow.up",
                                    contentDescription = null,
                                    size = 15.5.dp,
                                    tint = if (isDark) Color.White else Color(0xFF0F172A),
                                )
                            }
                        } else if (showLiveVoiceButton) {
                            // Exact iOS frameless Live Voice icon (36dp, NO solid circle plate!)
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { onOpenLiveVoice?.invoke() }
                                    .testTag("composer_live_voice")
                                    .semantics { contentDescription = "开启实时语音对话" },
                                contentAlignment = Alignment.Center,
                            ) {
                                io.github.hakunm.deepseekharness.ui.chat.DshLiveVoiceIcon(
                                    tint = DswTheme.colors.labelPrimary.copy(alpha = 0.84f),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Structurally-stable single-BasicTextField expanding composer card (exact iOS ChatChromeAndComposer.swift:965-1054)
        val capsuleRow: @Composable () -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f))
                    .padding(
                        horizontal = if (isExpandedCard) 14.dp else 15.dp,
                        vertical = if (isExpandedCard) 12.dp else 10.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(if (isExpandedCard) 10.dp else 0.dp),
            ) {
                if (hasAttachments) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        attachedFormulas.forEach { formula ->
                            io.github.hakunm.deepseekharness.ui.markdown.ComposerFormulaAttachmentChip(
                                formula = formula,
                                accentColor = DswTheme.colors.accent,
                                isDark = isDark,
                                onTapInspect = { onInspectFormula?.invoke(formula) },
                                onRemove = { onRemoveFormula?.invoke(formula.id) },
                            )
                        }
                        attachments.forEach { attachment ->
                            val previewBmp by produceState<android.graphics.Bitmap?>(null, attachment.localPath) {
                                this.value = if (attachment.isImage) attachmentStore.loadPreview(attachment, 240) else null
                            }
                            val loadedPreview = previewBmp
                            if (attachment.isImage && loadedPreview != null) {
                                Box(
                                    modifier = Modifier
                                        .width(112.dp)
                                        .height(46.dp)
                                        .clip(CircleShape)
                                        .border(0.8.dp, Color.White.copy(alpha = if (isDark) 0.18f else 0.72f), CircleShape),
                                ) {
                                    Image(
                                        bitmap = loadedPreview.asImageBitmap(),
                                        contentDescription = attachment.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    if (!importing) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.CenterEnd)
                                                .padding(end = 8.dp)
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(Color.White.copy(alpha = 0.92f))
                                                .clickable { onAttachmentsChange(attachments.filterNot { it.id == attachment.id }) },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Outlined.Close, stringResource(R.string.attachment_remove, attachment.name), Modifier.size(13.dp), tint = Color(0xFF1F2937))
                                        }
                                    }
                                }
                            } else {
                                Surface(shape = CircleShape, color = if (isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.85f)) {
                                    Row(
                                        Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Outlined.Description, null, Modifier.size(15.dp), tint = DswTheme.colors.accent)
                                        Text(attachment.name, Modifier.widthIn(max = 120.dp).padding(horizontal = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                                        if (!importing) {
                                            IconButton(onClick = { onAttachmentsChange(attachments.filterNot { it.id == attachment.id }) }, modifier = Modifier.size(24.dp)) {
                                                Icon(Icons.Outlined.Close, stringResource(R.string.attachment_remove, attachment.name), Modifier.size(13.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (hasMathPreview && !voiceController.isActive) {
                    io.github.hakunm.deepseekharness.ui.markdown.ComposerMathPreviewStrip(
                        text = value,
                        accentColor = DswTheme.colors.accent,
                        isDark = isDark,
                        isCollapsed = previewCollapsed,
                        onToggleCollapsed = { previewCollapsed = !previewCollapsed },
                        onConfirmAsAttachment = if (localActive && onConfirmFormula != null && attachedFormulas.size < 4) onConfirmFormula else null,
                    )
                }
                AnimatedVisibility(visible = showMathQuickBar && !voiceController.isActive) {
                    io.github.hakunm.deepseekharness.ui.markdown.ComposerMathQuickBar(
                        accentColor = DswTheme.colors.accent,
                        isDark = isDark,
                        onInsert = { snippet -> onValueChange(value + snippet) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isExpandedCard) 8.dp else 11.dp),
                ) {
                    if (!isExpandedCard) {
                        plusControl()
                    }

                    // ONE fixed auto-growing text input slot overlaid with inline 17-band waveform while recording
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 36.dp, max = 140.dp)
                            .padding(horizontal = if (isExpandedCard) 4.dp else 0.dp)
                            .clickable(
                                enabled = !isRecordingInline && !isTranscribingInline,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                composerFocusRequester.requestFocus()
                                composerKeyboard?.show()
                            },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (isRecordingInline) {
                            io.github.hakunm.deepseekharness.ui.chat.DshInlineDictationWaveform(
                                level = voiceController.level,
                                active = true,
                                isDark = isDark,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer { alpha = if (isRecordingInline) 0f else 1f },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (value.isEmpty()) {
                                AnimatedContent(
                                    targetState = placeholder,
                                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(220)) },
                                    label = "composer-placeholder-fade",
                                ) { hintText ->
                                    Text(
                                        text = hintText,
                                        color = if (isDark) Color.White.copy(alpha = 0.42f) else Color(0xFF5F6368).copy(alpha = 0.84f),
                                        fontSize = 17.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            BasicTextField(
                                value = value,
                                onValueChange = onValueChange,
                                enabled = !isRecordingInline && !isTranscribingInline,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(composerFocusRequester)
                                    .onFocusChanged { onComposerFocusChange(it.isFocused) }
                                    .testTag("composer_input")
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown &&
                                            event.key == Key.Enter &&
                                            !event.isShiftPressed
                                        ) {
                                            sendDraft()
                                            true
                                        } else false
                                    },
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = 17.sp,
                                    lineHeight = 23.sp,
                                ),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(DswTheme.colors.accent),
                                maxLines = 6,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { sendDraft() }),
                            )
                        }
                    }

                    if (!isExpandedCard) {
                        trailingControls()
                    }
                }

                // Dedicated Row 2 bottom toolbar when expanded (exact iOS ChatChromeAndComposer.swift:1016-1044)
                if (isExpandedCard) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        plusControl()
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    if (showMathQuickBar || hasMathPreview) DswTheme.colors.accent.copy(alpha = if (isDark) 0.20f else 0.12f)
                                    else Color.Transparent,
                                )
                                .clickable { showMathQuickBar = !showMathQuickBar }
                                .semantics { contentDescription = "数学公式键盘" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "ƒx",
                                color = if (showMathQuickBar || hasMathPreview) DswTheme.colors.accent else DswTheme.colors.labelPrimary.copy(alpha = 0.72f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = FontFamily.Serif,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        trailingControls()
                    }
                }
            }
        }

        val expandedShape = remember { ContinuousRoundedRectangle(28.dp) }
        val collapsedDarkTint = if (isDark) {
            (if (isTaskMode) Color(0xFF6366F1) else Color(0xFF3B82F6)).copy(alpha = 0.14f)
        } else null

        // STRUCTURALLY STABLE SINGLE CONTAINER (exact iOS ChatChromeAndComposer.swift:965-1102):
        // The background layer swaps smoothly behind `capsuleRow()` via `matchParentSize()`,
        // so `BasicTextField` NEVER unmounts, NEVER drops keyboard focus, and NEVER loses IME composing text!
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (isExpandedCard) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(expandedShape)
                        .background(
                            brush = if (isDark) {
                                androidx.compose.ui.graphics.Brush.verticalGradient(
                                    listOf(Color(0xFF141C2B).copy(alpha = 0.88f), Color(0xFF101827).copy(alpha = 0.92f)),
                                )
                            } else {
                                // Exact iOS sky-blue expanded composer gradient (#ECF8FF -> #E2F3FE)
                                androidx.compose.ui.graphics.Brush.linearGradient(
                                    listOf(Color(0xFFECF8FF).copy(alpha = 0.94f), Color(0xFFE2F3FE).copy(alpha = 0.92f)),
                                )
                            },
                        )
                        .border(
                            width = 1.dp,
                            color = if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.92f),
                            shape = expandedShape,
                        ),
                )
            } else if (DswTheme.glass.isLiquidGlassActive) {
                io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface(
                    modifier = Modifier.matchParentSize(),
                    tier = io.github.hakunm.deepseekharness.shared.design.GlassTier.FLOATING,
                    cornerRadius = 100.dp,
                    tintOverride = collapsedDarkTint,
                    backdropScope = io.github.hakunm.deepseekharness.ui.glass.GlassBackdropScope.FOREGROUND,
                ) {}
            } else {
                Surface(
                    modifier = Modifier.matchParentSize(),
                    shape = CircleShape,
                    color = DswTheme.colors.inputFill,
                    border = BorderStroke(1.dp, DswTheme.colors.borderL2),
                ) {}
            }
            capsuleRow()
        }
    }

    // Image-3 Apple iOS 26 Floating Liquid Glass `+` Action Sheet!
    if (plusSheetOpen) {
        io.github.hakunm.deepseekharness.ui.chat.DshPlusActionSheet(
            onDismiss = { plusSheetOpen = false },
            localActive = localActive,
            workspaceLabel = workspaceLabel,
            modelSummary = "当前：${modelLabel?.takeIf { it.isNotBlank() } ?: "选择模型"} · 点击切换或调节星光推理条",
            themeSummary = activeThemeName,
            permissionSummary = "当前：$permissionText",
            onPickImage = { launchPicker("image/*") },
            onTakePhoto = if (localActive) ({ launchCamera() }) else null,
            onPickWorkspace = { onOpenWorkspace?.invoke() },
            onPickFile = { launchPicker("*/*") },
            onOpenWorkbench = { onOpenWorkbench?.invoke() },
            onOpenModelPicker = onModelClick,
            onOpenThemePicker = {
                if (onOpenThemePicker != null) onOpenThemePicker() else inlineThemeSheet = true
            },
            onOpenPermission = { onOpenPermissionSheet?.invoke() },
            onNewChat = onNewChat,
            isTaskMode = isTaskMode,
            autoExecuteEnabled = autoExecuteEnabled,
            onToggleAutoExecute = onToggleAutoExecute,
            onOpenAutomation = onOpenAutomation,
            onQuickPrompt = onQuickPrompt,
            phoneControlActive = phoneControlActive,
            phoneControlReady = phoneControlReady,
            phoneControlSummary = phoneControlSummary,
            onTogglePhoneControl = onTogglePhoneControl,
            onOpenPhoneControlSetup = onOpenPhoneControlSetup,
            statsRow = statsRow,
        )
    }
    if (inlineThemeSheet) {
        io.github.hakunm.deepseekharness.ui.theme.DswThemePickerSheet(
            onDismiss = { inlineThemeSheet = false },
        )
    }
}

@Composable
private fun TodoPanel(todos: List<TodoItem>, expanded: Boolean, onToggle: () -> Unit) {
    val completeCount = todos.count { it.status == "completed" }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.animateContentSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    stringResource(R.string.current_tasks),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    stringResource(R.string.task_progress, completeCount, todos.size),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                )
                Icon(
                    if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(expanded) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    todos.forEach { todo ->
                        val (icon, tint, statusLabel) = when (todo.status) {
                            "completed" -> Triple(
                                Icons.Outlined.CheckCircle,
                                MaterialTheme.colorScheme.secondary,
                                stringResource(R.string.task_completed),
                            )
                            "in_progress" -> Triple(
                                Icons.Outlined.Edit,
                                MaterialTheme.colorScheme.primary,
                                stringResource(R.string.task_in_progress),
                            )
                            else -> Triple(
                                Icons.Outlined.RadioButtonUnchecked,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                                stringResource(R.string.task_pending),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp)
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Icon(icon, statusLabel, Modifier.size(18.dp), tint = tint)
                            Text(
                                todo.content,
                                modifier = Modifier.weight(1f),
                                color = if (todo.status == "completed") {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun CommandSuggestions(
    value: String,
    commands: List<CommandDescriptor>,
    onSelect: (String) -> Unit,
) {
    val query = value.removePrefix("/")
    val suggestions = if (
        value.startsWith("/") && query.none { it.isWhitespace() }
    ) {
        commands.filter { it.name.startsWith(query, ignoreCase = true) }.take(5)
    } else emptyList()
    AnimatedVisibility(visible = suggestions.isNotEmpty()) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, DswTheme.colors.borderL2),
        ) {
            Column(Modifier.padding(vertical = 5.dp)) {
                Text(
                    stringResource(R.string.available_commands),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                )
                suggestions.forEach { command ->
                    val supportingText = localizedCommandDescription(command) ?: command.description.ifBlank {
                        command.input?.hint?.let { stringResource(R.string.command_input_hint, it) }
                            ?: stringResource(R.string.command_input_hint, "")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable { onSelect("/${command.name} ") }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Outlined.Code, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.secondary)
                        Column(Modifier.weight(1f)) {
                            Text("/${command.name}", style = MaterialTheme.typography.labelLarge)
                            Text(
                                supportingText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun localizedCommandDescription(command: CommandDescriptor): String? = when (command.name) {
    "compact" -> stringResource(R.string.command_compact_description)
    "export" -> stringResource(R.string.command_export_description)
    "feedback" -> stringResource(R.string.command_feedback_description)
    "goal" -> stringResource(R.string.command_goal_description)
    "permission" -> stringResource(R.string.command_permission_description)
    "plan" -> stringResource(R.string.command_plan_description)
    else -> null
}

/** 本机权限控件：对齐官方的「仅可查看 / 工作区内修改 / 完全权限 / Auto review」。 */
@Composable
private fun LocalPermissionControl(
    value: LocalPermission,
    enabled: Boolean,
    onSelect: (LocalPermission) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.widthIn(max = 150.dp).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
        ) {
            Icon(Icons.Outlined.Lock, null, Modifier.size(18.dp))
            Text(
                stringResource(value.labelRes),
                modifier = Modifier.padding(start = 5.dp).weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
            )
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(17.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            LocalPermission.selectable.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option.labelRes)) },
                    trailingIcon = {
                        if (option == value) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp))
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun PermissionControl(
    value: PermissionSelect?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    // 还没有会话时服务端不下发权限选项：保留可点击的权限入口，点开说明获取条件，不伪造级别。
    if (value == null || value.options.isEmpty()) {
        var hintOpen by remember { mutableStateOf(false) }
        Box {
            Surface(
                onClick = { hintOpen = true },
                shape = RoundedCornerShape(DswTheme.radius.pill),
                color = Color.Transparent,
                border = BorderStroke(0.5.dp, DswTheme.colors.borderL2),
            ) {
                Row(
                    Modifier.height(28.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(14.dp), tint = DswTheme.colors.labelSecondary)
                    Text(
                        stringResource(R.string.access_mode),
                        color = DswTheme.colors.labelSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    Icon(Icons.Outlined.ExpandMore, null, Modifier.size(12.dp), tint = DswTheme.colors.labelSecondary)
                }
            }
            DropdownMenu(expanded = hintOpen, onDismissRequest = { hintOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.permission_needs_session), fontSize = 13.sp) },
                    enabled = false,
                    onClick = { hintOpen = false },
                )
            }
        }
        return
    }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmFullAccess by remember { mutableStateOf(false) }
    var acknowledged by remember { mutableStateOf(false) }
    val current = value.options.find { it.value == value.currentValue }
    val currentLabel = permissionLabel(value.currentValue, current?.name)

    Box {
        TextButton(
            onClick = { menuOpen = true },
            enabled = enabled,
            modifier = Modifier.widthIn(max = 124.dp).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
        ) {
            Icon(permissionIcon(value.currentValue), null, Modifier.size(18.dp))
            Text(
                currentLabel,
                modifier = Modifier.padding(start = 5.dp).weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
            )
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(17.dp))
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            Text(
                stringResource(R.string.access_mode),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            value.options.filterNot { it.value == "custom" }.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(permissionLabel(option.value, option.name))
                            option.description?.takeIf(String::isNotBlank)?.let { description ->
                                Text(
                                    description,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    },
                    onClick = {
                        menuOpen = false
                        if (option.value == "danger-full-access") {
                            acknowledged = false
                            confirmFullAccess = true
                        } else onSelect(option.value)
                    },
                    leadingIcon = { Icon(permissionIcon(option.value), null) },
                    trailingIcon = {
                        if (option.value == value.currentValue) Icon(Icons.Outlined.Check, null)
                    },
                )
            }
        }
    }

    if (confirmFullAccess) {
        AlertDialog(
            onDismissRequest = { confirmFullAccess = false; acknowledged = false },
            icon = { Icon(Icons.Outlined.WarningAmber, null, tint = MaterialTheme.colorScheme.tertiary) },
            title = { Text(stringResource(R.string.permission_full_access_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.permission_full_access_warning))
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { acknowledged = !acknowledged },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it })
                        Text(stringResource(R.string.permission_full_access_ack), Modifier.padding(start = 4.dp))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmFullAccess = false; acknowledged = false }) {
                    Text(stringResource(R.string.close))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmFullAccess = false
                        acknowledged = false
                        onSelect("danger-full-access")
                    },
                    enabled = acknowledged,
                ) {
                    Text(stringResource(R.string.enable_full_access))
                }
            },
        )
    }
}

@Composable
private fun permissionLabel(value: String?, fallback: String?): String = when (value) {
    "read-only" -> stringResource(R.string.permission_read_only)
    "workspace-write" -> stringResource(R.string.permission_workspace_write)
    "danger-full-access" -> stringResource(R.string.permission_full_access)
    "custom" -> stringResource(R.string.permission_custom)
    else -> fallback ?: value.orEmpty()
}

private fun permissionIcon(value: String?): ImageVector = when (value) {
    "workspace-write" -> Icons.Outlined.Edit
    "danger-full-access" -> Icons.Outlined.WarningAmber
    else -> Icons.Outlined.Lock
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    isUser: Boolean,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = DswTheme.colors
    if (!isUser) {
        // Assistant replies sit cleanly and borderlessly on the ambient canvas (matching iOS ChatMessageRow)
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
            contentAlignment = Alignment.TopStart,
        ) {
            CompositionLocalProvider(LocalContentColor provides colors.chatAssistantContent) {
                content()
            }
        }
        return
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopEnd,
    ) {
        val bubbleWidth = Modifier.widthIn(max = minOf(maxWidth * 0.84f, 525.dp))
        val bubbleShape = remember { ContinuousRoundedRectangle(22.dp) }
        // Exact iOS ChatMessageRow user bubble (#F1F3F5 light / white@0.13 dark, 22dp continuous corners, 17h x 11v padding)
        Box(
            modifier = bubbleWidth
                .clip(bubbleShape)
                .background(if (colors.isLight) Color(0xFFF1F3F5) else Color.White.copy(alpha = 0.13f))
                .then(
                    if (onLongClick != null) {
                        Modifier.combinedClickable(
                            onClick = {},
                            onLongClick = onLongClick,
                        )
                    } else Modifier,
                )
                .padding(horizontal = 17.dp, vertical = 11.dp),
        ) {
            CompositionLocalProvider(
                LocalContentColor provides if (colors.isLight) Color(0xFF1F2937) else Color.White,
            ) {
                content()
            }
        }
    }
}

@Composable
private fun ChatItem(
    item: ChatDisplayItem,
    feedbackKey: String,
    latestReply: Boolean = true,
    stats: ConversationStats? = null,
    onEdit: (() -> Unit)? = null,
    media: @Composable () -> Unit = {},
    remoteSessionId: String? = null,
    remoteViewModel: HarnessViewModel? = null,
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("message_feedback", android.content.Context.MODE_PRIVATE) }
    var feedback by remember(feedbackKey) { mutableStateOf(preferences.getString(feedbackKey, null)) }
    when (item.kind) {
        ChatItemKind.USER -> if (item.body.isNotBlank()) {
            var remoteUserMenu by remember(feedbackKey) { mutableStateOf(false) }
            val clipboardMgr = androidx.compose.ui.platform.LocalClipboardManager.current
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                Box {
                    MessageBubble(
                        isUser = true,
                        onLongClick = { remoteUserMenu = true },
                    ) {
                        Column {
                            val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
                            val hasTable = remember(item.body) {
                                io.github.hakunm.deepseekharness.markdown.MarkdownTableFormatting.containsMarkdownTable(item.body)
                            }
                            if (hasTable) {
                                io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
                                    markdown = item.body,
                                    isStreaming = false,
                                    bodyInkOverride = DswTheme.colors.chatUserContent,
                                    onOpenLink = { inAppViewer.openUrl(it) },
                                )
                            } else {
                                io.github.hakunm.deepseekharness.ui.markdown.MathRichText(
                                    text = item.body,
                                    inkColor = DswTheme.colors.chatUserContent,
                                    baseFontSizeSp = 16.5f,
                                    lineHeight = 24.sp,
                                    interpretMarkdown = false,
                                    detectBareLaTeX = true,
                                    onOpenLink = { inAppViewer.openUrl(it) },
                                )
                            }
                            media()
                        }
                    }
                    DropdownMenu(
                        expanded = remoteUserMenu,
                        onDismissRequest = { remoteUserMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("复制") },
                            leadingIcon = { Icon(Icons.Outlined.Description, null, Modifier.size(16.dp)) },
                            onClick = {
                                remoteUserMenu = false
                                clipboardMgr.setText(androidx.compose.ui.text.AnnotatedString(item.body))
                            },
                        )
                        if (onEdit != null) {
                            DropdownMenuItem(
                                text = { Text("编辑并重发") },
                                leadingIcon = { Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp)) },
                                onClick = { remoteUserMenu = false; onEdit() },
                            )
                        }
                    }
                }
            }
        }
        ChatItemKind.ASSISTANT -> {
            val completion = if (item.streaming) null else turnCompletionLabel(item)
            if (item.body.isNotBlank() || !item.reasoningBody.isNullOrBlank()) {
            MessageBubble(isUser = false) {
                Column {
                // Process / tool summary cleanly above prose (matching ccch1mneyyy/dsh-Go)
                item.reasoningBody?.let { reasoning ->
                    AssistantReasoning(reasoning, item.streaming, feedbackKey,
                        reasoningPreviewLine(reasoning, item.streaming, item.body.isNotBlank()),
                        header = completion, entries = item.processEntries)
                }
                if (completion != null && item.reasoningBody.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.padding(bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(15.dp), tint = DswTheme.colors.labelTertiary)
                        Text(
                            completion,
                            color = DswTheme.colors.labelTertiary,
                            fontSize = 12.sp,
                        )
                    }
                }
                if (item.body.isNotBlank()) {
                    if (remoteSessionId != null && remoteViewModel != null) {
                        RemoteConversationBody(
                            content = item.body,
                            sessionId = remoteSessionId,
                            viewModel = remoteViewModel,
                            isStreaming = item.streaming,
                            streamKey = "$remoteSessionId:${item.id}",
                        )
                    } else {
                        val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
                        io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
                            markdown = item.body,
                            isStreaming = item.streaming,
                            streamKey = feedbackKey,
                            onOpenLink = { inAppViewer.openUrl(it) },
                        )
                    }
                }
                if (remoteSessionId == null) media()
                RemoteDeliveryFiles(item.deliveredFiles, remoteSessionId, remoteViewModel)
                MessageActions(item.body, true, item.timestampMillis, item.usageTokens,
                    actionsVisible = item.actionsVisible && !item.streaming,
                    feedback = feedback, enabled = !item.streaming, latestReply = latestReply,
                    onFeedback = if (latestReply) ({ value ->
                        feedback = value.takeUnless { it == feedback }
                        preferences.edit().putString(feedbackKey, feedback).apply()
                    }) else null,
                    usageIdentity = feedbackKey,
                    usage = if (!item.streaming) item.turnUsage?.let { usage ->
                        val prompt = usage.inputTokens + (usage.cacheReadTokens ?: 0) +
                            (usage.cacheWriteTokens ?: 0)
                        io.github.hakunm.deepseekharness.local.ReplyUsage(
                            total = usage.totalTokens,
                            input = prompt,
                            uncachedInput = usage.inputTokens,
                            output = usage.outputTokens,
                            cacheRead = usage.cacheReadTokens,
                            cacheWrite = usage.cacheWriteTokens,
                            provider = usage.provider,
                            model = usage.model,
                        )
                    } else null)
                }
            }
            }
        }
        ChatItemKind.REASONING -> AssistantReasoning(
            item.body,
            item.streaming,
            feedbackKey,
            preview = reasoningPreviewLine(item.reasoningBody, item.streaming, false),
            header = if (item.streaming) null else turnCompletionLabel(item),
            entries = item.processEntries,
        )
        else -> ActivityRow(item)
    }
}

/**
 * Extreme agent messages can be hundreds of KB of Markdown; laying all of it out at once
 * exhausted the 256 MB heap while scrolling. Render a generous prefix and say what happened.
 */
private fun boundedMarkdown(content: String): String =
    if (content.length <= 24_000) content
    else content.take(24_000) + "\n\n…（消息过长，已折叠显示；完整内容请在电脑端查看）"

private data class RemoteImageOccurrence(val start: Int, val end: Int, val reference: String)

private val ATTACHMENT_IMAGE_REGEX = Regex("!\\[[^\\]]*]\\(attachment:[^)]+\\)")
private val REMOTE_IMAGE_MARKDOWN_REGEX = Regex("!\\[[^\\]]*]\\(\\s*(<[^>]+>|[^\\n]+?)\\s*\\)")
private val REMOTE_IMAGE_EXT_REGEX = Regex("\\.(png|jpe?g|gif|webp|svg)(?:[?#].*)?$", RegexOption.IGNORE_CASE)

private fun remoteImageOccurrences(content: String): List<RemoteImageOccurrence> =
    REMOTE_IMAGE_MARKDOWN_REGEX.findAll(content).mapNotNull { match ->
        val reference = match.groupValues[1].trim().removeSurrounding("<", ">").substringBefore(" \"")
        reference.takeIf { REMOTE_IMAGE_EXT_REGEX.containsMatchIn(it) }
            ?.let { RemoteImageOccurrence(match.range.first, match.range.last + 1, it) }
    }.toList()

@Composable
private fun RemoteConversationBody(
    content: String,
    sessionId: String,
    viewModel: HarnessViewModel,
    isStreaming: Boolean = false,
    streamKey: String? = null,
) {
    val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
    val images = remember(content) { remoteImageOccurrences(content) }
    if (images.isEmpty()) {
        io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
            markdown = content,
            isStreaming = isStreaming,
            streamKey = streamKey,
            onOpenLink = { inAppViewer.openUrl(it) },
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var cursor = 0
        images.forEachIndexed { idx, image ->
            content.substring(cursor, image.start).trim().takeIf(String::isNotBlank)?.let { segment ->
                io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
                    markdown = segment,
                    isStreaming = false,
                    streamKey = streamKey?.let { "$it:seg:$idx" },
                    onOpenLink = { inAppViewer.openUrl(it) },
                )
            }
            RemoteConversationMediaReference(image.reference, sessionId, viewModel)
            cursor = image.end
        }
        content.substring(cursor).trim().takeIf(String::isNotBlank)?.let { segment ->
            io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
                markdown = segment,
                isStreaming = isStreaming,
                streamKey = streamKey?.let { "$it:tail" },
                onOpenLink = { inAppViewer.openUrl(it) },
            )
        }
    }
}

@Composable
private fun RetainedLocalMarkdown(content: String) {
    val inAppViewer = io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer.current
    io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView(
        markdown = content,
        isStreaming = false,
        onOpenLink = { inAppViewer.openUrl(it) },
    )
}

/**
 * 官方 TurnProcessNodeView 的完成摘要：已完成，用时 9分33秒 / 已停止 / 处理失败。
 * 联机历史由 turn/start→turn/end 的事件时间差计算，本机由 LocalMessage.elapsedMillis 提供。
 */
@Composable
private fun turnCompletionLabel(item: ChatDisplayItem): String? {
    if (item.turnStatus == "stopped") return stringResource(R.string.turn_stopped)
    if (item.turnStatus == "failed") return stringResource(R.string.turn_failed)
    val elapsed = item.turnElapsedMillis ?: return null
    val totalSeconds = (elapsed / 1000).coerceAtLeast(1)
    val hours = (totalSeconds / 3600).toInt()
    val minutes = ((totalSeconds % 3600) / 60).toInt()
    val seconds = (totalSeconds % 60).toInt()
    val duration = when {
        hours > 0 -> stringResource(R.string.duration_hours_minutes, hours, minutes)
        minutes > 0 -> stringResource(R.string.duration_minutes_seconds, minutes, seconds)
        else -> stringResource(R.string.duration_seconds, seconds)
    }
    return stringResource(R.string.message_completed, duration)
}

@Composable
private fun AssistantReasoning(
    text: String,
    streaming: Boolean,
    identity: String,
    preview: String? = null,
    header: String? = null,
    entries: List<ProcessEntry> = emptyList(),
) {
    var expanded by rememberSaveable(identity) { mutableStateOf(false) }
    val isLight = DswTheme.colors.isLight
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f),
        label = "reasoning-chevron-rot",
    )
    val toolCount = entries.count { it.kind == ProcessEntryKind.TOOL }
    val isInterrupted = header?.startsWith("已中断") == true || header?.startsWith("已停止") == true
    val summaryTitle = when {
        streaming && !preview.isNullOrBlank() -> preview.trim()
        streaming -> "深度思考中…"
        toolCount > 0 -> "${header ?: "已完成深度思考"} · $toolCount 次工具"
        !header.isNullOrBlank() -> header.replace("已完成", "已完成深度思考")
        else -> "已完成深度思考"
    }

    // Exact iOS ChatMessageRow.swift:178-228 Gemini clean inline disclosure trigger + 14dp rounded card
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 3.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = summaryTitle,
                color = if (isInterrupted) Color(0xFFF59E0B) else DswTheme.colors.labelSecondary,
                fontSize = 14.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            io.github.neoruaa.glasmio.icons.SfIcon(
                systemName = "chevron.right",
                contentDescription = null,
                size = 11.dp,
                tint = DswTheme.colors.labelSecondary.copy(alpha = 0.8f),
                modifier = Modifier.graphicsLayer { rotationZ = chevronRot },
            )
        }
        AnimatedVisibility(expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isLight) Color(0xFFF6F8FA) else Color.White.copy(alpha = 0.06f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (entries.isNotEmpty()) {
                    entries.forEach { entry -> ProcessEntryRow(entry) }
                } else {
                    io.github.hakunm.deepseekharness.ui.markdown.MathRichText(
                        text = text,
                        inkColor = DswTheme.colors.labelSecondary,
                        baseFontSizeSp = 13f,
                        lineHeight = 19.sp,
                        interpretMarkdown = true,
                        detectBareLaTeX = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProcessEntryRow(entry: ProcessEntry) {
    val icon = when (entry.kind) {
        ProcessEntryKind.SEARCH -> Icons.Outlined.Search
        ProcessEntryKind.READ -> Icons.Outlined.Description
        ProcessEntryKind.THINK -> Icons.Outlined.Psychology
        ProcessEntryKind.QUERY -> Icons.Outlined.Terminal
        ProcessEntryKind.SKILL -> Icons.Outlined.AutoFixHigh
        ProcessEntryKind.INSPECT -> Icons.Outlined.SettingsSuggest
        ProcessEntryKind.AGENT -> Icons.Outlined.PersonSearch
        ProcessEntryKind.WRITE -> Icons.Outlined.EditNote
        ProcessEntryKind.RUN -> Icons.Outlined.Terminal
        ProcessEntryKind.TOOL -> Icons.Outlined.Build
    }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(20.dp).clip(RoundedCornerShape(6.dp))
                .background(if (entry.isError) DswTheme.colors.danger.copy(alpha = 0.12f)
                    else DswTheme.colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, modifier = Modifier.size(14.dp),
                tint = if (entry.isError) DswTheme.colors.danger else DswTheme.colors.accent)
        }
        Text(
            processEntryText(entry),
            modifier = Modifier.padding(start = 6.dp, end = 4.dp),
            color = if (entry.isError) DswTheme.colors.danger else DswTheme.colors.labelSecondary,
            fontSize = 12.sp,
            lineHeight = 20.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun processEntryLabel(kind: ProcessEntryKind): String = when (kind) {
        ProcessEntryKind.SEARCH -> stringResource(R.string.process_kind_search)
        ProcessEntryKind.READ -> stringResource(R.string.process_kind_read)
        ProcessEntryKind.THINK -> stringResource(R.string.process_kind_think)
        ProcessEntryKind.QUERY -> stringResource(R.string.process_kind_query)
        ProcessEntryKind.SKILL -> stringResource(R.string.process_kind_skill)
        ProcessEntryKind.INSPECT -> stringResource(R.string.process_kind_inspect)
        ProcessEntryKind.AGENT -> stringResource(R.string.process_kind_agent)
        ProcessEntryKind.WRITE -> stringResource(R.string.process_kind_write)
        ProcessEntryKind.RUN -> stringResource(R.string.process_kind_run)
        ProcessEntryKind.TOOL -> stringResource(R.string.process_kind_tool)
}

@Composable
private fun processEntryText(entry: ProcessEntry): String {
    val label = processEntryLabel(entry.kind)
    val detail = entry.detail.replace(Regex("\\s+"), " ").trim()
    return if (detail.isBlank()) label else "$label · $detail"
}

@Composable
private fun ActivityRow(item: ChatDisplayItem) {
    val expandable = item.kind != ChatItemKind.TOOL && item.body.isNotBlank()
    var expanded by remember(item.id) { mutableStateOf(false) }
    val label = when (item.kind) {
        ChatItemKind.CONTEXT -> stringResource(R.string.context_injection)
        ChatItemKind.REASONING -> stringResource(R.string.think)
        ChatItemKind.TOOL -> item.title ?: stringResource(R.string.tool_call)
        else -> ""
    }
    val icon = when (item.kind) {
        ChatItemKind.CONTEXT -> Icons.Outlined.Description
        ChatItemKind.REASONING -> Icons.Outlined.Code
        else -> Icons.Outlined.Build
    }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        // 官方 DisclosureRow：行高 24px、leading 16px 盒（图标 14px）+ 6px 间距、标题 13/24、label-tertiary。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .clip(RoundedCornerShape(DswTheme.radius.s))
                .clickable(enabled = expandable) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                Icon(icon, null, modifier = Modifier.size(14.dp), tint = DswTheme.colors.labelTertiary)
            }
            Text(
                label,
                modifier = Modifier.padding(start = 6.dp),
                color = DswTheme.colors.labelTertiary,
                fontSize = 13.sp,
                lineHeight = 24.sp,
                maxLines = 1,
            )
            item.title?.takeIf { item.kind == ChatItemKind.CONTEXT }?.let {
                Text(
                    " · $it",
                    color = DswTheme.colors.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 13.sp,
                    lineHeight = 24.sp,
                )
            }
            if (!expanded && item.body.isNotBlank()) {
                Text(
                    " · ${item.body.lineSequence().first()}",
                    modifier = Modifier.weight(1f),
                    color = DswTheme.colors.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 13.sp,
                    lineHeight = 24.sp,
                )
            } else Spacer(Modifier.weight(1f))
            if (expandable) {
                Icon(
                    if (expanded) Icons.Outlined.ExpandMore else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    null,
                    modifier = Modifier.size(16.dp),
                    tint = DswTheme.colors.labelTertiary,
                )
            }
        }
        AnimatedVisibility(expanded) {
            if (item.kind == ChatItemKind.TOOL) {
                // 官方按工具结果形态分卡：ReadBlock（行号）/ TerminalBlock（命令 + 输出）/ CodeCard。
                when (toolResultKind(item.title)) {
                    ToolResultKind.READ -> ReadResultCard(item)
                    ToolResultKind.TERMINAL -> TerminalResultCard(item)
                    ToolResultKind.OTHER -> CodeResultCard(item)
                }
            } else {
                Markdown(
                    content = item.body,
                    typography = compactMarkdownTypography(),
                    modifier = Modifier.padding(start = 22.dp, end = 6.dp, bottom = 8.dp),
                )
            }
        }
    }
}

/** 工具结果形态：官方分别用 ReadBlock / TerminalBlock / CodeCard 渲染。 */
private enum class ToolResultKind { READ, TERMINAL, OTHER }

/** 依据服务端真实下发的工具名判断结果形态（未知时退回通用代码卡）。 */
private fun toolResultKind(title: String?): ToolResultKind {
    val name = title?.lowercase().orEmpty()
    return when {
        listOf("read", "cat", "view", "file_read", "readfile").any { name.contains(it) } -> ToolResultKind.READ
        listOf("bash", "shell", "terminal", "exec", "command", "run").any { name.contains(it) } -> ToolResultKind.TERMINAL
        else -> ToolResultKind.OTHER
    }
}

/** 官方 CodeCard：radius-lg、markdown-code-block 底、body padding 6/22/20、等宽字体。 */
@Composable
private fun CodeResultCard(item: ChatDisplayItem) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 22.dp, top = 4.dp, bottom = 8.dp),
        shape = RoundedCornerShape(DswTheme.radius.l),
        color = DswTheme.colors.codeBg,
    ) {
        Text(
            item.body,
            modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 6.dp, bottom = 20.dp),
            color = DswTheme.colors.labelPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
    }
}

/** 官方 ReadBlock：行号 gutter（右对齐、label-tertiary、右间距 12px）+ label-primary 内容。 */
@Composable
private fun ReadResultCard(item: ChatDisplayItem) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 22.dp, top = 4.dp, bottom = 8.dp),
        shape = RoundedCornerShape(DswTheme.radius.l),
        color = DswTheme.colors.codeBg,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            item.body.lines().forEachIndexed { index, line ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        (index + 1).toString(),
                        modifier = Modifier.width(34.dp).padding(end = 12.dp),
                        color = DswTheme.colors.labelTertiary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.End,
                    )
                    Text(
                        line,
                        color = DswTheme.colors.labelPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 20.sp,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** 官方 TerminalBlock：左侧 30px gutter（运行点）、header 与输出间 .5px border-l2、行高 22px。 */
@Composable
private fun TerminalResultCard(item: ChatDisplayItem) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 22.dp, top = 4.dp, bottom = 8.dp),
        shape = RoundedCornerShape(DswTheme.radius.l),
        color = DswTheme.colors.codeBg,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 30.dp, end = 14.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(8.dp).background(
                        color = if (item.title?.contains("error", ignoreCase = true) == true) {
                            DswTheme.colors.danger
                        } else {
                            DswTheme.colors.labelCaption
                        },
                        shape = CircleShape,
                    ),
                )
                Text(
                    item.title ?: stringResource(R.string.tool_call),
                    color = DswTheme.colors.labelPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 22.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(color = DswTheme.colors.borderL2)
            Text(
                item.body.ifBlank { "-" },
                modifier = Modifier.padding(start = 30.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
                color = DswTheme.colors.labelPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 22.sp,
            )
        }
    }
}

/** 官方 MarkdownText 正文：label-primary、14px/22px。 */
@Composable
private fun messageMarkdownTypography() = markdownTypography(
    h1 = MaterialTheme.typography.headlineMedium.copy(color = DswTheme.colors.labelPrimary),
    h2 = MaterialTheme.typography.headlineSmall.copy(color = DswTheme.colors.labelPrimary),
    h3 = MaterialTheme.typography.titleLarge.copy(color = DswTheme.colors.labelPrimary),
    h4 = MaterialTheme.typography.titleMedium.copy(color = DswTheme.colors.labelPrimary),
    h5 = MaterialTheme.typography.titleSmall.copy(color = DswTheme.colors.labelPrimary),
    h6 = MaterialTheme.typography.titleSmall.copy(color = DswTheme.colors.labelPrimary),
    text = MaterialTheme.typography.bodyMedium.copy(color = DswTheme.colors.labelPrimary, lineHeight = 22.sp),
    code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
    inlineCode = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
    quote = MaterialTheme.typography.bodyMedium.copy(color = DswTheme.colors.labelSecondary),
    paragraph = MaterialTheme.typography.bodyMedium.copy(color = DswTheme.colors.labelPrimary, lineHeight = 22.sp),
    ordered = MaterialTheme.typography.bodyMedium.copy(color = DswTheme.colors.labelPrimary, lineHeight = 22.sp),
    bullet = MaterialTheme.typography.bodyMedium.copy(color = DswTheme.colors.labelPrimary, lineHeight = 22.sp),
    list = MaterialTheme.typography.bodyMedium.copy(color = DswTheme.colors.labelPrimary, lineHeight = 22.sp),
    table = MaterialTheme.typography.bodySmall.copy(color = DswTheme.colors.labelPrimary),
)

@Composable
private fun compactMarkdownTypography() = markdownTypography(
    h1 = MaterialTheme.typography.titleMedium.copy(color = DswTheme.colors.labelTertiary),
    h2 = MaterialTheme.typography.titleMedium.copy(color = DswTheme.colors.labelTertiary),
    h3 = MaterialTheme.typography.titleSmall.copy(color = DswTheme.colors.labelTertiary),
    h4 = MaterialTheme.typography.titleSmall.copy(color = DswTheme.colors.labelTertiary),
    h5 = MaterialTheme.typography.titleSmall.copy(color = DswTheme.colors.labelTertiary),
    h6 = MaterialTheme.typography.titleSmall.copy(color = DswTheme.colors.labelTertiary),
    // 官方 MarkdownText .compact：13px/20px、label-tertiary。
    text = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 20.sp, color = DswTheme.colors.labelTertiary),
    code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, color = DswTheme.colors.labelTertiary),
    inlineCode = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, color = DswTheme.colors.labelTertiary),
    quote = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 20.sp, color = DswTheme.colors.labelTertiary),
    paragraph = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 20.sp, color = DswTheme.colors.labelTertiary),
    ordered = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 20.sp, color = DswTheme.colors.labelTertiary),
    bullet = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 20.sp, color = DswTheme.colors.labelTertiary),
    list = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 20.sp, color = DswTheme.colors.labelTertiary),
    table = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 20.sp, color = DswTheme.colors.labelTertiary),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NewSessionModelSheet(
    catalog: io.github.hakunm.deepseekharness.data.SessionModels?,
    currentSelection: ModelSelection?,
    onSelect: (ModelSelection) -> Unit,
    onClose: () -> Unit,
) {
    io.github.hakunm.deepseekharness.ui.chat.DshRemoteModelPickerSheet(
        catalog = catalog,
        currentSelection = currentSelection,
        onSelect = onSelect,
        onDismiss = onClose,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ModelSheet(state: HarnessState, viewModel: HarnessViewModel, onClose: () -> Unit) {
    io.github.hakunm.deepseekharness.ui.chat.DshRemoteModelPickerSheet(
        catalog = state.sessionModels,
        currentSelection = state.sessionModels?.current,
        onSelect = { selection -> viewModel.selectModel(selection) },
        onDismiss = onClose,
        state = state,
        viewModel = viewModel,
    )
}

@Composable
private fun AgentPresetRow(
    preset: AgentPreset,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (preset.isDefault) stringResource(R.string.agent_default_format, preset.name) else preset.name,
                color = if (enabled || selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleSmall,
            )
            preset.description?.let {
                Text(
                    it,
                    modifier = Modifier.padding(top = 2.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (selected) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.secondary)
    }
}

/** A release marker, deliberately separate from context-window statistics. */
@Composable
internal fun ModelReleaseBadge(release: String) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(release, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            color = MaterialTheme.colorScheme.onSecondaryContainer, fontSize = 11.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelRow(
    providerId: String,
    model: ModelView,
    selected: Boolean,
    current: ModelSelection,
    onSelect: (ModelSelection) -> Unit,
    onLocalModelSelect: (() -> Unit)? = null,
    localController: LocalModeController? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable {
                if (providerId == "local" && onLocalModelSelect != null) {
                    onLocalModelSelect()
                } else {
                    localController?.selectLocalModel(null)
                    onSelect(
                        ModelSelection(providerId, model.id,
                            model.reasoning?.defaultEffort ?: current.reasoningEffort),
                    )
                }
            }
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(model.name, modifier = Modifier.weight(1f, fill = false), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    modelLabel(providerId, model).release?.let { ModelReleaseBadge(it) }
                }
                model.description?.let {
                    Text(
                        it,
                        modifier = Modifier.padding(top = 2.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (selected) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.secondary)
        }
        if (selected && !model.reasoning?.efforts.isNullOrEmpty()) {
            Text(
                stringResource(R.string.reasoning_effort),
                modifier = Modifier.padding(top = 12.dp, bottom = 7.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                model.reasoning.efforts.forEach { effort ->
                    val active = current.reasoningEffort == effort.id
                    Surface(
                        onClick = { onSelect(ModelSelection(providerId, model.id, effort.id)) },
                        shape = CircleShape,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                        contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        border = if (active) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Text(effort.name, Modifier.padding(horizontal = 12.dp, vertical = 7.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceManagementSheet(state: HarnessState, viewModel: HarnessViewModel, onClose: () -> Unit) {
    var renameTarget by remember { mutableStateOf<ChatWorkspace?>(null) }
    var deleteTarget by remember { mutableStateOf<ChatWorkspace?>(null) }
    var titleDraft by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isLight = DswTheme.colors.isLight
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.36f),
        dragHandle = null,
    ) {
        io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur()
        io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.76f).padding(horizontal = 18.dp).padding(top = 6.dp, bottom = 18.dp)) {
            Text(stringResource(R.string.manage_workspaces), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(R.string.manage_workspaces_subtitle),
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (state.chatWorkspaces.isEmpty()) {
                EmptyState(
                    Icons.Outlined.FolderOpen,
                    stringResource(R.string.no_chat_workspaces),
                    Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(state.chatWorkspaces, key = { it.id }) { workspace ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(workspace.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "/${workspace.path}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            IconButton(
                                onClick = { titleDraft = workspace.title; renameTarget = workspace },
                                enabled = !state.busy,
                            ) { Icon(Icons.Outlined.Edit, stringResource(R.string.rename_workspace)) }
                            IconButton(onClick = { deleteTarget = workspace }, enabled = !state.busy) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    stringResource(R.string.remove_workspace),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
        }
    }
    renameTarget?.let { workspace ->
        RenameDialog(
            title = stringResource(R.string.rename_workspace),
            value = titleDraft,
            onValueChange = { titleDraft = it },
            onConfirm = { viewModel.renameWorkspace(workspace.id, titleDraft); renameTarget = null },
            onDismiss = { renameTarget = null },
        )
    }
    deleteTarget?.let { workspace ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.remove_workspace_title)) },
            text = { Text(stringResource(R.string.remove_workspace_warning, workspace.title)) },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteWorkspace(workspace.id); deleteTarget = null }) {
                    Text(stringResource(R.string.remove_workspace), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}

@Composable
private fun RenameDialog(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.name)) },
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = value.isNotBlank()) { Text(stringResource(R.string.confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewSessionSheet(state: HarnessState, viewModel: HarnessViewModel, onClose: () -> Unit) {
    var workspaceId by remember(state.chatWorkspaces) { mutableStateOf(state.chatWorkspaces.firstOrNull()?.id.orEmpty()) }
    var createWorkspace by remember { mutableStateOf(false) }
    var presetId by remember(state.agentPresets) {
        mutableStateOf(state.agentPresets.firstOrNull { it.isDefault && it.available }?.id.orEmpty())
    }
    var workspaceMenu by remember { mutableStateOf(false) }
    var rootMenu by remember { mutableStateOf(false) }
    var presetMenu by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    LaunchedEffect(createWorkspace) {
        if (createWorkspace && state.workspacePickerDirectory == null) viewModel.prepareWorkspacePicker()
    }
    LaunchedEffect(submitting, state.busy, state.error, state.selectedSessionId) {
        if (submitting && !state.busy && state.error == null && state.selectedSessionId != null) {
            submitting = false
            onClose()
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isLight = DswTheme.colors.isLight
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.36f),
        dragHandle = null,
    ) {
        io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur()
        io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.84f).padding(horizontal = 18.dp).padding(top = 6.dp, bottom = 18.dp),
        ) {
            Text(stringResource(R.string.new_session), style = MaterialTheme.typography.headlineSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                SegmentedButton(
                    selected = !createWorkspace,
                    onClick = { createWorkspace = false },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                ) { Text(stringResource(R.string.existing_workspace)) }
                SegmentedButton(
                    selected = createWorkspace,
                    onClick = { createWorkspace = true },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                ) { Text(stringResource(R.string.new_workspace)) }
            }

            if (!createWorkspace) {
                PickerHeading(stringResource(R.string.dhs_workspace))
                Box(Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { workspaceMenu = true },
                        enabled = state.chatWorkspaces.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Icon(Icons.Outlined.FolderOpen, null)
                        Text(
                            state.chatWorkspaces.find { it.id == workspaceId }?.title
                                ?: stringResource(R.string.no_chat_workspaces),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.Outlined.ExpandMore, null)
                    }
                    DropdownMenu(expanded = workspaceMenu, onDismissRequest = { workspaceMenu = false }) {
                        state.chatWorkspaces.forEach { workspace ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(workspace.title)
                                        Text(
                                            "/${workspace.path}",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                },
                                onClick = { workspaceId = workspace.id; workspaceMenu = false },
                            )
                        }
                    }
                }
            } else {
                PickerHeading(stringResource(R.string.authorized_root))
                Box(Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { rootMenu = true },
                        enabled = state.roots.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Icon(Icons.Outlined.FolderOpen, null)
                        Text(
                            state.roots.find { it.id == state.workspacePickerRootId }?.label
                                ?: stringResource(R.string.no_roots),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.Outlined.ExpandMore, null)
                    }
                    DropdownMenu(expanded = rootMenu, onDismissRequest = { rootMenu = false }) {
                        state.roots.forEach { root ->
                            DropdownMenuItem(
                                text = { Text(root.label) },
                                onClick = { viewModel.selectWorkspacePickerRoot(root.id); rootMenu = false },
                            )
                        }
                    }
                }
                PickerHeading(stringResource(R.string.workspace_directory))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                viewModel.loadWorkspacePickerDirectory(
                                    state.workspacePickerPath.substringBeforeLast('/', ""),
                                )
                            },
                            enabled = state.workspacePickerPath.isNotEmpty() && !state.busy,
                        ) { Icon(Icons.Outlined.ArrowUpward, stringResource(R.string.go_up)) }
                        Text(
                            "/${state.workspacePickerPath}",
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                val directories = state.workspacePickerDirectory?.entries.orEmpty().filter { it.kind == "directory" }
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 80.dp).padding(top = 4.dp),
                ) {
                    if (directories.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.no_subdirectories),
                                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    items(directories, key = { it.path }) { directory ->
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !state.busy) {
                                viewModel.loadWorkspacePickerDirectory(directory.path)
                            }.padding(horizontal = 6.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary)
                            Text(directory.name, Modifier.weight(1f).padding(start = 10.dp))
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
                        }
                    }
                }
            }

            if (state.agentPresets.isNotEmpty()) {
                PickerHeading(stringResource(R.string.agent_mode))
                Box(Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { presetMenu = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Icon(Icons.Outlined.Build, null)
                        Text(
                            state.agentPresets.find { it.id == presetId }?.name
                                ?: stringResource(R.string.server_default),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.Outlined.ExpandMore, null)
                    }
                    DropdownMenu(expanded = presetMenu, onDismissRequest = { presetMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.server_default)) },
                            onClick = { presetId = ""; presetMenu = false },
                        )
                        state.agentPresets.forEach { preset ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(preset.name)
                                        preset.description?.let { description ->
                                            Text(
                                                description,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                },
                                enabled = preset.available,
                                onClick = { presetId = preset.id; presetMenu = false },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = {
                    submitting = true
                    // 发送成功后再关闭 Sheet；失败时保留当前目录和错误信息。
                    if (createWorkspace) {
                        viewModel.createWorkspaceAndSession(
                            requireNotNull(state.workspacePickerRootId),
                            state.workspacePickerPath,
                            presetId,
                        )
                    } else {
                        viewModel.createSession(workspaceId, presetId)
                    }
                },
                enabled = !state.busy && if (createWorkspace) {
                    state.workspacePickerRootId != null && state.workspacePickerDirectory != null
                } else workspaceId.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(48.dp),
                shape = CircleShape,
            ) {
                Text(stringResource(if (createWorkspace) R.string.create_workspace_and_session else R.string.create_session))
            }
        }
        }
    }
}

@Composable
private fun PickerHeading(text: String) {
    Text(
        text,
        modifier = Modifier.padding(top = 14.dp, bottom = 5.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge,
    )
}

@Composable
private fun SelectionRow(
    title: String,
    supporting: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            if (supporting.isNotBlank()) {
                Text(
                    supporting,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (selected) Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.secondary)
    }
}
