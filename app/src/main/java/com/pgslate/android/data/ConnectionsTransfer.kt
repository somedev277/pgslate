package com.pgslate.android.data

import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.core.content.FileProvider
import com.pgslate.android.ui.screens.parseUrl
import com.pgslate.android.i18n.tr
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object ConnectionsTransfer {
    const val FORMAT = "pgslate-connections"
    const val VERSION = 1
    private const val DEFAULT_ITERATIONS = 150_000

    data class EncryptedBundle(
        val salt: String,
        val iv: String,
        val data: String,
        val iterations: Int = DEFAULT_ITERATIONS,
    )

    sealed interface InspectResult {
        data object Empty : InspectResult
        data class Encrypted(val bundle: EncryptedBundle) : InspectResult
        data class Ready(val connections: List<ConnectionProfile>, val includesPasswords: Boolean) : InspectResult
        data class Error(val message: String) : InspectResult
    }

    data class MergePlan(
        val updatedList: List<ConnectionProfile>,
        val added: Int,
        val updated: Int,
        val skipped: Int,
    )

    private fun toPortableArray(list: List<ConnectionProfile>, includePasswords: Boolean): JSONArray {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("name", c.name)
                put("host", c.host)
                put("port", c.port)
                put("database", c.database)
                put("user", c.user)
                put("password", if (includePasswords) c.password else "")
                put("ssl", c.effectiveSslMode != "disable")
                put("sslMode", c.effectiveSslMode)
                put("lastUsed", c.lastUsed)
                put("group", c.group)
            })
        }
        return arr
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        val encoded = factory.generateSecret(spec).encoded
        return SecretKeySpec(encoded, "AES")
    }

    fun buildExport(
        list: List<ConnectionProfile>,
        includePasswords: Boolean,
        passphrase: String = "",
    ): String {
        val portable = toPortableArray(list, includePasswords)
        val cleanPass = passphrase.trim()
        val root = JSONObject().apply {
            put("format", FORMAT)
            put("version", VERSION)
            put("exportedAt", System.currentTimeMillis())
            put("source", "android")
            put("includesPasswords", includePasswords)
        }
        if (cleanPass.isEmpty()) {
            root.put("encrypted", false)
            root.put("connections", portable)
            return root.toString(2)
        }

        val rng = SecureRandom()
        val salt = ByteArray(16).also(rng::nextBytes)
        val iv = ByteArray(12).also(rng::nextBytes)
        val key = deriveKey(cleanPass, salt, DEFAULT_ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(portable.toString().toByteArray(Charsets.UTF_8))

        root.put("encrypted", true)
        root.put("kdf", "PBKDF2-HMAC-SHA256")
        root.put("iterations", DEFAULT_ITERATIONS)
        root.put("cipher", "AES-256-GCM")
        root.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
        root.put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
        root.put("data", Base64.encodeToString(encrypted, Base64.NO_WRAP))
        return root.toString(2)
    }

    private fun normalizeObject(o: JSONObject): ConnectionProfile? {
        val host = o.optString("host").trim()
        if (host.isEmpty()) return null
        val port = o.optInt("port", 5432).let { if (it in 1..65535) it else 5432 }
        val id = o.optString("id").trim().ifEmpty { UUID.randomUUID().toString() }
        val lastUsed = o.optLong("lastUsed", System.currentTimeMillis()).let {
            if (it > 0L) it else System.currentTimeMillis()
        }
        val sslFlag = o.optBoolean("ssl", false)
        val sslMode = when (o.optString("sslMode").trim().lowercase()) {
            "verify-full", "verify_full" -> "verify-full"
            "require" -> "require"
            "disable" -> "disable"
            else -> if (sslFlag) "require" else "disable"
        }
        return ConnectionProfile(
            id = id,
            name = o.optString("name").trim(),
            host = host,
            port = port,
            database = o.optString("database").trim(),
            user = o.optString("user").trim().ifEmpty { "postgres" },
            password = o.optString("password"),
            ssl = sslMode != "disable",
            sslMode = sslMode,
            lastUsed = lastUsed,
            group = o.optString("group").trim(),
        )
    }

    private fun parseArray(arr: JSONArray): List<ConnectionProfile> {
        val out = mutableListOf<ConnectionProfile>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            normalizeObject(o)?.let(out::add)
        }
        return out
    }

    fun inspectImport(rawText: String): InspectResult {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return InspectResult.Empty

        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
                ?: return InspectResult.Error(tr("El texto no es un JSON válido.", "Text is not valid JSON."))
            if (obj.optBoolean("encrypted", false)) {
                val salt = obj.optString("salt")
                val iv = obj.optString("iv")
                val data = obj.optString("data")
                if (salt.isNotEmpty() && iv.isNotEmpty() && data.isNotEmpty()) {
                    val iter = obj.optInt("iterations", DEFAULT_ITERATIONS).coerceAtLeast(1000)
                    return InspectResult.Encrypted(EncryptedBundle(salt, iv, data, iter))
                }
            }
            val arr = obj.optJSONArray("connections")
            if (arr != null) {
                val list = parseArray(arr)
                if (list.isEmpty()) return InspectResult.Error(tr("El archivo no contiene conexiones válidas.", "The file contains no valid connections."))
                return InspectResult.Ready(
                    list,
                    obj.optBoolean("includesPasswords", false) || list.any { it.password.isNotEmpty() },
                )
            }
            val single = normalizeObject(obj)
            if (single != null) {
                return InspectResult.Ready(listOf(single), single.password.isNotEmpty())
            }
            return InspectResult.Error(tr("El JSON no tiene el formato de conexiones de PgSlate.", "JSON does not match the PgSlate connections format."))
        }

        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull()
                ?: return InspectResult.Error(tr("El texto no es un JSON válido.", "Text is not valid JSON."))
            val list = parseArray(arr)
            if (list.isEmpty()) return InspectResult.Error(tr("No se encontraron conexiones válidas en la lista.", "No valid connections found in the list."))
            return InspectResult.Ready(list, list.any { it.password.isNotEmpty() })
        }

        val urls = trimmed.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { parseUrl(it) }
            .toList()
        if (urls.isNotEmpty()) {
            return InspectResult.Ready(urls, urls.any { it.password.isNotEmpty() })
        }

        return InspectResult.Error(tr("Elige un archivo exportado desde PgSlate o pega URLs postgres://.", "Choose a file exported from PgSlate or paste postgres:// URLs."))
    }

    fun decrypt(bundle: EncryptedBundle, passphrase: String): Result<List<ConnectionProfile>> = runCatching {
        require(passphrase.isNotEmpty()) { tr("Escribe la clave para descifrar el archivo.", "Enter the passphrase to decrypt this file.") }
        val salt = Base64.decode(bundle.salt, Base64.NO_WRAP)
        val iv = Base64.decode(bundle.iv, Base64.NO_WRAP)
        val ciphertext = Base64.decode(bundle.data, Base64.NO_WRAP)
        val key = deriveKey(passphrase, salt, bundle.iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        val plain = String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        val list = parseArray(JSONArray(plain))
        require(list.isNotEmpty()) { tr("El archivo cifrado no contiene conexiones válidas.", "The encrypted file contains no valid connections.") }
        list
    }

    fun connectionKey(c: ConnectionProfile): String =
        "${c.host.trim().lowercase()}|${c.port}|${c.database.trim()}|${c.user.trim()}"

    fun findMatch(existing: List<ConnectionProfile>, candidate: ConnectionProfile): ConnectionProfile? =
        existing.firstOrNull { it.id == candidate.id }
            ?: connectionKey(candidate).let { k -> existing.firstOrNull { connectionKey(it) == k } }

    fun prepareMerge(
        existing: List<ConnectionProfile>,
        incoming: List<ConnectionProfile>,
        overwriteExisting: Boolean,
    ): MergePlan {
        val result = existing.toMutableList()
        val usedIds = existing.map { it.id }.toMutableSet()
        var added = 0
        var updated = 0
        var skipped = 0

        for (item in incoming) {
            val match = findMatch(result, item)
            if (match != null) {
                if (!overwriteExisting) {
                    skipped++
                    continue
                }
                val idx = result.indexOfFirst { it.id == match.id }
                if (idx >= 0) {
                    result[idx] = item.copy(
                        id = match.id,
                        password = item.password.ifEmpty { match.password },
                        lastUsed = maxOf(match.lastUsed, item.lastUsed),
                    )
                    updated++
                }
            } else {
                val id = if (item.id.isBlank() || item.id in usedIds) UUID.randomUUID().toString() else item.id
                usedIds.add(id)
                result.add(0, item.copy(id = id))
                added++
            }
        }

        return MergePlan(result, added, updated, skipped)
    }

    fun shareJsonFile(context: Context, json: String, fileName: String) {
        val dir = File(context.cacheDir, "export").apply { mkdirs() }
        val file = File(dir, fileName)
        file.writeText(json, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = if (fileName.endsWith(".pgslate", ignoreCase = true)) "application/octet-stream" else "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(send, "Compartir ${file.name}")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
