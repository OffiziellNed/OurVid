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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.offiziellned.ourvid.License
import com.offiziellned.ourvid.R
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Kotak "Aktivasi OurVid" yang muncul saat tap Download kalau HP belum punya kode yang berlaku.
 * [onActivated] dipanggil setelah kode benar, supaya download langsung jalan.
 */
@Composable
fun ActivationDialog(initialMessage: String?, initialCode: String?, onDismiss: () -> Unit, onActivated: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf(initialCode.orEmpty()) }
    var busy by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf(initialMessage) }

    fun submit() {
        if (busy || code.isBlank()) return
        busy = true
        error = null
        scope.launch {
            val err = License.activate(ctx, code)
            busy = false
            if (err == null) onActivated() else error = err
        }
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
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
            Image(painterResource(R.drawable.logo), contentDescription = null, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(12.dp))
            Text("Aktivasi OurVid", fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, color = OV.Cream)
            Spacer(Modifier.height(6.dp))
            Text(
                "Masukkan kode aktivasi dari Offiziell Ned untuk mulai download.",
                fontFamily = Outfit, fontSize = 14.sp, color = OV.Muted, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(18.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(OV.Surface)
                        .border(1.dp, if (error != null) OV.Yellow else OV.Line, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (code.isEmpty()) {
                        Text("OV-XXXX-XXXX-XXXX", fontFamily = Outfit, fontSize = 16.sp, color = OV.Faint, letterSpacing = 1.sp)
                    }
                    BasicTextField(
                        value = code,
                        onValueChange = { code = it.uppercase(Locale.ROOT).take(24) },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                            color = OV.Cream, letterSpacing = 1.sp
                        ),
                        cursorBrush = SolidColor(OV.Yellow),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Kode aktivasi" }
                    )
                }
                Row(
                    Modifier
                        .height(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, OV.ButtonLine, RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) {
                            clipboard.getText()?.text?.trim()?.let { if (it.isNotEmpty()) code = it.uppercase(Locale.ROOT).take(24) }
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painterResource(R.drawable.ic_paste), null, tint = OV.Yellow, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Tempel", fontFamily = Outfit, fontSize = 14.sp, color = OV.Yellow)
                }
            }

            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Icon(painterResource(R.drawable.ic_alert), null, tint = OV.Yellow, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(error!!, fontFamily = Outfit, fontSize = 13.sp, color = OV.Cream)
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.5.dp, OV.ButtonLine, RoundedCornerShape(16.dp))
                        .clickable(enabled = !busy, role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Nanti", fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = OV.Cream)
                }
                val enabled = !busy && code.isNotBlank()
                Box(
                    Modifier
                        .weight(1.4f)
                        .height(54.dp)
                        .alpha(if (enabled || busy) 1f else 0.5f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(OV.Yellow)
                        .clickable(enabled = enabled, role = Role.Button) { submit() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (busy) "Mengecek…" else "Aktifkan",
                        fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OV.Bg
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Satu kode bisa dipakai di beberapa HP sesuai paket.",
                fontFamily = Outfit, fontSize = 12.sp, color = OV.Muted.copy(alpha = 0.85f), textAlign = TextAlign.Center
            )
        }
    }
}
