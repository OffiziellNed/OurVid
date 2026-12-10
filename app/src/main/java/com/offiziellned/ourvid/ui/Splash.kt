package com.offiziellned.ourvid.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.offiziellned.ourvid.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Logo muncul pelan (fade + sedikit membesar). [onShown] dipanggil setelah animasi masuk selesai.
 * Kalau mesin download belum siap (pembukaan pertama), logo berdenyut pelan sampai siap.
 */
@Composable
fun Splash(waiting: Boolean, onShown: () -> Unit) {
    val alpha = remember { Animatable(0f) }
    val scale = remember { Animatable(0.82f) }

    LaunchedEffect(Unit) {
        launch { alpha.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
        scale.animateTo(1f, tween(700, easing = FastOutSlowInEasing))
        delay(700)
        onShown()
    }
    LaunchedEffect(waiting) {
        if (waiting) {
            delay(1400)
            alpha.animateTo(0.55f, infiniteRepeatable(tween(800), RepeatMode.Reverse))
        }
    }

    Box(Modifier.fillMaxSize().background(OV.Bg), contentAlignment = Alignment.Center) {
        Image(
            painter = painterResource(R.drawable.logo),
            contentDescription = "OurVid",
            modifier = Modifier
                .size(104.dp)
                .graphicsLayer {
                    this.alpha = alpha.value
                    scaleX = scale.value
                    scaleY = scale.value
                }
        )
    }
}
