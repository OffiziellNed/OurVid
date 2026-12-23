package com.offiziellned.ourvid.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.offiziellned.ourvid.Engine
import com.offiziellned.ourvid.Mode
import com.offiziellned.ourvid.Phase
import com.offiziellned.ourvid.R
import com.offiziellned.ourvid.UiState
import kotlinx.coroutines.delay

/**
 * Board download (layar penuh): jenis (Video/Foto/MP3), judul konten, progres 0–100%.
 * Setelah selesai, otomatis kembali ke dashboard.
 */
@Composable
fun DownloadBoard(state: UiState) {
    val done = state.phase == Phase.DONE
    val error = state.phase == Phase.ERROR

    LaunchedEffect(done) {
        if (done) {
            delay(1800)
            Engine.backToDashboard()
        }
    }

    val heading = when {
        done -> "Download selesai"
        error -> "Download gagal"
        state.dlMode == Mode.PHOTO -> "Mengunduh foto"
        state.dlMode == Mode.AUDIO -> "Mengunduh MP3"
        else -> "Mengunduh video"
    }
    val icon = when (state.dlMode) {
        Mode.PHOTO -> R.drawable.ic_photo
        Mode.AUDIO -> R.drawable.ic_music
        Mode.VIDEO -> R.drawable.ic_video
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(OV.Bg)
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.logo), contentDescription = null, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(10.dp))
            Text(heading, fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = OV.Muted)
        }

        Spacer(Modifier.weight(1f))

        Box(
            Modifier
                .size(148.dp)
                .clip(RoundedCornerShape(32.dp))
                .background(OV.Surface)
                .border(1.dp, OV.Line, RoundedCornerShape(32.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(painterResource(icon), null, tint = OV.Yellow, modifier = Modifier.size(64.dp))
        }

        if (state.badge.isNotBlank()) {
            Text(
                state.badge,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(OV.Selected)
                    .border(1.dp, OV.Yellow, RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = OV.Yellow,
                letterSpacing = 0.5.sp
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                state.boardTitle ?: "Mengambil info…",
                fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, color = OV.Cream,
                textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 27.sp
            )
            state.boardUploader?.let {
                Text(it, fontFamily = Outfit, fontSize = 14.sp, color = OV.Muted)
            }
        }

        Spacer(Modifier.weight(1f))

        when {
            done -> Column(
                Modifier.fillMaxWidth().padding(bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(OV.Yellow), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_check), null, tint = OV.Bg, modifier = Modifier.size(28.dp))
                }
                Text("Selesai · 100%", fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = OV.Cream)
                Text(
                    if (state.savedCount > 1) "${state.savedCount} file tersimpan di Download/OurVid" else "Tersimpan di Download/OurVid",
                    fontFamily = Outfit, fontSize = 14.sp, color = OV.Muted
                )
                Text("Kembali ke dashboard…", fontFamily = Outfit, fontSize = 13.sp, color = OV.Copyright)
            }
            error -> Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(painterResource(R.drawable.ic_alert), null, tint = OV.Yellow, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(state.errorMessage ?: "Download gagal. Coba lagi.", fontFamily = Outfit, fontSize = 15.sp, color = OV.Cream)
                }
                BigButton("Kembali", filled = true) { Engine.backToDashboard() }
            }
            else -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Text(
                        state.detail.ifBlank { "Mengunduh…" },
                        fontFamily = Outfit, fontSize = 14.sp, color = OV.Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    Text(
                        "${state.progress.toInt().coerceIn(0, 100)}%",
                        fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 40.sp, color = OV.Yellow
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(OV.Surface)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth((state.progress / 100f).coerceIn(0f, 1f))
                            .height(12.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(OV.Yellow)
                    )
                }
                Spacer(Modifier.height(10.dp))
                BigButton("Batal", filled = false) { Engine.cancel() }
            }
        }
    }
}

@Composable
private fun BigButton(label: String, filled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(shape)
            .background(if (filled) OV.Yellow else OV.Bg)
            .border(2.dp, OV.Yellow, shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 18.sp,
            color = if (filled) OV.Bg else OV.Yellow
        )
    }
}
