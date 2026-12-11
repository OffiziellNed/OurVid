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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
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
import com.offiziellned.ourvid.License
import com.offiziellned.ourvid.R
import kotlinx.coroutines.launch
import java.util.Locale

/** Layar "Masukkan kode aktivasi", tampil sebelum dashboard kalau HP belum punya kode yang berlaku. */
@Composable
fun ActivationScreen(initialMessage: String?) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf("") }
    var busy by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf(initialMessage) }

    fun submit() {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            error = License.activate(ctx, code)
            busy = false
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(OV.Bg)
            .systemBarsPadding()
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(1f))
        Image(painterResource(R.drawable.logo), contentDescription = "OurVid", modifier = Modifier.size(80.dp))
        Spacer(Modifier.height(20.dp))
        Text(
            "Aktivasi OurVid",
            fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, color = OV.Cream
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Masukkan kode aktivasi yang kamu dapat dari Offiziell Ned.",
            fontFamily = Outfit, fontSize = 14.sp, color = OV.Muted, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(OV.Surface)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Kode aktivasi", fontFamily = Outfit, fontSize = 13.sp, color = OV.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(OV.Bg)
                        .border(1.dp, if (error != null) OV.Yellow else OV.Line, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (code.isEmpty()) {
                        Text("OV-XXXX-XXXX-XXXX", fontFamily = Outfit, fontSize = 17.sp, color = OV.Faint, letterSpacing = 1.sp)
                    }
                    BasicTextField(
                        value = code,
                        onValueChange = { code = it.uppercase(Locale.ROOT).take(24) },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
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
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(painterResource(R.drawable.ic_paste), null, tint = OV.Yellow, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Tempel", fontFamily = Outfit, fontSize = 14.sp, color = OV.Yellow)
                }
            }
            if (error != null) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(painterResource(R.drawable.ic_alert), null, tint = OV.Yellow, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(error!!, fontFamily = Outfit, fontSize = 13.sp, color = OV.Cream)
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        val enabled = !busy && code.isNotBlank()
        Row(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .alpha(if (enabled || busy) 1f else 0.5f)
                .clip(RoundedCornerShape(18.dp))
                .background(OV.Yellow)
                .clickable(enabled = enabled, role = Role.Button) { submit() },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (busy) "Mengecek kode…" else "Aktifkan",
                fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = OV.Bg
            )
        }

        Spacer(Modifier.weight(1f))
        Text(
            "Satu kode bisa dipakai di 2 HP.",
            fontFamily = Outfit, fontSize = 12.sp, color = OV.Muted, textAlign = TextAlign.Center
        )
        Text(
            "© Offiziell Ned",
            modifier = Modifier.padding(top = 8.dp),
            fontFamily = Outfit, fontSize = 13.sp, color = OV.Copyright
        )
    }
}
