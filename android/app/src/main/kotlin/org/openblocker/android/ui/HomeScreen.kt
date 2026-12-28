package org.openblocker.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openblocker.android.Blocker
import org.openblocker.android.BuildConfig
import org.openblocker.android.R
import org.openblocker.android.apps.AppAccess
import org.openblocker.android.core.AppState
import org.openblocker.android.core.Block
import org.openblocker.android.core.BlockList
import org.openblocker.android.core.Lock

private const val MINUTE = 60_000L

/** All blocks, one card each: first the running ones, then those that can be started. */
@Composable
fun HomeScreen(
    blocker: Blocker,
    state: AppState,
    filtering: Boolean,
    access: AppAccess,
    now: Long,
    padding: PaddingValues,
    scroll: ScrollState,
    onTurnBackOn: () -> Unit,
    onNew: () -> Unit,
    onSetUp: (Int) -> Unit,
    onContents: (Int) -> Unit,
    onStart: (Int) -> Unit,
    onUnlock: (Int) -> Unit,
) {
    val privateDns = remember(now / 2000) { blocker.privateDnsProvider() }
    val installed by blocker.apps.collectAsStateWithLifecycle()
    val (running, waiting) = state.lists.partition { it.activeBlock(now) != null }
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(padding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Header()
        if (privateDns != null) PrivateDnsCard(privateDns, blocking = running.isNotEmpty() && filtering)
        if (!access.granted && !state.websitesOnly && blocker.blockedApps(state.lists, installed).isNotEmpty()) {
            AppAccessCard(access, onWebsitesOnly = { blocker.update { it.copy(websitesOnly = true) } })
        }
        if (running.isEmpty()) {
            IdleCard()
        } else {
            val paused = rememberPaused(filtering)
            if (paused) PausedCard(onTurnBackOn)
            SectionTitle(stringResource(R.string.blocking_now))
            for (list in running) {
                key(list.id) {
                    RunningCard(
                        blocker, list, list.activeBlock(now)!!, access, now, paused,
                        onContents = { onContents(list.id) },
                        onUnlock = { onUnlock(list.id) },
                    )
                }
            }
        }
        if (waiting.isNotEmpty()) SectionTitle(stringResource(R.string.not_running))
        for (list in waiting) {
            key(list.id) {
                WaitingCard(blocker, list, access, now, possible = privateDns == null, onSetUp = { onSetUp(list.id) }, onStart = { onStart(list.id) })
            }
        }
        OutlinedButton(onClick = onNew, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = RoundedCornerShape(16.dp)) {
            Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(18.dp))
            Text(stringResource(R.string.new_block), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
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
private fun SectionTitle(text: String) =
    Text(text, Modifier.padding(start = 4.dp, top = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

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

/** "Social media, YouTube, reddit.com" */
@Composable
fun listNames(blocker: Blocker, list: BlockList): String {
    val context = LocalContext.current
    val installed by blocker.apps.collectAsStateWithLifecycle()
    return remember(context, list, installed) { names(context, blocker, list).joinToString() }.ifEmpty { stringResource(R.string.nothing_selected) }
}

/** "14 websites, 3 apps": what a list covers right now, so apps only with the permissions. */
@Composable
fun listCount(blocker: Blocker, list: BlockList, access: AppAccess): String {
    val installed by blocker.apps.collectAsStateWithLifecycle()
    val apps = if (access.granted) blocker.blockedApps(listOf(list), installed).size else 0
    return countLabel(LocalResources.current, list.websites(blocker.catalog).size, apps)
}

@Composable
private fun RunningCard(
    blocker: Blocker,
    list: BlockList,
    block: Block,
    access: AppAccess,
    now: Long,
    paused: Boolean,
    onContents: () -> Unit,
    onUnlock: () -> Unit,
) = Card {
    val context = LocalContext.current
    val endsAt = block.endsAt
    val names = listNames(blocker, list)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (paused) Amber else MaterialTheme.colorScheme.tertiary))
        Text(names, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        // The icon, not the button around it, lines up with what's below.
        IconButton(onClick = onContents, Modifier.offset(x = 15.dp)) {
            Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.change_entry, names), Modifier.size(18.dp))
        }
    }
    Text(
        if (endsAt == null) stringResource(R.string.always_on) else formatCountdown(endsAt - now),
        style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.SemiBold,
    )
    Text(
        untilLabel(context, endsAt) + " · " + listCount(blocker, list, access),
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
    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (block.lock == Lock.TIMER) {
            IconText(R.drawable.ic_lock, stringResource(R.string.locked_until, formatTime(context, endsAt!!)), Amber, Modifier.weight(1f))
        }
        if (endsAt != null) {
            val description = stringResource(R.string.extend_description)
            OutlinedButton(
                onClick = { blocker.edit(list.id) { it.extend(System.currentTimeMillis(), 15 * MINUTE) } },
                modifier = Modifier.semantics { contentDescription = description },
            ) {
                Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(16.dp))
                Text(stringResource(R.string.extend), Modifier.padding(start = 6.dp))
            }
        }
        when (block.lock) {
            Lock.NONE -> Button(onClick = {
                val stop = System.currentTimeMillis()
                blocker.update { state -> state.edit(list.id) { it.stop(stop) }?.tidy(stop) }
            }) { Text(stringResource(R.string.stop)) }
            Lock.TEXT -> Button(onClick = onUnlock) {
                Icon(painterResource(R.drawable.ic_type), null, Modifier.size(16.dp))
                Text(stringResource(R.string.unlock), Modifier.padding(start = 6.dp))
            }
            Lock.TIMER -> {}
        }
    }
}

/** A block that isn't running, ready to be started the way it was set up. */
@Composable
private fun WaitingCard(blocker: Blocker, list: BlockList, access: AppAccess, now: Long, possible: Boolean, onSetUp: () -> Unit, onStart: () -> Unit) = Card {
    Text(listNames(blocker, list), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
    Text(
        list.duration.label() + " · " + stringResource(list.effectiveLock.label) + " · " + listCount(blocker, list, access),
        Modifier.padding(top = 2.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = rememberStart(list, now, onStart), enabled = possible && !list.isEmpty) { Text(stringResource(R.string.start)) }
        OutlinedButton(onClick = onSetUp) { Text(stringResource(R.string.change)) }
    }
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
