package com.offiziellned.ourvid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.offiziellned.ourvid.License
import com.offiziellned.ourvid.LicenseState
import com.offiziellned.ourvid.R

/**
 * Board langganan (tap bintang kuning): paket yang dibeli (mis. 30 hari) dan sisa hari.
 * Sisa hari dihitung dari jam server, dan diperbarui ke server setiap board dibuka.
 */
@Composable
fun SubscriptionDialog(license: LicenseState.Active, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var updating by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        License.refresh(ctx)
        updating = false
    }

    val remaining = License.remainingDays(ctx, license.expiresAt)
    val total = license.durationDays
    val fraction = if (remaining != null && total != null && total > 0) (remaining.toFloat() / total).coerceIn(0f, 1f) else 1f

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(OV.Bg)
                .border(1.dp, OV.Line, RoundedCornerShape(24.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.size(56.dp).clip(CircleShape).background(OV.Yellow),
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(R.drawable.ic_star_filled), null, tint = OV.Bg, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text("Subscribe", fontFamily = Outfit, fontSize = 14.sp, color = OV.Muted)
            Text(
                License.packageLabel(total),
                fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 34.sp, color = OV.Yellow
            )

            Spacer(Modifier.height(18.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(OV.Surface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (remaining == null) {
                    Text(
                        "Aktif selamanya",
                        fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = OV.Cream
                    )
                } else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("Sisa waktu", fontFamily = Outfit, fontSize = 14.sp, color = OV.Muted, modifier = Modifier.weight(1f))
                        Text(
                            "$remaining hari",
                            fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = OV.Cream
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(OV.Bg)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(fraction)
                                .height(10.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(OV.Yellow)
                        )
                    }
                    license.expiresAt?.let {
                        Text(
                            "Berlaku sampai ${License.formatDate(it)}",
                            fontFamily = Outfit, fontSize = 13.sp, color = OV.Muted
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                if (updating) "Memperbarui dari server…" else "Dihitung dari waktu server, bukan jam HP.",
                fontFamily = Outfit, fontSize = 12.sp, color = OV.Muted, textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(16.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(OV.Yellow)
                    .clickable(role = Role.Button, onClick = onDismiss),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Tutup", fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OV.Bg)
            }
        }
    }
}
