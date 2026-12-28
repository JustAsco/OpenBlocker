package org.openblocker.android.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.openblocker.android.Blocker
import org.openblocker.android.R
import org.openblocker.android.apps.AppAccess
import org.openblocker.android.core.Lock

/** The current time, updated every second while the app is on screen. */
@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1000 - now % 1000)
            }
        }
    }
    return now
}

@Composable
fun AppScreen(blocker: Blocker) {
    val state by blocker.state.collectAsStateWithLifecycle()
    val filtering by blocker.filtering.collectAsStateWithLifecycle()
    val now = rememberNow()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val enable = rememberFilterPermission(snackbar)

    val block = state.activeBlock(now)
    val blocking = block != null
    LifecycleStartEffect(blocking) {
        if (blocking) blocker.resumeFiltering()
        onStopOrDispose {}
    }

    var unlocking by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(blocking) { if (!blocking) unlocking = false } // e.g. when the time is up first
    var pickingApps by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LifecycleStartEffect(Unit) { // apps may have come and gone meanwhile
        val loading = scope.launch { blocker.loadApps() }
        onStopOrDispose { loading.cancel() }
    }
    if (unlocking && block?.lock == Lock.TEXT) {
        UnlockScreen(blocker, state, block, onClose = { unlocking = false })
        return
    }
    if (pickingApps) {
        AppPicker(blocker, state, now, onClose = { pickingApps = false })
        return
    }
    val context = LocalContext.current
    val access = remember(now / 1000) { AppAccess.check(context) } // granted in Android's settings

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                val colors = NavigationBarItemDefaults.colors(selectedTextColor = MaterialTheme.colorScheme.primary)
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(painterResource(R.drawable.ic_shield), null) },
                    label = { Text(stringResource(R.string.tab_block)) },
                    colors = colors,
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(painterResource(R.drawable.ic_list), null) },
                    label = { Text(stringResource(R.string.tab_list)) },
                    colors = colors,
                )
            }
        },
    ) { insets ->
        val direction = LocalLayoutDirection.current
        val padding = PaddingValues(
            start = insets.calculateStartPadding(direction) + 16.dp,
            end = insets.calculateEndPadding(direction) + 16.dp,
            top = 16.dp,
            bottom = insets.calculateBottomPadding() + 24.dp,
        )
        // Outside of what scrolls, so nothing shows through behind the clock.
        Box(Modifier.padding(top = insets.calculateTopPadding())) {
            when (tab) {
                0 -> HomeScreen(blocker, state, filtering, access, now, padding, enable, onChoose = { tab = 1 }, onUnlock = { unlocking = true })
                else -> BlockListScreen(blocker, state, access, now, padding, onPickApps = { pickingApps = true })
            }
        }
    }
}

/**
 * Returns a function that runs an action once OpenBlocker may filter DNS, asking for the VPN
 * permission (with an explanation first) and for notifications if needed.
 */
@Composable
private fun rememberFilterPermission(snackbar: SnackbarHostState): (action: () -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var waiting by remember { mutableStateOf<(() -> Unit)?>(null) }
    var explaining by remember { mutableStateOf(false) }
    val denied = stringResource(R.string.vpn_denied)

    fun proceed() {
        waiting?.invoke()
        waiting = null
    }

    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { proceed() }

    fun granted() {
        // Blocking works without it too; the answer only decides whether the notification is visible.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else proceed()
    }

    val vpn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            granted()
        } else {
            waiting = null
            scope.launch { snackbar.showSnackbar(denied) }
        }
    }

    if (explaining) {
        AlertDialog(
            onDismissRequest = { explaining = false },
            icon = { Icon(painterResource(R.drawable.ic_shield), null) },
            title = { Text(stringResource(R.string.vpn_title)) },
            text = { Text(stringResource(R.string.vpn_text)) },
            confirmButton = {
                TextButton(onClick = {
                    explaining = false
                    val intent = VpnService.prepare(context)
                    try {
                        if (intent == null) granted() else vpn.launch(intent)
                    } catch (_: ActivityNotFoundException) { // some devices come without VPN support
                        scope.launch { snackbar.showSnackbar(denied) }
                    }
                }) { Text(stringResource(R.string.continue_button)) }
            },
            dismissButton = { TextButton(onClick = { explaining = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    return { action ->
        waiting = action
        if (VpnService.prepare(context) == null) granted() else explaining = true
    }
}
