package com.jarvis.app.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jarvis.app.JarvisApp
import com.jarvis.core.config.Language
import com.jarvis.core.config.Provider
import com.jarvis.core.config.VoiceProvider
import com.jarvis.core.models.ModelSource
import kotlinx.coroutines.launch

/**
 * Settings (spec 12): exactly three groups — Main Brain, Backup Voice Engine, Language and
 * Connection — with the exact defaults and visibility rules of [SettingsVisibility].
 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = JarvisApp.instance
    val store = app.settings
    var s by remember { mutableStateOf(store.state.value) }
    var brainKey by remember { mutableStateOf("") }
    var voiceKey by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<TestReport?>(null) }
    val scope = rememberCoroutineScope()
    val lists = remember { mutableStateMapOf<String, ListUi>() }
    val modelLists = app.modelLists

    fun listKey(source: ModelSource): String = modelLists.cache.key(source, ModelTargets.baseUrl(source, s))

    fun refresh(source: ModelSource) {
        val base = ModelTargets.baseUrl(source, s)
        val k = modelLists.cache.key(source, base)
        val apiKey = if (ModelTargets.isVoice(source)) store.voiceKeyForFetch(voiceKey) else store.brainKeyForFetch(brainKey)
        // OpenRouter's list is public; every other list needs the key.
        if (apiKey.isBlank() && source != ModelSource.OPENROUTER) {
            lists[k] = (lists[k] ?: ListUi()).copy(loading = false, error = "Enter the API key first, then Refresh.")
            return
        }
        lists[k] = (lists[k] ?: ListUi(modelLists.cached(source, base))).copy(loading = true, error = null)
        scope.launch {
            val r = modelLists.refresh(source, apiKey, base)
            val prev = lists[k] ?: ListUi()
            lists[k] = r.fold(
                { ListUi(cached = it) },
                { prev.copy(loading = false, error = ModelTargets.errorText(it)) },
            )
        }
    }

    /** Shows the cached list; fetches once when none is cached and a key is already stored. */
    fun ensure(source: ModelSource?, keyStored: Boolean) {
        if (source == null) return
        val base = ModelTargets.baseUrl(source, s)
        val k = modelLists.cache.key(source, base)
        if (lists[k] == null) {
            val cached = modelLists.cached(source, base)
            lists[k] = ListUi(cached)
            if (cached == null && (keyStored || source == ModelSource.OPENROUTER)) refresh(source)
        }
    }

    fun voiceSources(): List<ModelSource> =
        listOfNotNull(ModelTargets.stt(s.voiceProvider), ModelTargets.tts(s.voiceProvider), ModelTargets.voice(s.voiceProvider)).distinct()

    val brainSource = ModelTargets.brain(s.provider)
    LaunchedEffect(brainSource, s.brainBaseUrl) { ensure(brainSource, store.hasBrainKey()) }
    LaunchedEffect(s.provider, s.voiceProvider, s.voiceBaseUrl) {
        if (SettingsVisibility.backupVoiceGroup(s)) voiceSources().forEach { ensure(it, store.hasVoiceKey()) }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row { TextButton(onClick = onBack) { Text("‹ Back") } }

        // ---------------------------------------------------------- Group: Main Brain
        GroupTitle("Main Brain")
        Choice("Provider", Provider.entries, s.provider, { it.label }) { s = s.withProvider(it) }
        if (SettingsVisibility.brainBaseUrl(s)) {
            Field("Brain Base URL", s.brainBaseUrl, KeyboardType.Uri) { s = s.copy(brainBaseUrl = it) }
        }
        ModelPicker("Model name", s.modelName, lists[listKey(brainSource)], canFetch = true,
            onChange = { s = s.copy(modelName = it) }, onRefresh = { refresh(brainSource) })
        SecretField("Brain API key", brainKey, store.hasBrainKey()) { brainKey = it }

        // ---------------------------------------------------------- Group: Backup Voice Engine
        if (SettingsVisibility.backupVoiceGroup(s)) {
            GroupTitle("Backup Voice Engine")
            Choice("Voice provider", VoiceProvider.entries, s.voiceProvider, { it.label }) { s = s.withVoiceProvider(it) }
            if (SettingsVisibility.voiceBaseUrl(s)) {
                Field("Voice Base URL", s.voiceBaseUrl, KeyboardType.Uri) { s = s.copy(voiceBaseUrl = it) }
            }
            SecretField("Voice API key", voiceKey, store.hasVoiceKey()) { voiceKey = it }
            val sttSource = ModelTargets.stt(s.voiceProvider)
            val ttsSource = ModelTargets.tts(s.voiceProvider)
            val voiceSource = ModelTargets.voice(s.voiceProvider)
            ModelPicker("STT Model", s.sttModel, lists[listKey(sttSource)], canFetch = true,
                onChange = { s = s.copy(sttModel = it) }, onRefresh = { refresh(sttSource) })
            ModelPicker("TTS Model", s.ttsModel, lists[listKey(ttsSource)], canFetch = true,
                onChange = { s = s.copy(ttsModel = it) }, onRefresh = { refresh(ttsSource) })
            ModelPicker("Voice ID", s.voiceId, voiceSource?.let { lists[listKey(it)] }, canFetch = voiceSource != null,
                onChange = { s = s.copy(voiceId = it) }, onRefresh = { voiceSource?.let { refresh(it) } })
        }

        // ---------------------------------------------------------- Group: Language and Connection
        GroupTitle("Language and Connection")
        Choice("Language", Language.entries, s.language, { it.label }) { s = s.copy(language = it) }
        Button(
            enabled = !testing,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val newBrainKey = brainKey.isNotBlank()
                val newVoiceKey = voiceKey.isNotBlank()
                store.save(s, brainKey, voiceKey)
                brainKey = ""
                voiceKey = ""
                // A newly saved key loads that provider's model list straight away.
                if (newBrainKey) refresh(ModelTargets.brain(s.provider))
                if (newVoiceKey && SettingsVisibility.backupVoiceGroup(s)) voiceSources().forEach { refresh(it) }
                testing = true
                report = null
                scope.launch {
                    report = runCatching { ConnectionTester(app.brains, store).run() }.getOrElse {
                        TestReport(com.jarvis.core.brain.ConnectionResult(false, it.message ?: "test failed"), null, "")
                    }
                    testing = false
                }
            },
        ) { Text("Save & Test Connection") }
        if (testing) CircularProgressIndicator()
        report?.let { r ->
            ResultLine("Brain (HTTP)", r.http.ok, r.http.detail)
            r.webSocket?.let { ResultLine("Gemini Live WebSocket", it.ok, it.detail) }
            if (r.spoken.isNotBlank()) Text(r.spoken, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun GroupTitle(t: String) {
    Spacer(Modifier.height(8.dp))
    Text(t, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun <T> Choice(label: String, options: List<T>, selected: T, name: (T) -> String, onSelect: (T) -> Unit) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        options.forEach { o ->
            FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(name(o)) })
        }
    }
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type), modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SecretField(label: String, value: String, stored: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        supportingText = { if (stored) Text("Stored securely in the Android Keystore. Type to replace.") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ResultLine(name: String, ok: Boolean, detail: String) {
    Text("$name: ${if (ok) "OK" else "FAILED"} — $detail", color = if (ok) Color(0xFF69F0AE) else MaterialTheme.colorScheme.error)
}
