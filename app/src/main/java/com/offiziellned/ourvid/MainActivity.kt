package com.offiziellned.ourvid

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.offiziellned.ourvid.ui.ActivationScreen
import com.offiziellned.ourvid.ui.Dashboard
import com.offiziellned.ourvid.ui.OV
import com.offiziellned.ourvid.ui.Splash
import com.offiziellned.ourvid.ui.extractUrl

class MainActivity : ComponentActivity() {

    private var sharedLink by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        Engine.init(applicationContext)
        if (savedInstanceState == null) handleShare(intent)
        setContent {
            OurVidRoot(sharedLink = sharedLink, onSharedConsumed = { sharedLink = null })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** Link yang di-share dari aplikasi lain (YouTube, Instagram, TikTok, …). */
    private fun handleShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            extractUrl(intent.getStringExtra(Intent.EXTRA_TEXT))?.let { sharedLink = it }
        }
    }
}

@Composable
private fun OurVidRoot(sharedLink: String?, onSharedConsumed: () -> Unit) {
    val state by Engine.state.collectAsStateWithLifecycle()
    val license by License.state.collectAsStateWithLifecycle()
    var splashShown by rememberSaveable { mutableStateOf(false) }

    // splash -> (kode belum aktif? layar aktivasi) -> dashboard
    val screen = when {
        !splashShown || license is LicenseState.Checking -> "splash"
        license is LicenseState.Locked -> "activation"
        state.ready || state.initError != null -> "dashboard"
        else -> "splash"
    }

    Box(Modifier.fillMaxSize().background(OV.Bg)) {
        Crossfade(targetState = screen, animationSpec = tween(450), label = "screen") { s ->
            when (s) {
                "dashboard" -> Dashboard(
                    state = state,
                    expiryLabel = (license as? LicenseState.Active)?.let { License.formatExpiry(it.expiresAt) },
                    sharedLink = sharedLink,
                    onSharedConsumed = onSharedConsumed
                )
                "activation" -> ActivationScreen(initialMessage = (license as? LicenseState.Locked)?.message)
                else -> Splash(waiting = splashShown) { splashShown = true }
            }
        }
    }
}
