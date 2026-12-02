package dev.squeeze.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.Keep
import dev.squeeze.app.ui.SqueezeScreen
import dev.squeeze.app.ui.theme.SqueezeTheme

class MainActivity : ComponentActivity() {
    @get:Keep
    internal val viewModel: SqueezeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            ingestIntent(intent)
        }

        setContent {
            SqueezeTheme(useDynamicColor = viewModel.prefs.useDynamicColor) {
                SqueezeScreen(vm = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ingestIntent(intent)
    }

    private fun ingestIntent(intent: Intent?) {
        if (intent == null) return
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(extractParcelableUri(intent))
            Intent.ACTION_SEND_MULTIPLE -> extractParcelableUriList(intent)
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            viewModel.addUris(uris, fromExternalShare = true)
        }
    }

    @Suppress("DEPRECATION")
    private fun extractParcelableUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    @Suppress("DEPRECATION")
    private fun extractParcelableUriList(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
}
