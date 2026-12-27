package org.openblocker.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openblocker.android.Blocker
import org.openblocker.android.BuildConfig
import org.openblocker.android.R
import org.openblocker.android.apps.AppAccess
import org.openblocker.android.core.AppState
import org.openblocker.android.core.Block
import org.openblocker.android.core.Category
import org.openblocker.android.core.Domains
import org.openblocker.android.core.Lock
import org.openblocker.android.core.UnlockSettings
import org.openblocker.android.core.UnlockStyle
import kotlin.math.roundToInt

private const val MINUTE = 60_000L

/** How long a block can be. [minutes] is null for the two that depend on the clock or never end. */
private enum class Duration(val minutes: Int?) {
    MIN_25(25), HOUR_1(60), HOURS_2(120), HOURS_4(240), HOURS_8(480), REST_OF_DAY(null), ALWAYS(null);

    fun endsAt(now: Long): Long? = when (this) {
        REST_OF_DAY -> endOfDay(now)
        ALWAYS -> null
        else -> now + minutes!! * MINUTE
    }
}

@Composable
private fun Duration.label(): String = when {
    this == Duration.REST_OF_DAY -> stringResource(R.string.rest_of_day)
    this == Duration.ALWAYS -> stringResource(R.string.always)
    minutes!! % 60 == 0 -> stringResource(R.string.hours, minutes / 60)
    else -> stringResource(R.string.minutes, minutes)
}

@Composable
fun HomeScreen(
    blocker: Blocker,
    state: AppState,
    filtering: Boolean,
    access: AppAccess,
    now: Long,
    padding: PaddingValues,
    withPermission: (() -> Unit) -> Unit,
    onChoose: () -> Unit,
    onUnlock: () -> Unit,
) {
    val block = state.activeBlock(now)
    val privateDns = remember(now / 2000) { blocker.privateDnsProvider() }
    val installed by blocker.apps.collectAsStateWithLifecycle()
    val apps = blocker.blockedApps(state, installed)
    // What a block covers right now: apps only with the permissions.
    val count = Count(state.domains(blocker.catalog).size, if (access.granted) apps.size else 0)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Header()
        if (privateDns != null) PrivateDnsCard(privateDns, blocking = block != null && filtering)
        if (apps.isNotEmpty() && !access.granted && !state.websitesOnly) {
            AppAccessCard(access, onWebsitesOnly = { blocker.update { it.copy(websitesOnly = true) } })
        }
        when {
            block == null -> {
                IdleCard()
                QuickBlockCard(blocker, state, now, count, possible = privateDns == null, withPermission, onChoose)
            }
            else -> {
                val paused = rememberPaused(filtering)
                if (paused) PausedCard { withPermission(blocker::startFiltering) }
                ActiveCard(blocker, block, now, count, paused, onUnlock)
            }
        }
        HelpCard()
        Text(
            stringResource(R.string.offline_note) + "\n" + stringResource(R.string.version, BuildConfig.VERSION_NAME),
            Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Starting takes a moment; only call it paused when the filter is still off after that. */
@Composable
private fun rememberPaused(filtering: Boolean): Boolean {
    var paused by remember { mutableStateOf(false) }
    LaunchedEffect(filtering) {
        if (!filtering) kotlinx.coroutines.delay(1_500)
        paused = !filtering
    }
    return paused
}

@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(LogoGradient)) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
        }
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun IdleCard() = Card {
    Text(stringResource(R.string.nothing_blocked), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    Text(stringResource(R.string.nothing_blocked_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PausedCard(onResume: () -> Unit) = Card(border = Amber) {
    IconText(R.drawable.ic_alert, stringResource(R.string.paused_title), Amber)
    Text(stringResource(R.string.paused_text), Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onResume) { Text(stringResource(R.string.turn_back_on)) }
}

@Composable
private fun PrivateDnsCard(provider: String, blocking: Boolean) = Card(border = Amber) {
    val context = LocalContext.current
    IconText(R.drawable.ic_alert, stringResource(if (blocking) R.string.private_dns_blocking_title else R.string.private_dns_title), Amber)
    Text(
        stringResource(if (blocking) R.string.private_dns_blocking_text else R.string.private_dns_text, provider),
        Modifier.padding(vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium,
    )
    Button(onClick = { openNetworkSettings(context) }) { Text(stringResource(R.string.open_settings)) }
}

private fun openNetworkSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

@Composable
private fun ActiveCard(blocker: Blocker, block: Block, now: Long, count: Count, paused: Boolean, onUnlock: () -> Unit) = Card {
    val context = LocalContext.current
    val endsAt = block.endsAt
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (paused) Amber else MaterialTheme.colorScheme.tertiary))
        Text(stringResource(if (paused) R.string.paused_title else R.string.blocking_now), style = MaterialTheme.typography.titleMedium)
    }
    Text(
        if (endsAt == null) stringResource(R.string.always_on) else formatCountdown(endsAt - now),
        Modifier.padding(top = 12.dp),
        style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.SemiBold,
    )
    val until = if (endsAt == null) stringResource(R.string.until_turned_off) else stringResource(R.string.until_time, formatTime(context, endsAt))
    Text(
        until + " · " + count.label(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (endsAt != null) {
        LinearProgressIndicator(
            progress = { ((now - block.startedAt).toFloat() / (endsAt - block.startedAt)).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            drawStopIndicator = {},
        )
    }
    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (block.lock == Lock.TIMER) {
            IconText(R.drawable.ic_lock, stringResource(R.string.locked_until, formatTime(context, endsAt!!)), Amber, Modifier.weight(1f))
        }
        if (endsAt != null) {
            val description = stringResource(R.string.extend_description)
            OutlinedButton(
                onClick = { blocker.update { it.extend(System.currentTimeMillis(), 15 * MINUTE) } },
                modifier = Modifier.semantics { contentDescription = description },
            ) {
                Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(16.dp))
                Text(stringResource(R.string.extend), Modifier.padding(start = 6.dp))
            }
        }
        when (block.lock) {
            Lock.NONE -> Button(onClick = { blocker.update { it.stop(System.currentTimeMillis()) } }) { Text(stringResource(R.string.stop)) }
            Lock.TEXT -> Button(onClick = onUnlock) {
                Icon(painterResource(R.drawable.ic_type), null, Modifier.size(16.dp))
                Text(stringResource(R.string.unlock), Modifier.padding(start = 6.dp))
            }
            Lock.TIMER -> {}
        }
    }
}

@Composable
private fun QuickBlockCard(
    blocker: Blocker,
    state: AppState,
    now: Long,
    count: Count,
    possible: Boolean,
    withPermission: (() -> Unit) -> Unit,
    onChoose: () -> Unit,
) = Card {
    var duration by rememberSaveable { mutableStateOf(Duration.HOUR_1) }
    var wanted by rememberSaveable { mutableStateOf(Lock.NONE) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val lock = if (wanted == Lock.TIMER && duration == Duration.ALWAYS) Lock.NONE else wanted

    fun start() = withPermission {
        // From now, not from when the button was pressed: the permission dialogs can take a while.
        val start = System.currentTimeMillis()
        if (blocker.update { it.start(start, duration.endsAt(start), lock) }) blocker.startFiltering()
    }

    Text(stringResource(R.string.quick_block), Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

    SectionLabel(stringResource(R.string.what))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (state.categories.isEmpty() && state.sites.isEmpty() && state.apps.isEmpty()) {
                Text(stringResource(R.string.nothing_selected))
            } else {
                Text(chosen(blocker, state), maxLines = 3)
                Text(
                    count.label(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextButton(onClick = onChoose) { Text(stringResource(R.string.choose)) }
    }

    SectionLabel(stringResource(R.string.how_long), Modifier.padding(top = 16.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (d in Duration.entries) FilterChip(selected = d == duration, onClick = { duration = d }, label = { Text(d.label()) })
    }

    SectionLabel(stringResource(R.string.how_strict), Modifier.padding(top = 16.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (l in Lock.entries) {
            FilterChip(
                selected = l == lock,
                onClick = { wanted = l },
                label = { Text(stringResource(l.label)) },
                enabled = l != Lock.TIMER || duration != Duration.ALWAYS,
                leadingIcon = { Icon(painterResource(l.icon), null, Modifier.size(16.dp)) },
            )
        }
    }
    Hint(
        when {
            lock != wanted -> R.string.always_not_locked
            lock == Lock.TEXT -> R.string.type_to_unlock_hint
            lock == Lock.TIMER -> R.string.locked_hint
            else -> R.string.flexible_hint
        },
    )
    if (lock == Lock.TEXT) UnlockTextSettings(state.unlockText) { new -> blocker.update { it.setUnlockText(new, System.currentTimeMillis()) } }
    Spacer(Modifier.height(20.dp))
    GradientButton(
        stringResource(R.string.start_blocking) + " · " + duration.label(),
        enabled = possible && count.isAnything,
        onClick = { if (lock == Lock.TIMER) confirming = true else start() },
    )

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            icon = { Icon(painterResource(R.drawable.ic_lock), null) },
            title = { Text(stringResource(R.string.lock_title, formatTime(LocalContext.current, duration.endsAt(now) ?: now))) },
            text = { Text(stringResource(R.string.lock_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    start()
                }) { Text(stringResource(R.string.lock_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.go_back)) } },
        )
    }
}

private val Lock.label: Int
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

/** How much is blocked. */
private data class Count(val websites: Int, val apps: Int) {
    val isAnything: Boolean get() = websites + apps > 0

    /** "25 websites, 3 apps" */
    @Composable
    fun label(): String = countLabel(LocalResources.current, websites, apps)
}

/** "Social media, News & forums, reddit.com" */
@Composable
private fun chosen(blocker: Blocker, state: AppState): String {
    val categories = blocker.catalog.categories.filter { it.id in state.categories }.map { it.label() }
    val apps = remember(state.apps) { state.apps.map(blocker.installed::name) }
    return (categories + state.sites.map(Domains::display) + apps).joinToString()
}

@Composable
fun Category.label(): String = when (id) {
    "social" -> stringResource(R.string.category_social)
    "video" -> stringResource(R.string.category_video)
    "gaming" -> stringResource(R.string.category_gaming)
    "news" -> stringResource(R.string.category_news)
    "shopping" -> stringResource(R.string.category_shopping)
    "chat" -> stringResource(R.string.category_chat)
    "music" -> stringResource(R.string.category_music)
    "gambling" -> stringResource(R.string.category_gambling)
    "adult" -> stringResource(R.string.category_adult)
    "browsers" -> stringResource(R.string.category_browsers)
    else -> name // added to the catalog later
}

@Composable
private fun HelpCard() {
    var open by rememberSaveable { mutableStateOf(false) }
    Card {
        // Without padding, the usual round shape would cut the text off.
        TextButton(onClick = { open = !open }, shape = RectangleShape, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.help_title)) }
        if (open) Text(stringResource(R.string.help_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
