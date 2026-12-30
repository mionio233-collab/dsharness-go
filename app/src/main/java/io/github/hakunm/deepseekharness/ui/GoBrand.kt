package io.github.hakunm.deepseekharness.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.ui.theme.DswTheme

@Composable
internal fun GoBrandMark(
    modifier: Modifier = Modifier,
    tint: Color = DswTheme.colors.labelPrimary,
) {
    Image(
        painter = painterResource(R.drawable.ic_go_brand),
        contentDescription = null,
        modifier = modifier.size(40.dp),
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(tint),
    )
}

@Composable
internal fun GoBrandTitle(modifier: Modifier = Modifier, compact: Boolean = false) {
    val colors = DswTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.go_wordmark),
            modifier = Modifier.weight(1f, fill = false),
            color = colors.labelPrimary,
            style = MaterialTheme.typography.titleLarge,
            fontSize = if (compact) 14.sp else 18.sp,
            lineHeight = if (compact) 20.sp else 24.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Surface(
            shape = RoundedCornerShape(DswTheme.radius.xs),
            color = colors.labelPrimary,
            contentColor = colors.bgBase,
        ) {
            Text(
                stringResource(R.string.go_badge),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.sp,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
