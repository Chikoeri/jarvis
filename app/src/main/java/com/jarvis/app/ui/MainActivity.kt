package com.jarvis.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.jarvis.app.JarvisApp
import com.jarvis.app.service.SessionBus
import com.jarvis.app.settings.SettingsScreen
import com.jarvis.app.ui.chat.ChatScreen
import com.jarvis.app.ui.theme.JarvisTheme

class MainActivity : ComponentActivity() {

    private lateinit var starter: SessionStarter
    private val runtimeLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        JarvisApp.permissionsChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        starter = SessionStarter(this) { msg -> SessionBus.onJarvisText(msg) }
        setContent {
            JarvisTheme {
                var settings by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = settings) { settings = false }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    if (settings) {
                        Box(Modifier.statusBarsPadding()) { SettingsScreen(onBack = { settings = false }) }
                    } else {
                        ChatScreen(
                            onOpenSettings = { settings = true },
                            onToggleSession = { starter.toggle() },
                            onRequestRuntime = { runtimeLauncher.launch(it) },
                        )
                    }
                }
            }
        }
    }

}
