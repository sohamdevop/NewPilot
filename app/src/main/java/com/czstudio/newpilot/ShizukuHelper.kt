package com.czstudio.newpilot

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader

object ShizukuHelper {

    fun isAvailable(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (e: Throwable) {
            false
        }
    }

    fun hasPermission(): Boolean {
        return try {
            if (!isAvailable()) false
            else Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Throwable) {
            false
        }
    }

    fun requestPermission(requestCode: Int = 1001) {
        if (isAvailable() && !hasPermission()) {
            Shizuku.requestPermission(requestCode)
        }
    }

    fun runShellCommand(command: String): String {
        if (!hasPermission()) return "Error: Shizuku permission not granted"
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val errReader = BufferedReader(InputStreamReader(process.errorStream))
            val out = reader.readText()
            val err = errReader.readText()
            process.waitFor()
            if (out.isNotEmpty()) out.trim() else err.trim()
        } catch (e: Exception) {
            "Command failed: ${e.message}"
        }
    }

    fun rotateIpViaAirplaneMode(delayMs: Long = 2500L, onComplete: (String) -> Unit) {
        Thread {
            if (!hasPermission()) {
                onComplete("Shizuku not authorized")
                return@Thread
            }
            runShellCommand("cmd connectivity airplane-mode enable || (settings put global airplane_mode_on 1 && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true)")
            Thread.sleep(delayMs)
            runShellCommand("cmd connectivity airplane-mode disable || (settings put global airplane_mode_on 0 && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false)")
            Thread.sleep(3000L)
            onComplete("IP rotated via Airplane Mode")
        }.start()
    }
}
