package com.junkfood.seal.ui.component

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.
//
// One download as a row, for every list of them: the recents and the links. A row has two lines and
// stays that tall. What it went through opens under it, hung from its picture, so the two read as
// one thing. The steps are drawn like Filet's (apk/AppWorkDialog.kt, by the same author).

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R
import com.junkfood.seal.download.DownloadMethod
import com.junkfood.seal.download.DownloadStep
import com.junkfood.seal.ui.common.AsyncImageImpl
import com.junkfood.seal.ui.common.HapticFeedback.slightHapticFeedback
import com.junkfood.seal.ui.theme.LocalTrawlTokens
import com.junkfood.seal.util.DELETE_FILE_WITH_ENTRY
import com.junkfood.seal.util.FileUtil
import com.junkfood.seal.util.FileUtil.getFileProvider
import com.junkfood.seal.util.PreferenceUtil
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import com.junkfood.seal.util.TRAWL_REDDOT
import com.junkfood.seal.util.makeToast
import java.io.File
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay

/** What a method is called wherever a download says which one it used. */
@Composable
fun methodName(method: DownloadMethod): String =
    stringResource(
        when (method) {
            DownloadMethod.DIRECT -> R.string.method_direct
            DownloadMethod.YT_DLP -> R.string.method_ytdlp
            DownloadMethod.REDDOT -> R.string.method_reddot
        }
    )

fun methodOf(extractor: String?): DownloadMethod =
    when {
        extractor == TRAWL_REDDOT -> DownloadMethod.REDDOT
        wasDirect(extractor) -> DownloadMethod.DIRECT
        else -> DownloadMethod.YT_DLP
    }

/** Where in its group a row is: a group is one surface, whoever scrolls it. */
@Composable
fun rowShape(index: Int, last: Int): Shape {
    val large = MaterialTheme.shapes.large
    val none = androidx.compose.foundation.shape.CornerSize(0.dp)
    return when {
        last == 0 -> large
        index == 0 -> large.copy(bottomStart = none, bottomEnd = none)
        index == last -> large.copy(topStart = none, topEnd = none)
        else -> androidx.compose.ui.graphics.RectangleShape
    }
}

/**
 * @param line the second line: where it is, by which method, or why not.
 * @param progress 0..1, below 0 while it is not known, null for a row that is not working.
 * @param steps shown under the row by its arrow. Without any there is no arrow.
 * @param action the one thing a row like this needs most, before the arrow and the menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadRow(
    title: String,
    line: AnnotatedString,
    lineColor: Color,
    picture: Any?,
    shape: Shape,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    faded: Boolean = false,
    selecting: Boolean = false,
    selected: Boolean = false,
    progress: Float? = null,
    paused: Boolean = false,
    steps: List<DownloadStep> = emptyList(),
    open: Boolean = false,
    onOpen: () -> Unit = {},
    below: @Composable (() -> Unit)? = null,
    action: @Composable (RowScope.() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalTrawlTokens.current
    val view = LocalView.current
    val shown = open && steps.isNotEmpty() && !selecting
    val under by
        animateColorAsState(
            when {
                selected -> scheme.primary.copy(alpha = 0.17f)
                shown -> tokens.surfaceHigh.copy(alpha = 0.55f)
                else -> scheme.surfaceVariant.copy(alpha = 0f)
            },
            label = "row",
        )
    Column(
        modifier.fillMaxWidth().clip(shape).background(scheme.surfaceVariant).padding(horizontal = 4.dp, vertical = 2.dp)
            .clip(MaterialTheme.shapes.medium).background(under)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    view.slightHapticFeedback()
                    onLongClick()
                },
            )
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(MaterialTheme.shapes.small).background(scheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (picture != null) {
                    AsyncImageImpl(picture, null, Modifier.fillMaxSize().alpha(if (faded) 0.45f else 1f), contentScale = ContentScale.Crop)
                } else Icon(Icons.Outlined.VideoLibrary, null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                if (selected) {
                    Box(Modifier.fillMaxSize().background(scheme.primary.copy(alpha = 0.9f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Check, stringResource(R.string.row_selected), tint = scheme.onPrimary)
                    }
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(line, style = MaterialTheme.typography.bodySmall, color = lineColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress != null) {
                    val color = if (paused) tokens.warn else scheme.primary
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val bar = Modifier.weight(1f).padding(top = 4.dp, bottom = 2.dp).height(3.dp)
                        if (progress >= 0f) {
                            LinearProgressIndicator({ progress }, bar, color = color, trackColor = scheme.outline, drawStopIndicator = {})
                            Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                        } else LinearProgressIndicator(bar, color = color, trackColor = scheme.outline)
                    }
                }
                if (!selecting) below?.invoke()
            }
            if (!selecting) {
                action?.invoke(this)
                if (steps.isNotEmpty()) {
                    val turn by animateFloatAsState(if (shown) 180f else 0f, label = "arrow")
                    IconButton(onClick = onOpen, modifier = Modifier.size(width = 32.dp, height = 44.dp)) {
                        Icon(
                            Icons.Outlined.KeyboardArrowDown,
                            stringResource(if (shown) R.string.row_hide_steps else R.string.row_show_steps),
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.rotate(turn).size(22.dp),
                        )
                    }
                }
                Box {
                    var more by remember { mutableStateOf(false) }
                    IconButton(onClick = { more = true }, modifier = Modifier.size(width = 36.dp, height = 44.dp)) {
                        Icon(Icons.Outlined.MoreVert, stringResource(R.string.show_more_actions), tint = scheme.secondary)
                    }
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) { menu { more = false } }
                }
            }
        }
        AnimatedVisibility(shown, enter = expandVertically(), exit = shrinkVertically()) {
            // The marks stand under the middle of the picture, and the line comes down from it.
            StepList(steps, progress, Modifier.padding(start = 8.dp, end = 12.dp))
        }
    }
}

/** The button before the arrow, one size for all of them. */
@Composable
fun RowAction(icon: ImageVector, name: String, onClick: () -> Unit, enabled: Boolean = true) =
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(width = 36.dp, height = 44.dp)) {
        Icon(icon, name, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    }

@Composable
private fun StepList(steps: List<DownloadStep>, progress: Float?, modifier: Modifier) {
    val live = steps.any { it.at == DownloadStep.At.NOW }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(live) {
        while (live) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.width(44.dp).height(8.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(1.5.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
        }
        steps.forEachIndexed { i, step -> StepLine(step, last = i == steps.lastIndex, progress, now) }
    }
}

@Composable
private fun StepLine(step: DownloadStep, last: Boolean, progress: Float?, now: Long) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalTrawlTokens.current
    val at = step.at
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(Modifier.width(44.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            StepMark(at)
            if (!last) {
                Box(
                    Modifier.weight(1f).width(1.5.dp)
                        .background(if (at == DownloadStep.At.OK) tokens.ok.copy(alpha = 0.5f) else scheme.outline)
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, bottom = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stepName(step),
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        when (at) {
                            DownloadStep.At.NOW, DownloadStep.At.BAD -> scheme.onSurface
                            DownloadStep.At.OK -> scheme.onSurfaceVariant
                            else -> scheme.onSurfaceVariant.copy(alpha = 0.75f)
                        },
                    modifier = Modifier.weight(1f),
                )
                val known = progress?.takeIf { it >= 0f && step.id == DownloadStep.Id.DOWNLOAD }
                val side =
                    when {
                        at == DownloadStep.At.SKIPPED -> stringResource(R.string.step_not_needed)
                        at == DownloadStep.At.NOW && known != null -> "${(known * 100).toInt()}%"
                        at == DownloadStep.At.NOW -> seconds(now - step.since)
                        step.took != null -> seconds(step.took)
                        else -> ""
                    }
                Text(
                    side,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (at == DownloadStep.At.NOW) scheme.primary else scheme.onSurfaceVariant,
                )
            }
            if (at == DownloadStep.At.NOW) {
                val bar = Modifier.fillMaxWidth().padding(top = 8.dp).height(5.dp)
                val known = progress?.takeIf { it >= 0f && step.id == DownloadStep.Id.DOWNLOAD }
                if (known != null) LinearProgressIndicator({ known }, bar, trackColor = scheme.outline, drawStopIndicator = {})
                else LinearProgressIndicator(bar, trackColor = scheme.outline)
            }
            if (step.note.isNotEmpty() && at != DownloadStep.At.WAIT) {
                Text(step.note, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
            if (at == DownloadStep.At.BAD) {
                Text(
                    step.why.ifEmpty { stringResource(R.string.step_found_nothing) },
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.bad,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun StepMark(at: DownloadStep.At) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalTrawlTokens.current
    val box = Modifier.padding(top = 1.dp).size(16.dp)
    when (at) {
        DownloadStep.At.OK, DownloadStep.At.BAD -> {
            val good = at == DownloadStep.At.OK
            Box(box.background(if (good) tokens.ok else tokens.bad, CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (good) Icons.Outlined.Check else Icons.Outlined.Close, null, tint = scheme.surface, modifier = Modifier.size(11.dp))
            }
        }
        DownloadStep.At.NOW ->
            Box(box.border(1.5.dp, scheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Box(Modifier.size(6.dp).background(scheme.primary, CircleShape))
            }
        else -> Box(box.border(1.5.dp, scheme.outline, CircleShape))
    }
}

@Composable
private fun stepName(step: DownloadStep): String =
    if (step.name.isNotEmpty()) stringResource(R.string.step_route, stringResource(R.string.method_direct), step.name)
    else
        stringResource(
            when (step.id) {
                DownloadStep.Id.DIRECT -> R.string.method_direct
                DownloadStep.Id.YT_DLP -> R.string.step_ytdlp
                DownloadStep.Id.OPEN_PAGE -> R.string.step_open_page
                DownloadStep.Id.CLEAR_PAGE -> R.string.step_clear
                DownloadStep.Id.PRESS_PLAY -> R.string.step_play
                DownloadStep.Id.FOUND -> R.string.step_found
                DownloadStep.Id.CHECK -> R.string.step_check
                DownloadStep.Id.CATCH -> R.string.step_catch
                DownloadStep.Id.DOWNLOAD -> R.string.status_downloading
                DownloadStep.Id.JOIN -> R.string.step_join
                DownloadStep.Id.SAVE -> R.string.step_save
            }
        )

/** What failed, in the words of the list: "Failed at Pressing play". */
@Composable
fun failedAt(steps: List<DownloadStep>): String? =
    steps.lastOrNull { it.at == DownloadStep.At.BAD }?.let { stringResource(R.string.row_failed_at, stepName(it)) }

private fun seconds(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 1 -> "<1 s"
        s < 60 -> "$s s"
        else -> "%d:%02d".format(s / 60, s % 60)
    }
}

// -------------------------------------------------------------------- several at once

/** In place of the page's own bar while rows are being picked. */
@Composable
fun SelectionTopBar(count: Int, all: Boolean, onClose: () -> Unit, onAll: () -> Unit, modifier: Modifier = Modifier) {
    Surface(color = LocalTrawlTokens.current.surfaceHigh, modifier = modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, stringResource(R.string.row_stop_selecting)) }
            Text(stringResource(R.string.row_count, count), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onAll) { Text(stringResource(if (all) R.string.row_select_none else R.string.row_select_all)) }
        }
    }
}

data class SelectionAction(val icon: ImageVector, val name: String, val danger: Boolean = false, val act: () -> Unit)

@Composable
fun SelectionActions(actions: List<SelectionAction>, modifier: Modifier = Modifier) {
    val tokens = LocalTrawlTokens.current
    Surface(color = tokens.surfaceHigh, modifier = modifier) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp)) {
            actions.forEach { a ->
                val tint = if (a.danger) tokens.bad else MaterialTheme.colorScheme.onSurface
                Column(
                    Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable(onClick = a.act).padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(a.icon, null, tint = tint)
                    Text(a.name, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** "Delete 3 downloads", with the same remembered tick for the files as a single one has. */
@Composable
fun DeleteRowsDialog(count: Int, withFiles: Boolean, onDismiss: () -> Unit, onDelete: (files: Boolean) -> Unit) {
    var files by remember { mutableStateOf(DELETE_FILE_WITH_ENTRY.getBoolean()) }
    SealDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Delete, null) },
        title = { Text(pluralStringResource(R.plurals.delete_rows_ask, count, count)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.delete_rows_text), Modifier.padding(horizontal = 24.dp))
                if (withFiles) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp).clip(MaterialTheme.shapes.small)
                            .clickable {
                                files = !files
                                PreferenceUtil.updateValue(DELETE_FILE_WITH_ENTRY, files)
                            }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = files, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Text(stringResource(R.string.delete_file_too), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            TextButton(onClick = { onDelete(withFiles && files) }) {
                Text(pluralStringResource(R.plurals.delete_rows, count, count), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

/** Every file that is still there, in one go to another app. */
fun shareFiles(context: Context, paths: List<String>) {
    val there = paths.filter { File(it).isFile }
    if (there.isEmpty()) return context.makeToast(R.string.file_unavailable)
    val send =
        if (there.size == 1) FileUtil.createIntentForSharingFile(there.single())
        else {
            val uris = there.map { FileProvider.getUriForFile(context, context.getFileProvider(), File(it)) }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    send?.let { context.startActivity(Intent.createChooser(it, context.getString(R.string.share))) }
}
