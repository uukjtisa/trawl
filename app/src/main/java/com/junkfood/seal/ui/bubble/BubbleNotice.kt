package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R
import com.junkfood.seal.ui.theme.LocalTrawlTokens
import com.junkfood.seal.ui.theme.SealTheme

/** What the floating window has to say without being asked. One at a time, the newest. */
data class BubbleNotice(
    val title: String,
    val reason: String,
    /** False for a question, such as "download it again?". */
    val failed: Boolean,
    val action: String?,
    val onAction: () -> Unit,
)

internal const val BUBBLE_NOTICE_WIDTH_DP = 248

/** The card beside the bubble, in its own window. It grows out of the bubble's side. */
@Composable
internal fun BubbleNoticeWindow(notice: BubbleNotice, fromLeft: Boolean, onDismiss: () -> Unit) {
    val grown = remember(notice) { Animatable(0.6f) }
    LaunchedEffect(notice) { grown.animateTo(1f, spring(dampingRatio = 1f, stiffness = 500f)) }
    SealTheme {
        BubbleNoticeCard(
            notice = notice,
            onDismiss = onDismiss,
            modifier =
                Modifier.width(BUBBLE_NOTICE_WIDTH_DP.dp).graphicsLayer {
                    transformOrigin = TransformOrigin(if (fromLeft) 0f else 1f, 0.5f)
                    scaleX = grown.value
                    scaleY = grown.value
                    alpha = ((grown.value - 0.6f) / 0.3f).coerceIn(0f, 1f)
                },
        )
    }
}

@Composable
internal fun BubbleNoticeCard(
    notice: BubbleNotice,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalTrawlTokens.current
    Column(
        modifier
            .background(scheme.surfaceContainerHigh, MaterialTheme.shapes.large)
            .border(1.dp, tokens.glassLine, MaterialTheme.shapes.large)
            .padding(start = 12.dp, top = 4.dp, end = 4.dp, bottom = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = notice.title,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.close),
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Text(
            text = notice.reason,
            style = MaterialTheme.typography.bodySmall,
            color = if (notice.failed) tokens.bad else scheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
        )
        notice.action?.let { label ->
            TextButton(onClick = notice.onAction, modifier = Modifier.align(Alignment.End)) {
                Text(label)
            }
        }
    }
}
