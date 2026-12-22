package com.liquidplayer.app

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import com.liquidplayer.app.ui.AppRoot
import com.liquidplayer.app.ui.theme.Accents
import com.liquidplayer.app.ui.theme.LiquidPlayerTheme

class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // AndroidX handles the edge-to-edge backport on Android 10; wrap it anyway so a ROM
        // with a broken window implementation can never crash the launch screen.
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
            )
            WindowCompat.setDecorFitsSystemWindows(window, false)
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
        }

        val app = application as LiquidApp
        setContent {
            val settings by app.settings.state.collectAsState()
            LiquidPlayerTheme(accent = Accents[settings.accentIndex.coerceIn(0, Accents.lastIndex)]) {
                AppRoot(app = app)
            }
        }
    }
}
