package com.czstudio.newpilot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.wireguard.android.backend.GoBackend
import org.amnezia.awg.hevtunnel.TProxyService
import java.io.File

class PilotVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var wgHandle: Int = -1
    private var ovpnProcess: Process? = null
    private var activeProtocol: String = MODE_SOCKS5
    private val rotationHandler = Handler(Looper.getMainLooper())
    private var rotationRunnable: Runnable? = null

    companion object {
        const val ACTION_START = "com.czstudio.newpilot.START"
        const val ACTION_STOP = "com.czstudio.newpilot.STOP"
        const val ACTION_ROTATE_NOW = "com.czstudio.newpilot.ROTATE_NOW"

        const val MODE_SOCKS5 = "SOCKS5"
        const val MODE_WIREGUARD = "WIREGUARD"
        const val MODE_OPENVPN = "OPENVPN"

        const val EXTRA_PROTOCOL = "protocol"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_USER = "user"
        const val EXTRA_PASS = "pass"
        const val EXTRA_RAW_CONFIG = "raw_config"
        const val EXTRA_EXCLUDED_APPS = "excluded_apps"
        const val EXTRA_AUTO_ROTATE_MIN = "auto_rotate_min"

        var isRunning = false
        var statusMessage = "Disconnected"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAllTunnels()
                return START_NOT_STICKY
            }
            ACTION_ROTATE_NOW -> {
                performIpRotationAndReconnect(intent)
                return START_STICKY
            }
        }

        val protocol = intent?.getStringExtra(EXTRA_PROTOCOL) ?: MODE_SOCKS5
        val host = intent?.getStringExtra(EXTRA_HOST) ?: "127.0.0.1"
        val port = intent?.getIntExtra(EXTRA_PORT, 1080) ?: 1080
        val user = intent?.getStringExtra(EXTRA_USER) ?: ""
        val pass = intent?.getStringExtra(EXTRA_PASS) ?: ""
        val rawConfig = intent?.getStringExtra(EXTRA_RAW_CONFIG) ?: ""
        val excludedApps = intent?.getStringExtra(EXTRA_EXCLUDED_APPS) ?: ""
        val autoRotateMin = intent?.getIntExtra(EXTRA_AUTO_ROTATE_MIN, 0) ?: 0

        startForegroundNotification("Connecting ($protocol)...")
        launchTunnel(protocol, host, port, user, pass, rawConfig, excludedApps)
        scheduleAutoRotation(autoRotateMin, intent)

        return START_STICKY
    }

    private fun launchTunnel(
        protocol: String,
        host: String,
        port: Int,
        user: String,
        pass: String,
        rawConfig: String,
        excludedApps: String
    ) {
        if (isRunning) stopEnginesOnly()
        activeProtocol = protocol

        when (protocol) {
            MODE_WIREGUARD -> startWireGuardTunnel(rawConfig, excludedApps)
            MODE_OPENVPN -> startOpenVpnTunnel(rawConfig, excludedApps)
            else -> startSocks5Tunnel(host, port, user, pass, excludedApps)
        }
    }

    private fun buildBaseVpnBuilder(addressCidr: String, dns: String, mtu: Int, excludedApps: String): Builder {
        val parts = addressCidr.split("/")
        val ip = parts[0].trim()
        val prefix = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 32

        val builder = Builder()
            .setSession("NewPilot ($activeProtocol)")
            .setMtu(mtu)
            .addAddress(ip, prefix)
            .addDnsServer(dns)
            .addRoute("0.0.0.0", 0)
            .addDisallowedApplication(packageName)

        for (pkg in excludedApps.split(",")) {
            val cleanPkg = pkg.trim()
            if (cleanPkg.isNotEmpty()) {
                try {
                    builder.addDisallowedApplication(cleanPkg)
                } catch (_: Exception) {
                }
            }
        }
        return builder
    }

    private fun startSocks5Tunnel(host: String, port: Int, user: String, pass: String, excludedApps: String) {
        val builder = buildBaseVpnBuilder("10.0.0.2/32", "8.8.8.8", 1500, excludedApps)
        vpnInterface = builder.establish() ?: return
        val tunFd = vpnInterface!!.fd

        val authBlock = if (user.isNotEmpty() && pass.isNotEmpty()) {
            "  username: '$user'\n  password: '$pass'"
        } else ""

        val yamlConfig = """
            tunnel:
              name: tun0
              mtu: 1500
              multi-queue: false
              ipv4: 10.0.0.2
            socks5:
              port: $port
              address: '$host'
              udp: 'udp'
            $authBlock
            misc:
              task-stack-size: 81920
              connect-timeout: 5000
              read-write-timeout: 60000
              log-level: warn
        """.trimIndent()

        val configFile = File(cacheDir, "socks5_tunnel.yml")
        configFile.writeText(yamlConfig)

        isRunning = true
        statusMessage = "Connected (SOCKS5 -> $host:$port)"
        startForegroundNotification(statusMessage)

        Thread {
            TProxyService.TProxyStartService(configFile.absolutePath, tunFd)
        }.start()
    }

    private fun startWireGuardTunnel(rawConf: String, excludedApps: String) {
        val parsed = WireGuardParser.parseConfToUapi(rawConf)
        val builder = buildBaseVpnBuilder(parsed.address, parsed.dns, parsed.mtu, excludedApps)
        vpnInterface = builder.establish() ?: return
        val tunFd = vpnInterface!!.fd

        wgHandle = GoBackend.wgTurnOn("tun0", tunFd, parsed.uapiSettings)
        if (wgHandle >= 0) {
            val sock4 = GoBackend.wgGetSocketV4(wgHandle)
            val sock6 = GoBackend.wgGetSocketV6(wgHandle)
            if (sock4 >= 0) protect(sock4)
            if (sock6 >= 0) protect(sock6)
            isRunning = true
            statusMessage = "Connected (WireGuard / AmneziaWG)"
            startForegroundNotification(statusMessage)
        } else {
            statusMessage = "WireGuard start failed (check .conf)"
            stopAllTunnels()
        }
    }

    private fun startOpenVpnTunnel(rawOvpn: String, excludedApps: String) {
        val builder = buildBaseVpnBuilder("10.8.0.2/24", "8.8.8.8", 1500, excludedApps)
        vpnInterface = builder.establish() ?: return
        val tunFd = vpnInterface!!.fd

        val ovpnFile = File(cacheDir, "client.ovpn")
        ovpnFile.writeText(rawOvpn)

        val pieBin = File(filesDir, "pie_openvpn")
        if (!pieBin.exists()) {
            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
            val assetName = "pie_openvpn.$abi"
            try {
                assets.open(assetName).use { input ->
                    pieBin.outputStream().use { output -> input.copyTo(output) }
                }
                pieBin.setExecutable(true, true)
            } catch (e: Exception) {
                statusMessage = "Missing $assetName in assets"
                stopAllTunnels()
                return
            }
        }

        isRunning = true
        statusMessage = "Connected (OpenVPN Engine)"
        startForegroundNotification(statusMessage)

        Thread {
            try {
                ovpnProcess = ProcessBuilder(
                    pieBin.absolutePath,
                    "--config", ovpnFile.absolutePath,
                    "--dev", "tun0",
                    "--dev-type", "tun"
                ).redirectErrorStream(true).start()
                ovpnProcess?.waitFor()
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun performIpRotationAndReconnect(lastIntent: Intent?) {
        startForegroundNotification("Rotating IP via Shizuku...")
        stopEnginesOnly()

        ShizukuHelper.rotateIpViaAirplaneMode(2500L) {
            if (lastIntent != null) {
                val protocol = lastIntent.getStringExtra(EXTRA_PROTOCOL) ?: MODE_SOCKS5
                val host = lastIntent.getStringExtra(EXTRA_HOST) ?: "127.0.0.1"
                val port = lastIntent.getIntExtra(EXTRA_PORT, 1080)
                val user = lastIntent.getStringExtra(EXTRA_USER) ?: ""
                val pass = lastIntent.getStringExtra(EXTRA_PASS) ?: ""
                val rawConfig = lastIntent.getStringExtra(EXTRA_RAW_CONFIG) ?: ""
                val excludedApps = lastIntent.getStringExtra(EXTRA_EXCLUDED_APPS) ?: ""
                launchTunnel(protocol, host, port, user, pass, rawConfig, excludedApps)
            }
        }
    }

    private fun scheduleAutoRotation(minutes: Int, baseIntent: Intent?) {
        rotationRunnable?.let { rotationHandler.removeCallbacks(it) }
        if (minutes <= 0 || baseIntent == null) return

        val intervalMs = minutes * 60_000L
        rotationRunnable = object : Runnable {
            override fun run() {
                if (isRunning) {
                    performIpRotationAndReconnect(baseIntent)
                    rotationHandler.postDelayed(this, intervalMs)
                }
            }
        }
        rotationHandler.postDelayed(rotationRunnable!!, intervalMs)
    }

    private fun stopEnginesOnly() {
        if (isRunning) {
            when (activeProtocol) {
                MODE_SOCKS5 -> {
                    try { TProxyService.TProxyStopService() } catch (_: Exception) {}
                }
                MODE_WIREGUARD -> {
                    if (wgHandle >= 0) {
                        try { GoBackend.wgTurnOff(wgHandle) } catch (_: Exception) {}
                        wgHandle = -1
                    }
                }
                MODE_OPENVPN -> {
                    ovpnProcess?.destroy()
                    ovpnProcess = null
                }
            }
            isRunning = false
        }
        vpnInterface?.close()
        vpnInterface = null
    }

    private fun stopAllTunnels() {
        rotationRunnable?.let { rotationHandler.removeCallbacks(it) }
        stopEnginesOnly()
        statusMessage = "Disconnected"
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundNotification(text: String) {
        val channelId = "newpilot_vpn_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "NewPilot Tunnel & Automation",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("NewPilot Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .build()

        startForeground(1, notification)
    }

    override fun onDestroy() {
        stopAllTunnels()
        super.onDestroy()
    }
}
