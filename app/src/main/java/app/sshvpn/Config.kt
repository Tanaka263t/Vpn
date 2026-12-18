package app.sshvpn

import android.content.Context
import org.json.JSONObject

data class Config(
    val protocol: String,
    val host: String,
    val port: Int,
    val sni: String,
    val payload: String,
    val user: String,
    val pass: String,
    val profile: String
) {
    fun toJson(): ByteArray = JSONObject()
        .put("protocol", protocol).put("host", host).put("port", port).put("sni", sni)
        .put("payload", payload).put("user", user).put("pass", pass).put("profile", profile)
        .toString().toByteArray()

    fun save(c: Context) {
        c.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
            .putString("json", String(toJson())).apply()
    }

    companion object {
        const val SSH = "SSH over TLS"
        const val VMESS = "VMess"
        const val VLESS = "VLESS"
        const val CUSTOM_JSON = "Custom Xray JSON"
        val protocols = listOf(SSH, VMESS, VLESS, CUSTOM_JSON)

        fun default() = Config(
            protocol = SSH,
            host = "1971design.ae",
            port = 443,
            sni = "1971design.ae",
            payload = "GET / HTTP/1.1[crlf]Host: scdn.onessh.net[crlf]Upgrade: websocket[crlf][crlf]",
            user = "gift",
            pass = "gift",
            profile = ""
        )

        fun fromJson(b: ByteArray): Config {
            val o = JSONObject(String(b))
            val d = default()
            return Config(
                o.optString("protocol", d.protocol),
                o.optString("host", d.host), o.optInt("port", d.port), o.optString("sni", d.sni),
                o.optString("payload", d.payload), o.optString("user", d.user), o.optString("pass", d.pass),
                o.optString("profile", d.profile)
            )
        }

        fun load(c: Context): Config {
            val s = c.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("json", null)
            return if (s == null) default() else fromJson(s.toByteArray())
        }
    }
}
