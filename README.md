# UOAI Keyboard

<p align="center">
  <img src="playstore-assets/feature_banner_1024x500.png" alt="UOAI Keyboard — 100% Offline Private AI Keyboard" width="100%" />
</p>

<p align="center">
  <strong>Private, 100% Offline AI Keyboard for Android</strong><br/>
  On-device Gemma 3 / Gemma 4 writing &amp; reply tools · Zero cloud calls · Zero ads · Zero network lag
</p>

---

## Why UOAI Keyboard?

Most "AI keyboards" upload your private messages, drafts, and keystrokes to remote cloud servers—where your personal data can be logged, stored, or analyzed—while making you wait on slow network round-trips.

**UOAI Keyboard** flips that model completely:
- **Stop sending your chats to cloud AI keyboards** — every keystroke, draft, clipboard item, and AI rewrite stays strictly on your phone.
- **Fastest AI responses with zero network dependency** — local Gemma 3 / Gemma 4 inference runs directly on your device's GPU/NPU over private localhost (`127.0.0.1:8765`).
- **Works anywhere, even in Airplane Mode** — instant grammar fixes, tone switching, email drafting, and prompt enhancement with no Wi-Fi or mobile data required.
- **Zero Ads & Zero Trackers** — no AdMob, no `AD_ID`, no analytics SDKs, and no external internet calls.

---

## Features

### Private On-Device AI Writing Assistant
Powered locally by **[Universal Offline AI Provider (`com.uoai.provider`)](https://play.google.com/store/apps/details?id=com.uoai.provider)** without bundling multi-gigabyte model weights into the keyboard APK:

- **13 Productivity Modes** — tap any tone chip to stream a live rewrite and **Copy** or **Apply** in one tap:
  - `✅ Grammar` — Fix spelling, grammar, and punctuation while keeping your voice
  - `✨ Polish` — Refine clarity, flow, and readability
  - `🧑 Humanize` — Turn stiff or robotic drafts into natural language
  - `🪄 Enhance Prompt` — Upgrade rough ideas into clear, structured AI prompts
  - `📧 Email` — Turn quick notes into ready-to-send professional emails
  - `👔 Formal` · `🤝 Polite` · `😊 Casual` · `🎯 Direct` — Switch tone in one tap
  - `⚡ Shorter` · `• Bullets` · `📝 Summary` — Condense long messages effortlessly
  - `💬 Reply` — Generate concise, natural replies to copied or selected messages
- **Remembers Your Last Tone** — opens straight to your most recently used writing mode.
- **One-Tap Recovery & Play Store Prompt** — if `com.uoai.provider` isn't installed or active, guides you cleanly to install or start it.

### Designed for Everyday Speed & Comfort
- **18 Curated Themes** — including *UOAI Indigo*, *Midnight AMOLED*, *Nordic Slate*, *Dracula Night*, *Matcha Sage*, *Warm Sand*, *Soft Lavender*, and *High Contrast (WCAG AAA)*, with live interactive preview.
- **Mechanical Switch Sounds & Haptics** — Cherry Blue, Cherry Brown, Cherry Red, and Typewriter audio profiles with customizable vibration.
- **Multilingual Layouts** — English (QWERTY, QWERTZ, DVORAK, Programmer), Spanish, French, German, Bengali, Russian, Turkish, Greek, Persian, and more. **Long-press the Spacebar** anytime to switch keyboard languages.
- **Offline Voice Typing** — on-device speech-to-text (`EXTRA_PREFER_OFFLINE`) with a clean runtime `RECORD_AUDIO` permission flow.
- **Built-In Productivity Toolbar** — quick access to **AI Assistant**, **Voice Typing**, **Clipboard History**, **Text Editing** cursor/selection pad, and **Themes**.
- **Incognito & Password Protection** — automatically pauses suggestions, learning, and AI features in password and incognito fields.
- **Local Backup & Restore** — export and import templates and preferences locally as JSON.

---

## Screenshots

| Offline AI Ready | Active Keyboard | AI Grammar Fix | Switch Tones (Polite) | Privacy & Speed |
| :---: | :---: | :---: | :---: | :---: |
| <img src="playstore-assets/phone/01_offline_ai_ready.png" width="180" /> | <img src="playstore-assets/phone/02_active_keyboard.png" width="180" /> | <img src="playstore-assets/phone/03_ai_assistant_grammar.png" width="180" /> | <img src="playstore-assets/phone/05_ai_assistant_polite.png" width="180" /> | <img src="playstore-assets/phone/07_privacy_and_speed.png" width="180" /> |

Additional Play Store assets for **Phone (`1080×1920`)**, **7-inch Tablet (`1200×1920`)**, and **10-inch Tablet (`1600×2560`)** are available under [`playstore-assets/`](playstore-assets/).

---

## How On-Device AI Works

UOAI Keyboard connects to **Universal Offline AI Provider (`com.uoai.provider`)** via a strict loopback-only HTTP/SSE interface:

1. **One-Time OS-Verified Approval** — UOAI Keyboard triggers `com.uoai.provider.action.REGISTER`; Android verifies the calling package and APK signing certificate before issuing a local Bearer token (`uoai_<token>`).
2. **Android Keystore Encryption** — the token is encrypted at rest using `AES/GCM/NoPadding` via Android Keystore (`UoaiTokenStore.kt`).
3. **Loopback-Only Transport** — all requests go strictly to `http://127.0.0.1:8765/v1` (enforced by `uoai_network_security_config.xml`), streaming tokens over SSE with `model = "auto"` and coroutine-safe cancellation.

> **Companion App:** Install [Universal Offline AI Provider on Google Play](https://play.google.com/store/apps/details?id=com.uoai.provider) to enable on-device LLM inference. All core keyboard features work immediately even without it.

---

## Privacy & Permissions

| Permission | Purpose |
|---|---|
| `INTERNET` | Used **strictly** for localhost loopback IPC (`127.0.0.1:8765`) with `com.uoai.provider`. Zero external servers are contacted. |
| `RECORD_AUDIO` | Optional runtime permission for offline voice typing. |
| `VIBRATE` | Optional tactile haptic feedback on keypress. |

- **Zero Ads** (`AD_ID` and AdMob SDKs completely removed)
- **Zero Analytics / Crash Telemetry**
- **100% On-Device Data Processing**

---

## Project Structure

```text
uoai-keyboard/
├── keyboard/                 # Android Gradle project (Kotlin + Material 3)
│   ├── app/                  # Main IME app (com.uoai.keyboard / .dev)
│   ├── lib-keyboard/         # Core keyboard engine, layouts & themes
│   └── buildSrc/             # Build configuration, versions & signing config
├── playstore-assets/         # Play Store icon, banner, screenshots & listing copy
│   ├── phone/                # 1080×1920 phone screenshots (7 assets)
│   ├── tablet-7inch/         # 1200×1920 7-inch tablet screenshots (7 assets)
│   ├── tablet-10inch/        # 1600×2560 10-inch tablet screenshots (7 assets)
│   └── PLAYSTORE_LISTING.md  # Store copy, metadata & Data Safety answers
└── signing/                  # Release keystore credentials (keep private / gitignored)
```

---

## Building from Source

### Requirements
- **Android Studio** (Ladybug or newer) / **JDK 17+**
- **Android SDK:** `minSdk 25`, `targetSdk 36`, `compileSdk 37`

### Build Commands

```bash
cd keyboard

# Debug build (applicationId: com.uoai.keyboard.dev)
./gradlew assembleDebug

# Signed Release APK (applicationId: com.uoai.keyboard)
./gradlew assembleRelease

# Signed Play Store App Bundle (.aab)
./gradlew bundleRelease
```

> **Note:** Debug (`com.uoai.keyboard.dev`) and Release (`com.uoai.keyboard`) use distinct package IDs so both can be installed side-by-side without triggering `certificate_mismatch` in `com.uoai.provider`.

---

## App Info

- **Package ID:** `com.uoai.keyboard`
- **Current Version:** `1.2.2` (`versionCode: 122`)
- **Min / Target SDK:** Android 7.1 (`API 25`) / Android 16 (`API 36`)
