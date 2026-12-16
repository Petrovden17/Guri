package com.guri.vpnmanager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import android.util.Log
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.DNSModeDisabled
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.RoutePrefix
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface as JavaNetworkInterface
import java.util.concurrent.Executors

class GuriVpnService : VpnService(), PlatformInterface, CommandServerHandler {
    companion object {
        const val ACTION_CONNECT = "com.guri.vpnmanager.VPN_CONNECT"
        const val ACTION_DISCONNECT = "com.guri.vpnmanager.VPN_DISCONNECT"
        const val ACTION_STATUS = "com.guri.vpnmanager.VPN_STATUS"
        const val EXTRA_CONFIG = "singbox_config"
        const val EXTRA_STATUS = "vpn_status"
        const val EXTRA_ERROR = "vpn_error"
        private const val CHANNEL_ID = "guri_vpn"
        private const val NOTIFICATION_ID = 7109
        private const val TAG = "GuriVpn"
        @Volatile private var libboxInitialized = false
    }

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var commandServer: CommandServer? = null
    @Volatile private var tunDescriptor: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                executor.execute { stopTunnel() }
            }
            ACTION_CONNECT -> {
                val config = intent.getStringExtra(EXTRA_CONFIG).orEmpty()
                startForeground(NOTIFICATION_ID, buildNotification("Подключаем встроенный VPN…"))
                executor.execute { startTunnel(config) }
            }
        }
        return START_NOT_STICKY
    }

    private fun startTunnel(config: String) {
        if (config.isBlank()) {
            report("error", "Пустая конфигурация VLESS")
            stopSelf()
            return
        }
        try {
            initializeLibbox()
            val server = CommandServer(this, this)
            server.start()
            commandServer = server
            server.startOrReloadService(config, OverrideOptions())
            updateNotification("GURI подключён через встроенный VPN")
            report("connected", "")
        } catch (t: Throwable) {
            Log.e(TAG, "sing-box start failed", t)
            stopTunnel()
            report("error", t.message ?: t.javaClass.simpleName)
        }
    }

    @Synchronized
    private fun initializeLibbox() {
        if (libboxInitialized) return
        val base = filesDir.apply { mkdirs() }
        val temp = cacheDir.apply { mkdirs() }
        val options = SetupOptions().apply {
            basePath = base.absolutePath
            workingPath = base.absolutePath
            tempPath = temp.absolutePath
            logMaxLines = 2000
            debug = true
            crashReportSource = "Guri"
            appVersion = "7"
            appMarketingVersion = "6.0.0"
        }
        Libbox.setup(options)
        libboxInitialized = true
    }

    override fun openTun(options: TunOptions): Int {
        if (VpnService.prepare(this) != null) error("Android VPN permission has not been granted")
        val builder = Builder().setSession("GURI · sing-box").setMtu(options.mtu)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val v4 = options.inet4Address
        while (v4.hasNext()) {
            val item = v4.next()
            builder.addAddress(item.address(), item.prefix())
        }
        val v6 = options.inet6Address
        while (v6.hasNext()) {
            val item = v6.next()
            builder.addAddress(item.address(), item.prefix())
        }

        if (options.autoRoute) {
            // Android must be given sing-box's internal DNS endpoint. Without this,
            // app-level lookups (e.g. t.me) use the underlying network and fail.
            if (options.dnsMode != DNSModeDisabled) {
                val dns = options.dnsServerAddress
                val dnsAddresses = mutableListOf<String>()
                while (dns.hasNext()) {
                    val address = dns.next()
                    if (address.isNotBlank()) dnsAddresses.add(address)
                }
                if (dnsAddresses.isEmpty()) {
                    // TUN address is 172.19.0.1/30; sing-box's paired DNS endpoint.
                    dnsAddresses.add("172.19.0.2")
                    Log.w(TAG, "libbox returned no DNS address; using TUN DNS fallback 172.19.0.2")
                }
                dnsAddresses.forEach { address ->
                    Log.i(TAG, "Registering VPN DNS server: $address")
                    builder.addDnsServer(address)
                }
            } else {
                Log.e(TAG, "sing-box reports DNS mode disabled; Telegram domain lookups will not work")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val r4 = options.inet4RouteAddress
                if (r4.hasNext()) while (r4.hasNext()) builder.addRoute(r4.next().toIpPrefix())
                else builder.addRoute("0.0.0.0", 0)

                val r6 = options.inet6RouteAddress
                if (r6.hasNext()) while (r6.hasNext()) builder.addRoute(r6.next().toIpPrefix())
                else if (options.inet6Address.hasNext()) builder.addRoute("::", 0)

                val x4 = options.inet4RouteExcludeAddress
                while (x4.hasNext()) builder.excludeRoute(x4.next().toIpPrefix())
                val x6 = options.inet6RouteExcludeAddress
                while (x6.hasNext()) builder.excludeRoute(x6.next().toIpPrefix())
            } else {
                val r4 = options.inet4RouteRange
                while (r4.hasNext()) {
                    val item = r4.next()
                    builder.addRoute(item.address(), item.prefix())
                }
                val r6 = options.inet6RouteRange
                while (r6.hasNext()) {
                    val item = r6.next()
                    builder.addRoute(item.address(), item.prefix())
                }
            }
            // Туннелируем только GURI. Остальные приложения и их VPN не затрагиваются.
            builder.addAllowedApplication(packageName)
        }

        Log.i(TAG, "Establishing VPN TUN: autoRoute=${options.autoRoute}, dnsMode=${options.dnsMode}")
        val pfd = builder.establish() ?: error("Android не разрешил создать VPN-туннель")
        tunDescriptor?.close()
        tunDescriptor = pfd
        return pfd.fd
    }

    private fun RoutePrefix.toIpPrefix(): IpPrefix =
        IpPrefix(InetAddress.getByName(address()), prefix())

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        if (!protect(fd)) error("Не удалось исключить соединение sing-box из VPN-туннеля")
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int
    ): ConnectionOwner = ConnectionOwner().apply {
        userId = -1
        userName = ""
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {}
    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {}

    override fun getInterfaces(): NetworkInterfaceIterator {
        val items = runCatching {
            JavaNetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map { ni ->
                LibboxNetworkInterface().apply {
                    name = ni.name
                    index = ni.index
                    mtu = runCatching { ni.mtu }.getOrDefault(0)
                    addresses = StringValues(ni.interfaceAddresses.map { it.toPrefix() }.iterator())
                    dnsServer = StringValues(emptyList<String>().iterator())
                    gateway = StringValues(emptyList<String>().iterator())
                    flags = if (runCatching { ni.isUp }.getOrDefault(false)) OsConstants.IFF_UP or OsConstants.IFF_RUNNING else 0
                    type = Libbox.InterfaceTypeOther
                    metered = false
                }
            }
        }.getOrElse { emptyList() }
        return object : NetworkInterfaceIterator {
            private val iterator = items.iterator()
            override fun hasNext(): Boolean = iterator.hasNext()
            override fun next(): LibboxNetworkInterface =
                if (iterator.hasNext()) iterator.next() else LibboxNetworkInterface()
        }
    }

    override fun localDNSTransport(): LocalDNSTransport? = null
    override fun underNetworkExtension(): Boolean = false
    override fun underAppStore(): Boolean = false
    override fun includeAllNetworks(): Boolean = false
    override fun readWIFIState(): WIFIState? = null
    override fun clearDNSCache() {}
    override fun sendNotification(notification: io.nekohasekai.libbox.Notification) {}
    override fun cancelNotification(identifier: String, typeID: Int) {}
    override fun startNeighborMonitor(listener: NeighborUpdateListener) {}
    override fun closeNeighborMonitor(listener: NeighborUpdateListener) {}
    override fun registerMyInterface(name: String) {}

    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell() {}
    override fun lookupUser(username: String): PlatformUser = PlatformUser()
    override fun lookupSFTPServer(): String = ""
    override fun readSystemSSHHostKey(): String = ""
    override fun tailscaleHostname(): String = ""
    override fun openShellSession(
        user: PlatformUser,
        command: String,
        env: StringIterator,
        termType: String,
        width: Int,
        height: Int
    ): ShellSession = throw UnsupportedOperationException("Shell is not supported by GURI")

    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions): BridgeSession =
        throw UnsupportedOperationException("Platform bridge is not supported by GURI")

    override fun serviceStop() {
        executor.execute { stopTunnel() }
    }

    override fun serviceReload() {
        val server = commandServer ?: return
        val config = getSharedPreferences("guri_finder", MODE_PRIVATE).getString("singbox_config", null) ?: return
        runCatching { server.startOrReloadService(config, OverrideOptions()) }
            .onFailure { Log.e(TAG, "service reload failed", it) }
    }

    override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus()
    override fun setSystemProxyEnabled(enabled: Boolean) {}
    override fun triggerNativeCrash() {}
    override fun writeDebugMessage(message: String) { Log.d(TAG, message) }
    override fun connectSSHAgent(): Int = -1

    @Synchronized
    private fun stopTunnel() {
        val server = commandServer
        commandServer = null
        if (server != null) {
            runCatching { server.closeService() }
            runCatching { server.close() }
        }
        tunDescriptor?.close()
        tunDescriptor = null
        report("disconnected", "")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        executor.execute { stopTunnel() }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    private fun report(state: String, error: String) {
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName)
            .putExtra(EXTRA_STATUS, state).putExtra(EXTRA_ERROR, error))
    }

    private fun buildNotification(message: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, "GURI VPN", NotificationManager.IMPORTANCE_LOW
            ))
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("GURI · встроенный VPN")
            .setContentText(message)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(message))
    }

    private class StringValues(private val iterator: Iterator<String>) : StringIterator {
        override fun hasNext(): Boolean = iterator.hasNext()
        override fun next(): String = if (iterator.hasNext()) iterator.next() else ""
        override fun len(): Int = 0
    }

    private fun InterfaceAddress.toPrefix(): String =
        if (address is Inet6Address) "${address.hostAddress}/$networkPrefixLength"
        else "${address.hostAddress}/$networkPrefixLength"
}
