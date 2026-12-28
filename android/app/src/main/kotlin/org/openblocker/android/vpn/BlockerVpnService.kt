package org.openblocker.android.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.system.OsConstants
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.openblocker.android.Notifications
import org.openblocker.android.apps.AppWatcher
import org.openblocker.android.blocker
import org.openblocker.android.core.coversHost
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Runs the blocks. Apps are up to the [AppWatcher]; this class blocks websites by answering DNS
 * lookups, i.e. where every program on the phone asks for a website's address. Android offers this
 * only through its VPN interface, but nothing is tunnelled anywhere: only packets to one made-up
 * DNS server address reach this service, all other traffic takes its normal way and never passes
 * through here.
 *
 * It runs while any block is running and follows [org.openblocker.android.Blocker.state]; there are
 * no commands to give it.
 */
class BlockerVpnService : VpnService() {
    private val blocker by lazy { applicationContext.blocker }
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var following: Job? = null
    private val watcher by lazy { AppWatcher(this, blocker) }

    private var tunnel: Tunnel? = null
    private var tunnelDomains: Set<String> = emptySet()
    private var generation = 0

    /** What to block, and until when that is right: then the next of the running blocks ends. */
    private class Rules(val domains: Set<String>, val until: Long)

    // Read from the filter's threads.
    @Volatile private var rules = Rules(emptySet(), 0)

    private val refreshLater = Runnable { refresh() }
    private val reopenLater = Runnable { if (tunnel != null && rules.domains != tunnelDomains) open() }

    /**
     * The network the phone is really on, asked anew for every lookup so it's right after switching
     * between Wi-Fi and mobile data. (A default network callback wouldn't do: Android reports an
     * app's own VPN there, even if the app is excluded from it like this one.)
     */
    private fun phoneNetwork(): Upstream? {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork ?: return null
        val servers = connectivity.getLinkProperties(network)?.dnsServers ?: return null
        return PhoneNetwork(network, servers.map { InetSocketAddress(it, Tunnel.DNS_PORT) })
    }

    private class PhoneNetwork(private val network: Network, override val servers: List<InetSocketAddress>) : Upstream {
        override fun bind(socket: DatagramSocket) = network.bindSocket(socket)
        override fun bind(socket: Socket) = network.bindSocket(socket)
    }

    /** Notices when "Private DNS" is changed, which the notification has to explain. */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            main.post { if (tunnel != null) showNotification() }
        }
    }

    /** Timers stand still while the phone sleeps, and the clock can be changed: look again then. */
    private val clockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    override fun onCreate() {
        super.onCreate()
        val phoneNetworks = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build() // never VPNs
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(phoneNetworks, networkCallback)
        val clock = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_TIME_CHANGED) }
        ContextCompat.registerReceiver(this, clockReceiver, clock, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            showNotification()
        } catch (e: SecurityException) {
            // Another VPN took the permission in the meantime.
            Log.w(TAG, "not allowed to run", e)
            stop()
            return START_NOT_STICKY
        }
        if (following == null) {
            following = scope.launch {
                launch { blocker.loadApps() }
                launch { blocker.apps.collect { if (tunnel != null) showNotification() } } // it counts them
                blocker.state.collect { refresh() }
            }
        } else {
            refresh()
        }
        return START_STICKY
    }

    /** Brings the filter in line with what should be blocked now. */
    private fun refresh() {
        main.removeCallbacks(refreshLater)
        val now = System.currentTimeMillis()
        if (!blocker.state.value.isBlocking(now)) {
            stop()
            return
        }
        val current = rulesAt(now).also { rules = it }
        if (current.until != Long.MAX_VALUE) main.postDelayed(refreshLater, current.until - now)
        if (tunnel == null) {
            if (!open()) return
        } else if (current.domains != tunnelDomains) {
            // New lookups already follow the new list. Give the user a moment to finish editing,
            // then make programs forget the addresses they know.
            main.removeCallbacks(reopenLater)
            main.postDelayed(reopenLater, 1_500)
        }
        watcher.start(scope)
        showNotification()
    }

    private fun rulesAt(now: Long): Rules {
        val state = blocker.state.value
        return Rules(state.domains(blocker.catalog, now), state.nextEnd(now) ?: Long.MAX_VALUE)
    }

    /**
     * Opens the virtual network, or replaces it by a new one without a gap. Being moved to a new
     * network makes every program drop its connections and forget looked-up addresses, so websites
     * that are already open get blocked as well.
     */
    private fun open(): Boolean {
        val builder = Builder()
            .setSession(getString(applicationInfo.labelRes))
            .addAddress(ADDRESS, 32)
            .addDnsServer(DNS_SERVER)
            .addRoute(DNS_SERVER, 32)
            // Everything else goes around the VPN; without this, Android would cut IPv6 off.
            .allowFamily(OsConstants.AF_INET)
            .allowFamily(OsConstants.AF_INET6)
            .setConfigureIntent(Notifications.openApp(this))
        // Naming this app once or twice means the same, but Android only builds a new network (instead
        // of updating the old one, which keeps caches and connections) when this list changes.
        repeat(1 + generation++ % 2) { builder.addDisallowedApplication(packageName) }
        // Wi-Fi stays Wi-Fi: otherwise every network would count as metered.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val device = try {
            builder.establish()
        } catch (e: RuntimeException) { // IllegalStateException or SecurityException
            Log.e(TAG, "couldn't open the virtual network", e)
            null
        }
        if (device == null) { // no VPN permission (any more)
            interrupted()
            return false
        }
        val old = tunnel
        tunnelDomains = rules.domains
        tunnel = Tunnel(device, DnsRelay(::phoneNetwork), ::isBlocked) { gone -> main.post { if (tunnel === gone) interrupted() } }
        old?.close()
        blocker.filtering.value = true
        Notifications.clearInterrupted(this)
        return true
    }

    private fun isBlocked(name: String): Boolean {
        val now = System.currentTimeMillis()
        var current = rules
        if (now >= current.until) { // the timer is late because the phone slept
            current = rulesAt(now)
            main.post(refreshLater)
        }
        // Firefox asks for this name to find out whether the network filters DNS. If it "doesn't
        // exist", Firefox doesn't switch to its own DNS servers by itself.
        return name == FIREFOX_CANARY || current.domains.coversHost(name)
    }

    /** The user turned the VPN off in Android's settings, or another VPN was started. */
    override fun onRevoke() {
        main.post(::interrupted) // called on some other thread
    }

    private fun interrupted() {
        if (tunnel != null && blocker.state.value.isBlocking(System.currentTimeMillis())) Notifications.interrupted(this)
        stop()
    }

    private fun stop() {
        close()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun close() {
        following?.cancel()
        following = null
        watcher.stop()
        main.removeCallbacksAndMessages(null)
        tunnel?.close()
        tunnel = null
        blocker.filtering.value = false
    }

    override fun onDestroy() {
        close()
        scope.cancel()
        unregisterReceiver(clockReceiver)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback)
        super.onDestroy()
    }

    private fun showNotification() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
        ServiceCompat.startForeground(this, Notifications.BLOCKING_ID, Notifications.blocking(this, blocker), type)
    }

    companion object {
        private const val TAG = "OpenBlocker"

        // From 192.0.2.0/24, which is reserved for documentation: no real network uses it, and because
        // it isn't a public address, browsers don't mistake it for a server with encrypted DNS.
        private const val ADDRESS = "192.0.2.1"
        private const val DNS_SERVER = "192.0.2.53"
        private const val FIREFOX_CANARY = "use-application-dns.net"

        fun intent(context: Context) = Intent(context, BlockerVpnService::class.java)
    }
}
