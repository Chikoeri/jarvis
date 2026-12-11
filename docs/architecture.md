# Jarvis architecture

## Modules

| Module | Plugin | Contents |
|---|---|---|
| `:core` | Android library | brain clients, agent loop, action schema / validator / executor, observation model, voice pipeline, root shell, key vault, assets (`action_schema.json`, `system_prompt.txt`) |
| `:app` | Android application | Compose UI (chat main screen, Settings, assistant sheet, avatar), Accessibility Service, screen capture, session foreground service, floating bubble, Quick Settings tile |

## Brain / hands split

```
 owner's voice ──> AudioCapture (16 kHz, AEC, NS, VAD 700 ms)
                      │
         ┌────────────┴─────────────┐
  Gemini Live                  other providers
  realtimeInput (PCM 16 kHz)   SttClient (ElevenLabs / Custom Audio API) ──> transcript
         │                              │
         └───────────> BrainProvider <──┘           (direct HTTPS / WSS to the provider)
                           │ one validated Action per turn (ActionValidator + action_schema.json)
                           v
                       AgentLoop ── ScreenObserver (AccessibilityObserver: tree + flags + JPEG)
                           │
                           v
                      ActionExecutor ── ScreenHands (Accessibility Service: node actions, dispatchGesture)
                                     └─ RootShell (su -c, logged with exit code)
                           │
  reply audio: Gemini serverContent 24 kHz PCM ──> AudioPlayer (AudioTrack stream) ──> avatar mouth
               or TtsClient (streamed, first-chunk playback) ──┘
```

## Agent loop

1. Observe once at task start (interface tree of all windows, window flags, screenshot at most 540 px long
   edge, JPEG quality 50, normalized to at most 24 KB of text).
2. Plan: `BrainProvider.plan(goal, observation, last 8 steps)` returns exactly one validated action.
3. Terminal actions end the task: `finish` (only when no error dialog is visible), `ask_user` and
   `pause_for_user` (OTP, payment, CAPTCHA, security screens) end with `NEEDS_USER`.
4. Irreversible actions get one spoken confirmation.
5. Act through the single executor; every action returns `ok`, `error`, data and an observation delta.
6. Verify: re-observe after every state-changing action; passive actions skip it. A success outcome next to an
   error dialog is turned into a failure.
7. `final: true` plus a successful verification ends the task after one round-trip (fast path).
8. Stop: `DONE`, `NEEDS_USER`, `MAX_STEPS` (25), `FAILED` (unreachable brain or three consecutive failures),
   `CANCELLED` (stop word or the bubble's Stop button). Every stop is spoken.

## Action schema

`core/src/main/assets/action_schema.json` (JSON Schema 2020-12): an envelope `{action, params, final, expect,
thought}` with a `oneOf` discriminated on `action`, and one `$defs` entry per action holding its parameters.
`ActionSchema` derives the OpenAI-style `tools` list and Gemini `functionDeclarations` from this file at
runtime; no provider has its own list. `ActionType` holds only the executor's dispatch keys and the passive
flag, and `ActionValidator` refuses to start if it and the schema ever disagree.

## Providers

| Provider | Class | Transport |
|---|---|---|
| Gemini Live | `GeminiLiveClient` | `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key={KEY}` |
| OpenAI | `OpenAiClient` | `https://api.openai.com/v1/chat/completions` |
| OpenRouter | `OpenRouterClient` | `https://openrouter.ai/api/v1/chat/completions` |
| Custom | `CustomClient` | `{BRAIN_BASE_URL}/chat/completions`, suffix appended verbatim |

## Root escalation path

Accessibility first; root where it cannot reach. `RootShell.probe()` runs once per session (`id -u` through
`su -c`), the answer is cached, every command is logged with its exit code, and an unavailable root is
reported as a failed action with that reason.

## Security

API keys: Android Keystore AES-256-GCM, aliases `brain_api_key` and `voice_api_key`, ciphertext in the shared
preferences file `jarvis_vault.xml`, excluded from cloud backup and device transfer
(`app/src/main/res/xml/data_extraction_rules.xml`, `backup_rules.xml`). Keys are redacted from every error text.

## Session lifecycle

On demand only: the session service (foreground types microphone + mediaProjection) starts when the owner
activates Jarvis and stops on goodbye, 20 s of silence, or the Stop / End controls. It is not sticky and is
never started at boot. The Gemini Live socket is opened per session and closed when it ends.
