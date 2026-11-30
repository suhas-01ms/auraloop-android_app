package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.LanIngestPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.auraLoopDataStore by preferencesDataStore(name = "auraloop_secure_settings")

data class PersistedSettings(
    val encryptedApiKey: String? = null,
    val lanEndpointUrl: String = LanTelemetryClient.DEFAULT_LAN_ENDPOINT,
    val lanSyncEnabled: Boolean = false,
    val lastSmartwatchAddress: String? = null,
    val lastSmartwatchName: String? = null
)

/**
 * Android Keystore AES-256-GCM backed settings store for local API key override,
 * remembered smartwatch pairing, and optional LAN FastAPI bridge configuration.
 * Never stores API keys in plaintext.
 */
class SecureSettingsStore(private val context: Context) {

    private val apiKeyPref = stringPreferencesKey("openai_api_key_aes_gcm")
    private val lanUrlPref = stringPreferencesKey("lan_fastapi_ingest_url")
    private val lanEnabledPref = booleanPreferencesKey("lan_sync_enabled")
    private val watchAddressPref = stringPreferencesKey("last_smartwatch_address")
    private val watchNamePref = stringPreferencesKey("last_smartwatch_name")

    val settingsFlow: Flow<PersistedSettings> = context.auraLoopDataStore.data.map { prefs ->
        val cipherBlob = prefs[apiKeyPref]
        val decryptedKey = cipherBlob?.let { decryptOrNull(it) }
        PersistedSettings(
            encryptedApiKey = decryptedKey,
            lanEndpointUrl = prefs[lanUrlPref] ?: LanTelemetryClient.DEFAULT_LAN_ENDPOINT,
            lanSyncEnabled = prefs[lanEnabledPref] ?: false,
            lastSmartwatchAddress = prefs[watchAddressPref],
            lastSmartwatchName = prefs[watchNamePref]
        )
    }

    suspend fun saveApiKey(plainKey: String) {
        val trimmed = plainKey.trim()
        context.auraLoopDataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(apiKeyPref)
            } else {
                val encrypted = encryptOrNull(trimmed)
                if (encrypted != null) {
                    prefs[apiKeyPref] = encrypted
                }
            }
        }
    }

    suspend fun clearApiKey() {
        context.auraLoopDataStore.edit { prefs -> prefs.remove(apiKeyPref) }
    }

    suspend fun saveLanConfig(endpointUrl: String, enabled: Boolean) {
        context.auraLoopDataStore.edit { prefs ->
            prefs[lanUrlPref] = endpointUrl.trim().ifBlank { LanTelemetryClient.DEFAULT_LAN_ENDPOINT }
            prefs[lanEnabledPref] = enabled
        }
    }

    suspend fun saveLastSmartwatch(address: String, name: String) {
        context.auraLoopDataStore.edit { prefs ->
            prefs[watchAddressPref] = address.trim()
            prefs[watchNamePref] = name.trim().ifBlank { address.trim() }
        }
    }

    suspend fun clearLastSmartwatch() {
        context.auraLoopDataStore.edit { prefs ->
            prefs.remove(watchAddressPref)
            prefs.remove(watchNamePref)
        }
    }

    private fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encryptOrNull(plaintext: String): String? = runCatching {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptOrNull(encodedBlob: String): String? = runCatching {
        val combined = Base64.decode(encodedBlob, Base64.NO_WRAP)
        if (combined.size < 14) return null
        val ivLen = combined[0].toInt() and 0xFF
        if (combined.size <= 1 + ivLen) return null
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "auraloop_openai_key_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

data class LanSyncStatus(
    val enabled: Boolean = false,
    val endpointUrl: String = LanTelemetryClient.DEFAULT_LAN_ENDPOINT,
    val isReachable: Boolean = false,
    val packetsSent: Long = 0L,
    val lastHttpCode: Int? = null,
    val lastError: String? = null,
    val lastSentTimestampMs: Long? = null,
    val lastJsonPayload: String = "{}"
)

/**
 * Optional LAN Telemetry Bridge pushing serialized 14-parameter + Bayesian JSON packets
 * to the laptop FastAPI server (`POST http://<laptop-ip>:8000/ingest`).
 *
 * Enforces strict endpoint validation: cleartext HTTP is strictly restricted to private RFC-1918
 * LAN addresses (10.x, 172.16-31.x, 192.168.x) and local emulator loopback, while rejecting
 * cloud link-local metadata endpoints and arbitrary public cleartext hosts.
 */
class LanTelemetryClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .build()
) {
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }
    private val compactJson = Json {
        prettyPrint = false
        encodeDefaults = true
    }

    private val _status = MutableStateFlow(LanSyncStatus())
    val status: StateFlow<LanSyncStatus> = _status.asStateFlow()

    fun configure(endpointUrl: String, enabled: Boolean) {
        _status.update {
            it.copy(
                endpointUrl = endpointUrl.trim().ifBlank { DEFAULT_LAN_ENDPOINT },
                enabled = enabled,
                lastError = if (!enabled) null else it.lastError
            )
        }
    }

    /**
     * Formats the latest payload for the Tab 4 Raw JSON Packet Inspector regardless of whether
     * LAN transmission is currently enabled.
     */
    fun updatePreviewPayload(payload: LanIngestPayload): String {
        val formatted = prettyJson.encodeToString(payload)
        _status.update { it.copy(lastJsonPayload = formatted) }
        return formatted
    }

    /**
     * Validates endpoint URL safety and transmits the JSON telemetry packet to FastAPI `/ingest`.
     */
    suspend fun pushTelemetryPacket(
        payload: LanIngestPayload,
        forceSend: Boolean = false
    ): Result<Int> = withContext(Dispatchers.IO) {
        val pretty = updatePreviewPayload(payload)
        val current = _status.value
        if (!current.enabled && !forceSend) {
            return@withContext Result.success(0)
        }

        val validationError = validateEndpointUrl(current.endpointUrl)
        if (validationError != null) {
            _status.update {
                it.copy(
                    isReachable = false,
                    lastError = validationError,
                    lastJsonPayload = pretty
                )
            }
            return@withContext Result.failure(IllegalArgumentException(validationError))
        }

        val wireBody = compactJson.encodeToString(payload).toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(current.endpointUrl)
            .addHeader("Content-Type", "application/json")
            .addHeader("X-AuraLoop-Protocol", payload.protocol)
            .post(wireBody)
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val code = response.code
                val ok = response.isSuccessful
                _status.update {
                    it.copy(
                        isReachable = ok,
                        packetsSent = if (ok) it.packetsSent + 1L else it.packetsSent,
                        lastHttpCode = code,
                        lastError = if (ok) null else "FastAPI returned HTTP $code",
                        lastSentTimestampMs = System.currentTimeMillis()
                    )
                }
                if (ok) {
                    Result.success(code)
                } else {
                    Result.failure(IOException("FastAPI returned HTTP $code"))
                }
            }
        } catch (ex: IOException) {
            _status.update {
                it.copy(
                    isReachable = false,
                    lastError = "LAN unreachable: ${ex.message ?: "connection refused"}"
                )
            }
            Result.failure(ex)
        } catch (ex: Exception) {
            _status.update {
                it.copy(
                    isReachable = false,
                    lastError = ex.message ?: "LAN transmit error"
                )
            }
            Result.failure(ex)
        }
    }

    /**
     * Validates that the FastAPI endpoint uses HTTP/HTTPS cleanly and only allows cleartext HTTP
     * on private RFC-1918 LAN IPs or local emulator loopback.
     */
    fun validateEndpointUrl(rawUrl: String): String? {
        val parsed = rawUrl.trim().toHttpUrlOrNull()
            ?: return "Invalid URL format (expected http://192.168.x.x:8000/ingest)"

        val host = parsed.host
        // Explicitly block cloud metadata link-local host
        if (host == "169.254.169.254" || host.startsWith("169.254.")) {
            return "Link-local metadata addresses are blocked"
        }

        if (parsed.scheme == "http" && !isPrivateLanOrLocalHost(host)) {
            return "Cleartext HTTP is restricted to private LAN IPs (10.x, 172.16-31.x, 192.168.x, localhost); use HTTPS for external hosts"
        }
        return null
    }

    private fun isPrivateLanOrLocalHost(host: String): Boolean {
        if (host.equals("localhost", ignoreCase = true) || host == "127.0.0.1" || host == "10.0.2.2") {
            return true
        }
        if (host.endsWith(".local", ignoreCase = true)) {
            return true
        }
        // Parse IPv4 literals strictly without triggering unnecessary DNS leaks
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            val addr = runCatching { InetAddress.getByName(host) as? Inet4Address }.getOrNull()
            if (addr != null) {
                val b = addr.address
                val b0 = b[0].toInt() and 0xFF
                val b1 = b[1].toInt() and 0xFF
                return when {
                    b0 == 10 -> true
                    b0 == 172 && b1 in 16..31 -> true
                    b0 == 192 && b1 == 168 -> true
                    b0 == 127 -> true
                    else -> false
                }
            }
        }
        return false
    }

    companion object {
        const val DEFAULT_LAN_ENDPOINT = "http://192.168.1.10:8000/ingest"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
