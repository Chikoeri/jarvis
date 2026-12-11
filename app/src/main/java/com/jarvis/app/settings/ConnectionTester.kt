package com.jarvis.app.settings

import com.jarvis.core.brain.BrainFactory
import com.jarvis.core.brain.ConnectionResult
import com.jarvis.core.brain.GeminiLiveClient
import com.jarvis.core.brain.HttpClients
import com.jarvis.core.config.Language
import com.jarvis.core.config.Provider
import com.jarvis.core.voice.AudioPlayer
import com.jarvis.core.voice.TtsClient

/** Result of Save & Test Connection: the HTTP round-trip and, for Gemini Live, the WebSocket handshake. */
data class TestReport(
    val http: ConnectionResult,
    val webSocket: ConnectionResult?,
    val spoken: String,
)

/**
 * Save & Test Connection (spec 12.4.4 / 12.4.5): a real round-trip to the selected brain provider;
 * for Gemini Live additionally a real WebSocket handshake reported separately. The result is spoken:
 * through Gemini's native voice for Gemini Live, through the backup voice engine otherwise.
 */
class ConnectionTester(private val factory: BrainFactory, private val store: SettingsStore) {

    suspend fun run(): TestReport {
        val cfg = store.brainConfig()
        val brain = factory.create(store::brainConfig)
        val http = brain.testConnection()
        val player = AudioPlayer()
        try {
            if (cfg.provider == Provider.GEMINI_LIVE) {
                val ws = (brain as GeminiLiveClient).handshake()
                val spoken = sentence(cfg.language, http, ws)
                if (ws.ok) {
                    // speak the result over a second real Live session, native 24 kHz audio
                    brain.handshake(sayText = spoken) { pcm ->
                        player.begin(GeminiLiveClient.OUTPUT_SAMPLE_RATE)
                        player.write(pcm)
                    }
                    player.awaitDrain(15_000)
                    return TestReport(http, ws, spoken)
                }
                // No Live socket means no Gemini voice: speak through the backup voice engine if a voice key is stored.
                val viaTts = if (store.hasVoiceKey()) runCatching { TtsClient(HttpClients.shared, store::voiceConfig, player).speak(spoken) }.isSuccess else false
                return TestReport(http, ws, spoken + if (viaTts) "" else " (not spoken: Gemini Live is unreachable and no voice key is stored)")
            }
            val spoken = sentence(cfg.language, http, null)
            val spokenResult = runCatching { TtsClient(HttpClients.shared, store::voiceConfig, player).speak(spoken) }
            val suffix = spokenResult.exceptionOrNull()?.let { " (voice engine: ${it.message})" }.orEmpty()
            return TestReport(http, null, spoken + suffix)
        } finally {
            player.release()
            brain.close()
        }
    }

    private fun sentence(lang: Language, http: ConnectionResult, ws: ConnectionResult?): String {
        val fa = lang == Language.PERSIAN
        val h = if (http.ok) (if (fa) "اتصال به مدل برقرار است." else "The brain connection works.")
        else (if (fa) "اتصال به مدل ناموفق بود." else "The brain connection failed.")
        val w = when {
            ws == null -> ""
            ws.ok -> if (fa) " اتصال زنده جمینای برقرار شد." else " The Gemini Live handshake succeeded."
            else -> if (fa) " اتصال زنده جمینای ناموفق بود." else " The Gemini Live handshake failed."
        }
        return h + w
    }
}
