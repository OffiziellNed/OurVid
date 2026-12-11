package com.offiziellned.ourvid

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

sealed interface LicenseState {
    /** Belum dicek (sesaat setelah aplikasi dibuka). */
    data object Checking : LicenseState
    /** Kode aktif. [expiresAt] null = seumur hidup. */
    data class Active(val expiresAt: Instant?) : LicenseState
    /** Belum ada kode / kode tidak berlaku. [message] alasan untuk ditampilkan. */
    data class Locked(val message: String? = null) : LicenseState
}

/**
 * Kode aktivasi OurVid. Kode dicek ke database (fungsi ourvid_verify) lalu disimpan di HP.
 * Kalau HP sedang offline, aplikasi tetap bisa dipakai selama [OFFLINE_GRACE_DAYS] hari sejak cek terakhir.
 */
object License {
    private const val SUPABASE_URL = "https://fgrvmsrzveavrwqwrbtc.supabase.co"
    // Kunci publik Supabase (memang boleh ada di aplikasi). Daftar kode tetap terkunci di database.
    private const val SUPABASE_KEY = "sb_publishable_aLcD5J1ygxx75LaOK5ipUw_sklL2OET"
    private const val OFFLINE_GRACE_DAYS = 7L

    private const val PREFS = "ourvid_license"
    private const val K_CODE = "code"
    private const val K_LAST_OK = "last_ok"
    private const val K_EXPIRES = "expires"
    private const val K_DEVICE = "device_id"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<LicenseState>(LicenseState.Checking)
    val state: StateFlow<LicenseState> = _state.asStateFlow()

    private sealed interface Result {
        data class Ok(val expiresAt: Instant?, val serverTime: Instant?) : Result
        data class Rejected(val message: String) : Result
        data class NetworkError(val message: String) : Result
    }

    /** Dipanggil saat aplikasi dibuka: pakai status tersimpan, lalu cek ulang ke server di latar belakang. */
    fun init(ctx: Context) {
        val p = prefs(ctx)
        val code = p.getString(K_CODE, null)
        if (code == null) {
            _state.value = LicenseState.Locked()
            return
        }
        val expires = p.getLong(K_EXPIRES, 0L).takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) }
        val lastOk = p.getLong(K_LAST_OK, 0L)
        val now = System.currentTimeMillis()
        val graceOk = now - lastOk < OFFLINE_GRACE_DAYS * 24 * 3600 * 1000
        val notExpired = expires == null || expires.toEpochMilli() > now
        _state.value = if (graceOk && notExpired) LicenseState.Active(expires) else LicenseState.Checking

        scope.launch {
            when (val r = verify(ctx, code)) {
                is Result.Ok -> saveOk(ctx, code, r)
                is Result.Rejected -> lock(ctx, r.message)
                is Result.NetworkError -> if (_state.value !is LicenseState.Active) {
                    _state.value = LicenseState.Locked(
                        if (!notExpired) "Masa aktif kode sudah habis." else "Perlu internet untuk mengecek kode. ${r.message}"
                    )
                }
            }
        }
    }

    /** Dari layar aktivasi. Mengembalikan pesan error, atau null kalau berhasil. */
    suspend fun activate(ctx: Context, input: String): String? = withContext(Dispatchers.IO) {
        val code = normalize(input)
        if (code.length < 6) return@withContext "Masukkan kode aktivasi dulu."
        when (val r = verify(ctx, code)) {
            is Result.Ok -> { saveOk(ctx, code, r); null }
            is Result.Rejected -> r.message
            is Result.NetworkError -> r.message
        }
    }

    /** Kode yang tersimpan di HP (untuk mengisi otomatis kotak aktivasi). */
    fun storedCode(ctx: Context): String? = prefs(ctx).getString(K_CODE, null)

    fun formatExpiry(expiresAt: Instant?): String =
        if (expiresAt == null) "seumur hidup"
        else "s/d " + DateTimeFormatter.ofPattern("d MMM yyyy", Locale("id", "ID"))
            .format(expiresAt.atZone(ZoneId.systemDefault()))

    private fun normalize(input: String): String {
        val raw = input.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        // Pembeli boleh mengetik tanpa tanda strip: OV7K2M9QXD4PTA -> OV-7K2M-9QXD-4PTA
        return if (raw.length == 14 && raw.startsWith("OV")) {
            "OV-" + raw.substring(2, 6) + "-" + raw.substring(6, 10) + "-" + raw.substring(10, 14)
        } else input.trim().uppercase(Locale.ROOT)
    }

    private fun saveOk(ctx: Context, code: String, r: Result.Ok) {
        prefs(ctx).edit()
            .putString(K_CODE, code)
            .putLong(K_LAST_OK, System.currentTimeMillis())
            .putLong(K_EXPIRES, r.expiresAt?.toEpochMilli() ?: 0L)
            .apply()
        _state.value = LicenseState.Active(r.expiresAt)
    }

    private fun lock(ctx: Context, message: String) {
        prefs(ctx).edit().remove(K_CODE).remove(K_LAST_OK).remove(K_EXPIRES).apply()
        _state.value = LicenseState.Locked(message)
    }

    private fun verify(ctx: Context, code: String): Result {
        val body = JSONObject()
            .put("p_code", code)
            .put("p_device", deviceId(ctx))
            .put("p_device_name", "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(80))
        return try {
            val conn = (URL("$SUPABASE_URL/rest/v1/rpc/ourvid_verify").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("apikey", SUPABASE_KEY)
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (status !in 200..299) return Result.NetworkError("Server sedang bermasalah (kode $status). Coba lagi nanti.")
            val json = JSONObject(text)
            if (json.optBoolean("ok")) {
                Result.Ok(parseTime(json.optString("expires_at")), parseTime(json.optString("server_time")))
            } else {
                Result.Rejected(
                    when (json.optString("reason")) {
                        "not_found" -> "Kode tidak ditemukan. Cek lagi penulisannya."
                        "revoked" -> "Kode ini sudah dinonaktifkan. Hubungi Offiziell Ned."
                        "expired" -> "Masa aktif kode sudah habis. Hubungi Offiziell Ned untuk kode baru."
                        "device_limit" -> "Kode ini sudah dipakai di ${json.optInt("max_devices", 2)} HP lain."
                        "invalid" -> "Format kode tidak valid."
                        else -> "Kode tidak bisa dipakai."
                    }
                )
            }
        } catch (e: IOException) {
            Result.NetworkError("Tidak ada koneksi internet. Coba lagi.")
        } catch (e: Exception) {
            Result.NetworkError("Gagal mengecek kode. Coba lagi.")
        }
    }

    private fun parseTime(s: String?): Instant? =
        if (s.isNullOrBlank() || s == "null") null
        else runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()

    /** ID HP: ANDROID_ID (tetap sama selama aplikasi ditandatangani kunci yang sama), cadangan UUID acak. */
    @SuppressLint("HardwareIds")
    private fun deviceId(ctx: Context): String {
        val p = prefs(ctx)
        p.getString(K_DEVICE, null)?.let { return it }
        val androidId = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID)
        val id = if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") "a-$androidId"
        else "u-" + UUID.randomUUID().toString()
        p.edit().putString(K_DEVICE, id).apply()
        return id
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
