package org.openblocker.android.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.openblocker.android.Blocker
import org.openblocker.android.R
import org.openblocker.android.apps.AppAccess
import org.openblocker.android.apps.InstalledApp
import org.openblocker.android.core.BlockList

@Composable
fun AppIcon(blocker: Blocker, packageName: String, size: Dp) {
    val pixels = with(LocalDensity.current) { size.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, packageName, pixels) {
        value = withContext(Dispatchers.IO) { blocker.installed.icon(packageName, pixels)?.asImageBitmap() }
    }
    icon?.let { Image(it, null, Modifier.size(size)) } ?: Spacer(Modifier.size(size))
}

/** Asks for the permissions for blocking apps, one after the other. */
@Composable
fun AppAccessCard(access: AppAccess, onWebsitesOnly: (() -> Unit)?) = Card(border = Amber) {
    val context = LocalContext.current
    IconText(R.drawable.ic_alert, stringResource(R.string.access_title), Amber)
    Text(stringResource(R.string.access_text), Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
    Permission(R.string.access_usage, R.string.access_usage_text, access.usage) { AppAccess.openUsageSettings(context) }
    // Since Android 11, apps can only open the list of all apps there.
    val overlayText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) R.string.access_overlay_text_list else R.string.access_overlay_text
    Permission(R.string.access_overlay, overlayText, access.overlay) { AppAccess.openOverlaySettings(context) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        // Android's hurdle for apps from outside a store. The app info only offers the way around
        // it after the greyed-out switch was tapped.
        Text(
            stringResource(R.string.access_restricted),
            Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { AppAccess.openAppInfo(context) }) { Text(stringResource(R.string.open_app_info)) }
    }
    if (onWebsitesOnly != null) TextButton(onClick = onWebsitesOnly) { Text(stringResource(R.string.websites_only)) }
}

@Composable
private fun Permission(name: Int, why: Int, granted: Boolean, onAllow: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(name), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(why), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) {
            IconText(R.drawable.ic_check, stringResource(R.string.allowed), MaterialTheme.colorScheme.tertiary)
        } else {
            Button(onClick = onAllow) { Text(stringResource(R.string.allow)) }
        }
    }
}

/** All installed apps, to tick the ones to block. */
@Composable
fun AppPicker(blocker: Blocker, list: BlockList, now: Long, onClose: () -> Unit) {
    val all by blocker.apps.collectAsStateWithLifecycle()
    var search by rememberSaveable { mutableStateOf("") }
    val found = remember(all, search) { all.filter { it.name.contains(search.trim(), ignoreCase = true) } }
    val locked = list.isLocked(now)

    BackHandler(onBack = onClose)
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.choose_apps), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.search_apps)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            )
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(found, key = { it.packageName }) { app ->
                    val chosen = app.packageName in list.apps
                    AppRow(blocker, app, chosen, otherwise = !chosen && list.blocksApp(app.packageName, app.isGame, blocker.catalog), enabled = !(locked && chosen)) { on ->
                        if (on) blocker.addApp(list.id, app.packageName) else blocker.edit(list.id) { it.removeApp(app.packageName, System.currentTimeMillis()) }
                    }
                }
                if (found.isEmpty() && all.isNotEmpty()) {
                    item { Text(stringResource(R.string.no_app_found), Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            Button(onClick = onClose, Modifier.fillMaxWidth()) { Text(stringResource(R.string.done)) }
        }
    }
}

@Composable
private fun AppRow(blocker: Blocker, app: InstalledApp, chosen: Boolean, otherwise: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(chosen, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(blocker, app.packageName, 40.dp)
        Column(Modifier.weight(1f)) {
            Text(app.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            if (otherwise) Text(stringResource(R.string.already_blocked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Checkbox(checked = chosen, onCheckedChange = null, enabled = enabled)
    }
}

/** What is shown instead of a blocked app. */
@Composable
fun BlockedScreen(blocker: Blocker, app: String, onHome: () -> Unit, onOpenBlocker: () -> Unit, onOver: () -> Unit) {
    val state by blocker.state.collectAsStateWithLifecycle()
    val now = rememberNow()
    val isGame = remember(app) { blocker.installed.isGame(app) }
    val blocks = state.blocking(app, isGame, blocker.catalog, now).mapNotNull { it.block }
    LaunchedEffect(blocks.isEmpty()) { if (blocks.isEmpty()) onOver() }
    // Several blocks can cover it: free again when the last of them ends.
    val endsAt = if (blocks.any { it.endsAt == null }) null else blocks.mapNotNull { it.endsAt }.maxOrNull()

    val name = remember(app) { blocker.installed.name(app) }
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            AppIcon(blocker, app, 72.dp)
            Text(
                stringResource(R.string.blocked_title, name),
                Modifier.padding(top = 24.dp),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                if (blocks.isEmpty()) "" else untilLabel(LocalContext.current, endsAt),
                Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            GradientButton(stringResource(R.string.go_home), enabled = true, onClick = onHome, Modifier.widthIn(max = 360.dp))
            TextButton(onClick = onOpenBlocker, Modifier.padding(top = 8.dp)) {
                Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(16.dp))
                Text(stringResource(R.string.open_openblocker), Modifier.padding(start = 6.dp))
            }
        }
    }
}
