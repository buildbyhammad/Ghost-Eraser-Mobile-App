package com.example.data.remote

import java.net.URI
import java.net.URLDecoder

data class ParsedColabCredentials(
    val tunnelUrl: String,
    val sessionKey: String
)

/**
 * Pure Kotlin parser & validator for Colab connection links:
 * - ghosteraser://connect?url=...&key=...
 * - intent://connect?url=...&key=...#Intent;...
 * - https://<tunnel>.trycloudflare.com/connect?key=... (copied directly from the Colab Connect button!)
 * - Raw https://<tunnel>.trycloudflare.com URLs
 * - Multi-line pasted Colab cards ("Tunnel: https://..." + "Key: ...")
 */
object ColabLinkParser {

    fun parse(rawInput: String, fallbackKey: String = ""): ParsedColabCredentials? {
        val text = rawInput.trim()
        if (text.isBlank()) return null

        // 1. Handle ghosteraser://connect?url=...&key=... or intent://connect?url=...&key=...#Intent;...
        val deepLinkMatch = Regex("""(?:ghosteraser|intent)://connect\?[^\s#]+""", RegexOption.IGNORE_CASE)
            .find(text)
            ?.value
        if (deepLinkMatch != null) {
            val query = deepLinkMatch.substringAfter("?", "")
            val params = parseQueryParams(query)
            val url = params["url"].orEmpty().trim().trimEnd('/')
            val key = params["key"].orEmpty().trim().ifBlank { fallbackKey.trim() }
            if (isValidPublicHttpsUrl(url)) {
                return ParsedColabCredentials(tunnelUrl = url, sessionKey = key)
            }
        }

        // 2. Handle https://... URLs including the /connect?key=... bridge button URL or pasted Colab card
        val httpsMatch = Regex("""https://[a-zA-Z0-9._~:/?#\[\]@!$&'()*+,;=%-]+""")
            .find(text)
            ?.value
            ?.trimEnd('.', ',', ';', ')')
            .orEmpty()
        if (httpsMatch.isNotBlank() && isValidPublicHttpsUrl(httpsMatch)) {
            val uri = runCatching { URI(httpsMatch) }.getOrNull()
            val queryParams = parseQueryParams(uri?.rawQuery.orEmpty())
            val path = uri?.path.orEmpty().trimEnd('/')

            // If user copied the https://<host>/connect?key=... bridge URL, strip /connect and extract ?key=
            val baseTunnelUrl = if (uri != null && (path.equals("/connect", ignoreCase = true) || path.equals("/health", ignoreCase = true))) {
                val portPart = if (uri.port > 0 && uri.port != 443) ":${uri.port}" else ""
                "https://${uri.host}$portPart"
            } else {
                httpsMatch.substringBefore('?').trimEnd('/')
            }

            val queryKey = queryParams["key"].orEmpty().trim()
            val cardKey = Regex("""(?:key|session\s*key)\s*[:=]\s*([A-Za-z0-9_\-~.]+)""", RegexOption.IGNORE_CASE)
                .find(text)
                ?.groupValues
                ?.getOrNull(1)
                ?.trim()
                .orEmpty()
            val resolvedKey = queryKey.ifBlank { cardKey }.ifBlank { fallbackKey.trim() }
            return ParsedColabCredentials(tunnelUrl = baseTunnelUrl, sessionKey = resolvedKey)
        }

        return null
    }

    fun isValidPublicHttpsUrl(raw: String): Boolean {
        val cleaned = raw.trim()
        if (!cleaned.startsWith("https://", ignoreCase = true)) return false
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.trim().orEmpty()
        if (host.isBlank() || !host.contains('.')) return false
        if (host == "localhost" || host == "0.0.0.0" || host == "::1" ||
            host.startsWith("127.") || host.startsWith("10.") ||
            host.startsWith("192.168.") || host.startsWith("169.254.")
        ) {
            return false
        }
        val parts = host.split('.')
        if (parts.size == 4 && parts[0] == "172") {
            val second = parts[1].toIntOrNull()
            if (second != null && second in 16..31) return false
        }
        return true
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = decodeSafe(pair.substring(0, idx)).lowercase()
                val v = decodeSafe(pair.substring(idx + 1))
                map[k] = v
            }
        }
        return map
    }

    private fun decodeSafe(value: String): String {
        return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }
}
