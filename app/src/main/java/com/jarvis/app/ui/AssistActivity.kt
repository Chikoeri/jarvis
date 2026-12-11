package com.jarvis.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jarvis.app.service.SessionBus
import com.jarvis.app.service.SessionService
import com.jarvis.app.ui.avatar.Avatar
import com.jarvis.app.ui.theme.JarvisTheme

/**
 * The assistant sheet: opened by the system assistant gesture / side key (ACTION_ASSIST,
 * VOICE_COMMAND) and by the Quick Settings tile. It starts a session at once and shows the avatar.
 * When a task moves into another app, the sheet closes and the floating bubble takes over.
 */
class AssistActivity : ComponentActivity() {

    private lateinit var starter: SessionStarter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        starter = SessionStarter(this) { msg -> SessionBus.onJarvisText(msg) }
        if (savedInstanceState == null) starter.start()
        setContent {
            JarvisTheme {
                val step by SessionBus.step.collectAsState()
                val running by SessionBus.taskRunning.collectAsState()
                val chat by SessionBus.chat.collectAsState()
                LaunchedEffect(running) { if (running) finish() }
                Box(Modifier.fillMaxSize().clickable { finish() }, contentAlignment = Alignment.BottomCenter) {
                    Column(
                        Modifier.fillMaxWidth()
                            .background(Color.Black, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                            .clickable(enabled = false) {}
                            .navigationBarsPadding()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Avatar(Modifier.size(120.dp))
                        Text(chat.lastOrNull()?.text ?: step ?: "", color = Color.White)
                        TextButton(onClick = { SessionService.end(this@AssistActivity); finish() }) {
                            Text("End", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}
