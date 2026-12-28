package org.openblocker.android

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.util.AtomicFile
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.openblocker.android.apps.InstalledApp
import org.openblocker.android.apps.InstalledApps
import org.openblocker.android.core.AppState
import org.openblocker.android.core.BlockList
import org.openblocker.android.core.Catalog
import org.openblocker.android.core.UnlockTexts
import org.openblocker.android.vpn.BlockerVpnService
import java.io.File
import java.io.FileNotFoundException

class OpenBlockerApp : Application() {
    val blocker by lazy { Blocker(this) }
}

val Context.blocker: Blocker get() = (applicationContext as OpenBlockerApp).blocker

/** What to block and when, shared by the screens and the [BlockerVpnService], which does the blocking. */
class Blocker(private val context: Context) {
    val catalog: Catalog = Catalog.parse(asset("catalog.json"))
    val installed = InstalledApps(context)
    val unlockTexts: UnlockTexts by lazy { UnlockTexts.parse(asset("texts.json")) }

    private val file = AtomicFile(File(context.filesDir, "state.json"))
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppState> = _state.asStateFlow()

    /** Is the filter really running? Android stops it when another VPN starts. Set by the service. */
    val filtering = MutableStateFlow(false)

    private val _apps = MutableStateFlow<List<InstalledApp>>(emptyList())

    /** The installed apps, once [loadApps] is done. */
    val apps: StateFlow<List<InstalledApp>> = _apps.asStateFlow()

    /** Looks which apps are installed. Takes a moment. */
    suspend fun loadApps() = withContext(Dispatchers.IO) { _apps.value = installed.all() }

    /** Those of [all] that are on one of the [lists]. */
    fun blockedApps(lists: List<BlockList>, all: List<InstalledApp>): List<InstalledApp> =
        all.filter { app -> lists.any { it.blocksApp(app.packageName, app.isGame, catalog) } }

    private fun asset(name: String): String = context.assets.open(name).bufferedReader().use { it.readText() }

    private fun load(): AppState = try {
        AppState.fromJson(file.readFully().decodeToString()).tidy(System.currentTimeMillis())
    } catch (_: FileNotFoundException) {
        AppState()
    } catch (e: JSONException) {
        Log.e("OpenBlocker", "unreadable state, starting over", e)
        AppState()
    }

    /** Applies [change] and saves the result; false if a locked block forbids it. */
    @Synchronized
    fun update(change: (AppState) -> AppState?): Boolean {
        val new = change(_state.value) ?: return false
        if (new == _state.value) return true
        val out = file.startWrite()
        try {
            out.write(new.toJson().encodeToByteArray())
            file.finishWrite(out)
        } catch (e: java.io.IOException) {
            file.failWrite(out)
            throw e
        }
        _state.value = new
        return true
    }

    /** Changes one list; false if a locked block forbids it. */
    fun edit(id: Int, change: (BlockList) -> BlockList?): Boolean = update { it.edit(id, change) }

    /** Someone who picks an app wants to block apps after all. */
    fun addApp(id: Int, app: String): Boolean = update { state -> state.edit(id) { it.addApp(app) }?.copy(websitesOnly = false) }

    /**
     * Starts the filter if a block is running. Needs the VPN permission: [VpnService.prepare] must
     * have returned null. (Not checked here on every call, because asking makes Android stop
     * another VPN that is running.)
     */
    fun startFiltering() {
        if (!state.value.isBlocking(System.currentTimeMillis())) return
        ContextCompat.startForegroundService(context, BlockerVpnService.intent(context))
    }

    /**
     * Continues a block whose filter isn't running, e.g. after the app was force-stopped. If the VPN
     * permission is gone or another VPN is running, nothing happens and the app shows the block as
     * paused. Only while the app is on screen.
     */
    fun resumeFiltering() {
        if (filtering.value) return
        try {
            context.startService(BlockerVpnService.intent(context))
        } catch (e: IllegalStateException) { // no longer on screen
            Log.w("OpenBlocker", "couldn't resume", e)
        }
    }

    /**
     * The provider set under "Private DNS" in Android's settings, if there is one ("Automatic" is
     * fine and returns null). Android then only accepts answers from that provider, also through a
     * VPN, but can't reach it there: while the filter runs, no website at all can be looked up.
     */
    fun privateDnsProvider(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return connectivity.getLinkProperties(connectivity.activeNetwork)?.privateDnsServerName
    }
}
