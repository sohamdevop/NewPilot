package com.czstudio.newpilot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import org.amnezia.awg.hevtunnel.TProxyService
import java.io.File

class PilotVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null

    companion object {
        const val ACTION_START = "com.czstudio.newpilot.START"
        const val ACTION_STOP = "com.czstudio.newpilot.STOP"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_USER = "user"
        const val EXTRA_PASS = "pass"
        var isRunning = false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTunnel()
            return START_NOT_STICKY
        }

        val serverHost = intent?.getStringExtra(EXTRA_HOST) ?: "127.0.0.1"
        val serverPort = intent?.getIntExtra(EXTRA_PORT, 1080) ?: 1080
        val username = intent?.getStringExtra(EXTRA_USER) ?: ""
        val password = intent?.getStringExtra(EXTRA_PASS) ?: ""

        startForegroundNotification(serverHost, serverPort)
        startTunnel(serverHost, serverPort, username, password)

        return START_STICKY
    }

    private fun startTunnel(host: String, port: Int, user: String, pass: String) {
        if (isRunning) return

        val builder = Builder()
            .setSession("NewPilot Local Tunnel")
            .setMtu(1500)
            .addAddress("10.0.0.2", 32)
            .addDnsServer("8.8.8.8")
            .addRoute("0.0.0.0", 0)
            .addDisallowedApplication(packageName)

        vpnInterface = builder.establish() ?: return
        val tunFd = vpnInterface!!.fd

        val authBlock = if (user.isNotEmpty() && pass.isNotEmpty()) {
            """
              username: '$user'
              password: '$pass'
            """.trimIndent()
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

        val configFile = File(cacheDir, "tunnel.yml")
        configFile.writeText(yamlConfig)

        isRunning = true
        Thread {
            TProxyService.TProxyStartService(configFile.absolutePath, tunFd)
        }.start()
    }

    private fun stopTunnel() {
        if (isRunning) {
            TProxyService.TProxyStopService()
            isRunning = false
        }
        vpnInterface?.close()
        vpnInterface = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundNotification(host: String, port: Int) {
        val channelId = "newpilot_vpn_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "NewPilot VPN Status",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("NewPilot Active")
            .setContentText("Routing via $host:$port")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .build()

        startForeground(1, notification)
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }
}
