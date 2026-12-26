package com.asterfall.accountbook

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.asterfall.accountbook.domain.repository.SettingsRepository
import com.asterfall.accountbook.domain.repository.ThemeMode
import com.asterfall.accountbook.feature.capture.requestCatchUp
import com.asterfall.accountbook.navigation.AppNavHost
import com.asterfall.accountbook.navigation.PendingActions
import com.asterfall.accountbook.navigation.pendingAction
import com.asterfall.accountbook.ui.theme.AccountBookTheme
import dagger.hilt.android.AndroidEntryPoint
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var settings: SettingsRepository

    private val actions by viewModels<PendingActions>()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        accept(intent)
    }

    private fun accept(incoming: Intent) {
        setIntent(Intent())
        incoming.pendingAction()?.let(actions::enqueue)
    }

    override fun onStart() {
        super.onStart()
        applicationContext.requestCatchUp()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) accept(intent) else setIntent(Intent())
        setContent {
            val themes = remember { settings.observeTheme() }
            val mode by themes.collectAsStateWithLifecycle(ThemeMode.SYSTEM)
            val dark = when (mode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(style, style)
            }
            AccountBookTheme(dark) { AppNavHost(mode, ::applyThemeMode, actions) }
        }
    }

    private fun applyThemeMode(mode: ThemeMode) {
        lifecycleScope.launch {
            try {
                settings.setTheme(mode)
            } catch (_: IOException) {
                Toast.makeText(this@MainActivity, R.string.theme_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
