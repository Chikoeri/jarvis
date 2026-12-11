package com.jarvis.app.ui.chat

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.service.SessionBus
import com.jarvis.app.ui.PermissionState
import com.jarvis.app.ui.Requirement
import com.jarvis.app.ui.SessionStarter
import com.jarvis.app.ui.avatar.Avatar
import com.jarvis.app.ui.rememberMissingRequirements
import kotlinx.coroutines.launch

/** The main screen (spec 11.2.2): a chat-style conversation with the avatar; everything else is under Settings. */
@Composable
fun ChatScreen(
    onOpenSettings: () -> Unit,
    onToggleSession: () -> Unit,
    onRequestRuntime: (Array<String>) -> Unit,
) {
    val chat by SessionBus.chat.collectAsState()
    val active by SessionBus.active.collectAsState()
    val step by SessionBus.step.collectAsState()
    val missing by rememberMissingRequirements()
    val listState = rememberLazyListState()
    LaunchedEffect(chat.size) { if (chat.isNotEmpty()) listState.animateScrollToItem(chat.size - 1) }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Jarvis", style = MaterialTheme.typography.titleLarge, color = Color.White, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenSettings) { Text("Settings") }
        }
        missing.forEach { r -> Banner(r, onRequestRuntime) }
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            Avatar(Modifier.size(150.dp))
        }
        step?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterHorizontally)) }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(chat) { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (line.fromUser) Arrangement.End else Arrangement.Start) {
                    Text(
                        line.text,
                        color = if (line.fromUser) Color.Black else Color.White,
                        modifier = Modifier
                            .widthIn(max = 290.dp)
                            .background(if (line.fromUser) MaterialTheme.colorScheme.primary else Color(0xFF151515), RoundedCornerShape(18.dp))
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(72.dp)
                    .background(if (active) Color(0xFFD32F2F) else MaterialTheme.colorScheme.primary, CircleShape)
                    .clickable(onClick = onToggleSession),
                contentAlignment = Alignment.Center,
            ) { Text(if (active) "End" else "Talk", color = if (active) Color.White else Color.Black) }
        }
    }
}

@Composable
private fun Banner(r: Requirement, onRequestRuntime: (Array<String>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Text(
        r.title,
        color = Color.Black,
        fontSize = 13.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .background(Color(0xFFFFD54F), RoundedCornerShape(10.dp))
            .clickable {
                when {
                    r == Requirement.SCREEN_CAPTURE -> scope.launch { SessionStarter.grantProjectionAppOp() }
                    r.runtimePermissions.isNotEmpty() -> onRequestRuntime(r.runtimePermissions)
                    else -> PermissionState.settingsIntent(context, r)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
            .padding(10.dp),
    )
}
