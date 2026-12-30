package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.local.LocalTaskMode
import io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

val LocalTaskMode.titleRes: Int get() = when (this) {
    LocalTaskMode.Smart -> R.string.task_smart
    LocalTaskMode.Phone -> R.string.task_phone
    LocalTaskMode.Workspace -> R.string.task_workspace
    LocalTaskMode.ChatOnly -> R.string.task_chat_only
}
val LocalTaskMode.hintRes: Int get() = when (this) {
    LocalTaskMode.Smart -> R.string.task_smart_hint
    LocalTaskMode.Phone -> R.string.task_phone_hint
    LocalTaskMode.Workspace -> R.string.task_workspace_hint
    LocalTaskMode.ChatOnly -> R.string.task_chat_only_hint
}
private val LocalTaskMode.descriptionRes: Int get() = when (this) {
    LocalTaskMode.Smart -> R.string.task_smart_desc
    LocalTaskMode.Phone -> R.string.task_phone_desc
    LocalTaskMode.Workspace -> R.string.task_workspace_desc
    LocalTaskMode.ChatOnly -> R.string.task_chat_only_desc
}
private val LocalTaskMode.icon: ImageVector get() = when (this) {
    LocalTaskMode.Smart -> Icons.Outlined.AutoAwesome
    LocalTaskMode.Phone -> Icons.Outlined.PhoneAndroid
    LocalTaskMode.Workspace -> Icons.Outlined.FolderOpen
    LocalTaskMode.ChatOnly -> Icons.Outlined.ChatBubbleOutline
}

/** Stateless selection API; configuration never silently changes the selected task mode. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalTaskModeSelector(
    mode: LocalTaskMode,
    busy: Boolean,
    workspaceLabel: String,
    issue: (LocalTaskMode) -> Int?,
    onSelect: (LocalTaskMode) -> Unit,
    onWorkspace: () -> Unit,
    onConfigure: (LocalTaskMode, Int?) -> Unit,
) {
    var show by remember { mutableStateOf(false) }
    val title = stringResource(mode.titleRes)
    val selectorDescription = stringResource(R.string.task_selector_description, title)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            onClick = onWorkspace,
            enabled = !busy,
            shape = RoundedCornerShape(50),
            color = DswTheme.colors.selectorFill,
            modifier = Modifier.weight(1f),
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.FolderOpen, stringResource(R.string.choose_workspace), Modifier.size(18.dp))
                Text(
                    workspaceLabel,
                    Modifier.weight(1f).padding(start = 6.dp),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                )
                Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp))
            }
        }
        Surface(
            onClick = { show = true },
            enabled = !busy,
            shape = RoundedCornerShape(50),
            color = DswTheme.colors.selectorFill,
            modifier = Modifier.semantics { contentDescription = selectorDescription; stateDescription = title },
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(mode.icon, null, Modifier.size(18.dp))
                Text(title, Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.labelLarge)
                Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp))
            }
        }
    }
    if (show) {
        val isLight = DswTheme.colors.isLight
        val accent = DswTheme.colors.accent
        ModalBottomSheet(
            onDismissRequest = { show = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color.Transparent,
            scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.36f),
            dragHandle = null,
        ) {
            ApplySheetWindowBlur()
            AppleFloatingGlassSheetBody {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(top = 6.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            stringResource(R.string.task_modes),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = DswTheme.colors.labelPrimary,
                        )
                        DswGlassButton(
                            onClick = { show = false },
                            modifier = Modifier.size(34.dp),
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                        }
                    }

                    LocalTaskMode.entries.forEach { option ->
                        val selectedMode = mode == option
                        val missing = issue(option)
                        val optionTitle = stringResource(option.titleRes)
                        val shape = RoundedCornerShape(18.dp)
                        val bg = when {
                            selectedMode && isLight -> Color(0xFFE7F0FF)
                            selectedMode && !isLight -> Color(0xFF1D2D49)
                            isLight -> Color.White.copy(alpha = 0.72f)
                            else -> Color.White.copy(alpha = 0.06f)
                        }
                        val borderColor = if (selectedMode) accent
                        else if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.10f)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(bg)
                                .border(if (selectedMode) 1.5.dp else 0.75.dp, borderColor, shape)
                                .clickable(enabled = !busy) {
                                    show = false
                                    if (missing == null) onSelect(option) else onConfigure(option, missing)
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .semantics {
                                    selected = selectedMode
                                    contentDescription = optionTitle
                                    role = Role.RadioButton
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                option.icon,
                                null,
                                Modifier.size(22.dp),
                                tint = if (selectedMode) accent else DswTheme.colors.labelSecondary,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    optionTitle + if (option == LocalTaskMode.Smart) " · " + stringResource(R.string.task_recommended) else "",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (selectedMode) FontWeight.SemiBold else FontWeight.Medium,
                                    color = DswTheme.colors.labelPrimary,
                                )
                                Text(
                                    stringResource(option.descriptionRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DswTheme.colors.labelSecondary,
                                    maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                                if (missing != null) {
                                    Text(
                                        stringResource(missing),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFF59E0B),
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                            if (selectedMode) {
                                Box(
                                    Modifier.size(20.dp).clip(CircleShape).background(accent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Check, null, Modifier.size(13.dp), tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
