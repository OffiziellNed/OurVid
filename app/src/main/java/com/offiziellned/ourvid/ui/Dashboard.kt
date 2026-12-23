package com.offiziellned.ourvid.ui

import android.Manifest
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.offiziellned.ourvid.AUDIO_QUALITIES
import com.offiziellned.ourvid.DownloadRequest
import com.offiziellned.ourvid.DownloadService
import com.offiziellned.ourvid.Engine
import com.offiziellned.ourvid.License
import com.offiziellned.ourvid.LicenseState
import com.offiziellned.ourvid.Mode
import com.offiziellned.ourvid.Phase
import com.offiziellned.ourvid.Quality
import com.offiziellned.ourvid.R
import com.offiziellned.ourvid.UiState
import com.offiziellned.ourvid.VIDEO_QUALITIES

@Composable
fun Dashboard(state: UiState, license: LicenseState, sharedLink: String?, onSharedConsumed: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var link by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(Mode.VIDEO) }
    var qIndex by rememberSaveable { mutableIntStateOf(0) }
    var playlist by rememberSaveable { mutableStateOf(false) }
    var hasCookies by remember { mutableStateOf(Engine.cookieFile(ctx).exists()) }
    var showActivation by remember { mutableStateOf(false) }
    // true = kotak aktivasi dibuka dari tombol Download (setelah aktif, download langsung jalan)
    var activationFromDownload by remember { mutableStateOf(false) }
    var showSubscription by remember { mutableStateOf(false) }

    LaunchedEffect(hasCookies) { Engine.currentCookies = if (hasCookies) Engine.cookieFile(ctx) else null }
    LaunchedEffect(sharedLink) {
        if (sharedLink != null) {
            link = sharedLink
            onSharedConsumed()
        }
    }
    LaunchedEffect(link) { Engine.checkLink(link) }

    val qualities = if (mode == Mode.AUDIO) AUDIO_QUALITIES else VIDEO_QUALITIES
    val infoFresh = state.checkedUrl != null && state.checkedUrl == link.trim()
    fun isAvailable(q: Quality): Boolean {
        if (mode != Mode.VIDEO) return true
        val h = q.height ?: return true
        val max = state.maxHeight ?: return true
        return !infoFresh || h <= max
    }
    val anyUnavailable = qualities.any { !isAvailable(it) }
    LaunchedEffect(anyUnavailable, mode, state.maxHeight) {
        if (!isAvailable(qualities[qIndex])) qIndex = 0
    }

    val downloading = state.phase == Phase.DOWNLOADING

    val cookiePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.openInputStream(uri)!!.use { input ->
                    Engine.cookieFile(ctx).outputStream().use { input.copyTo(it) }
                }
                hasCookies = true
            }.onFailure { toast(ctx, "File cookies tidak bisa dibaca") }
        }
    }

    fun launchDownload() {
        Engine.resetResult()
        DownloadService.start(
            ctx,
            DownloadRequest(
                url = link.trim(),
                mode = mode,
                quality = qualities[qIndex],
                playlist = playlist,
                cookies = if (hasCookies) Engine.cookieFile(ctx) else null
            )
        )
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Build.VERSION.SDK_INT <= 28 && !granted(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            toast(ctx, "Izin penyimpanan dibutuhkan untuk menyimpan file")
        } else {
            launchDownload()
        }
    }

    fun startWithPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT <= 28 && !granted(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            needed += Manifest.permission.WRITE_EXTERNAL_STORAGE
        }
        if (Build.VERSION.SDK_INT >= 33 && !granted(ctx, Manifest.permission.POST_NOTIFICATIONS)) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isEmpty()) launchDownload() else permLauncher.launch(needed.toTypedArray())
    }

    // Tap Download: kalau HP belum aktif, minta kode dulu. Setelah kode benar, download langsung jalan.
    fun onDownload() {
        if (license is LicenseState.Active) startWithPermissions()
        else { activationFromDownload = true; showActivation = true }
    }

    // Tap bintang: belum aktif -> kotak aktivasi; sudah aktif -> board langganan
    fun onStar() {
        if (license is LicenseState.Active) showSubscription = true
        else { activationFromDownload = false; showActivation = true }
    }

    if (showSubscription && license is LicenseState.Active) {
        SubscriptionDialog(license = license, onDismiss = { showSubscription = false })
    }

    if (showActivation) {
        ActivationDialog(
            initialMessage = (license as? LicenseState.Locked)?.message,
            initialCode = License.storedCode(ctx),
            onDismiss = { showActivation = false },
            onActivated = {
                showActivation = false
                if (activationFromDownload) startWithPermissions() else showSubscription = true
            }
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(OV.Bg)
            .systemBarsPadding()
            .imePadding()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp)
    ) {
        // Bagian atas. Hanya bisa digeser kalau layar HP sangat pendek.
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Header(active = license is LicenseState.Active, onStar = { onStar() }, onOpenFolder = { openDownloads(ctx) })

            Text(
                "Mau simpan apa hari ini?",
                fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 24.sp,
                color = OV.Cream, lineHeight = 28.sp
            )

            LinkCard(
                link = link,
                onLinkChange = { link = it },
                onPaste = {
                    val text = clipboard.getText()?.text.orEmpty()
                    val url = extractUrl(text) ?: text.trim()
                    if (url.isBlank()) toast(ctx, "Clipboard kosong") else link = url
                },
                helper = when {
                    link.isBlank() -> null
                    state.checking -> "Mengecek link…"
                    infoFresh && state.title != null -> state.title
                    else -> null
                }
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(OV.Surface)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SegButton("Video", R.drawable.ic_video, mode == Mode.VIDEO) { mode = Mode.VIDEO; qIndex = 0 }
                SegButton("Foto", R.drawable.ic_photo, mode == Mode.PHOTO) { mode = Mode.PHOTO; qIndex = 0 }
                SegButton("MP3", R.drawable.ic_music, mode == Mode.AUDIO) { mode = Mode.AUDIO; qIndex = 0 }
            }

            if (mode == Mode.PHOTO) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Foto", fontFamily = Outfit, fontSize = 13.sp, color = OV.Muted)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(OV.Surface)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painterResource(R.drawable.ic_photo), null, tint = OV.Yellow, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Ukuran asli (JPG) · semua slide ikut", fontFamily = Outfit, fontSize = 14.sp, color = OV.Cream)
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Kualitas", fontFamily = Outfit, fontSize = 13.sp, color = OV.Muted)
                    Spacer(Modifier.weight(1f))
                    if (mode == Mode.VIDEO && state.checking && link.isNotBlank()) {
                        Text("mengecek…", fontFamily = Outfit, fontSize = 12.sp, color = OV.Muted)
                    } else if (anyUnavailable) {
                        Box(
                            Modifier
                                .size(width = 14.dp, height = 10.dp)
                                .dashedBorder(OV.Faint, 4.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("tidak tersedia di video ini", fontFamily = Outfit, fontSize = 12.sp, color = OV.Muted)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    qualities.forEachIndexed { i, q ->
                        QualityChip(q.label, selected = i == qIndex, enabled = isAvailable(q)) { qIndex = i }
                    }
                }
            }

            OptionsCard(
                playlist = playlist,
                onPlaylist = { playlist = it },
                hasCookies = hasCookies,
                onPickCookies = { cookiePicker.launch(arrayOf("text/plain", "text/*", "*/*")) },
                onClearCookies = {
                    Engine.cookieFile(ctx).delete()
                    hasCookies = false
                }
            )
        }

        Spacer(Modifier.height(10.dp))

        StatusCard(state, onOpenFile = { openFile(ctx, state.savedUri) }, onDismiss = { Engine.resetResult() })

        Spacer(Modifier.height(10.dp))

        MainButton(
            downloading = downloading,
            enabled = downloading || (link.isNotBlank() && state.ready),
            onClick = { if (downloading) Engine.cancel() else onDownload() }
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Header(active: Boolean, onStar: () -> Unit, onOpenFolder: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.logo), contentDescription = null, modifier = Modifier.size(40.dp))
        Spacer(Modifier.width(10.dp))
        Text("OurVid", fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = OV.Cream)
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(OV.Surface)
                .clickable(role = Role.Button, onClick = onStar)
                .semantics { contentDescription = if (active) "Langganan aktif" else "Aktivasi OurVid" },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painterResource(if (active) R.drawable.ic_star_filled else R.drawable.ic_star),
                contentDescription = null,
                tint = if (active) OV.Yellow else OV.Muted,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(OV.Surface)
                .clickable(role = Role.Button, onClickLabel = "Buka folder hasil download", onClick = onOpenFolder)
                .semantics { contentDescription = "Buka folder hasil download" },
            contentAlignment = Alignment.Center
        ) {
            Icon(painterResource(R.drawable.ic_folder), contentDescription = null, tint = OV.Yellow, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun LinkCard(link: String, onLinkChange: (String) -> Unit, onPaste: () -> Unit, helper: String?) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(OV.Surface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Link video, foto, atau lagu", fontFamily = Outfit, fontSize = 13.sp, color = OV.Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(OV.Bg)
                    .border(1.dp, OV.Line, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (link.isEmpty()) {
                    Text("https://", fontFamily = Outfit, fontSize = 15.sp, color = OV.Faint)
                }
                BasicTextField(
                    value = link,
                    onValueChange = onLinkChange,
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = Outfit, fontSize = 15.sp, color = OV.Cream),
                    cursorBrush = SolidColor(OV.Yellow),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Link video atau lagu" }
                )
            }
            if (link.isNotEmpty()) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, OV.ButtonLine, RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) { onLinkChange("") }
                        .semantics { contentDescription = "Hapus link" },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(painterResource(R.drawable.ic_close), null, tint = OV.Yellow, modifier = Modifier.size(18.dp))
                }
            } else {
                Row(
                    Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(OV.Yellow)
                        .clickable(role = Role.Button, onClick = onPaste)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painterResource(R.drawable.ic_paste), null, tint = OV.Bg, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Tempel", fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = OV.Bg)
                }
            }
        }
        Text(
            helper ?: "YouTube · Instagram · TikTok · X · Facebook",
            fontFamily = Outfit, fontSize = 12.sp,
            color = if (helper != null) OV.Cream else OV.Muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RowScope.SegButton(label: String, icon: Int, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .weight(1f)
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) OV.Yellow else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val c = if (selected) OV.Bg else OV.Cream
        Icon(painterResource(icon), null, tint = c, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c)
    }
}

@Composable
private fun RowScope.QualityChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    var m = Modifier
        .weight(1f)
        .height(44.dp)
        .clip(shape)
    m = when {
        !enabled -> m.dashedBorder(OV.Line, 12.dp)
        selected -> m.background(OV.Selected).border(1.5.dp, OV.Yellow, shape)
        else -> m.background(OV.Surface)
    }
    Box(
        m.clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { if (!enabled) contentDescription = "$label, tidak tersedia" },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontFamily = Outfit, fontWeight = FontWeight.Medium, fontSize = 14.sp,
            color = when {
                !enabled -> OV.Faint
                selected -> OV.Yellow
                else -> OV.Cream
            },
            textDecoration = if (enabled) null else TextDecoration.LineThrough
        )
    }
}

@Composable
private fun OptionsCard(
    playlist: Boolean,
    onPlaylist: (Boolean) -> Unit,
    hasCookies: Boolean,
    onPickCookies: () -> Unit,
    onClearCookies: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(OV.Surface)
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        OptionRow("Satu playlist / profil penuh", divider = true) {
            Box(
                Modifier
                    .size(width = 52.dp, height = 32.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (playlist) OV.Yellow else OV.Bg)
                    .toggleable(value = playlist, role = Role.Switch, onValueChange = onPlaylist)
                    .semantics { contentDescription = "Download satu playlist atau profil penuh" }
                    .padding(3.dp),
                contentAlignment = if (playlist) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(if (playlist) OV.Bg else OV.KnobOff)
                )
            }
        }
        OptionRow("Login (cookies.txt)", divider = true) {
            if (hasCookies) {
                SmallButton("cookies.txt ✕", onClick = onClearCookies)
            } else {
                SmallButton("Pilih file", onClick = onPickCookies)
            }
        }
        OptionRow("Simpan ke", divider = false) {
            Text("Download/OurVid", fontFamily = Outfit, fontSize = 14.sp, color = OV.Muted)
        }
    }
}

@Composable
private fun OptionRow(label: String, divider: Boolean, trailing: @Composable () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontFamily = Outfit, fontSize = 15.sp, color = OV.Cream, modifier = Modifier.weight(1f))
            trailing()
        }
        if (divider) Box(Modifier.fillMaxWidth().height(1.dp).background(OV.Divider))
    }
}

@Composable
private fun SmallButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, OV.ButtonLine, RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontFamily = Outfit, fontSize = 14.sp, color = OV.Yellow)
    }
}

@Composable
private fun StatusCard(state: UiState, onOpenFile: () -> Unit, onDismiss: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(OV.Surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
    ) {
        when {
            state.initError != null && state.phase == Phase.IDLE ->
                IconLine(R.drawable.ic_alert, "Gagal menyiapkan aplikasi: ${state.initError}")
            !state.ready && state.phase == Phase.IDLE ->
                IconLine(R.drawable.ic_clock, "Menyiapkan mesin download… (sekali di awal)")
            state.phase == Phase.DOWNLOADING -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.title ?: "Mengunduh…",
                        fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = OV.Cream,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${state.progress.toInt()}%",
                        fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = OV.Yellow
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(OV.Bg)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth((state.progress / 100f).coerceIn(0f, 1f))
                            .height(8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(OV.Yellow)
                    )
                }
                Text(
                    state.detail.ifBlank { "Mengunduh…" },
                    fontFamily = Outfit, fontSize = 12.sp, color = OV.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            state.phase == Phase.DONE -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(OV.Yellow),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(R.drawable.ic_check), null, tint = OV.Bg, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Selesai", fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = OV.Cream)
                        Text(
                            if (state.savedCount > 1) "${state.savedCount} file tersimpan di Download/OurVid"
                            else "Tersimpan di Download/OurVid",
                            fontFamily = Outfit, fontSize = 12.sp, color = OV.Muted
                        )
                    }
                    SmallButton("Buka", onClick = onOpenFile)
                }
            }
            state.phase == Phase.ERROR -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_alert), null, tint = OV.Yellow, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        state.errorMessage ?: "Download gagal.",
                        fontFamily = Outfit, fontSize = 13.sp, color = OV.Cream,
                        maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    SmallButton("Tutup", onClick = onDismiss)
                }
            }
            state.lastSummary != null -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(OV.Yellow),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(R.drawable.ic_check), null, tint = OV.Bg, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        state.lastSummary, fontFamily = Outfit, fontSize = 13.sp, color = OV.Cream,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    SmallButton("Buka", onClick = onOpenFile)
                }
            }
            else -> IconLine(R.drawable.ic_clock, "Tempel link lalu tap Download")
        }
    }
}

@Composable
private fun IconLine(icon: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, tint = OV.Yellow, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, fontFamily = Outfit, fontSize = 14.sp, color = OV.Muted)
    }
}

@Composable
private fun MainButton(downloading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(shape)
            .background(if (downloading) Color.Transparent else OV.Yellow)
            .border(BorderStroke(2.dp, OV.Yellow), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val c = if (downloading) OV.Yellow else OV.Bg
        Icon(painterResource(R.drawable.ic_download), null, tint = c, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            if (downloading) "Batal" else "Download",
            fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = c
        )
    }
}

// ---------- helper ----------

private val urlRegex = Regex("""https?://\S+""")

fun extractUrl(text: String?): String? = text?.let { urlRegex.find(it)?.value?.trimEnd('.', ',', ')') }

private fun granted(ctx: Context, perm: String) =
    ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

private fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

private fun openDownloads(ctx: Context) {
    runCatching {
        ctx.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { toast(ctx, "Buka aplikasi File, lalu folder Download/OurVid") }
}

private fun openFile(ctx: Context, uri: Uri?) {
    if (uri == null) {
        openDownloads(ctx)
        return
    }
    runCatching {
        val type = ctx.contentResolver.getType(uri) ?: "*/*"
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure { openDownloads(ctx) }
}
