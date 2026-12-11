package com.offiziellned.ourvid

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.SystemClock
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
import kotlin.math.ceil

sealed interface LicenseState {
    /** Belum dicek (sesaat setelah aplikasi dibuka). */
    data object Checking : LicenseState
    /** Kode aktif. [expiresAt] null = seumur hidup. [durationDays] = paket yang dibuat di Ned Private Hub. */
    data class Active(val expiresAt: Instant?, val durationDays: Int?) : LicenseState
    /** Belum ada kode / kode tidak berlaku. [message] alasan untuk ditampilkan. */
    data class Locked(val message: String? = null) : LicenseState
}

/**
 * Kode aktivasi OurVid. Kode dicek ke database (fungsi ourvid_verify) lalu disimpan di HP.
 *
 * Masa aktif dihitung oleh server sejak kode dibuat di Ned Private Hub. Sisa hari dihitung memakai
 * jam server (bukan jam HP), jadi mengubah tanggal di HP tidak menambah masa aktif.
 * Kalau HP offline, aplikasi tetap bisa dipakai maks. [OFFLINE_GRACE_DAYS] hari sejak cek terakhir.
 */
object License {
    private const val SUPABASE_URL = "https://fgrvmsrzveavrwqwrbtc.supabase.co"
    // Kunci publik Supabase (memang boleh ada di aplikasi). Daftar kode tetap terkunci di database.
    private const val SUPABASE_KEY = "sb_publishable_aLcD5J1ygxx75LaOK5ipUw_sklL2OET"
    private const val OFFLINE_GRACE_DAYS = 7L
    private const val DAY_MS = 24L * 3600 * 1000

    private const val PREFS = "ourvid_license"
    private const val K_CODE = "code"
    private const val K_EXPIRES = "expires"
    private const val K_DURATION = "duration"
    private const val K_SERVER_TIME = "server_time"     // jam server saat cek terakhir (ms)
    private const val K_ELAPSED = "elapsed"             // SystemClock.elapsedRealtime saat cek terakhir
    private const val K_WALL = "wall"                   // jam HP saat cek terakhir
    private const val K_DEVICE = "device_id"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<LicenseState>(LicenseState.Checking)
    val state: StateFlow<LicenseState> = _state.asStateFlow()

    private sealed interface Result {
        data class Ok(val expiresAt: Instant?, val durationDays: Int?, val serverTime: Instant?) : Result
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
        val duration = p.getInt(K_DURATION, 0).takeIf { it > 0 }
        val now = serverNowMillis(ctx)
        val sinceCheck = now - p.getLong(K_SERVER_TIME, 0L)
        val graceOk = sinceCheck in 0 until OFFLINE_GRACE_DAYS * DAY_MS
        val notExpired = expires == null || expires.toEpochMilli() > now
        _state.value = if (graceOk && notExpired) LicenseState.Active(expires, duration) else LicenseState.Checking

        scope.launch { refreshInternal(ctx, code, notExpired) }
    }

    /** Cek ulang ke server (dipakai saat board langganan dibuka). */
    suspend fun refresh(ctx: Context) = withContext(Dispatchers.IO) {
        val code = prefs(ctx).getString(K_CODE, null) ?: return@withContext
        refreshInternal(ctx, code, true)
    }

    private fun refreshInternal(ctx: Context, code: String, notExpired: Boolean) {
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

    /** Dari kotak aktivasi. Mengembalikan pesan error, atau null kalau berhasil. */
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

    /** Sisa hari menurut jam server. null = seumur hidup. */
    fun remainingDays(ctx: Context, expiresAt: Instant?): Int? {
        if (expiresAt == null) return null
        val left = expiresAt.toEpochMilli() - serverNowMillis(ctx)
        return if (left <= 0) 0 else ceil(left / DAY_MS.toDouble()).toInt()
    }

    fun formatDate(i: Instant): String =
        DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("id", "ID")).format(i.atZone(ZoneId.systemDefault()))

    /** Nama paket: 30 → "30 hari", 90 → "3 bulan", 180 → "6 bulan", null → "Seumur hidup". */
    fun packageLabel(days: Int?): String = when {
        days == null -> "Seumur hidup"
        days == 365 -> "1 tahun"
        days % 30 == 0 && days >= 60 -> "${days / 30} bulan"
        else -> "$days hari"
    }

    /**
     * Perkiraan jam server sekarang: jam server saat cek terakhir + waktu yang berlalu sejak itu
     * (diukur dengan jam internal HP yang tidak bisa diubah pengguna). Kalau HP sempat restart,
     * dipakai selisih jam HP sejak cek terakhir, dan tidak pernah mundur.
     */
    private fun serverNowMillis(ctx: Context): Long {
        val p = prefs(ctx)
        val server = p.getLong(K_SERVER_TIME, 0L)
        if (server == 0L) return System.currentTimeMillis()
        val elapsedThen = p.getLong(K_ELAPSED, -1L)
        val elapsedNow = SystemClock.elapsedRealtime()
        return if (elapsedThen in 0..elapsedNow) {
            server + (elapsedNow - elapsedThen)
        } else {
            server + maxOf(0L, System.currentTimeMillis() - p.getLong(K_WALL, server))
        }
    }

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
            .putLong(K_EXPIRES, r.expiresAt?.toEpochMilli() ?: 0L)
            .putInt(K_DURATION, r.durationDays ?: 0)
            .putLong(K_SERVER_TIME, (r.serverTime ?: Instant.now()).toEpochMilli())
            .putLong(K_ELAPSED, SystemClock.elapsedRealtime())
            .putLong(K_WALL, System.currentTimeMillis())
            .apply()
        _state.value = LicenseState.Active(r.expiresAt, r.durationDays)
    }

    private fun lock(ctx: Context, message: String) {
        prefs(ctx).edit()
            .remove(K_CODE).remove(K_EXPIRES).remove(K_DURATION)
            .remove(K_SERVER_TIME).remove(K_ELAPSED).remove(K_WALL)
            .apply()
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
                Result.Ok(
                    expiresAt = parseTime(json.optString("expires_at")),
                    durationDays = if (json.isNull("duration_days")) null else json.optInt("duration_days").takeIf { it > 0 },
                    serverTime = parseTime(json.optString("server_time"))
                )
            } else {
                Result.Rejected(
                    when (json.optString("reason")) {
                        "not_found" -> "Kode tidak ditemukan. Cek lagi penulisannya."
                        "revoked" -> "Kode ini sudah dinonaktifkan."
                        "expired" -> "Masa aktif kode sudah habis."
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
