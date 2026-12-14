package io.github.dobdaniel1.merchantpos

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.dobdaniel1.merchantpos.data.AndroidPosStore
import io.github.dobdaniel1.merchantpos.data.HttpSwitchApi
import io.github.dobdaniel1.merchantpos.ui.PosApp
import io.github.dobdaniel1.merchantpos.ui.PosTheme
import io.github.dobdaniel1.merchantpos.ui.PosViewModel
import io.github.dobdaniel1.merchantpos.ui.Screen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = AndroidPosStore(applicationContext)
        setContent {
            val vm = viewModel { PosViewModel(store, { HttpSwitchApi(it) }, BuildConfig.DEFAULT_SWITCH_URL) }
            val screen by vm.screen.collectAsStateWithLifecycle()
            val cardOnScreen = screen is Screen.Card
            // No screenshots, screen recording or recent-apps thumbnail while card data is on screen.
            LaunchedEffect(cardOnScreen) {
                if (cardOnScreen) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            PosTheme { PosApp(screen, vm, debug = BuildConfig.DEBUG) }
        }
    }
}
