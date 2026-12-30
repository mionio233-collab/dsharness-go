package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.shared.design.GlassTier
import io.github.hakunm.deepseekharness.ui.glass.DswGlassIconButton
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSearchBar
import io.github.hakunm.deepseekharness.ui.glass.DswGlassSurface
import io.github.hakunm.deepseekharness.ui.theme.DswTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

@Composable
internal fun DesktopFeaturesScreen(
    viewModel: HarnessViewModel,
    kind: String,
    onBack: () -> Unit,
    onMenu: () -> Unit,
    onOpenSession: (String) -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val colors = DswTheme.colors
    var rows by remember(kind) { mutableStateOf<List<JsonObject>>(emptyList()) }
    var busy by remember(kind) { mutableStateOf(false) }
    var error by remember(kind) { mutableStateOf<String?>(null) }
    var revision by remember(kind) { mutableIntStateOf(0) }
    var query by remember(kind) { mutableStateOf("") }
    var deleting by remember(kind) { mutableStateOf<JsonObject?>(null) }
    var editing by remember(kind) { mutableStateOf<JsonObject?>(null) }
    var title by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(kind, revision) {
        busy = true; error = null
        try { rows = viewModel.desktopItems(kind).map { it.jsonObject } }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message }
        finally { busy = false }
    }
    fun mutate(row: JsonObject, action: String) {
        scope.launch {
            busy = true; error = null
            try {
                val result = viewModel.desktopAutomationAction(action, buildJsonObject {
                    put("id", row.text("id")); put("sessionId", row.text("sessionId"))
                    if (action == "update") {
                        put("title", title.trim()); put("prompt", prompt.trim())
                        put("expected", JsonObject(row.filterKeys { it !in setOf("sessionId", "status", "lastDelivery") }))
                    }
                })
                if (result["code"] != null) error = result.text("code") else revision++
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message }
            finally { busy = false }
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DswGlassIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.back),
                onClick = onBack,
            )
            Text(
                stringResource(if (kind == "plugins") R.string.community_plugins else R.string.sidebar_panel_automation),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.labelPrimary,
                modifier = Modifier.weight(1f),
            )
            DswGlassIconButton(
                icon = Icons.Outlined.Menu,
                contentDescription = stringResource(R.string.navigation),
                onClick = onMenu,
            )
            DswGlassIconButton(
                icon = Icons.Outlined.Refresh,
                contentDescription = stringResource(R.string.refresh),
                enabled = !busy,
                onClick = { revision++ },
            )
        }
        Text(
            stringResource(R.string.desktop_features_source),
            style = MaterialTheme.typography.bodySmall,
            color = colors.labelSecondary,
        )
        DswGlassSearchBar(
            query = query,
            onQueryChange = { query = it },
            placeholder = stringResource(R.string.desktop_features_search),
        )
        if (busy) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.5.dp).clip(CircleShape),
                color = colors.accent,
                trackColor = colors.accent.copy(alpha = 0.14f),
            )
        }
        error?.let {
            DswGlassSurface(modifier = Modifier.fillMaxWidth(), tier = GlassTier.CARD, cornerRadius = 18.dp) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.desktop_features_retry), style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                }
            }
        }
        if (kind == "automations") {
            Text(
                stringResource(R.string.desktop_automation_create_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.labelCaption,
            )
        }
        if (!busy && error == null && rows.isEmpty()) {
            DswGlassSurface(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), tier = GlassTier.CARD, cornerRadius = 22.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (kind == "plugins") Icons.Outlined.Extension else Icons.Outlined.Schedule,
                            contentDescription = null,
                            modifier = Modifier.size(25.dp),
                            tint = colors.accent,
                        )
                    }
                    Text(
                        stringResource(R.string.desktop_features_empty),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.labelPrimary,
                    )
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
        ) {
            items(
                rows.filter { it.toString().contains(query, ignoreCase = true) },
                key = { it.text(if (kind == "plugins") "name" else "id") },
            ) { row ->
                DswGlassSurface(modifier = Modifier.fillMaxWidth(), tier = GlassTier.CARD, cornerRadius = 20.dp) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                row.text(if (kind == "plugins") "name" else "title"),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.labelPrimary,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            val active = if (kind == "plugins") row.text("enabled") == "true" else row.text("status") == "active"
                            val badgeColor = if (active) Color(0xFF10B981) else colors.labelSecondary
                            Text(
                                text = stringResource(
                                    if (kind == "plugins") {
                                        if (active) R.string.desktop_plugin_enabled else R.string.desktop_plugin_disabled
                                    } else {
                                        if (active) R.string.desktop_task_active else R.string.desktop_task_inactive
                                    },
                                ),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = badgeColor,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(badgeColor.copy(alpha = 0.14f))
                                    .padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                        if (kind == "plugins") {
                            val desc = row.text("description")
                            if (desc.isNotBlank()) Text(desc, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            val ver = row.text("version")
                            if (ver.isNotBlank()) Text("v$ver", style = MaterialTheme.typography.labelSmall, color = colors.labelCaption)
                        } else {
                            val promptText = row.text("prompt")
                            if (promptText.isNotBlank()) Text(promptText, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                            val sched = row.text("scheduledAt")
                            if (sched.isNotBlank()) Text(sched, style = MaterialTheme.typography.labelMedium, color = colors.accent)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { onOpenSession(row.text("sessionId")) }) { Text(stringResource(R.string.desktop_open_session)) }
                                TextButton(
                                    onClick = { title = row.text("title"); prompt = row.text("prompt"); editing = row },
                                    enabled = !busy && row.text("status") == "active",
                                ) { Text(stringResource(R.string.desktop_edit)) }
                                TextButton(
                                    onClick = { deleting = row },
                                    enabled = !busy,
                                ) { Text(stringResource(R.string.desktop_delete), color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { row ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.desktop_delete_confirm)) },
            text = { Text(row.text("title")) },
            confirmButton = {
                TextButton(onClick = { deleting = null; mutate(row, "delete") }) {
                    Text(stringResource(R.string.desktop_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.close)) } },
        )
    }
    editing?.let { row ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(R.string.desktop_edit)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(title, { title = it }, shape = RoundedCornerShape(14.dp), label = { Text(stringResource(R.string.desktop_title)) })
                    OutlinedTextField(prompt, { prompt = it }, shape = RoundedCornerShape(14.dp), label = { Text(stringResource(R.string.desktop_prompt)) })
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { editing = null; mutate(row, "update") },
                    enabled = title.isNotBlank() && title.trim().length <= 120 && prompt.isNotBlank(),
                ) { Text(stringResource(R.string.desktop_save)) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}
