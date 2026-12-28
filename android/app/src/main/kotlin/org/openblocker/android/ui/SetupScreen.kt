package org.openblocker.android.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openblocker.android.Blocker
import org.openblocker.android.R
import org.openblocker.android.apps.AppAccess
import org.openblocker.android.core.BlockList
import org.openblocker.android.core.Duration
import org.openblocker.android.core.Lock
import org.openblocker.android.core.UnlockSettings
import org.openblocker.android.core.UnlockStyle
import kotlin.math.roundToInt

/** How long and how strict a block will be. */
@Composable
fun SetupScreen(
    blocker: Blocker,
    list: BlockList,
    access: AppAccess,
    now: Long,
    padding: PaddingValues,
    possible: Boolean,
    onChoose: () -> Unit,
    onStart: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ScreenTitle(stringResource(R.string.set_up_block), onClose)
        Card {
            SectionLabel(stringResource(R.string.what))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(listNames(blocker, list), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(listCount(blocker, list, access), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = onChoose) { Text(stringResource(R.string.change)) }
            }

            SectionLabel(stringResource(R.string.how_long), Modifier.padding(top = 16.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (d in Duration.entries) {
                    FilterChip(d == list.duration, { blocker.edit(list.id) { it.copy(duration = d) } }, { Text(d.label()) })
                }
            }

            SectionLabel(stringResource(R.string.how_strict), Modifier.padding(top = 16.dp))
            val lock = list.effectiveLock
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in Lock.entries) {
                    FilterChip(
                        selected = l == lock,
                        onClick = { blocker.edit(list.id) { it.copy(lock = l) } },
                        label = { Text(stringResource(l.label)) },
                        enabled = l != Lock.TIMER || list.duration != Duration.ALWAYS,
                        leadingIcon = { Icon(painterResource(l.icon), null, Modifier.size(16.dp)) },
                    )
                }
            }
            Hint(
                when {
                    lock != list.lock -> R.string.always_not_locked
                    lock == Lock.TEXT -> R.string.type_to_unlock_hint
                    lock == Lock.TIMER -> R.string.locked_hint
                    else -> R.string.flexible_hint
                },
            )
            if (lock == Lock.TEXT) {
                UnlockTextSettings(list.unlockText) { new -> blocker.edit(list.id) { it.setUnlockText(new, System.currentTimeMillis()) } }
            }
        }
        GradientButton(
            stringResource(R.string.start_blocking) + " · " + list.duration.label(),
            enabled = possible && !list.isEmpty,
            onClick = rememberStart(list, now, onStart),
        )
        TextButton(
            onClick = onDelete,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(R.string.delete_block)) }
    }
}

@Composable
fun Duration.label(): String = when {
    this == Duration.REST_OF_DAY -> stringResource(R.string.rest_of_day)
    this == Duration.ALWAYS -> stringResource(R.string.always)
    minutes!! % 60 == 0 -> stringResource(R.string.hours, minutes / 60)
    else -> stringResource(R.string.minutes, minutes)
}

/** Returns a function that starts [list], after a warning if there won't be a way back. */
@Composable
fun rememberStart(list: BlockList, now: Long, onStart: () -> Unit): () -> Unit {
    var confirming by rememberSaveable { mutableStateOf(false) }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            icon = { Icon(painterResource(R.drawable.ic_lock), null) },
            title = { Text(stringResource(R.string.lock_title, formatTime(LocalContext.current, list.duration.endsAt(now) ?: now))) },
            text = { Text(stringResource(R.string.lock_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onStart()
                }) { Text(stringResource(R.string.lock_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.go_back)) } },
        )
    }
    return { if (list.effectiveLock == Lock.TIMER) confirming = true else onStart() }
}

val Lock.label: Int
    @StringRes get() = when (this) {
        Lock.NONE -> R.string.flexible
        Lock.TEXT -> R.string.type_to_unlock
        Lock.TIMER -> R.string.locked
    }

private val Lock.icon: Int
    @DrawableRes get() = when (this) {
        Lock.NONE -> R.drawable.ic_unlock
        Lock.TEXT -> R.drawable.ic_type
        Lock.TIMER -> R.drawable.ic_lock
    }

@Composable
private fun Hint(@StringRes text: Int) {
    Text(
        stringResource(text),
        Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** What has to be typed to unlock, and how much of it. */
@Composable
private fun UnlockTextSettings(settings: UnlockSettings, onChange: (UnlockSettings) -> Unit) {
    val range = UnlockSettings.LENGTHS
    val slider = rememberSliderState(settings.length.toFloat(), trackRange = range.first.toFloat()..range.last.toFloat())
    val length = (slider.value / 10).roundToInt() * 10
    val random = settings.style == UnlockStyle.RANDOM

    SectionLabel(stringResource(R.string.unlock_what), Modifier.padding(top = 16.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(random, { onChange(settings.copy(style = UnlockStyle.RANDOM)) }, { Text(stringResource(R.string.style_random)) })
        FilterChip(!random, { onChange(settings.copy(style = UnlockStyle.REFLECTION)) }, { Text(stringResource(R.string.style_reflection)) })
    }
    Hint(if (random) R.string.style_random_hint else R.string.style_reflection_hint)
    val description = pluralStringResource(if (random) R.plurals.unlock_length else R.plurals.unlock_length_at_least, length, length)
    Text(description, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
    Slider(
        state = slider,
        onValueChange = { slider.value = it },
        modifier = Modifier.semantics { contentDescription = description },
        onValueChangeFinished = { onChange(settings.copy(length = (slider.value / 10).roundToInt() * 10)) },
    )
}
