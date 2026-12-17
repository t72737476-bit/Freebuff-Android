package app.rofscit.freebuff

import android.app.Application
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import app.rofscit.freebuff.ui.App
import app.rofscit.freebuff.ui.theme.FreebuffTheme

class FreebuffApp : Application()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge-to-edge sederhana lewat core-ktx (tanpa library tambahan).
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.parseColor("#141615")
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.parseColor("#141615")
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            FreebuffTheme {
                App()
            }
        }
    }
}
