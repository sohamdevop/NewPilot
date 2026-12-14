package com.czstudio.newpilot

import android.util.Base64

data class WgParsedConfig(
    val address: String = "10.0.0.2/32",
    val dns: String = "8.8.8.8",
    val mtu: Int = 1420,
    val uapiSettings: String = ""
)

object WireGuardParser {

    fun parseConfToUapi(rawConf: String): WgParsedConfig {
        var address = "10.0.0.2/32"
        var dns = "8.8.8.8"
        var mtu = 1420
        val uapi = StringBuilder()

        var section = ""
        for (rawLine in rawConf.lines()) {
            val line = rawLine.substringBefore("#").trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.lowercase()
                continue
            }
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) continue
            val key = line.substring(0, eqIdx).trim().lowercase()
            val value = line.substring(eqIdx + 1).trim()

            if (section == "[interface]") {
                when (key) {
                    "privatekey" -> uapi.append("private_key=${base64ToHex(value)}\n")
                    "listenport" -> uapi.append("listen_port=$value\n")
                    "address" -> address = value.split(",").first().trim()
                    "dns" -> dns = value.split(",").first().trim()
                    "mtu" -> mtu = value.toIntOrNull() ?: 1420
                    "jc", "jmin", "jmax", "s1", "s2", "h1", "h2", "h3", "h4" -> {
                        uapi.append("$key=$value\n")
                    }
                }
            } else if (section == "[peer]") {
                when (key) {
                    "publickey" -> uapi.append("public_key=${base64ToHex(value)}\n")
                    "presharedkey" -> uapi.append("preshared_key=${base64ToHex(value)}\n")
                    "endpoint" -> uapi.append("endpoint=$value\n")
                    "allowedips" -> {
                        for (cidr in value.split(",")) {
                            val clean = cidr.trim()
                            if (clean.isNotEmpty()) uapi.append("allowed_ip=$clean\n")
                        }
                    }
                    "persistentkeepalive" -> uapi.append("persistent_keepalive_interval=$value\n")
                }
            }
        }
        return WgParsedConfig(address, dns, mtu, uapi.toString())
    }

    private fun base64ToHex(b64: String): String {
        return try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            bytes.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            b64
        }
    }
}
