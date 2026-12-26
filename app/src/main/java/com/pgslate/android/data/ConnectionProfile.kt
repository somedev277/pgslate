package com.pgslate.android.data

import org.json.JSONObject
import java.util.UUID

data class ConnectionProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val host: String = "",
    val port: Int = 5432,
    /** Empty = maintenance database, allowing switching to any database on the server. */
    val database: String = "",
    val user: String = "postgres",
    val password: String = "",
    val ssl: Boolean = false,
    /** Explicit TLS mode: "disable", "require" (encrypted, no CA check), or "verify-full". */
    val sslMode: String = if (ssl) "require" else "disable",
    val lastUsed: Long = 0,
    /** Connection folder/group. Empty = ungrouped. */
    val group: String = "",
) {
    val label: String get() = name.ifBlank { if (database.isBlank()) host else "$database en $host" }

    val effectiveSslMode: String
        get() = when (sslMode.lowercase()) {
            "verify-full", "verify_full" -> "verify-full"
            "require" -> "require"
            "disable" -> "disable"
            else -> if (ssl) "require" else "disable"
        }

    fun toJson(encryptedPassword: String) = JSONObject().apply {
        val mode = effectiveSslMode
        put("id", id); put("name", name); put("host", host); put("port", port)
        put("database", database); put("user", user); put("password", encryptedPassword)
        put("ssl", mode != "disable"); put("sslMode", mode); put("lastUsed", lastUsed); put("group", group)
    }

    companion object {
        fun fromJson(o: JSONObject, password: String): ConnectionProfile {
            val sslFlag = o.optBoolean("ssl", false)
            val rawMode = o.optString("sslMode").trim().lowercase()
            val mode = when (rawMode) {
                "verify-full", "verify_full" -> "verify-full"
                "require" -> "require"
                "disable" -> "disable"
                else -> if (sslFlag) "require" else "disable"
            }
            return ConnectionProfile(
                id = o.getString("id"), name = o.optString("name"), host = o.optString("host"),
                port = o.optInt("port", 5432), database = o.optString("database", "postgres"),
                user = o.optString("user", "postgres"), password = password,
                ssl = mode != "disable", sslMode = mode,
                lastUsed = o.optLong("lastUsed"), group = o.optString("group"),
            )
        }
    }
}
