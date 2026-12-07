# JARVIS — GREENFIELD BUILD SPEC

## START HERE

**What this document is.** This is the complete build guide for an Android app called Jarvis. It is written for an AI coding agent that is starting from an empty repository and knows nothing about this project. Everything you need is in this document. Nothing outside this document is in scope.

**Who it is for.** You — the coding agent. You will read this document top to bottom, then build the app exactly as described.

**How to use it.** Read the whole document once before writing any code. Then follow Section 12 ("Build order") step by step. Every requirement in this document is testable. Section 11 lists 45 acceptance criteria; each one tells you what must be true, where it must live, and how to prove it.

**What you deliver at the end.** A working Android app, built from source, that produces an installable APK for one specific phone (Samsung Galaxy A15, Android 14). Not a design document. Not a folder of code that "should work". A green build and an APK that installs and runs.

**One rule above all others.** This document is closed. Build what is written here. Do not add features, do not remove requirements, do not simplify, do not "improve" the design. If something is unclear, implement the most literal reading of it and write down what you decided in `README.md`. If something cannot be done exactly as written, implement it as close as the platform allows, write down why in `README.md`, and list it as a blocker in your final report. You never have permission to delete a requirement.

---

## 1. WHAT YOU ARE BUILDING

Jarvis is a voice assistant that operates an Android phone the way a human hand would — any task, in any app, with no predefined command list.

The user speaks a goal out loud. Jarvis thinks about it, performs the steps on the real phone screen, looks at the result of each step, and keeps going until the task is done. The user only talks and watches.

Think of it this way. A desktop AI agent has its own computer: a screen it can see, tools it can use, work it can do on that machine. Jarvis is the same kind of agent, except its computer is the user's phone. The phone is Jarvis's own workstation. It lives there, it sees that screen, and it works on it as its own.

Jarvis also has a face. While the user talks to it, a small animated character appears on screen — it listens, thinks, speaks, and its mouth moves in time with its voice. While Jarvis is working inside another app, a small floating bubble stays visible so the user can see what step it is on and can stop it at any time.

**Tagline:** Full-Access Native Voice Agent.

**The action list in Section 7 is a floor, not a ceiling.** Any task a human can do on this phone, in any app — including full web browsing in Chrome, multi-step web flows, filling forms, and navigating accounts up to the manual OTP or payment step — is in scope. A capability not being named in this document does not exclude it. The loop in Section 4 is the mechanism, and it applies to every app and every task.

---

## 2. GLOSSARY

Short definitions of the technical terms used in this document. If you already know a term, skip it.

- **Accessibility Service** — an Android system service that lets an app read the screen's interface tree (every button, text field, and label) and perform taps, swipes, and typing on behalf of the user. This is how Jarvis "sees" and "touches" other apps.
- **MediaProjection** — Android's screen-capture API. It gives Jarvis a real screenshot of the phone screen.
- **Root** — full administrative control of the Android system, obtained by unlocking the phone's bootloader and installing a superuser tool. A rooted phone can run commands as the system user (`su`), which reaches places a normal app cannot.
- **APK** — the installable package file for an Android app. This is the final deliverable.
- **Gradle** — the build system for Android projects. It compiles the code and produces the APK.
- **WebSocket** — a two-way, always-open network connection between the app and a server. Unlike a normal HTTP request, both sides can send data at any moment. Jarvis uses it for live audio with Gemini.
- **PCM** — raw, uncompressed digital audio. 16 kHz mono PCM means 16,000 samples per second, one channel.
- **VAD** — Voice Activity Detection. A small algorithm that decides "the user is speaking" versus "the user has stopped speaking".
- **Keystore** — Android's secure hardware-backed storage for secrets. Keys stored there are encrypted and cannot be read out of the device.
- **Function calling** — a way of asking a language model to reply with a structured JSON object that names an action and its parameters, instead of free text. Jarvis uses this for every decision.
- **Observation** — a snapshot of the phone screen: the interface tree, the window flags, and a screenshot. Jarvis takes one before and after every action.
- **Step** — one iteration of the agent loop: observe, plan, act, verify.

---

## 3. PREREQUISITES

### 3.1 On the computer

- **Android Studio** (latest stable) with the Android SDK installed.
- **JDK 17** (bundled with recent Android Studio).
- **Android SDK Platform 34** (Android 14) and the matching build tools.
- **Git**.
- A terminal.

### 3.2 On the phone

- **Samsung Galaxy A15 running Android 14 (One UI).** This is the only target device.
- **Developer Options enabled:** Settings → About phone → Software information → tap "Build number" seven times.
- **USB debugging enabled:** Settings → Developer options → USB debugging.
- **The phone is rooted**, with a working `su` binary. Root is a sanctioned capability in this product, not a workaround.
- A USB cable to connect the phone to the computer.

### 3.3 What you do not need

- No server, no cloud account, no hosting, no database.
- No Google Play developer account.
- No other device.

---

## 4. DEPLOYMENT REALITY — FIXED FACTS

These are not assumptions. They are the operating conditions, and they must be reflected in the code, the manifest, and the build configuration.

1. **Single device.** The app is installed on exactly one phone: Samsung Galaxy A15, Android 14 (One UI). No other device, no other manufacturer, no other Android version is a target.
2. **Single user.** One person, the owner. There is no account system, no sign-up, no multi-user support, no profile switching.
3. **Never distributed.** The app is never published, never uploaded to Google Play or any store, never shared, never handed to any other person. It is a personal sideload.
4. **The phone is rooted.** Root access is available and is a sanctioned capability escalation path. Use it when the Accessibility Service cannot reach what the task requires.
5. **Consequence of 1–4.** Every design decision that exists only to serve public distribution, untrusted users, or hostile environments is out of scope and must not be built. See Section 5.4.

---

## 5. ARCHITECTURE

### 5.1 Two parts, one process boundary

Jarvis has a **brain** and **hands**.

- **Brain** — a cloud language model, called directly from the app over HTTPS/WSS through the provider's official API. The model does all the understanding, planning, and decision-making.
- **Hands** — the Android Accessibility Service (reading the screen and performing gestures) plus root shell escalation for what accessibility cannot do.

There is **no server, no relay, no backend, no Vercel, no proxy, no middleman**. The app talks to the cloud providers itself. The agent loop runs inside the app.

### 5.2 The strict rule — applies to every line of code

1. Do not use hardcoded `if/else` keyword matching, fixed command lists, regex intent parsers, or any dummy offline logic for understanding requests. Not anywhere, not as a fallback, not as a "fast path", not temporarily.
2. Every user intent, every navigation decision, and every next step must be decided dynamically by the connected model through structured JSON function calling, inside the observe → plan → act → verify loop of Section 6.
3. The AI connection is mandatory. Jarvis does not work offline and must never silently fall back to fixed commands.
4. If the AI is unreachable, Jarvis says so out loud and stops. It does not degrade, does not guess, and does not retry into a local heuristic.

### 5.3 Native Kotlin, hard requirement

- Native **Kotlin** with **Jetpack Compose**. No Flutter, no React Native, no cross-platform framework, no WebView-based UI.
- The Accessibility Service is the interaction layer: it parses the live interface tree of any foreground app through `AccessibilityNodeInfo` and acts through `dispatchGesture`.
- Screen capture for the "eyes" uses **MediaProjection**, not accessibility-only text.

### 5.4 Forbidden from the start

These things must never be built. They are not "removed later" — they are never created. The contract gate in Section 10 checks for them automatically.

| # | Never build | Why |
|---|---|---|
| F-1 | Any server, relay, backend, proxy, or Vercel project; any `server/` directory | The app talks to providers directly |
| F-2 | Any relay client class, any server URL constant, any device token constant, any `*.vercel.app` URL | There is no server and no token |
| F-3 | Any wake-word engine, any `*.onnx` asset, any ONNX runtime dependency | Activation is on-demand only |
| F-4 | Any always-on foreground service that keeps the microphone open in the background, any boot-time listener restart | The microphone is open only during a session |
| F-5 | Any ethics, compliance, or policy layer that refuses or obstructs a task: refusal heuristics, `neverAutomatic` flags, scheme allow-lists, `refuseReason` branches | Jarvis must not create obstacles of its own |
| F-6 | Any distribution hardening: rate limiting, request throttling, device provisioning, token issuance, CORS policy, request-id plumbing, auth middleware | Meaningless for a single personal install |
| F-7 | Any 3D avatar: no mesh, no OBJ asset, no GL surface, no `core/holo/` package, no `canonical_face_model.obj`, no `JarvisAvatarView` | The avatar is a 2D Compose Canvas drawing |
| F-8 | Any Android `SpeechRecognizer` or Android `TextToSpeech` in the voice path | The voice path is custom audio plus the configured providers |
| F-9 | Any placeholder, TODO stub, or mock implementation in in-scope code | Every in-scope file must be real |
| F-10 | Any signing private key, `.jks`, or `.keystore` file committed to the repository | The keystore comes from CI secrets |

**The only two hard stops that survive.** Jarvis stops for exactly two reasons, and nothing else:
- **OTP entry and payment confirmation are always manual** (Section 7.5).
- **Irreversible destructive actions** (`delete_file`, `format`, `factory reset`, `uninstall`) require one spoken confirmation before execution.

No other refusal, warning, policy check, or confirmation prompt may exist anywhere in the codebase.

---

## 6. THE AGENT LOOP — OBSERVE → PLAN → ACT → VERIFY

This is the heart of Jarvis.

```
observe  → capture the full screen state (interface tree + screenshot)
plan     → send goal + history + observation to the model, receive ONE structured action
act      → execute that single action on the device
verify   → re-observe, compare against the expected result
repeat   → until done, or a stop condition fires
```

### 6.1 Loop rules

1. **One action per iteration.** The model returns exactly one action per turn. Never batch several actions into one blind sequence.
2. **Re-observe after every state-changing action.** The loop captures a fresh observation itself. The model is never trusted to remember to look.
3. **Verify, do not assume.** After each action, the loop checks whether the screen actually changed as intended. A step that reports success while an error dialog is on screen is a failure, and the loop must report it honestly — never a success sentence next to an error.
4. **Bounded step limit: 25.** Defined as a single named constant `MAX_STEPS = 25`. When it runs out, Jarvis says out loud where it got to and stops. It never loops forever.
5. **Five stop conditions, all reported honestly to the user:**
   - `DONE` — the model declared the task complete and verification agrees
   - `NEEDS_USER` — the model asked a question, or hit an OTP, payment, or blocked surface
   - `MAX_STEPS` — the step budget ran out
   - `FAILED` — a step failed and the model could not recover
   - `CANCELLED` — the user said a stop word
6. **Stop words.** The stop-word set is exactly two entries: `بسه` and `stop`. Either one, spoken at any point during a task, terminates the current task with `CANCELLED`. It is a single named constant `STOP_WORDS = setOf("بسه", "stop")`. No other word terminates a task.

### 6.2 Keeping it fast

1. **Single-step fast path.** For a goal the model judges to be one action, the loop must finish in one model round-trip plus one verification observation. No extra planning call, no redundant re-plan, no duplicate screen read.
2. **No redundant verification.** Skip the post-action observation only for actions declared passive: `read_screen`, `screenshot`, `wait`, `get_device_state`, `get_battery`, `list_apps`, `list_files`, `speak`, `notify`, `ask_user`, `pause_for_user`, `finish`, `copy_to_clipboard`.
3. **Streaming.** Where the provider supports token streaming, stream the action JSON and begin parsing as soon as a complete action object is available.
4. **Context budget.** Send the current observation plus a compact rolling history. Do not resend the full transcript every turn. Cap history at the last 8 iterations plus the original goal.
5. **Parallel I/O.** Screen capture, speech synthesis of the next utterance, and the next model request must not serialize when they are independent.

### 6.3 Blocked surfaces

1. CAPTCHA, banking security screens, and any surface that actively resists automation are handed over to the user. Jarvis announces out loud that it is stopping and why, then waits. It never attempts to defeat, bypass, or work around them.
2. **`FLAG_SECURE` surfaces.** When the foreground window carries `WindowManager.LayoutParams.FLAG_SECURE`, MediaProjection returns a black frame. The loop must detect this explicitly — by checking the window flags through the Accessibility Service and by detecting an all-black capture — and must:
   - (a) fall back to the accessibility interface-tree text for that step, without a screenshot;
   - (b) announce out loud that the screen is protected and that it is working from the interface text;
   - (c) never report a black screenshot as a successful observation.
3. A `FLAG_SECURE` surface that also blocks accessibility interaction is a hand-over surface under rule 1.

### 6.4 Performance budget

These numbers are measurable. A violation is a fail in Section 11.

| Metric | Budget |
|---|---|
| Non-network step time (observe + act + verify, excluding the model round-trip) | under 150 ms |
| Screenshot payload | 540 px or less on the long edge, JPEG quality 50 |
| Peak heap during the agent loop | under 200 MB |
| Avatar rendering | its own frame budget; zero frames may block or delay a loop step |
| Observation payload sent to the model | 24 KB or less after normalization |

---

## 7. THE BRAIN — FOUR PROVIDERS

### 7.1 Provider table

One internal interface, four implementations, selectable in Settings.

| Provider | Transport | Endpoint | Default model |
|---|---|---|---|
| **Gemini Live (default)** | Bidirectional WebSocket, streaming | `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key={KEY}` | `models/gemini-3.8-live` |
| **OpenAI** | HTTPS POST | `https://api.openai.com/v1/chat/completions` | fast tier |
| **OpenRouter** | HTTPS POST | `https://openrouter.ai/api/v1/chat/completions` | fast tier |
| **Custom OpenAI-Compatible** (NVIDIA NIM and equivalents) | HTTPS POST | `{BRAIN_BASE_URL}/chat/completions` | fast tier |

### 7.2 Gemini Live — mandatory protocol details

1. The session is a single persistent bidirectional WebSocket, opened once per voice session and reused across turns.
2. **`realtimeInput`** carries microphone audio into the model as **16 kHz mono PCM**.
3. **`serverContent`** carries the model's **native audio out** as **24 kHz mono PCM**, played directly.
4. **`toolCall`** and **`toolResponse`** carry function calling over the same WebSocket: the model emits a `toolCall` containing the action, the app executes it, and the app returns a `toolResponse` containing the structured outcome.
5. Gemini Live is the primary low-latency path and uses Gemini's native audio directly — no external text-to-speech, no ElevenLabs quota consumption, no separate speech-to-text call.
6. The WebSocket is closed on session end and reopened on the next activation. It must not stay open in the background.

### 7.3 Rules common to all four providers

- The interface exposes `plan(goal, observation, history) → Action`, `converse(utterance, context) → Reply`, and `stream(...)` where supported.
- The action schema is identical across all four providers and is the single file defined in Section 7.4. One schema, one validator, one executor. Swapping providers must not change behavior.
- The Custom provider reads its base URL from the `BRAIN_BASE_URL` setting and appends `/chat/completions` verbatim. It must not append a second `/v1` if the base URL already ends in `/v1`.

### 7.4 Schema lock

1. The complete action schema exists as a single JSON Schema file at `core/src/main/assets/action_schema.json`.
2. Every provider loads and validates against that exact file at runtime. No provider carries its own schema, its own field list, or its own enum of action names.
3. Exactly one validator class exists. It is the only code path that turns a provider response into an `Action` object.
4. A provider response that fails validation is rejected and reported to the model as a structured error. It is not coerced, not repaired, not partially applied.

### 7.5 Model selection and Brain Base URL

1. The model name is a Settings text field, sent with every request. Its default is `models/gemini-3.8-live`.
2. If a provider retires a model, changing that one field must fix Jarvis. No rebuild.
3. No model identifier may be hardcoded as the only option. A default is allowed; a hardcoded lock is not.
4. A **Brain Base URL** field exists in Settings and is visible only when the provider is `Custom`. Its default is `https://integrate.api.nvidia.com/v1`.
5. When the provider is not `Custom`, the Brain Base URL field is hidden and its stored value is ignored.

### 7.6 Keys

1. API keys are entered by the owner in Settings and stored on-device encrypted with the Android Keystore (AES-GCM).
2. Keys are never hardcoded in source, never committed to the repository, never written to logs, never included in an error message or a crash report.
3. The `KeyVault` component exposes exactly two aliases:
   - `brain_api_key` — the key for the selected brain provider
   - `voice_api_key` — the key for the backup voice engine
4. Both entries are excluded from Android cloud backup.

### 7.7 System prompt

1. The system prompt exists as the asset file `assets/system_prompt.txt`. It is not a string literal in any Kotlin class.
2. It defines: the role, the full action schema reference, the observation format, the one-action-per-turn rule, the verification rule, the honesty rule, and the stop-word set.
3. It instructs the model to prefer the cheapest sufficient action, to avoid repeating a failed action verbatim, and to declare `finish` only when the goal is verifiably met.

---

## 8. THE VOICE PIPELINE

Android's built-in `SpeechRecognizer` and Android text-to-speech are not acceptable and must not be used for task input or replies. They are not part of the voice path.

### 8.1 Capture

1. Audio is captured with a custom `AudioRecord` pipeline at 16 kHz mono PCM, with `AcousticEchoCanceler` and `NoiseSuppressor` attached when available.
2. A VAD endpointer detects end of speech. The end-of-utterance silence window is 700 ms, defined as a single named constant.
3. The capture pipeline is the only microphone consumer. No second recorder, no overlapping sessions.
4. When the brain is Gemini Live, the captured PCM is fed directly into `realtimeInput` (Section 7.2). When the brain is any other provider, the captured PCM goes to the backup voice engine (Section 8.2).

### 8.2 Backup voice engine — speech to text

1. The backup voice engine is active only when the brain provider is not Gemini Live.
2. The recorded utterance is sent directly from the app to the configured voice provider's speech-to-text endpoint.
3. Voice provider options: **ElevenLabs** or **Custom Audio API**.
4. The Custom Audio API base URL is read from the `Voice Base URL` setting. Its default is `https://api.groq.com/openai/v1`.
5. The speech-to-text model is a Settings field. Its default is `scribe_v1`.
6. Locales: `fa-IR` and `en-US`, following the language selected in Settings.
7. The transcript is the only input to the brain. No local transcription, no Android recognizer fallback.

### 8.3 Backup voice engine — text to speech

1. Jarvis's reply text is sent directly from the app to the configured voice provider's text-to-speech endpoint; the returned audio is played immediately.
2. The text-to-speech model is a Settings field. Its default is `eleven_flash_v2_5`.
3. The voice ID is a Settings field. Its default is `21m00Tcm4TlvDq8ikWAM`.
4. The voice must sound warm, natural, and human, and must genuinely speak the selected language — Persian replies in a real Persian-capable voice.
5. Audio is streamed and playback begins on the first chunk. The app must not wait for the full file.
6. When the brain is Gemini Live, this section is inactive: the native 24 kHz audio from `serverContent` is the reply audio.

### 8.4 Barge-in

1. While Jarvis is speaking, the microphone stays monitored.
2. Real user speech above a calibrated threshold (above the speaker tail, with echo cancellation active) immediately stops playback and transitions straight into capturing the new utterance.
3. Barge-in must not fire on Jarvis's own voice, on speaker echo, or on ambient noise below the threshold.

### 8.5 Session flow — voice only

1. **Activation is on-demand only.** There is no always-on listener, no permanent wake word, no background microphone. The user starts a session by one of: the Quick Settings tile, the system assistant gesture or side key, the floating avatar, or the app's main screen. Once started, the session runs hands-free.
2. After activation, Jarvis greets, listens, and the user speaks naturally.
3. Stop words (`بسه` / `stop`) end the current task. A spoken goodbye ends the session. 20 seconds of silence ends the session.
4. Every confirmation, question, result, and error is spoken. No core task may require a tap.
5. **The only manual steps in the entire product:**
   - one-time setup: granting permissions and typing API keys into Settings
   - OTP entry and payment confirmation — Jarvis stops, announces out loud that it is waiting, and lets the user enter the code or confirm the payment personally

### 8.6 Language

1. Default: English for the interface, recognition, conversation, and speech.
2. Persian (fa-IR) is selectable in Settings → Language and applies to recognition, conversation, and speech.

---

## 9. THE HANDS — ACCESSIBILITY, ROOT, ACTIONS

### 9.1 Accessibility layer

1. The Accessibility Service parses the full live interface tree across all windows, including dialogs, sheets, and toasts.
2. Actions are dispatched through `dispatchGesture` (tap, long-press, swipe, scroll) and through node actions where they are more reliable (set text, click).
3. The observation payload contains: package name, activity, a flattened node list with text / content-description / bounds / clickability / editability, the focused field, the window flags, and a JPEG screenshot.
4. The screenshot is downscaled to 540 px or less on the long edge at JPEG quality 50 before it enters the observation payload.

### 9.2 Root escalation

1. Root is a first-class capability, not a fallback of last resort.
2. The `RootShell` component runs commands through `su -c` and returns stdout, stderr, and exit code.
3. Use root when accessibility cannot complete the task: protected settings, app data access, package management, system-level toggles, file operations outside scoped storage, force-stop, and any surface that blocks accessibility.
4. Root availability is probed once at session start and cached. If root is unavailable, the capability is reported as unavailable — Jarvis must not pretend it worked.
5. Every root command is logged locally with its exit code. No root command may be silently swallowed.

### 9.3 The action set — complete and mandatory

Every action below must be implemented, wired to the executor, and reachable by the model. `implemented = false` is not acceptable for any entry.

**Apps and navigation:** `open_app`, `open_url`, `open_profile`, `list_apps`, `back`, `home`, `recents`, `close_all_apps`, `open_notifications`, `open_quick_settings`

**Screen:** `read_screen`, `screenshot`, `tap_text`, `tap_xy`, `long_press_text`, `long_press_xy`, `scroll`, `swipe`, `type_text`, `press_key`, `submit`, `clear_text`, `wait`

**Device:** `get_device_state`, `get_battery`, `set_setting`, `set_ringtone`, `toggle`, `set_alarm`, `set_timer`, `add_calendar_event`, `copy_to_clipboard`, `share_text`, `open_settings_page`

**Comms:** `call`, `send_sms`, `send_whatsapp`, `whatsapp_call`, `send_email`, `open_contact`

**Media and files:** `media_control`, `record_audio`, `download_file`, `download_audio`, `install_apk`, `list_files`, `move_file`, `copy_file`, `rename_file`, `delete_file`, `create_folder`

**Social:** `instagram_post`, `instagram_dm`, `x_search`, `x_post`

**Assistant:** `ask_user`, `pause_for_user`, `speak`, `notify`, `finish`

**Root:** `shell_root` — run an arbitrary shell command as root and return its output.

### 9.4 Action correctness requirements

1. `open_app("Settings")` must launch Android's own Settings (`com.android.settings`), never Jarvis's own Settings screen. Resolve by package, not by label match against the app's own activities.
2. `close_all_apps` must actually close all recent apps: open recents, locate One UI's "Close all" / «بستن همه» / «پاک کردن همه», tap it, and verify the recents list is empty. If the label is not found, fall back to a root `am force-stop` sweep of user apps.
3. `type_text` must target the focused editable node; if none is focused, it must first tap the intended field.
4. `tap_text` must match on text, content-description, and hint, and must prefer the smallest matching clickable ancestor.
5. `scroll` must compute a real gesture distance from the scrollable container bounds, not a fixed pixel value.
6. Every action returns a structured outcome: `ok`, `error`, and an observation delta.

---

## 10. THE CONTRACT GATE

### 10.1 Why it exists

The most common way a build like this goes wrong is drift: a server folder quietly reappears, a wake-word library gets added "just in case", an Android speech recognizer sneaks into the voice path. The gate is a small script that fails the build the moment any of those things exist. It is a safety net, not a punishment.

### 10.2 What it does

1. Create the executable script `scripts/verify_contract.sh`.
2. It runs a case-insensitive recursive search over the entire repository, excluding `.git/`, `build/`, and `.gradle/`, for each of these patterns:

```
server/
vercel
relay
BridgeClient
serverUrl
deviceToken
DEFAULT_SERVER_URL
DEFAULT_DEVICE_TOKEN
JARVIS_DEVICE_TOKEN
*.vercel.app
onnx
wake
SpeechRecognizer
TextToSpeech
canonical_face_model
core/holo
neverAutomatic
refuseReason
rateLimit
provision
```

3. `wake` is matched as a whole word (`\bwake\b`) so unrelated substrings do not produce false positives. Every other pattern is matched as a plain substring.
4. If any pattern matches, the script prints the matching file, line number, and line, then exits with a non-zero status.
5. If no pattern matches, the script prints `CONTRACT_GATE_PASS` and exits with status `0`.
6. The script runs as the first step of the Gradle build (a `preBuild` dependency or an equivalent Gradle task) and as the first step of the CI workflow.
7. A non-zero exit from `scripts/verify_contract.sh` fails the build. There is no override flag, no skip property, and no bypass path.

---

## 11. THE AVATAR AND THE INTERFACE

### 11.1 The living avatar

1. Jarvis is not a disembodied voice. While the user talks with it, Jarvis appears on screen as a cute animated character — a face that is present: it moves, reacts, looks at the user, and its mouth moves in sync with its speech, the way a character in a video call would.
2. Five distinct animated states: **idle/present, listening, thinking, speaking, working**.
3. Lip-sync is driven by real audio levels from the playback stream (amplitude envelope → mouth openness), not by a fixed animation loop.
4. The avatar is drawn with Jetpack Compose `Canvas`. No 3D mesh, no OBJ asset, no external 3D engine, no GL surface.
5. **Floating presence.** While Jarvis executes a task inside another app, the avatar renders as a small draggable bubble over that app. The bubble shows the live status of the current step and contains a **Stop** button that terminates the task with `CANCELLED`.
6. The avatar renders on its own frame budget and drops frames before it ever delays a loop step.

### 11.2 The interface

1. Pitch-black OLED theme. Clean, minimal, zero debug clutter, zero status spam.
2. A chat-style conversation surface as the main screen.
3. Everything except the conversation lives under Settings.
4. Status banners reflect live permission state and disappear the moment the permission is actually granted.
5. The avatar appears on the main screen, in the assistant sheet, and in the compact floating bubble during out-of-app execution.

---

## 12. SETTINGS

The Settings screen contains exactly the controls below, grouped exactly as below, and no server-related field of any kind.

### 12.1 Group — Main Brain

| Control | Type | Default | Visibility |
|---|---|---|---|
| Provider | Selection: `Gemini Live` / `OpenAI` / `OpenRouter` / `Custom` | `Gemini Live` | Always |
| Brain Base URL | Text field | `https://integrate.api.nvidia.com/v1` | Only when Provider = `Custom` |
| Model name | Text field | `models/gemini-3.8-live` | Always |
| Brain API key | Secret field | empty | Always |

### 12.2 Group — Backup Voice Engine

This entire group is visible only when Provider is not `Gemini Live`.

| Control | Type | Default | Visibility |
|---|---|---|---|
| Voice provider | Selection: `ElevenLabs` / `Custom Audio API` | `ElevenLabs` | Only when Provider ≠ `Gemini Live` |
| Voice Base URL | Text field | `https://api.groq.com/openai/v1` | Only when Voice provider = `Custom Audio API` |
| Voice API key | Secret field | empty | Only when Provider ≠ `Gemini Live` |
| STT Model | Text field | `scribe_v1` | Only when Provider ≠ `Gemini Live` |
| TTS Model | Text field | `eleven_flash_v2_5` | Only when Provider ≠ `Gemini Live` |
| Voice ID | Text field | `21m00Tcm4TlvDq8ikWAM` | Only when Provider ≠ `Gemini Live` |

### 12.3 Group — Language and Connection

| Control | Type | Default |
|---|---|---|
| Language | Selection: `English` / `Persian (fa-IR)` | `English` |
| Save & Test Connection | Button | — |

### 12.4 Settings rules

1. There is no server URL field and no device token field. Do not add them.
2. All keys are stored only as Keystore ciphertext (AES-GCM) under the aliases in Section 7.6, excluded from cloud backup.
3. Changing the model, the voice, or the base URL takes effect on the next request without a rebuild or a reinstall.
4. **Save & Test Connection** performs a real round-trip to the selected brain provider and reports the result out loud and on screen.
5. When Provider = `Gemini Live`, **Save & Test Connection** additionally performs a real WebSocket handshake against the Gemini Live endpoint and reports the handshake result separately from the HTTP result.

---

## 13. CONSTRAINTS AND NON-GOALS

### 13.1 Constraints

1. Native Kotlin and Jetpack Compose only.
2. No server, no relay, no backend, no proxy, no Vercel, no server folder.
3. No offline mode, no local intent parsing, no fixed command table, no degraded fallback.
4. No API key in the APK, no key in source, no key in the repository, no key in logs.
5. No always-on microphone, no permanent wake word, no background listening service.
6. No ONNX runtime, no on-device model inference.
7. No Android `SpeechRecognizer` and no Android text-to-speech in the voice path.
8. No ethics, compliance, or policy layer that refuses or obstructs a task. The only hard stops are OTP/payment and irreversible destructive actions.
9. No distribution hardening: no rate limiting, no provisioning, no token issuance, no CORS policy.
10. No heavy 3D rendering. A lightweight 2D Canvas avatar only.
11. No placeholders, no TODO stubs, no mock implementations in any in-scope code.
12. No permissions beyond those strictly required by the components in this document.
13. No signing private key committed to the repository. The keystore is supplied through CI secrets and environment variables only (Section 14, AC-43).

### 13.2 Non-goals — do not build, do not scaffold, do not leave hooks

1. Publishing, distribution, or store submission of any kind.
2. Multi-user support, accounts, sign-up, or user management.
3. iOS, tablets, foldables, or any device other than the Galaxy A15 on Android 14.
4. Any cross-platform or web-based client.
5. Any server-side component of any kind.
6. Any offline or on-device model inference.
7. Any local intent parser, keyword router, or fixed command list.
8. Any attempt to defeat CAPTCHA, banking security screens, or anti-automation surfaces.
9. Any 3D avatar engine, mesh, or heavy rendering pipeline.
10. Any language other than English and Persian (fa-IR).
11. Any feature, screen, setting, endpoint, or module not enumerated in Sections 5–12.

---

## 14. ACCEPTANCE CRITERIA

Each item is pass or fail. Each item must be proven by evidence: a grep command and its output, a Gradle command and its final result line, a repository file path that contains the implementation, or a runtime log line from an executed test. The word "implemented" without one of those four is a fail.

### 14.1 Architecture and forbidden items

| AC | What must be true | Where it must be | How to prove it |
|---|---|---|---|
| AC-1 | No `server/` directory exists; a repository-wide search for `server/`, `vercel`, `relay`, `BridgeClient` returns zero results | repository root | `scripts/verify_contract.sh` prints `CONTRACT_GATE_PASS` |
| AC-2 | No occurrence of `serverUrl`, `deviceToken`, `DEFAULT_SERVER_URL`, `DEFAULT_DEVICE_TOKEN`, `JARVIS_DEVICE_TOKEN`, or any `*.vercel.app` URL exists anywhere | repository root | grep output with zero matches |
| AC-3 | No `*.onnx` asset, no ONNX runtime dependency, and no wake-word class exists | `core/`, `app/`, `gradle/libs.versions.toml` | `find` for `*.onnx` is empty; grep for `onnx` is empty |
| AC-4 | No always-on microphone service, no background listening mode, and no boot-time listener restart exists | `app/src/main/AndroidManifest.xml`, `app/.../service/` | manifest service list; grep for `BOOT_COMPLETED` is empty |
| AC-5 | No refusal heuristics, no `neverAutomatic` flag, and no scheme allow-list exists; the only remaining confirmations are OTP/payment and irreversible destructive actions | `core/.../guard/` | grep for `neverAutomatic` and `refuseReason` is empty; file listing of the guard package |
| AC-6 | No rate limiter, provisioning, token issuance, or CORS policy exists | repository root | grep for `rateLimit` and `provision` is empty |
| AC-7 | No 3D avatar stack exists: no `core/holo/` package, no `canonical_face_model.obj`, no `JarvisAvatarView` | `core/`, `app/` | `find` for all three paths is empty; grep for `canonical_face_model` and `core/holo` is empty |

### 14.2 Brain

| AC | What must be true | Where it must be | How to prove it |
|---|---|---|---|
| AC-8 | One provider interface with four working implementations: Gemini Live, OpenAI, OpenRouter, Custom OpenAI-Compatible | `core/.../brain/` | file listing of the four implementations plus the interface |
| AC-9 | Gemini Live is implemented over the exact WebSocket endpoint in Section 7.1, with `realtimeInput` at 16 kHz PCM in, `serverContent` at 24 kHz PCM out, and `toolCall`/`toolResponse` function calling | `core/.../brain/GeminiLiveClient.kt` | file path plus grep for `BidiGenerateContent`, `realtimeInput`, `serverContent`, `toolCall`, `toolResponse` |
| AC-10 | The action schema is the single file `core/src/main/assets/action_schema.json`, loaded by all four providers; one validator, one executor | `core/src/main/assets/action_schema.json`, `core/.../action/` | file path plus grep showing every provider references the same asset name |
| AC-11 | The model name is read from Settings on every request; the default is `models/gemini-3.8-live`; no model is hardcoded as the only option | `core/.../brain/`, `app/.../settings/` | grep for the default constant plus the settings read site |
| AC-12 | The Brain Base URL field exists, is visible only for `Custom`, defaults to `https://integrate.api.nvidia.com/v1`, and is appended with `/chat/completions` | `app/.../settings/`, `core/.../brain/CustomClient.kt` | file paths plus grep for the default URL and the path suffix |
| AC-13 | All keys are stored only as Keystore AES-GCM ciphertext under the aliases `brain_api_key` and `voice_api_key`; a repository-wide search for a key literal returns zero results | `core/.../security/KeyVault.kt` | grep for both aliases plus grep for `sk-` and `AIza` returning zero matches |

### 14.3 Loop

| AC | What must be true | Where it must be | How to prove it |
|---|---|---|---|
| AC-14 | The loop is observe → plan → act → verify, one action per iteration, with a fresh observation after every state-changing action | `core/.../loop/AgentLoop.kt` | file path plus the loop function body |
| AC-15 | `MAX_STEPS = 25` exists as a single named constant and is enforced | `core/.../loop/` | grep for `MAX_STEPS` showing exactly one declaration and one enforcement site |
| AC-16 | All five stop conditions exist and are reported to the user out loud | `core/.../loop/` | grep for `DONE`, `NEEDS_USER`, `MAX_STEPS`, `FAILED`, `CANCELLED` |
| AC-17 | A success claim is suppressed when an error dialog is present on screen | `core/.../loop/` | file path plus the verification branch |
| AC-18 | A single-action goal completes in one model round-trip plus one verification observation | `core/.../loop/` | unit test name and its passing output |
| AC-19 | History is capped at the last 8 iterations plus the original goal; the stop-word set is exactly `بسه` and `stop` | `core/.../loop/` | grep for the history cap constant and `STOP_WORDS` |

### 14.4 Voice

| AC | What must be true | Where it must be | How to prove it |
|---|---|---|---|
| AC-20 | Capture uses a custom `AudioRecord` pipeline at 16 kHz mono with echo cancellation and a 700 ms end-of-utterance window | `core/.../voice/AudioCapture.kt` | file path plus grep for `16000`, `AcousticEchoCanceler`, `700` |
| AC-21 | When the brain is Gemini Live, captured PCM is fed to `realtimeInput` and reply audio comes from `serverContent`; no external text-to-speech is called | `core/.../voice/`, `core/.../brain/GeminiLiveClient.kt` | grep showing the Gemini Live branch bypasses the TTS client |
| AC-22 | When the brain is not Gemini Live, speech-to-text calls the configured voice provider directly; no Android `SpeechRecognizer` in the path | `core/.../voice/SttClient.kt` | file path plus grep for `SpeechRecognizer` returning zero matches |
| AC-23 | When the brain is not Gemini Live, text-to-speech calls the configured voice provider directly and begins playback on the first audio chunk; no Android text-to-speech in the path | `core/.../voice/TtsClient.kt` | file path plus grep for `TextToSpeech` returning zero matches |
| AC-24 | Barge-in stops playback on real user speech and does not trigger on Jarvis's own voice or echo | `core/.../voice/` | file path plus the threshold constant |
| AC-25 | Session activation is on-demand only; stop words, spoken goodbye, and 20 s silence all end the session | `app/.../service/`, `core/.../voice/` | grep for the 20 s constant and the three termination branches |
| AC-26 | OTP and payment always halt the agent, announce the wait out loud, and require manual entry; English is default and Persian (fa-IR) is selectable and applies to recognition, conversation, and speech | `core/.../loop/`, `app/.../settings/` | grep for the OTP halt branch and the `fa-IR` locale constant |

### 14.5 Hands

| AC | What must be true | Where it must be | How to prove it |
|---|---|---|---|
| AC-27 | The Accessibility Service produces a full multi-window observation with text, bounds, window flags, and a JPEG screenshot of 540 px or less at quality 50 | `app/.../accessibility/` | file path plus grep for `540` and `50` |
| AC-28 | `RootShell` runs `su -c` commands, returns stdout/stderr/exit code, and probes availability once per session | `core/.../root/RootShell.kt` | file path plus grep for `su -c` |
| AC-29 | Every action in Section 9.3 is implemented and reachable; no action reports "not implemented" | `core/.../action/` | grep for `not implemented` returning zero matches; action enum listing |
| AC-30 | `open_app("Settings")` launches `com.android.settings`, not Jarvis's own Settings | `core/.../action/` | grep for `com.android.settings` |
| AC-31 | `close_all_apps` verifiably empties the recents list, with a root force-stop fallback | `core/.../action/` | file path plus grep for `force-stop` |
| AC-32 | `shell_root` is exposed to the model and returns real command output; `FLAG_SECURE` surfaces are detected and handled per Section 6.3 | `core/.../action/`, `app/.../accessibility/` | grep for `shell_root` and `FLAG_SECURE` |

### 14.6 Avatar and interface

| AC | What must be true | Where it must be | How to prove it |
|---|---|---|---|
| AC-33 | The avatar is drawn with Jetpack Compose `Canvas`; no 3D mesh, no OBJ, no GL surface | `app/.../ui/avatar/` | file path plus grep for `Canvas` and zero matches for `GLSurfaceView` |
| AC-34 | Five avatar states exist: idle/present, listening, thinking, speaking, working | `app/.../ui/avatar/` | grep for the five state names |
| AC-35 | Mouth movement is driven by real playback audio amplitude, not a fixed loop | `app/.../ui/avatar/` | file path plus the amplitude source |
| AC-36 | The floating presence is a small draggable bubble over third-party apps, showing live step status and a Stop button that terminates with `CANCELLED` | `app/.../service/`, `app/.../ui/avatar/` | file path plus grep for the Stop handler and `CANCELLED` |
| AC-37 | The theme is pitch-black OLED; the main screen is chat-style; all other controls are under Settings; permission banners read live state and disappear the instant the permission is granted | `app/.../ui/` | file paths plus the live-permission observer |

### 14.7 Settings

| AC | What must be true | Where it must be | How to prove it |
|---|---|---|---|
| AC-38 | Settings contains exactly the three groups of Section 12 with the exact controls, defaults, and visibility rules | `app/.../settings/` | file path plus grep for each default value |
| AC-39 | No server URL field and no device token field exist | `app/.../settings/` | grep for `serverUrl` and `deviceToken` returning zero matches |
| AC-40 | Save & Test Connection performs a real provider round-trip and, for Gemini Live, a real WebSocket handshake, reporting both results | `app/.../settings/` | file path plus the two result branches |

### 14.8 Build

| AC | What must be true | Where it must be | How to prove it |
|---|---|---|---|
| AC-41 | `scripts/verify_contract.sh` exists, is executable, and is wired into the Gradle build and the CI workflow as the first step | `scripts/verify_contract.sh`, `build.gradle.kts`, `.github/workflows/build.yml` | file paths plus grep for the invocation in both |
| AC-42 | `./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug` passes locally | Gradle | the exact command and its final result line |
| AC-43 | The signing keystore is supplied through CI secrets and environment variables; no private key, `.jks`, or `.keystore` file is committed to the repository | `.github/workflows/build.yml`, `app/build.gradle.kts` | grep for `KEYSTORE_` env names plus `git ls-files` showing zero keystore files |
| AC-44 | The CI run produces an installable APK for the Galaxy A15 as a downloadable artifact | `.github/workflows/build.yml` | the workflow artifact step plus the CI run result |
| AC-45 | `README.md` and architecture documentation describe the brain/hands split, the loop, the action schema, the provider abstraction, the root escalation path, and contain `## Interpretations` | `README.md`, `docs/` | file paths plus the section headings |

---

## 15. BUILD ORDER

Follow these steps in order. Do not stop for approval between them.

1. **Create the project skeleton.** Set up the Gradle project with two modules: `core` (pure Kotlin logic: brain clients, loop, actions, voice, root, security) and `app` (Android application: Compose UI, Accessibility Service, foreground service, settings). Add the version catalog, the root `build.gradle.kts`, the module `build.gradle.kts` files, and `AndroidManifest.xml` declaring the Accessibility Service with its service configuration, the foreground service, and only the permissions strictly required by this document.
2. **Create `scripts/verify_contract.sh`** per Section 10 and wire it into Gradle and CI as the first step.
3. **Create the shared assets:** `core/src/main/assets/action_schema.json` (the full action schema for every action in Section 9.3) and `assets/system_prompt.txt` (Section 7.7).
4. **Build the brain layer:** the provider interface, the four clients (Gemini Live over WebSocket, OpenAI, OpenRouter, Custom OpenAI-Compatible), the single validator, and the single executor.
5. **Build the voice layer:** the custom `AudioRecord` capture with echo cancellation and the 700 ms VAD, the Gemini Live audio path, and the backup voice engine (speech-to-text and text-to-speech).
6. **Build the hands layer:** the Accessibility Service observation and gesture dispatch, `RootShell`, and every action in Section 9.3 with the correctness rules of Section 9.4.
7. **Build the agent loop:** observe → plan → act → verify, `MAX_STEPS = 25`, the five stop conditions, the stop-word set, the `FLAG_SECURE` handling, the step log, and the performance budgets.
8. **Build the avatar:** the 2D Compose Canvas character with five states and amplitude-driven mouth movement, plus the draggable floating bubble with live step status and a Stop button.
9. **Build the interface and Settings:** the pitch-black OLED theme, the chat-style main screen, the three Settings groups with exact defaults and visibility rules, and Save & Test Connection.
10. **Build the CI workflow:** Android module only, contract gate first, keystore injected from secrets, APK uploaded as an artifact.
11. **Build and test until green:**
    ```
    ./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
    ```
12. **Produce the APK** and confirm it installs on the Galaxy A15.

---

## 16. HOW TO INSTALL THE RESULT ON THE PHONE

1. Connect the phone to the computer with a USB cable.
2. Confirm the phone is visible: `adb devices` should list it.
3. Install the built APK: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
4. On the phone, open Jarvis.
5. Grant the permissions the app asks for, one at a time, from the status banners on the main screen.
6. Enable the Accessibility Service: Settings → Accessibility → Installed apps → Jarvis → turn on.
7. Open Jarvis Settings and enter the brain API key (and, if the brain is not Gemini Live, the voice API key).
8. Tap **Save & Test Connection** and confirm it reports success.
9. Start a session from the Quick Settings tile, the assistant gesture, or the app's main screen, and speak a goal.

---

## 17. FINAL REPORT

When the build is done, deliver a report with exactly these sections.

1. **Deletions** — every path removed, with the `scripts/verify_contract.sh` output that proves it is gone.
2. **Changes** — every file added, modified, or deleted, one line each, with the reason.
3. **Build output** — the exact command run and its final result line.
4. **APK** — the artifact path, its size, and its `versionName`.
5. **Acceptance checklist** — all 45 items from Section 14, each marked pass or fail with the evidence required by its row.
6. **Interpretations** — every decision made where this document was silent.
7. **Blockers** — every clause that could not be executed as written, with the exact clause, the exact obstacle, and the exact implementation produced.
8. **Known limitations** — anything that could not be verified without the physical device, stated plainly.

Do not claim a check you did not run. If the APK could not be built in the environment, say so explicitly, state the exact blocking error, and deliver the source plus the build command. Never present an unbuilt tree as a finished product.

### 17.1 Self-audit before you report

Before writing the final report, audit your own work.

1. Re-read every acceptance criterion in Section 14 and re-verify it against the current repository state.
2. Delete every claim in the draft report that lacks one of the four evidence types.
3. Re-run `scripts/verify_contract.sh` and paste its final line.
4. Re-run the full Gradle command and paste its final result line.
5. Produce a separate list titled `## Not Actually Tested` containing every item you reasoned about but did not execute, and every behavior that needs the physical Galaxy A15 to confirm.
6. If the audit finds any criterion that is not pass, the report states it as fail. A self-audit that reports all-pass while any evidence is missing is itself a contract violation.

---

## 18. DEFINITION OF DONE

Done is true only when all of the following hold at the same time. None is exchangeable for another.

1. `scripts/verify_contract.sh` exits `0`.
2. `:core:test` passes.
3. `:app:testDebugUnitTest` passes.
4. `:app:assembleDebug` passes.
5. An installable APK for the Samsung Galaxy A15 is produced.
6. All 45 acceptance criteria in Section 14 are marked pass, each with evidence.

---

## 19. IF YOU GET STUCK

- **A clause cannot be implemented exactly as written.** Implement it as close as the platform allows, write the exact clause, the exact obstacle, and what you did in `README.md` under `## Interpretations`, and list it as a blocker in the final report. You never have permission to delete it.
- **A detail is not specified.** Choose the most literal executable reading, implement it, and record it under `## Interpretations`.
- **You notice the build drifting from this document.** Stop, record the divergence under `## Interpretations`, and return to the nearest state that matches this document. "Making it better" outside this document is forbidden.
- **You are tempted to add a feature that is not here.** Do not. It is out of scope.
