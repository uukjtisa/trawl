package com.junkfood.seal.ui.page.downloadv2.configure

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.junkfood.seal.R
import com.junkfood.seal.ui.theme.LocalTrawlTokens
import com.junkfood.seal.util.ResolveTrace
import com.junkfood.seal.util.ResolveTrace.Outcome

/** Which route is being tried for the link, and what each one answered. */
@Composable
fun ResolveTraceView(modifier: Modifier = Modifier) {
    val trace by ResolveTrace.steps.collectAsStateWithLifecycle()
    val tokens = LocalTrawlTokens.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        trace.second.forEach { step ->
            val (icon, tint) =
                when (step.outcome) {
                    Outcome.TRYING -> Icons.Outlined.HourglassEmpty to MaterialTheme.colorScheme.primary
                    Outcome.OK -> Icons.Outlined.Check to tokens.ok
                    Outcome.FAILED -> Icons.Outlined.Close to tokens.bad
                }
            val answer =
                when (step.outcome) {
                    Outcome.TRYING -> stringResource(R.string.trace_trying)
                    Outcome.OK -> stringResource(R.string.trace_ok)
                    Outcome.FAILED -> step.detail.ifBlank { stringResource(R.string.trace_nothing) }
                }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                Text(
                    text = "${step.label}: $answer",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
