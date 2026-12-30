package io.github.hakunm.deepseekharness.ui.update

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import io.github.hakunm.deepseekharness.BuildConfig
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.shared.design.GlassVariant
import io.github.hakunm.deepseekharness.ui.chat.AppleFloatingGlassSheetBody
import io.github.hakunm.deepseekharness.ui.glass.DswGlassButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.theme.ApplySheetWindowBlur
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import io.github.hakunm.deepseekharness.ui.viewer.LocalInAppViewer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

private fun formatMegabytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/**
 * Mounted once at the app root: triggers the throttled silent version check on launch,
 * auto-resumes APK install after the user grants unknown-sources permission, and hosts
 * the floating Apple Liquid Glass Update Sheet.
 */
@Composable
internal fun DshUpdateLaunchHost() {
    val context = LocalContext.current
    val manager = remember(context) { AppUpdateManager.get(context) }
    val state by manager.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(manager) {
        delay(3500L)
        manager.autoCheckOnLaunchIfDue()
    }

    DisposableEffect(lifecycleOwner, manager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                manager.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (state.sheetVisible) {
        DshUpdateBottomSheet(
            state = state,
            onStartUpdate = { manager.startOneClickUpdate() },
            onCancelDownload = { manager.cancelDownload() },
            onOpenPermissionSettings = { manager.openInstallPermissionSettings() },
            onSkipVersion = { manager.skipLatestVersion() },
            onDismiss = { manager.dismissSheet() },
        )
    }
}

/**
 * Floating Apple Liquid Glass Update Bottom Sheet with Markdown changelog, live APK download
 * progress bar, automatic mirror label, unknown-source permission helper, and 1-tap install.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DshUpdateBottomSheet(
    state: AppUpdateState,
    onStartUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onSkipVersion: () -> Unit,
    onDismiss: () -> Unit,
) {
    val inAppViewer = LocalInAppViewer.current
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent
    val release = state.latest

    val cardBg = if (isLight) Color.White.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.065f)
    val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.11f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent,
        scrimColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.42f),
        dragHandle = null,
    ) {
        ApplySheetWindowBlur()
        AppleFloatingGlassSheetBody {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(top = 6.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Outlined.SystemUpdate, null, Modifier.size(20.dp), tint = accent)
                        Text(
                            text = if (release != null) "发现新版本" else "版本更新",
                            fontSize = 17.sp,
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

                if (release == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(cardBg)
                            .border(0.75.dp, cardBorder, RoundedCornerShape(18.dp))
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(34.dp), tint = DswTheme.colors.success)
                        Text(
                            text = "当前已是最新版本 v${state.currentVersion.name}",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DswTheme.colors.labelPrimary,
                        )
                    }
                } else {
                    // Version Hero Summary
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(cardBg)
                            .border(0.75.dp, cardBorder, RoundedCornerShape(20.dp))
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Brush.linearGradient(listOf(accent, Color(0xFF38BDF8)))),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(R.drawable.ic_go_brand),
                                contentDescription = "DSHarness Go",
                                modifier = Modifier.size(34.dp),
                                contentScale = ContentScale.Fit,
                                colorFilter = ColorFilter.tint(Color.White),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "DSHarness Go v${release.version.name}",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = DswTheme.colors.labelPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val facts = buildList {
                                add("当前 v${state.currentVersion.name}")
                                release.apkSizeBytes?.takeIf { it > 0L }?.let { add(formatMegabytes(it)) }
                                release.publishedAt?.takeIf { it.isNotBlank() }?.let { add(it) }
                            }.joinToString(" · ")
                            Text(
                                text = facts,
                                fontSize = 12.sp,
                                color = DswTheme.colors.labelSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // Markdown Release Notes Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(cardBg)
                            .border(0.75.dp, cardBorder, RoundedCornerShape(18.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "更新内容",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DswTheme.colors.labelSecondary,
                        )
                        Markdown(
                            content = release.notes,
                            typography = markdownTypography(
                                text = MaterialTheme.typography.bodySmall.copy(
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = 13.sp,
                                    lineHeight = 20.sp,
                                ),
                                paragraph = MaterialTheme.typography.bodySmall.copy(
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = 13.sp,
                                    lineHeight = 20.sp,
                                ),
                                bullet = MaterialTheme.typography.bodySmall.copy(
                                    color = DswTheme.colors.labelPrimary,
                                    fontSize = 13.sp,
                                    lineHeight = 20.sp,
                                ),
                                code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    // Live Download / Verify / Permission / Error Status Strip
                    when (state.downloadStatus) {
                        UpdateDownloadStatus.DOWNLOADING -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(accent.copy(alpha = 0.09f))
                                    .border(0.75.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val mirrorSuffix = state.activeMirrorLabel?.let { " · 经由 $it" }.orEmpty()
                                    Text(
                                        text = "正在下载安装包$mirrorSuffix",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = DswTheme.colors.labelPrimary,
                                    )
                                    val pct = state.progressFraction?.let { "${(it * 100).toInt()}%" } ?: "…"
                                    Text(
                                        text = pct,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accent,
                                    )
                                }
                                val frac = state.progressFraction
                                if (frac != null) {
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                        color = accent,
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                        color = accent,
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val sizeLabel = if (state.totalBytes > 0L) {
                                        "${formatMegabytes(state.downloadedBytes)} / ${formatMegabytes(state.totalBytes)}"
                                    } else {
                                        formatMegabytes(state.downloadedBytes)
                                    }
                                    Text(sizeLabel, fontSize = 11.5.sp, color = DswTheme.colors.labelSecondary)
                                    Text(
                                        text = "取消下载",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = DswTheme.colors.danger,
                                        modifier = Modifier.clickable(onClick = onCancelDownload),
                                    )
                                }
                            }
                        }
                        UpdateDownloadStatus.VERIFYING, UpdateDownloadStatus.INSTALLING -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(accent.copy(alpha = 0.09f))
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = accent)
                                Text(
                                    text = if (state.downloadStatus == UpdateDownloadStatus.VERIFYING) {
                                        "正在校验安装包完整性…"
                                    } else {
                                        "正在拉起系统安装器…"
                                    },
                                    fontSize = 13.sp,
                                    color = DswTheme.colors.labelPrimary,
                                )
                            }
                        }
                        UpdateDownloadStatus.NEEDS_PERMISSION -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFFF59E0B).copy(alpha = 0.14f))
                                    .border(0.75.dp, Color(0xFFF59E0B).copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Outlined.Security, null, Modifier.size(20.dp), tint = Color(0xFFD97706))
                                Text(
                                    text = "安装包已就绪，请允许 DSHarness Go 安装应用更新，开启后返回即自动安装。",
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = DswTheme.colors.labelPrimary,
                                )
                            }
                        }
                        UpdateDownloadStatus.FAILED -> {
                            state.downloadError?.let { err ->
                                Text(
                                    text = err,
                                    fontSize = 12.5.sp,
                                    color = DswTheme.colors.danger,
                                    modifier = Modifier.padding(horizontal = 2.dp),
                                )
                            }
                        }
                        else -> Unit
                    }

                    // Primary CTA Button
                    val ctaLabel = when (state.downloadStatus) {
                        UpdateDownloadStatus.DOWNLOADING -> "正在下载更新…"
                        UpdateDownloadStatus.VERIFYING -> "正在校验…"
                        UpdateDownloadStatus.INSTALLING -> "正在启动安装…"
                        UpdateDownloadStatus.READY -> "立即安装 v${release.version.name}"
                        UpdateDownloadStatus.NEEDS_PERMISSION -> "前往开启安装权限"
                        UpdateDownloadStatus.FAILED -> "重试一键更新"
                        UpdateDownloadStatus.IDLE -> "立即一键更新"
                    }
                    DswGlassButton(
                        onClick = {
                            if (state.downloadStatus == UpdateDownloadStatus.NEEDS_PERMISSION) {
                                onOpenPermissionSettings()
                            } else {
                                onStartUpdate()
                            }
                        },
                        enabled = !state.isDownloadingOrBusy,
                        variant = GlassVariant.TINTED,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(
                            imageVector = if (state.downloadStatus == UpdateDownloadStatus.NEEDS_PERMISSION) {
                                Icons.Outlined.Security
                            } else {
                                Icons.Outlined.CloudDownload
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(ctaLabel, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }

                    // Secondary Row: Open Release Page in Built-in Browser + Skip / Later
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                onDismiss()
                                inAppViewer.openUrl(release.releasePageUrl, "发布说明 v${release.version.name}")
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(15.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("查看发布页", fontSize = 13.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = onSkipVersion) {
                                Text("忽略此版本", fontSize = 13.sp, color = DswTheme.colors.labelSecondary)
                            }
                            TextButton(onClick = onDismiss) {
                                Text("稍后再说", fontSize = 13.sp, color = DswTheme.colors.labelSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Revamped Apple Liquid Glass "关于" (About) settings screen modeled after dsh-go's
 * about_page.dart + update_tiles.dart:
 * - Hero Brand & Version plaque
 * - Version & Auto-Update card (manual 1-tap check, live update badge, auto-check switch, source config)
 * - Developer, Feedback, and Releases links (opening web links directly in our built-in browser!)
 */
@Composable
internal fun DshAboutSettingsPage() {
    val context = LocalContext.current
    val inAppViewer = LocalInAppViewer.current
    val manager = remember(context) { AppUpdateManager.get(context) }
    val state by manager.state.collectAsState()
    val isLight = DswTheme.colors.isLight
    val accent = DswTheme.colors.accent

    var showSourceDialog by remember { mutableStateOf(false) }
    var feedbackError by remember { mutableStateOf(false) }

    val cardBg = if (isLight) Color.White.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.065f)
    val cardBorder = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.10f)
    val dividerColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.08f)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 1. Hero App Identity Plaque
        DswGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            tier = GlassTier.CARD,
            cornerRadius = 24.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.linearGradient(listOf(accent, Color(0xFF38BDF8)))),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_go_brand),
                        contentDescription = "DSHarness Go",
                        modifier = Modifier.size(44.dp),
                        contentScale = ContentScale.Fit,
                        colorFilter = ColorFilter.tint(Color.White),
                    )
                }
                Text(
                    text = "DSHarness Go",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = DswTheme.colors.labelPrimary,
                )
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.12f))
                        .border(0.75.dp, accent.copy(alpha = 0.25f), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                    )
                    if (state.hasUpdate) {
                        Text(
                            text = "· 有新版本",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF10B981),
                        )
                    }
                }
                Text(
                    text = "随身 DeepSeek 智能工作台 · 液态玻璃原生体验",
                    fontSize = 12.5.sp,
                    color = DswTheme.colors.labelSecondary,
                )
            }
        }

        // 2. 版本与更新 Grouped Section
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "版本与更新",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = DswTheme.colors.labelSecondary,
                modifier = Modifier.padding(start = 6.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(22.dp)),
            ) {
                // Row A: 检查更新 (One-tap check / open update sheet!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = state.checkStatus != UpdateCheckStatus.CHECKING) {
                            if (state.hasUpdate) {
                                manager.openSheet()
                            } else {
                                manager.checkForUpdates(userInitiated = true)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.hasUpdate) Icons.Outlined.NewReleases else Icons.Outlined.SystemUpdate,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                            tint = accent,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (state.hasUpdate) "发现新版本，点击一键更新" else "检查更新",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = DswTheme.colors.labelPrimary,
                        )
                        val subtitle = when {
                            state.checkStatus == UpdateCheckStatus.CHECKING -> "正在连接更新源…"
                            state.hasUpdate -> when (state.downloadStatus) {
                                UpdateDownloadStatus.DOWNLOADING ->
                                    "正在下载 ${(state.progressFraction?.times(100)?.toInt() ?: 0)}%"
                                UpdateDownloadStatus.READY -> "v${state.latest?.version?.name} 已下载完成，点击安装"
                                else -> "最新版本 v${state.latest?.version?.name}，点击查看详情并一键更新"
                            }
                            !state.checkMessage.isNullOrBlank() -> state.checkMessage!!
                            state.lastCheckAtMillis > 0L -> {
                                val time = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                                    .format(Date(state.lastCheckAtMillis))
                                "上次检查：$time"
                            }
                            else -> "检查 GitHub Releases 最新安装包"
                        }
                        Text(
                            text = subtitle,
                            fontSize = 12.sp,
                            color = if (state.checkStatus == UpdateCheckStatus.FAILED) DswTheme.colors.danger else DswTheme.colors.labelSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    when {
                        state.checkStatus == UpdateCheckStatus.CHECKING -> {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = accent)
                        }
                        state.hasUpdate -> {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(accent)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = "v${state.latest?.version?.name}",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                            }
                        }
                        else -> {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = "检查更新",
                                modifier = Modifier.size(19.dp),
                                tint = DswTheme.colors.labelTertiary,
                            )
                        }
                    }
                }

                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 62.dp))

                // Row B: 启动时自动检查更新 Switch
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { manager.setAutoCheckEnabled(!state.autoCheckEnabled) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF10B981).copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp), tint = Color(0xFF10B981))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "打开软件时自动检查更新",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = DswTheme.colors.labelPrimary,
                        )
                        Text(
                            text = "发布新版本后启动时自动弹窗提醒一键更新",
                            fontSize = 12.sp,
                            color = DswTheme.colors.labelSecondary,
                        )
                    }
                    Switch(
                        checked = state.autoCheckEnabled,
                        onCheckedChange = { manager.setAutoCheckEnabled(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = DswTheme.colors.accent,
                        ),
                    )
                }

                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 62.dp))

                // Row C: 更新源配置 (GitHub owner/repo or custom update.json URL)
                AboutActionRow(
                    icon = Icons.Outlined.Tune,
                    iconTint = Color(0xFF8B5CF6),
                    title = "更新源地址",
                    subtitle = state.sourceSpec,
                    trailingIcon = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    onClick = { showSourceDialog = true },
                )
            }
        }

        // 3. 开发与信息 Grouped Section
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "开发与支持",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = DswTheme.colors.labelSecondary,
                modifier = Modifier.padding(start = 6.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(22.dp)),
            ) {
                AboutActionRow(
                    icon = Icons.Outlined.Link,
                    iconTint = Color(0xFF0EA5E9),
                    title = stringResource(R.string.author),
                    subtitle = "${stringResource(R.string.author_value)} · xmmgd.top",
                    trailingIcon = Icons.AutoMirrored.Outlined.OpenInNew,
                    onClick = { inAppViewer.openUrl("https://xmmgd.top/", "官方网站") },
                )
                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 62.dp))
                AboutActionRow(
                    icon = Icons.Outlined.Email,
                    iconTint = Color(0xFFF59E0B),
                    title = stringResource(R.string.about_feedback),
                    subtitle = "contact@xmmgd.top",
                    trailingIcon = Icons.AutoMirrored.Outlined.OpenInNew,
                    onClick = {
                        feedbackError = runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:contact@xmmgd.top"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.isFailure
                    },
                )
                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 62.dp))
                AboutActionRow(
                    icon = Icons.Outlined.Code,
                    iconTint = Color(0xFF6366F1),
                    title = "版本发布页 (Releases)",
                    subtitle = state.sourceSpec,
                    trailingIcon = Icons.AutoMirrored.Outlined.OpenInNew,
                    onClick = {
                        val targetUrl = if (state.sourceSpec.startsWith("http", ignoreCase = true)) {
                            state.sourceSpec
                        } else {
                            "https://github.com/${state.sourceSpec.trim('/')}/releases"
                        }
                        inAppViewer.openUrl(targetUrl, "版本发布页")
                    },
                )
                HorizontalDivider(color = dividerColor, modifier = Modifier.padding(start = 62.dp))
                AboutActionRow(
                    icon = Icons.Outlined.Info,
                    iconTint = DswTheme.colors.labelSecondary,
                    title = stringResource(R.string.version),
                    subtitle = "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                    trailingIcon = null,
                    onClick = null,
                )
            }
            if (feedbackError) {
                Text(
                    text = stringResource(R.string.about_feedback_unavailable),
                    color = DswTheme.colors.danger,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }

    if (showSourceDialog) {
        var draft by remember(state.sourceSpec) { mutableStateOf(state.sourceSpec) }
        AlertDialog(
            onDismissRequest = { showSourceDialog = false },
            title = { Text("配置更新源", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "支持填写 GitHub 仓库（owner/repo，自动检测 Releases 中的 APK）或自定义 update.json 清单地址。",
                        fontSize = 12.5.sp,
                        color = DswTheme.colors.labelSecondary,
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        label = { Text("仓库或更新源 URL") },
                        placeholder = { Text(AppUpdateManager.DEFAULT_GITHUB_REPO) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        manager.setSourceSpec(draft)
                        showSourceDialog = false
                        manager.checkForUpdates(userInitiated = true)
                    },
                ) { Text("保存并检查") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            manager.setSourceSpec(AppUpdateManager.DEFAULT_GITHUB_REPO)
                            showSourceDialog = false
                        },
                    ) { Text("恢复默认") }
                    TextButton(onClick = { showSourceDialog = false }) { Text("取消") }
                }
            },
        )
    }
}

@Composable
private fun AboutActionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    trailingIcon: ImageVector?,
    onClick: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = iconTint)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = DswTheme.colors.labelPrimary,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = DswTheme.colors.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = DswTheme.colors.labelTertiary,
            )
        }
    }
}
