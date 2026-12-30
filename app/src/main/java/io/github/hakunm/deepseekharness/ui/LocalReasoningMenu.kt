package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun LocalReasoningMenu(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Column {
        options.forEach { level ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onSelect(level) }
                .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(level, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp, lineHeight = 21.sp)
                if (selected == level) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
