package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

private fun permissionVisual(permission: LocalPermission): Triple<ImageVector, Color, String> = when (permission) {
    LocalPermission.ReadOnly -> Triple(Icons.Outlined.Visibility, Color(0xFF6B7280), "仅允许读取与检索，禁止写入或删除文件")
    LocalPermission.WorkspaceWrite -> Triple(Icons.Outlined.PanTool, Color(0xFFF59E0B), "写入、创建或删除工作区文件前先弹审批确认")
    LocalPermission.Auto -> Triple(Icons.Outlined.AutoAwesome, Color(0xFF3B82F6), "自动读写工作区文件与联网，高危手机操控单独授权")
    LocalPermission.Full, LocalPermission.AutoReview -> Triple(Icons.Outlined.Security, Color(0xFF22C55E), "允许工作区读写、联网及已开启的手机控制能力")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalWorkspaceSheet(local: LocalModeController, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val create = {
        if (!local.busy && name.isNotBlank()) {
            error = local.createWorkspace(name)
            if (error == null) {
                local.newSession()
                onDismiss()
            }
        }
    }
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val cardBg = if (isLight) Color.White.copy(alpha = 0.70f) else Color.White.copy(alpha = 0.06f)
    val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                    .heightIn(max = 580.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(top = 6.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.FolderOpen, null, Modifier.size(20.dp), tint = accent)
                        Text(
                            "绑定任务文件夹",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = DswTheme.colors.labelPrimary,
                        )
                    }
                    DswGlassButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(17.dp))
                    }
                }

                Text(
                    "任务模式将在已绑定目录内读取、创建与修改文件，并严格遵守你选择的文件读写权限。",
                    color = DswTheme.colors.labelSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )

                Text(
                    "选择任务工作目录",
                    color = DswTheme.colors.labelSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Default built-in Sandbox Workspace option (iOS TaskFolderPickerSheet parity)
                    val defaultSelected = local.activeWorkspace.isNullOrBlank()
                    val defaultShape = RoundedCornerShape(16.dp)
                    val indigo = Color(0xFF6366F1)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(defaultShape)
                            .background(if (defaultSelected) indigo.copy(alpha = 0.13f) else cardBg)
                            .border(
                                if (defaultSelected) 1.25.dp else 0.75.dp,
                                if (defaultSelected) indigo else cardBorder,
                                defaultShape,
                            )
                            .clickable(enabled = !local.busy) {
                                local.selectDefaultSandbox()
                            }
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(indigo.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Inventory2, null, Modifier.size(18.dp), tint = indigo)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                "默认沙箱工作区",
                                color = DswTheme.colors.labelPrimary,
                                fontSize = 14.sp,
                                fontWeight = if (defaultSelected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                            Text(
                                "App 内置隔离目录，随时可用无需额外授权",
                                color = DswTheme.colors.labelSecondary,
                                fontSize = 11.5.sp,
                            )
                        }
                        if (defaultSelected) {
                            Box(
                                Modifier.size(18.dp).clip(CircleShape).background(indigo),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Outlined.Check, null, Modifier.size(12.dp), tint = Color.White)
                            }
                        }
                    }

                    local.workspaces.forEach { folder ->
                        val isCurrent = local.activeWorkspace == folder
                        val shape = RoundedCornerShape(16.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(if (isCurrent) accent.copy(alpha = 0.14f) else cardBg)
                                .border(
                                    if (isCurrent) 1.25.dp else 0.75.dp,
                                    if (isCurrent) accent else cardBorder,
                                    shape,
                                )
                                .clickable(enabled = !local.busy) {
                                    local.selectWorkspace(folder)
                                }
                                .padding(horizontal = 13.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(accent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp), tint = accent)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    folder,
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                )
                                Text(
                                    "沙箱目录 · $folder",
                                    color = DswTheme.colors.labelSecondary,
                                    fontSize = 11.5.sp,
                                )
                            }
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

                // Create new isolated workspace folder
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; error = null },
                        label = { Text(stringResource(R.string.local_workspace_folder_name)) },
                        singleLine = true,
                        isError = error != null,
                        supportingText = error?.let { msg -> { Text(msg) } },
                        enabled = !local.busy,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { create() }),
                        modifier = Modifier.weight(1f).testTag("new_workspace_input"),
                    )
                    DswGlassButton(
                        onClick = { create() },
                        enabled = name.isNotBlank() && !local.busy,
                        variant = GlassVariant.TINTED,
                        modifier = Modifier.height(50.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) {
                        Icon(Icons.Outlined.CreateNewFolder, null, Modifier.size(18.dp))
                        Text("创建", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                // File Read/Write Permission Level (matching iOS TaskFolderPickerSheet)
                Text(
                    "文件读写与修改权限",
                    color = DswTheme.colors.labelSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LocalPermission.selectable.forEach { option ->
                        val selected = local.permission == option
                        val (permIcon, permTint, permDesc) = permissionVisual(option)
                        val shape = RoundedCornerShape(15.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(if (selected) permTint.copy(alpha = 0.12f) else cardBg)
                                .border(
                                    if (selected) 1.2.dp else 0.75.dp,
                                    if (selected) permTint.copy(alpha = 0.75f) else cardBorder,
                                    shape,
                                )
                                .clickable { local.updatePermission(option) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(permTint.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(permIcon, null, Modifier.size(16.dp), tint = permTint)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    stringResource(option.labelRes),
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    permDesc,
                                    color = DswTheme.colors.labelSecondary,
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                )
                            }
                            if (selected) {
                                Box(
                                    Modifier.size(18.dp).clip(CircleShape).background(permTint),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Check, null, Modifier.size(12.dp), tint = Color.White)
                                }
                            }
                        }
                    }
                }

                DswGlassButton(
                    onClick = onDismiss,
                    variant = GlassVariant.TINTED,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                ) {
                    Text("开始任务", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
