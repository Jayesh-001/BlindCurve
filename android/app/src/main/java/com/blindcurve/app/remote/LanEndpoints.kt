package com.blindcurve.app.remote

import java.net.URI

@ConsistentCopyVisibility
internal data class LanEndpoints private constructor(val host: String) {
    val https: String get() = "https://$host:8443"
    val mqtt: String get() = "ssl://$host:8883"

    companion object {
        fun fromHost(input: String): LanEndpoints? {
            val host = input.trim()
            val parts = host.split('.')
            if (parts.size != 4) return null
            val octets = parts.map {
                val number = it.toIntOrNull() ?: return null
                if (number !in 0..255 || number.toString() != it) return null
                number
            }
            val (first, second) = octets
            if (first != 10 && !(first == 172 && second in 16..31) &&
                !(first == 192 && second == 168)
            ) return null
            return LanEndpoints(host)
        }

        fun fromHttps(url: String): LanEndpoints? {
            val host = runCatching { URI(url).host }.getOrNull() ?: return null
            return fromHost(host)?.takeIf { it.https == url }
        }
    }
}
