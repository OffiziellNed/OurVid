package com.offiziellned.ourvid

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

enum class Mode { VIDEO, PHOTO, AUDIO }
enum class Phase { IDLE, DOWNLOADING, DONE, ERROR }

/** Satu pilihan kualitas. [height] untuk video (null = terbaik), [kbps] untuk musik. */
data class Quality(val label: String, val height: Int? = null, val kbps: Int? = null)

val VIDEO_QUALITIES = listOf(
    Quality("Terbaik"), Quality("1080p", height = 1080),
    Quality("720p", height = 720), Quality("480p", height = 480)
)
val AUDIO_QUALITIES = listOf(
    Quality("320k", kbps = 320), Quality("256k", kbps = 256),
    Quality("192k", kbps = 192), Quality("128k", kbps = 128)
)

data class DownloadRequest(
    val url: String,
    val mode: Mode,
    val quality: Quality,
    val playlist: Boolean,
    val cookies: File?
)

data class UiState(
    val ready: Boolean = false,
    val initError: String? = null,
    val checking: Boolean = false,
    val checkedUrl: String? = null,
    val title: String? = null,
    /** Resolusi tertinggi yang tersedia untuk link terakhir. null = belum diketahui. */
    val maxHeight: Int? = null,
    val phase: Phase = Phase.IDLE,
    val progress: Float = 0f,
    val detail: String = "",
    val errorMessage: String? = null,
    val savedUri: Uri? = null,
    val savedCount: Int = 0,
    // Untuk board download
    val dlMode: Mode = Mode.VIDEO,
    val badge: String = "",
    val boardTitle: String? = null,
    val boardUploader: String? = null,
    /** Ringkasan download terakhir, tampil di dashboard setelah kembali dari board. */
    val lastSummary: String? = null
)

object Engine {
    private const val TAG = "OurVid"
    private const val PROCESS_ID = "ourvid-download"
    private const val PREFS = "ourvid"
    private const val KEY_LAST_UPDATE = "ytdlp_last_update"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var checkJob: Job? = null
    @Volatile private var cancelled = false

    /** Folder hasil: Download/OurVid. */
    fun outputDir(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "OurVid")

    fun cookieFile(ctx: Context) = File(ctx.filesDir, "cookies.txt")

    private val initStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    fun init(ctx: Context) {
        if (!initStarted.compareAndSet(false, true)) return
        scope.launch {
            try {
                YoutubeDL.getInstance().init(ctx)
                FFmpeg.getInstance().init(ctx)
                _state.update { it.copy(ready = true, initError = null) }
                updateYtDlpIfNeeded(ctx)
            } catch (e: Exception) {
                Log.e(TAG, "init gagal", e)
                _state.update { it.copy(initError = e.message ?: "Gagal menyiapkan aplikasi") }
            }
        }
    }

    /** yt-dlp bawaan library sudah lama, jadi diperbarui otomatis (maks. sekali sehari). */
    private fun updateYtDlpIfNeeded(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_UPDATE, 0L)
        if (System.currentTimeMillis() - last < 24L * 3600 * 1000) return
        try {
            YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.STABLE)
            prefs.edit().putLong(KEY_LAST_UPDATE, System.currentTimeMillis()).apply()
        } catch (e: Exception) {
            Log.w(TAG, "update yt-dlp gagal", e)
        }
    }

    /** Ambil info link (judul + resolusi tertinggi) supaya kualitas yang tidak ada bisa dinonaktifkan. */
    fun checkLink(url: String) {
        val clean = url.trim()
        if (clean == _state.value.checkedUrl) return
        checkJob?.cancel()
        if (!clean.startsWith("http")) {
            _state.update { it.copy(checking = false, checkedUrl = null, title = null, maxHeight = null) }
            return
        }
        checkJob = scope.launch {
            delay(600) // tunggu user selesai mengetik / menempel
            while (!_state.value.ready) delay(300)
            _state.update { it.copy(checking = true, title = null, maxHeight = null) }
            try {
                val req = YoutubeDLRequest(clean)
                req.addOption("--no-playlist")
                req.addOption("--no-warnings")
                val cookies = currentCookies
                if (cookies != null && cookies.exists()) req.addOption("--cookies", cookies.absolutePath)
                val info = YoutubeDL.getInstance().getInfo(req)
                val heights = info.formats.orEmpty()
                    .filter { (it.vcodec ?: "none") != "none" && it.height > 0 }
                    .map { it.height }
                _state.update {
                    it.copy(
                        checking = false, checkedUrl = clean,
                        title = info.title,
                        maxHeight = heights.maxOrNull()
                    )
                }
            } catch (e: Exception) {
                // Gagal cek bukan masalah besar: semua kualitas tetap bisa dipilih
                Log.w(TAG, "cek link gagal", e)
                _state.update { it.copy(checking = false, checkedUrl = clean, maxHeight = null) }
            }
        }
    }

    /** Dipakai checkLink agar konten yang butuh login juga bisa dicek. */
    @Volatile var currentCookies: File? = null

    fun resetResult() {
        _state.update { it.copy(phase = Phase.IDLE, progress = 0f, detail = "", errorMessage = null) }
    }

    /** Dari board download kembali ke dashboard (ringkasan + tombol Buka tetap ada). */
    fun backToDashboard() {
        _state.update { it.copy(phase = Phase.IDLE, progress = 0f, detail = "", errorMessage = null) }
    }

    private fun modeName(m: Mode) = when (m) { Mode.VIDEO -> "Video"; Mode.PHOTO -> "Foto"; Mode.AUDIO -> "MP3" }

    fun cancel() {
        cancelled = true
        YoutubeDL.getInstance().destroyProcessById(PROCESS_ID)
    }

    /** Dijalankan dari DownloadService (foreground) supaya tidak mati saat layar dimatikan. */
    suspend fun runDownload(ctx: Context, req: DownloadRequest, onProgress: (Float, String) -> Unit) {
        cancelled = false
        val work = File(ctx.cacheDir, "work").apply { deleteRecursively(); mkdirs() }
        val fresh = _state.value.checkedUrl == req.url.trim()
        _state.update {
            it.copy(
                phase = Phase.DOWNLOADING, progress = 0f, detail = "Menyiapkan…", errorMessage = null, savedUri = null,
                dlMode = req.mode,
                badge = when (req.mode) {
                    Mode.VIDEO -> "VIDEO · ${req.quality.label.uppercase()}"
                    Mode.AUDIO -> "MP3 · ${req.quality.label.uppercase()}"
                    Mode.PHOTO -> "FOTO"
                },
                boardTitle = if (fresh) it.title else null,
                boardUploader = null
            )
        }
        try {
            while (!_state.value.ready) {
                _state.value.initError?.let { throw IllegalStateException(it) }
                delay(300)
            }
            if (req.mode == Mode.PHOTO) {
                runPhotos(req, work, onProgress)
            } else {
                val r = buildRequest(req, work)
                YoutubeDL.getInstance().execute(r, PROCESS_ID) { progress, _, line ->
                    val detail = describe(line, req.mode)
                    val p = if (progress >= 0f) progress else _state.value.progress
                    if (detail != null || progress >= 0f) {
                        _state.update { it.copy(progress = p, detail = detail ?: it.detail) }
                        onProgress(p, detail ?: _state.value.detail)
                    }
                }
            }
            _state.update { it.copy(progress = 100f, detail = "Menyimpan ke Download/OurVid…") }
            val saved = moveToDownloads(work)
            if (saved.isEmpty()) {
                throw IllegalStateException(
                    if (req.mode == Mode.PHOTO) "ERROR: Tidak ada foto atau video di link ini."
                    else "ERROR: Tidak ada video di link ini. Kalau isinya foto, pilih Foto."
                )
            }
            val uri = scan(ctx, saved)
            val summary = if (saved.size > 1) "Selesai · ${saved.size} file ${modeName(req.mode)} tersimpan di Download/OurVid"
            else "Selesai · ${modeName(req.mode)} tersimpan di Download/OurVid"
            _state.update {
                it.copy(
                    phase = Phase.DONE, progress = 100f, detail = "", savedUri = uri, savedCount = saved.size,
                    lastSummary = summary
                )
            }
        } catch (e: Exception) {
            if (cancelled || e is YoutubeDL.CanceledException) {
                _state.update { it.copy(phase = Phase.IDLE, progress = 0f, detail = "") }
            } else {
                Log.e(TAG, "download gagal", e)
                _state.update { it.copy(phase = Phase.ERROR, errorMessage = friendlyError(e.message)) }
            }
        } finally {
            work.deleteRecursively()
        }
    }

    private fun buildRequest(req: DownloadRequest, work: File): YoutubeDLRequest {
        val name = "%(title).150B [%(id)s].%(ext)s"
        val template = if (req.playlist) "${work.absolutePath}/%(playlist_title,uploader|Playlist)s/$name"
        else "${work.absolutePath}/$name"
        return YoutubeDLRequest(req.url.trim()).apply {
            addOption("-o", template)
            addOption("--no-mtime")
            addOption("--windows-filenames")
            addOption("--newline")
            addOption("--retries", "10")
            addOption("--fragment-retries", "10")
            addOption("--concurrent-fragments", "4")
            if (req.playlist) {
                addOption("--yes-playlist")
                addOption("--ignore-errors")
            } else {
                addOption("--no-playlist")
            }
            // Slide foto di postingan Instagram dilewati, bukan menggagalkan seluruh download
            addOption("--ignore-no-formats-error")
            req.cookies?.takeIf { it.exists() }?.let { addOption("--cookies", it.absolutePath) }

            when (req.mode) {
                Mode.AUDIO -> {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "${req.quality.kbps ?: 320}K")
                    addOption("--embed-thumbnail")
                    addOption("--convert-thumbnails", "jpg")
                    addOption("--add-metadata")
                }
                Mode.PHOTO, Mode.VIDEO -> {
                    val h = req.quality.height
                    addOption(
                        "-f",
                        if (h != null) "bv*[height<=$h]+ba/b[height<=$h]/bv*+ba/b" else "bv*+ba/b"
                    )
                    // Utamakan MP4 (H.264/AAC) supaya bisa diputar di semua HP
                    addOption("-S", "res,ext:mp4:m4a")
                    addOption("--merge-output-format", "mp4")
                }
            }
        }
    }

    /**
     * Mode Foto: ambil info postingan (-J), lalu tiap slide:
     * foto -> diunduh langsung dalam ukuran asli, video -> diunduh lewat yt-dlp (MP4).
     */
    private fun runPhotos(req: DownloadRequest, work: File, onProgress: (Float, String) -> Unit) {
        val url = req.url.trim()
        val infoReq = YoutubeDLRequest(url).apply {
            addOption("-J")
            addOption("--no-warnings")
            addOption("--yes-playlist")
            addOption("--ignore-no-formats-error")
            req.cookies?.takeIf { it.exists() }?.let { addOption("--cookies", it.absolutePath) }
        }
        val out = YoutubeDL.getInstance().execute(infoReq, PROCESS_ID, null).out
        val root = org.json.JSONObject(out.substring(out.indexOf('{')))
        val arr = root.optJSONArray("entries")
        val isList = arr != null
        val entries = if (arr != null) (0 until arr.length()).mapNotNull { arr.optJSONObject(it) } else listOf(root)
        if (entries.isEmpty()) return

        val uploader = listOf("channel", "uploader_id", "uploader")
            .map { root.optString(it, "") }.firstOrNull { it.isNotBlank() && it != "null" }
            ?: entries[0].optString("channel", "")
        val caption = (root.optString("description", "").takeIf { it.isNotBlank() && it != "null" }
            ?: entries[0].optString("description", "")).lineSequence().firstOrNull { it.isNotBlank() }?.take(90)
        val title = caption ?: root.optString("title", "").takeIf { it.isNotBlank() && it != "null" }
        val n = entries.size
        _state.update {
            it.copy(
                badge = if (n > 1) "FOTO · $n SLIDE" else "FOTO",
                boardTitle = title ?: it.boardTitle,
                boardUploader = uploader.takeIf { u -> u.isNotBlank() }?.let { u -> "@$u" }
            )
        }
        val base = listOf(uploader, root.optString("display_id", root.optString("id", "post")))
            .filter { it.isNotBlank() && it != "null" }.joinToString("_")
            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "ourvid" }

        entries.forEachIndexed { i, e ->
            if (cancelled) throw YoutubeDL.CanceledException()
            val num = (i + 1).toString().padStart(2, '0')
            val label = if (n > 1) "Slide ${i + 1} dari $n" else "Mengunduh…"
            fun report(frac: Float) {
                val p = ((i + frac.coerceIn(0f, 1f)) / n * 100f)
                _state.update { it.copy(progress = p, detail = label) }
                onProgress(p, label)
            }
            report(0f)
            val formats = e.optJSONArray("formats")
            val hasVideo = formats != null && (0 until formats.length()).any {
                val f = formats.optJSONObject(it)
                f != null && f.optString("vcodec", "none") != "none"
            }
            if (hasVideo) {
                val r = YoutubeDLRequest(url).apply {
                    addOption("-o", "${work.absolutePath}/${base}_$num.%(ext)s")
                    addOption("--no-mtime"); addOption("--newline")
                    if (isList) { addOption("--yes-playlist"); addOption("--playlist-items", "${i + 1}") }
                    addOption("-f", "bv*+ba/b"); addOption("-S", "res,ext:mp4:m4a")
                    addOption("--merge-output-format", "mp4")
                    req.cookies?.takeIf { it.exists() }?.let { addOption("--cookies", it.absolutePath) }
                }
                YoutubeDL.getInstance().execute(r, PROCESS_ID) { progress, _, _ ->
                    if (progress >= 0f) report(progress / 100f)
                }
            } else {
                val img = bestImage(e) ?: return@forEachIndexed
                downloadImage(img, File(work, "${base}_$num")) { report(it) }
            }
            report(1f)
        }
    }

    /** Alamat foto ukuran terbesar dari daftar thumbnails (Instagram menaruh foto aslinya di sini). */
    private fun bestImage(e: org.json.JSONObject): String? {
        val th = e.optJSONArray("thumbnails") ?: return e.optString("thumbnail", "").takeIf { it.startsWith("http") }
        var best: String? = null
        var bestW = -1
        for (k in 0 until th.length()) {
            val t = th.optJSONObject(k) ?: continue
            val u = t.optString("url", "")
            if (!u.startsWith("http")) continue
            val w = t.optInt("width", 0).takeIf { it > 0 } ?: k // tanpa ukuran: yang terakhir dianggap terbesar
            if (w >= bestW) { bestW = w; best = u }
        }
        return best
    }

    private fun downloadImage(url: String, baseFile: File, onFrac: (Float) -> Unit) {
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 20000; readTimeout = 30000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Mobile Safari/537.36")
            setRequestProperty("Referer", "https://www.instagram.com/")
        }
        try {
            if (conn.responseCode !in 200..299) throw java.io.IOException("Unable to download image (${conn.responseCode})")
            val type = conn.contentType.orEmpty()
            val ext = when {
                "png" in type -> "png"
                "webp" in type -> "webp"
                "heic" in type -> "heic"
                else -> "jpg"
            }
            val total = conn.contentLengthLong
            val out = File(baseFile.parentFile, "${baseFile.name}.$ext")
            conn.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        if (cancelled) throw YoutubeDL.CanceledException()
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) onFrac(done.toFloat() / total)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private val itemRegex = Regex("""Downloading item (\d+) of (\d+)""")
    private val speedRegex = Regex("""at\s+([\d.]+\s*\w+/s)""")
    private val etaRegex = Regex("""ETA\s+([\d:]+)""")

    private fun describe(line: String?, mode: Mode): String? {
        if (line.isNullOrBlank()) return null
        itemRegex.find(line)?.let { return "Item ${it.groupValues[1]} dari ${it.groupValues[2]}" }
        return when {
            line.startsWith("[Merger]") -> "Menggabungkan video & suara…"
            line.startsWith("[ExtractAudio]") -> "Mengubah ke MP3…"
            line.startsWith("[EmbedThumbnail]") -> "Memasang cover lagu…"
            line.startsWith("[Metadata]") -> "Menulis info lagu…"
            line.startsWith("[download]") && line.contains("%") -> {
                val speed = speedRegex.find(line)?.groupValues?.get(1)
                val eta = etaRegex.find(line)?.groupValues?.get(1)
                listOfNotNull(speed, eta?.let { "sisa $it" }).joinToString(" · ").ifBlank { null }
            }
            else -> null
        }
    }

    private fun friendlyError(raw: String?): String {
        val msg = raw.orEmpty()
        val errLine = msg.lineSequence().firstOrNull { it.startsWith("ERROR") }?.removePrefix("ERROR:")?.trim()
        return when {
            msg.contains("Unsupported URL", true) -> "Link ini belum didukung."
            msg.contains("Private", true) || msg.contains("login", true) || msg.contains("cookies", true) ->
                "Konten ini butuh login. Pilih file cookies.txt lalu coba lagi."
            msg.contains("Unable to download", true) || msg.contains("network", true) ||
                msg.contains("resolve host", true) -> "Koneksi bermasalah. Cek internet lalu coba lagi."
            !errLine.isNullOrBlank() -> errLine.take(160)
            msg.isNotBlank() -> msg.lineSequence().first().take(160)
            else -> "Download gagal. Coba lagi."
        }
    }

    /** Pindahkan hasil dari folder kerja ke Download/OurVid, tanpa menimpa file yang sudah ada. */
    private fun moveToDownloads(work: File): List<File> {
        val skip = setOf("part", "ytdl", "temp", "tmp")
        val out = outputDir().apply { mkdirs() }
        val result = mutableListOf<File>()
        work.walkTopDown().filter { it.isFile && it.extension.lowercase() !in skip }.forEach { src ->
            val rel = src.parentFile!!.relativeTo(work).path
            val destDir = if (rel.isEmpty()) out else File(out, rel).apply { mkdirs() }
            var dest = File(destDir, src.name)
            var n = 1
            while (dest.exists()) {
                dest = File(destDir, "${src.nameWithoutExtension} ($n).${src.extension}")
                n++
            }
            src.copyTo(dest)
            src.delete()
            result += dest
        }
        return result
    }

    private suspend fun scan(ctx: Context, files: List<File>): Uri? =
        suspendCancellableCoroutine { cont ->
            var remaining = files.size
            var last: Uri? = null
            MediaScannerConnection.scanFile(ctx, files.map { it.absolutePath }.toTypedArray(), null) { _, uri ->
                synchronized(this) {
                    if (uri != null) last = uri
                    remaining--
                    if (remaining == 0 && cont.isActive) cont.resume(last)
                }
            }
        }
}
