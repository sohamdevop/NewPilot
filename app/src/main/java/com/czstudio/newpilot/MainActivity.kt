package com.czstudio.newpilot

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.amnezia.awg.hevtunnel.TProxyService
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvStats: TextView
    private lateinit var tvShizukuStatus: TextView
    private lateinit var rgProtocol: RadioGroup
    private lateinit var layoutSocks5: LinearLayout
    private lateinit var layoutConfig: LinearLayout
    private lateinit var etHost: EditText
    private lateinit var etPort: EditText
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var etRawConfig: EditText
    private lateinit var etExcludedApps: EditText
    private lateinit var etAutoRotateMin: EditText
    private lateinit var btnImportFile: Button
    private lateinit var btnShizukuAuth: Button
    private lateinit var btnRotateNow: Button
    private lateinit var btnToggle: Button

    private val uiHandler = Handler(Looper.getMainLooper())

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startVpnService()
        }
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: ""
                etRawConfig.setText(text)
                Toast.makeText(this, "Config loaded (${text.length} chars)", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Failed to read file: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        updateShizukuBadge()
        if (grantResult == 0) {
            Toast.makeText(this, "Shizuku authorized for IP rotation", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvStats = findViewById(R.id.tvStats)
        tvShizukuStatus = findViewById(R.id.tvShizukuStatus)
        rgProtocol = findViewById(R.id.rgProtocol)
        layoutSocks5 = findViewById(R.id.layoutSocks5)
        layoutConfig = findViewById(R.id.layoutConfig)
        etHost = findViewById(R.id.etHost)
        etPort = findViewById(R.id.etPort)
        etUser = findViewById(R.id.etUser)
        etPass = findViewById(R.id.etPass)
        etRawConfig = findViewById(R.id.etRawConfig)
        etExcludedApps = findViewById(R.id.etExcludedApps)
        etAutoRotateMin = findViewById(R.id.etAutoRotateMin)
        btnImportFile = findViewById(R.id.btnImportFile)
        btnShizukuAuth = findViewById(R.id.btnShizukuAuth)
        btnRotateNow = findViewById(R.id.btnRotateNow)
        btnToggle = findViewById(R.id.btnToggle)

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)

        loadSavedSettings()
        updateShizukuBadge()

        rgProtocol.setOnCheckedChangeListener { _, checkedId ->
            when (checkedId) {
                R.id.rbWireGuard, R.id.rbOpenVpn -> {
                    layoutSocks5.visibility = View.GONE
                    layoutConfig.visibility = View.VISIBLE
                    etRawConfig.hint = if (checkedId == R.id.rbWireGuard) {
                        "Paste WireGuard / AmneziaWG .conf content here..."
                    } else {
                        "Paste OpenVPN .ovpn profile content here..."
                    }
                }
                else -> {
                    layoutSocks5.visibility = View.VISIBLE
                    layoutConfig.visibility = View.GONE
                }
            }
        }

        btnImportFile.setOnClickListener {
            filePickerLauncher.launch("*/*")
        }

        btnShizukuAuth.setOnClickListener {
            if (!ShizukuHelper.isAvailable()) {
                Toast.makeText(this, "Start Shizuku app first!", Toast.LENGTH_SHORT).show()
            } else if (!ShizukuHelper.hasPermission()) {
                ShizukuHelper.requestPermission()
            } else {
                Toast.makeText(this, "Shizuku already authorized", Toast.LENGTH_SHORT).show()
            }
            updateShizukuBadge()
        }

        btnRotateNow.setOnClickListener {
            if (!ShizukuHelper.hasPermission()) {
                Toast.makeText(this, "Grant Shizuku permission first for IP rotation", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Toast.makeText(this, "Rotating IP via Airplane Mode...", Toast.LENGTH_SHORT).show()
            if (PilotVpnService.isRunning) {
                val intent = buildServiceIntent(PilotVpnService.ACTION_ROTATE_NOW)
                startService(intent)
            } else {
                ShizukuHelper.rotateIpViaAirplaneMode { msg ->
                    runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
                }
            }
        }

        btnToggle.setOnClickListener {
            if (PilotVpnService.isRunning) {
                val stopIntent = Intent(this, PilotVpnService::class.java).apply {
                    action = PilotVpnService.ACTION_STOP
                }
                startService(stopIntent)
                PilotVpnService.isRunning = false
                updateUiState()
            } else {
                val prepareIntent = VpnService.prepare(this)
                if (prepareIntent != null) {
                    vpnPermissionLauncher.launch(prepareIntent)
                } else {
                    startVpnService()
                }
            }
        }

        startStatsLoop()
    }

    private fun getSelectedProtocol(): String {
        return when (rgProtocol.checkedRadioButtonId) {
            R.id.rbWireGuard -> PilotVpnService.MODE_WIREGUARD
            R.id.rbOpenVpn -> PilotVpnService.MODE_OPENVPN
            else -> PilotVpnService.MODE_SOCKS5
        }
    }

    private fun buildServiceIntent(actionName: String): Intent {
        val protocol = getSelectedProtocol()
        val host = etHost.text.toString().trim().ifEmpty { "127.0.0.1" }
        val port = etPort.text.toString().trim().toIntOrNull() ?: 1080
        val user = etUser.text.toString().trim()
        val pass = etPass.text.toString().trim()
        val rawConfig = etRawConfig.text.toString()
        val excludedApps = etExcludedApps.text.toString().trim()
        val autoRotateMin = etAutoRotateMin.text.toString().trim().toIntOrNull() ?: 0

        saveSettings(protocol, host, port, user, pass, rawConfig, excludedApps, autoRotateMin)

        return Intent(this, PilotVpnService::class.java).apply {
            action = actionName
            putExtra(PilotVpnService.EXTRA_PROTOCOL, protocol)
            putExtra(PilotVpnService.EXTRA_HOST, host)
            putExtra(PilotVpnService.EXTRA_PORT, port)
            putExtra(PilotVpnService.EXTRA_USER, user)
            putExtra(PilotVpnService.EXTRA_PASS, pass)
            putExtra(PilotVpnService.EXTRA_RAW_CONFIG, rawConfig)
            putExtra(PilotVpnService.EXTRA_EXCLUDED_APPS, excludedApps)
            putExtra(PilotVpnService.EXTRA_AUTO_ROTATE_MIN, autoRotateMin)
        }
    }

    private fun startVpnService() {
        val intent = buildServiceIntent(PilotVpnService.ACTION_START)
        startForegroundService(intent)
        PilotVpnService.isRunning = true
        updateUiState()
    }

    private fun saveSettings(
        protocol: String,
        host: String,
        port: Int,
        user: String,
        pass: String,
        rawConfig: String,
        excludedApps: String,
        autoRotateMin: Int
    ) {
        getSharedPreferences("newpilot_prefs", Context.MODE_PRIVATE).edit()
            .putString("protocol", protocol)
            .putString("host", host)
            .putInt("port", port)
            .putString("user", user)
            .putString("pass", pass)
            .putString("raw_config", rawConfig)
            .putString("excluded_apps", excludedApps)
            .putInt("auto_rotate_min", autoRotateMin)
            .apply()
    }

    private fun loadSavedSettings() {
        val prefs = getSharedPreferences("newpilot_prefs", Context.MODE_PRIVATE)
        when (prefs.getString("protocol", PilotVpnService.MODE_SOCKS5)) {
            PilotVpnService.MODE_WIREGUARD -> {
                rgProtocol.check(R.id.rbWireGuard)
                layoutSocks5.visibility = View.GONE
                layoutConfig.visibility = View.VISIBLE
            }
            PilotVpnService.MODE_OPENVPN -> {
                rgProtocol.check(R.id.rbOpenVpn)
                layoutSocks5.visibility = View.GONE
                layoutConfig.visibility = View.VISIBLE
            }
            else -> {
                rgProtocol.check(R.id.rbSocks5)
                layoutSocks5.visibility = View.VISIBLE
                layoutConfig.visibility = View.GONE
            }
        }
        etHost.setText(prefs.getString("host", "127.0.0.1"))
        etPort.setText(prefs.getInt("port", 1080).toString())
        etUser.setText(prefs.getString("user", ""))
        etPass.setText(prefs.getString("pass", ""))
        etRawConfig.setText(prefs.getString("raw_config", ""))
        etExcludedApps.setText(prefs.getString("excluded_apps", ""))
        etAutoRotateMin.setText(prefs.getInt("auto_rotate_min", 0).toString())
    }

    private fun updateShizukuBadge() {
        tvShizukuStatus.text = when {
            !ShizukuHelper.isAvailable() -> "Shizuku: Not Running (Open Shizuku app)"
            ShizukuHelper.hasPermission() -> "Shizuku: Authorized (IP Rotation Ready)"
            else -> "Shizuku: Running (Tap Grant Shizuku)"
        }
    }

    private fun updateUiState() {
        if (PilotVpnService.isRunning) {
            tvStatus.text = "Status: ${PilotVpnService.statusMessage}"
            btnToggle.text = "DISCONNECT"
        } else {
            tvStatus.text = "Status: Disconnected"
            btnToggle.text = "CONNECT"
        }
    }

    private fun startStatsLoop() {
        uiHandler.post(object : Runnable {
            override fun run() {
                updateUiState()
                updateShizukuBadge()
                if (PilotVpnService.isRunning && getSelectedProtocol() == PilotVpnService.MODE_SOCKS5) {
                    try {
                        val stats = TProxyService.TProxyGetStats()
                        if (stats != null && stats.size >= 4) {
                            val txKb = stats[1] / 1024
                            val rxKb = stats[3] / 1024
                            tvStats.text = "Traffic: ↑ ${txKb} KB  |  ↓ ${rxKb} KB"
                        }
                    } catch (_: Exception) {
                    }
                } else {
                    tvStats.text = "Traffic: Idle"
                }
                uiHandler.postDelayed(this, 1500L)
            }
        })
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        super.onDestroy()
    }
}
