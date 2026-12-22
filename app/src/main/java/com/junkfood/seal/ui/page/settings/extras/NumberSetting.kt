package com.junkfood.seal.ui.page.settings.extras

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream. Taken out of
// TrawlExtrasPage, where "Downloads at once" was the only setting of its kind.

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R
import com.junkfood.seal.ui.component.SealDialog
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.PreferenceUtil.updateInt
import kotlin.math.roundToInt

private const val SLIDER_END = 10

/** A saved whole number: 1 to 10 on a slider, any number up to 999 typed in, and a meaning for 0. */
@Composable
internal fun NumberSetting(
    title: String,
    key: String,
    zeroLabel: String,
    zeroMark: String,
    describe: @Composable (Int) -> String,
) {
    var value by remember { mutableIntStateOf(key.getInt()) }
    var typing by remember { mutableStateOf(false) }
    fun save(number: Int) {
        value = number
        key.updateInt(number)
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = describe(value),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = if (value == 0) zeroMark else value.toString(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            // A typed number sits outside the slider, at its end. So does 0 when it means no
            // limit; when it means off, the start is where it belongs.
            value =
                when {
                    value in 1..SLIDER_END -> value.toFloat()
                    value == 0 && zeroMark != "∞" -> 1f
                    else -> SLIDER_END.toFloat()
                },
            onValueChange = { value = it.roundToInt() },
            onValueChangeFinished = { save(value) },
            valueRange = 1f..SLIDER_END.toFloat(),
            steps = SLIDER_END - 2,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (end in listOf(1, SLIDER_END)) {
                Text(
                    text = end.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = value > SLIDER_END,
                onClick = { typing = true },
                label = {
                    Text(if (value > SLIDER_END) value.toString() else stringResource(R.string.custom_number))
                },
            )
            FilterChip(selected = value == 0, onClick = { save(0) }, label = { Text(zeroLabel) })
        }
    }

    if (typing) {
        var typed by remember { mutableStateOf(value.takeIf { it > 0 }?.toString().orEmpty()) }
        val number = typed.toIntOrNull()?.takeIf { it in 1..999 }
        SealDialog(
            onDismissRequest = { typing = false },
            title = { Text(title) },
            text = {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { v -> typed = v.filter(Char::isDigit).take(3) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = number != null,
                    onClick = {
                        number?.let(::save)
                        typing = false
                    },
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { typing = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
