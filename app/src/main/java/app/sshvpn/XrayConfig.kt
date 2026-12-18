package app.sshvpn

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object XrayConfig {
    fun create(protocol: String, profile: String): String {
        val config = when (protocol) {
            Config.VMESS -> vmess(profile)
            Config.VLESS -> vless(profile)
            Config.CUSTOM_JSON -> JSONObject(profile)
            else -> throw IllegalArgumentException("Unsupported Xray protocol: $protocol")
        }
        ensureSocksInbound(config)
        if (config.optJSONArray("outbounds").isNullOrEmpty()) {
            throw IllegalArgumentException("Xray profile must include at least one outbound")
        }
        return config.toString()
    }

    private fun vmess(link: String): JSONObject {
        require(link.startsWith("vmess://", ignoreCase = true)) { "Expected a vmess:// link" }
        val encoded = link.substringAfter("://").substringBefore('#').trim()
        val decoded = try {
            String(Base64.decode(encoded, Base64.DEFAULT), StandardCharsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP), StandardCharsets.UTF_8)
        }
        val source = JSONObject(decoded)
        val host = source.optString("add")
        val port = source.optString("port").toIntOrNull()
        val id = source.optString("id")
        require(host.isNotBlank() && port != null && port in 1..65535 && id.isNotBlank()) {
            "VMess profile needs a server address, port, and user ID"
        }
        val network = source.optString("net", "tcp").ifBlank { "tcp" }
        val transportHost = source.optString("host").ifBlank { host }
        val stream = JSONObject().put("network", network)
        val security = source.optString("tls").lowercase()
        if (security == "tls") {
            stream.put("security", "tls").put("tlsSettings", JSONObject()
                .put("serverName", source.optString("sni").ifBlank { transportHost }))
        }
        addTransportSettings(stream, network, source.optString("path"), transportHost)
        val user = JSONObject()
            .put("id", id)
            .put("alterId", source.optInt("aid", 0))
            .put("security", source.optString("scy").ifBlank { "auto" })
        val outbound = JSONObject().put("protocol", "vmess")
            .put("settings", JSONObject().put("vnext", JSONArray().put(
                JSONObject().put("address", host).put("port", port!!)
                    .put("users", JSONArray().put(user)))))
            .put("streamSettings", stream)
        return baseConfig(outbound)
    }

    private fun vless(link: String): JSONObject {
        require(link.startsWith("vless://", ignoreCase = true)) { "Expected a vless:// link" }
        val uri = URI(link)
        val userId = uri.rawUserInfo?.let(::decode) ?: ""
        val host = uri.host ?: ""
        val port = uri.port
        require(userId.isNotBlank() && host.isNotBlank() && port in 1..65535) {
            "VLESS profile needs a user ID, server address, and port"
        }
        val params = queryParams(uri.rawQuery.orEmpty())
        val network = params["type"] ?: params["network"] ?: "tcp"
        val stream = JSONObject().put("network", network)
        when (params["security"]?.lowercase()) {
            "tls" -> {
                stream.put("security", "tls")
                stream.put("tlsSettings", JSONObject()
                    .put("serverName", params["sni"] ?: params["host"] ?: host)
                    .put("allowInsecure", params["allowInsecure"] == "1")
                    .apply { params["fp"]?.let { put("fingerprint", it) } })
            }
            "reality" -> {
                stream.put("security", "reality")
                stream.put("realitySettings", JSONObject()
                    .put("serverName", params["sni"] ?: host)
                    .put("fingerprint", params["fp"] ?: "chrome")
                    .put("publicKey", params["pbk"] ?: "")
                    .put("shortId", params["sid"] ?: "")
                    .put("spiderX", params["spx"] ?: "/"))
            }
        }
        addTransportSettings(stream, network, params["path"] ?: params["serviceName"] ?: "", params["host"] ?: "")
        val user = JSONObject().put("id", userId).put("encryption", params["encryption"] ?: "none")
        params["flow"]?.takeIf { it.isNotBlank() }?.let { user.put("flow", it) }
        val outbound = JSONObject().put("protocol", "vless")
            .put("settings", JSONObject().put("vnext", JSONArray().put(
                JSONObject().put("address", host).put("port", port)
                    .put("users", JSONArray().put(user)))))
            .put("streamSettings", stream)
        return baseConfig(outbound)
    }

    private fun baseConfig(proxy: JSONObject) = JSONObject()
        .put("log", JSONObject().put("loglevel", "warning"))
        .put("inbounds", JSONArray())
        .put("outbounds", JSONArray().put(proxy).put(
            JSONObject().put("protocol", "freedom").put("tag", "direct")))

    private fun addTransportSettings(stream: JSONObject, network: String, path: String, host: String) {
        when (network.lowercase()) {
            "ws" -> stream.put("wsSettings", JSONObject().put("path", path)
                .put("headers", JSONObject().put("Host", host)))
            "httpupgrade" -> stream.put("httpupgradeSettings", JSONObject()
                .put("path", path).put("host", host))
            "grpc" -> stream.put("grpcSettings", JSONObject().put("serviceName", path))
            "h2", "http" -> stream.put("httpSettings", JSONObject()
                .put("path", path).put("host", JSONArray().put(host)))
        }
    }

    private fun ensureSocksInbound(config: JSONObject) {
        val inbounds = config.optJSONArray("inbounds") ?: JSONArray().also { config.put("inbounds", it) }
        val existing = (0 until inbounds.length()).mapNotNull { inbounds.optJSONObject(it) }
            .firstOrNull { it.optString("protocol") == "socks" }
        val portConflict = (0 until inbounds.length()).mapNotNull { inbounds.optJSONObject(it) }
            .any { it !== existing && it.optInt("port") == 1080 }
        require(!portConflict) { "Custom profile already uses port 1080 for another inbound" }
        if (existing == null) {
            inbounds.put(JSONObject().put("tag", "app-socks-in").put("listen", "127.0.0.1")
                .put("port", 1080).put("protocol", "socks")
                .put("settings", JSONObject().put("auth", "noauth").put("udp", true)))
        } else {
            existing.put("listen", "127.0.0.1").put("port", 1080)
                .put("settings", JSONObject().put("auth", "noauth").put("udp", true))
        }
    }

    private fun queryParams(raw: String): Map<String, String> = raw.split('&')
        .filter { it.isNotBlank() }
        .associate {
            val parts = it.split('=', limit = 2)
            decode(parts[0]) to decode(parts.getOrElse(1) { "" })
        }

    private fun decode(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())

    private fun JSONArray?.isNullOrEmpty() = this == null || length() == 0
}
