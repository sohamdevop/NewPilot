package com.czstudio.newpilot

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var etHost: EditText
    private lateinit var etPort: EditText
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var tvStatus: TextView
    private lateinit var btnToggle: Button

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startVpnService()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etHost = findViewById(R.id.etHost)
        etPort = findViewById(R.id.etPort)
        etUser = findViewById(R.id.etUser)
        etPass = findViewById(R.id.etPass)
        tvStatus = findViewById(R.id.tvStatus)
        btnToggle = findViewById(R.id.btnToggle)

        val prefs = getSharedPreferences("newpilot_prefs", Context.MODE_PRIVATE)
        etHost.setText(prefs.getString("host", "127.0.0.1"))
        etPort.setText(prefs.getInt("port", 1080).toString())
        etUser.setText(prefs.getString("user", ""))
        etPass.setText(prefs.getString("pass", ""))

        updateUiState()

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
    }

    private fun startVpnService() {
        val host = etHost.text.toString().trim().ifEmpty { "127.0.0.1" }
        val port = etPort.text.toString().trim().toIntOrNull() ?: 1080
        val user = etUser.text.toString().trim()
        val pass = etPass.text.toString().trim()

        getSharedPreferences("newpilot_prefs", Context.MODE_PRIVATE).edit()
            .putString("host", host)
            .putInt("port", port)
            .putString("user", user)
            .putString("pass", pass)
            .apply()

        val intent = Intent(this, PilotVpnService::class.java).apply {
            action = PilotVpnService.ACTION_START
            putExtra(PilotVpnService.EXTRA_HOST, host)
            putExtra(PilotVpnService.EXTRA_PORT, port)
            putExtra(PilotVpnService.EXTRA_USER, user)
            putExtra(PilotVpnService.EXTRA_PASS, pass)
        }
        startForegroundService(intent)
        PilotVpnService.isRunning = true
        updateUiState()
    }

    private fun updateUiState() {
        if (PilotVpnService.isRunning) {
            tvStatus.text = "Status: Connected (${etHost.text}:${etPort.text})"
            btnToggle.text = "DISCONNECT"
        } else {
            tvStatus.text = "Status: Disconnected"
            btnToggle.text = "CONNECT"
        }
    }
}
