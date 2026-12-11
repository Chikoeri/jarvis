# Jarvis

Full-Access Native Voice Agent for one rooted Samsung Galaxy A15 (Android 14, One UI).
Native Kotlin + Jetpack Compose. The owner speaks a goal; Jarvis observes the real screen, decides one
action at a time with a cloud model, performs it, verifies the result and continues until the task is done.

## Brain and hands

- **Brain**: a cloud language model called directly from the app over HTTPS / WSS through the provider's
  own API. There is no intermediate machine of any kind between the phone and the provider.
  Four providers behind one interface (`core/.../brain/BrainProvider.kt`):
  Gemini Live (default, bidirectional WebSocket with native audio), OpenAI, OpenRouter and a Custom
  OpenAI-compatible endpoint (`{BRAIN_BASE_URL}/chat/completions`).
- **Hands**: the Jarvis Accessibility Service (`app/.../accessibility/JarvisAccessibilityService.kt`) reads
  the interface tree of every window and acts with node actions and `dispatchGesture`; MediaProjection
  provides the screenshot; `RootShell` (`core/.../root/RootShell.kt`) runs `su -c` for what accessibility
  cannot reach.

## The loop

`core/.../loop/AgentLoop.kt`: observe -> plan -> act -> verify, exactly one action per iteration,
`MAX_STEPS = 25`, rolling history of the last 8 iterations plus the goal, five honestly spoken stop
conditions (`DONE`, `NEEDS_USER`, `MAX_STEPS`, `FAILED`, `CANCELLED`), stop words `بسه` / `stop`,
success suppression when an error dialog is on screen, protected-window (FLAG_SECURE / black frame)
handling, single-step fast path (`final: true`), passive actions that skip re-observation, and a step
log with non-network timing.

## The action schema

One JSON Schema file, `core/src/main/assets/action_schema.json`, defines all 61 actions. One validator
(`core/.../action/ActionValidator.kt`) is the only path from a provider reply to an `Action`; invalid
replies are rejected and returned to the model as a structured error. One executor
(`core/.../action/ActionExecutor.kt`) dispatches every action through an exhaustive `when`, so an action
without an implementation does not compile. The system prompt is the asset
`core/src/main/assets/system_prompt.txt`.

## Provider abstraction

`BrainProvider.plan(goal, observation, history)`, `converse(utterance, context)`, `stream(...)` and
`testConnection()`. The three HTTPS providers share `ChatCompletionsClient` (function calling through
`tools`, SSE streaming parsed as soon as one complete action object has arrived). `GeminiLiveClient` keeps
one socket per voice session: `realtimeInput` (16 kHz PCM microphone audio and screen frames),
`serverContent` (24 kHz native audio), `toolCall` / `toolResponse`. The model name, base URLs and keys
are read from Settings on every request.

## Root escalation

`RootShell` probes `su` once per session, caches the answer, runs every command as `su -c <command>`,
returns stdout, stderr and exit code, and logs every command with its exit code to
`files/root_commands.log` and logcat. When root is unavailable the action fails with that reason. Root is
used for settings writes, toggles, files outside scoped storage, package installs, force-stop sweeps,
key events and the protected-window flag probe; `shell_root` exposes it to the model directly.

## Voice

`core/.../voice/`: `AudioCapture` (AudioRecord 16 kHz mono, AcousticEchoCanceler, NoiseSuppressor, VAD
with a 700 ms end-of-utterance window), `AudioPlayer` (streaming AudioTrack, live amplitude for lip-sync
and barge-in), `BargeInDetector`, `SttClient` and `TtsClient` (ElevenLabs or Custom Audio API, used only
when the brain is not Gemini Live), `VoiceSession` (on-demand session; stop words, spoken goodbye and
20 s of silence end it).

## Build

```
./scripts/verify_contract.sh
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
```

The contract gate also runs automatically before every module's `preBuild` and every unit-test task,
and as the first step of `.github/workflows/build.yml`. Signing for CI comes from the secrets
`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEYSTORE_KEY_ALIAS`, `KEYSTORE_KEY_PASSWORD`; local debug builds
use the default debug signing. No keystore file is in the repository.

## Install

`adb install -r app/build/outputs/apk/debug/app-debug.apk`, open Jarvis, tap each banner to grant its
permission, enable the Accessibility Service, enter the keys in Settings and tap Save & Test Connection.
Start a session from the Quick Settings tile, the assistant gesture / side key, or the Talk button.

## Interpretations

1. **`:core` is an Android library module.** The spec calls `core` "pure Kotlin logic", but its contents
   (AudioRecord capture, Android Keystore, the assets directory `core/src/main/assets`) need Android APIs,
   so `:core` uses the `com.android.library` plugin. Its logic is still unit-tested on the JVM
   (`:core:test`).
2. **The spec document is not stored in the repository.** The contract gate scans the entire repository;
   the spec itself necessarily contains every forbidden pattern, so a copy at the repository root would make
   the gate fail permanently. The most literal reading that satisfies Section 10 (gate passes, no bypass,
   no exclusion beyond `.git/`, `build/`, `.gradle/`) is to keep the spec outside the repository. It is kept
   next to it (outside the repository directory) as `jarvis_greenfield_build_spec.md`.
3. **Documentation describes forbidden items indirectly.** README and `docs/` never spell the forbidden
   patterns; they describe them in other words (for example "hotword engine", "intermediate machine",
   "the platform's built-in recognizer and speech synthesizer").
4. **The gate does not match itself.** `scripts/verify_contract.sh` stores each pattern as adjacent quoted
   fragments that bash joins into the exact pattern at run time, so the script's own text never contains a
   pattern. Matching is case-insensitive; the hotword pattern is a whole-word match (`\b...\b`); every other
   pattern is a plain substring (`grep -F`), so `*.` in the hosting-domain pattern is literal. The gate also
   checks file and directory paths, so an empty forbidden directory is caught too.
5. **System prompt location.** The spec names `assets/system_prompt.txt`; it lives in the core module's
   assets directory, `core/src/main/assets/system_prompt.txt`, next to `action_schema.json`, and is packaged
   into the APK's `assets/system_prompt.txt`.
6. **Build order numbering.** "START HERE" refers to "Section 12 (Build order)"; the build order is Section 15
   and was followed. The acceptance criteria are in Section 14.
7. **Model choice per provider (since 1.1.0).** Nothing forces a model. After a key is saved (and on Refresh),
   Settings loads the provider's real model list and the owner picks from a searchable list or types any id.
   Each provider keeps its own choice (`model_name.<PROVIDER>`). `models/gemini-3.8-live` (spec 12.1) is only the
   starting value before the owner chooses; nothing replaces the owner's choice and there is no automatic switch
   to another model when a request fails.
8. **Assistant gesture / side key.** Activation through the system assistant gesture or side key is an
   activity that handles `ACTION_ASSIST` and `VOICE_COMMAND` (the assistant sheet, `AssistActivity`); One UI's
   side key can be set to open it. A full voice-interaction service was not built because Android requires such a
   service to also declare an on-device recognition service, which spec 8 rules out.
9. **Floating avatar as an activation point.** An always-visible floating avatar outside a session would be a
   background presence (spec F-4 / 8.5.1). The floating bubble therefore exists while a session runs a task; the
   main screen avatar, the assistant sheet, the tile and the Talk button start sessions.
10. **FLAG_SECURE detection through window flags.** The accessibility API does not expose window layout flags.
   On every foreground-window change the Accessibility Service triggers a root read of the focused window's
   flags (`dumpsys window windows`, parsed for `SECURE`), cached so per-step observation cost is unchanged.
   In addition every capture is checked for an all-black frame. Either signal withholds the frame,
   announces it once, and the loop works from the interface text; a protected surface with no interface text
   is handed over to the owner (`NEEDS_USER`).
11. **MediaProjection consent.** Android 14 requires a capture consent per projection session. Jarvis sets the
   `PROJECT_MEDIA` app-op through root so the consent is granted without a dialog; the Screen capture banner does
   this on tap. If capture is refused, the session still runs and observations carry no screenshot
   (`screenshot` then reports the reason instead of pretending).
12. **"The model could not recover" (FAILED).** Three consecutive failed steps (failed actions, rejected schema
   replies, or a finish rejected because of an error dialog) end the task with `FAILED`
   (`LoopConstants.MAX_CONSECUTIVE_FAILURES`). A brain that cannot be reached ends it at once.
13. **Error dialog detection** looks for dialog-class containers and the system crash / not-responding dialog
   ids, and error wording inside them (English and Persian). It only decides whether a success claim may be
   reported; it never decides what to do.
14. **Spoken confirmation for irreversible actions.** `delete_file` and root commands that remove files,
   uninstall packages, format storage or factory-reset require one spoken confirmation. In the backup voice
   path the owner's spoken reply is judged by the model (`CONFIRMATION_CHECK`, JSON answer); in Gemini Live the
   model asks over its native voice and repeats the identical call only when the owner approves.
15. **Speech in Gemini Live mode.** Everything Jarvis says during a Live session is spoken by Gemini's native
   voice: loop messages are delivered inside the next `toolResponse` (`say_to_owner`) or as a client turn.
16. **STT/TTS model defaults are starting values for both voice providers.** `scribe_v1`, `eleven_flash_v2_5` and
   the default voice id are the values before the owner chooses; STT model, TTS model and Voice ID are kept per
   voice provider and can be picked from the provider's list (ElevenLabs `/v1/models`, `/v1/voices`; Custom Audio
   API `{Voice Base URL}/models`) or typed. ElevenLabs does not list its speech-to-text models in `/v1/models`, so
   when none is listed the STT id is typed. The Custom Audio API uses OpenAI-compatible `/audio/transcriptions`
   and `/audio/speech` under the Voice Base URL; it has no standard voice-list endpoint, so its Voice ID is typed.
17. **Barge-in threshold** is `BargeInDetector.BARGE_IN_THRESHOLD = 0.06` RMS, 1.6x above the playback level, for
   160 ms. These are starting values; calibration on the Galaxy A15 was not possible here.
18. **Actions with a manual fallback.** When a runtime permission is missing, `send_sms` opens the messages
   composer and taps Send, `add_calendar_event` opens the pre-filled event editor, and `call` tries root before
   opening the dialer; the outcome says which path ran so the loop can finish the step on screen.
19. **Device toggles** (`toggle`, `set_setting`, `set_ringtone`, `press_key` for non-global keys) use root
   commands (`svc`, `cmd`, `settings`, `input keyevent`), because these are protected settings on Android 14.
20. **Signing.** `app/build.gradle.kts` signs with the CI keystore when the `KEYSTORE_*` environment variables
   point at a decoded keystore; otherwise the default debug signing is used, as required for local debug builds.
21. **minSdk = targetSdk = compileSdk = 34**, because the only target is the Galaxy A15 on Android 14.
22. **Non-network step time and heap** are measured and logged per step (`StepLog`, tag `JarvisStep`); the
   150 ms / 200 MB budgets can only be confirmed on the device.
23. **Observation size budget.** The 24 KB limit applies to the normalized observation text (package, flags,
   focused field, node list; `ObservationNormalizer.MAX_OBSERVATION_BYTES`). The JPEG screenshot travels as a
   separate image part, bounded by its own 540 px / quality 50 budget.
24. **Merged permission.** The APK also lists `com.jarvis.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`; it is
   added automatically by the AndroidX core library's manifest, not declared by Jarvis, and grants nothing.
25. **Model lists (1.1.0).** Endpoints: Gemini `GET v1beta/models` (all pages via `pageToken`, key in the
   `x-goog-api-key` header rather than the query string so it never appears in a URL; only models whose
   `supportedGenerationMethods` contain `bidiGenerateContent` are shown, because the Gemini client is Live-only),
   OpenAI `GET /v1/models`, OpenRouter `GET /api/v1/models`, Custom `GET {Brain Base URL}/models` (Bearer).
   The last list per provider (and per base URL) is cached in `jarvis_model_lists`; a failed fetch shows
   `HTTP <code>: <reason>` and keeps the cached list.

## Live provider tests

`core/src/test/java/com/jarvis/core/live/` holds tests that call the real providers. They are skipped unless
Gradle runs with `-Pjarvis.live=true`, so normal builds and CI never need a key:

```
./gradlew :core:testDebugUnitTest -Pjarvis.live=true --tests 'com.jarvis.core.live.*'
```

Providers whose key the network attaches on the wire (Gemini, NVIDIA) run with a placeholder; OpenAI,
OpenRouter, ElevenLabs and Groq read `JARVIS_LIVE_OPENAI_KEY`, `JARVIS_LIVE_OPENROUTER_KEY`,
`JARVIS_LIVE_ELEVENLABS_KEY`, `JARVIS_LIVE_GROQ_KEY` and are skipped when the variable is absent.

Gemini Live with no key in Settings: the client mints a single-use ephemeral token over REST
(`POST v1alpha/auth_tokens`, where the network attaches the key) and opens
`...v1alpha.GenerativeService.BidiGenerateContentConstrained?access_token=...`. With a key it uses the exact
`...v1beta...BidiGenerateContent?key=...` endpoint as before. In the build sandbox the network forwards only
the `101` status line of a WebSocket upgrade to the Gemini host it attaches the key for, so the live test
opens that socket directly (`LiveNetwork.liveSocketHttp`) with the ephemeral token; no key is in the code.

## تغییرات ۱.۱.۰

- انتخاب مدل آزاد شد: بعد از ذخیرهٔ کلید (و با دکمهٔ Refresh) فهرست واقعی مدل‌های همان ارائه‌دهنده بارگذاری
  می‌شود و مدل را خودتان از یک فهرست قابل جست‌وجو انتخاب می‌کنید یا هر شناسه‌ای را دستی می‌نویسید.
- برای Gemini Live، OpenAI، OpenRouter و Custom (پیش‌فرض `https://integrate.api.nvidia.com/v1`) و برای STT، TTS و
  Voice ID موتور صوتی پشتیبان (ElevenLabs و Custom Audio API).
- هر ارائه‌دهنده انتخاب خودش را نگه می‌دارد؛ هیچ مدلی تحمیل نمی‌شود و هیچ جایگزینی خودکار به مدل دیگر وجود ندارد.
- اگر دریافت فهرست شکست بخورد، کد HTTP و دلیل آن نمایش داده می‌شود و آخرین فهرست ذخیره‌شده باقی می‌ماند.
- نسخه: `1.1.0` (versionCode 2).
