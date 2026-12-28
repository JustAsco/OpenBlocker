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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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

private enum class Screen { HOME, SETUP, CONTENTS, APPS, UNLOCK }

@Composable
fun AppScreen(blocker: Blocker) {
    val state by blocker.state.collectAsStateWithLifecycle()
    val filtering by blocker.filtering.collectAsStateWithLifecycle()
    val now = rememberNow()
    val snackbar = remember { SnackbarHostState() }
    val withPermission = rememberFilterPermission(snackbar)

    val blocking = state.isBlocking(now)
    LifecycleStartEffect(blocking) {
        if (blocking) blocker.resumeFiltering()
        onStopOrDispose {}
    }
    val scope = rememberCoroutineScope()
    LifecycleStartEffect(Unit) { // apps may have come and gone meanwhile
        val loading = scope.launch { blocker.loadApps() }
        onStopOrDispose { loading.cancel() }
    }
    val context = LocalContext.current
    val access = remember(now / 1000) { AppAccess.check(context) } // granted in Android's settings

    // Where the user is: a screen, and for all but the first one the list it's about.
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var listId by rememberSaveable { mutableIntStateOf(0) }
    val homeScroll = rememberScrollState()

    fun open(to: Screen, id: Int = listId) {
        listId = id
        screen = to
    }

    fun home() {
        blocker.update { it.tidy(System.currentTimeMillis()) }
        screen = Screen.HOME
    }

    fun start(id: Int) = withPermission {
        // From now, not from when the button was pressed: the permission dialogs can take a while.
        val start = System.currentTimeMillis()
        if (blocker.update { state -> state.edit(id) { it.start(start) } }) {
            blocker.startFiltering()
            home()
        }
    }

    val list = state.list(listId)
    val block = list?.activeBlock(now)
    val direction = LocalLayoutDirection.current

    @Composable
    fun Frame(content: @Composable (PaddingValues) -> Unit) = Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        // Outside of what scrolls, so nothing shows through behind the clock.
        Box(Modifier.padding(top = insets.calculateTopPadding()).consumeWindowInsets(insets)) {
            content(
                PaddingValues(
                    start = insets.calculateStartPadding(direction) + 16.dp,
                    end = insets.calculateEndPadding(direction) + 16.dp,
                    top = 16.dp,
                    bottom = insets.calculateBottomPadding() + 16.dp,
                ),
            )
        }
    }

    when {
        screen == Screen.UNLOCK && list != null && block?.lock == Lock.TEXT -> UnlockScreen(blocker, list, block, onClose = ::home)
        screen == Screen.APPS && list != null -> AppPicker(blocker, list, now, onClose = { open(Screen.CONTENTS) })
        screen == Screen.CONTENTS && list != null -> Frame { padding ->
            ContentsScreen(
                blocker, list, access, now, padding,
                onPickApps = { open(Screen.APPS) },
                onClose = { if (block != null || list.isEmpty) home() else open(Screen.SETUP) },
            )
        }
        screen == Screen.SETUP && list != null && block == null -> Frame { padding ->
            SetupScreen(
                blocker, list, access, now, padding,
                possible = remember(now / 2000) { blocker.privateDnsProvider() } == null,
                onChoose = { open(Screen.CONTENTS) },
                onStart = { start(list.id) },
                onDelete = {
                    blocker.update { it.remove(list.id, System.currentTimeMillis()) }
                    home()
                },
                onClose = ::home,
            )
        }
        else -> Frame { padding ->
            HomeScreen(
                blocker, state, filtering, access, now, padding, homeScroll,
                onTurnBackOn = { withPermission(blocker::startFiltering) },
                onNew = {
                    if (blocker.update { it.tidy(System.currentTimeMillis()).add() }) open(Screen.CONTENTS, blocker.state.value.lists.last().id)
                },
                onSetUp = { open(Screen.SETUP, it) },
                onContents = { open(Screen.CONTENTS, it) },
                onStart = ::start,
                onUnlock = { open(Screen.UNLOCK, it) },
            )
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
