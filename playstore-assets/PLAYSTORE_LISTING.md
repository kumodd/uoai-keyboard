# UOAI Keyboard — Google Play Store Listing Details

## 1. Store Listing Metadata

| Field | Value |
|---|---|
| **App Name** | `UOAI Keyboard` *(13 / 30 chars)* |
| **Package ID** | `com.uoai.keyboard` |
| **Default Language** | English (United States) — `en-US` |
| **App Category** | Tools *(or Productivity)* |
| **Content Rating** | Everyone (PEGI 3 / ESRB E) |
| **Pricing** | Free — No Ads, No In-App Purchases |
| **Tags** | Keyboard, Offline AI, Privacy, Productivity, Writing Assistant |

---

## 2. Short Description *(79 / 80 chars)*

> Private, 100% offline AI keyboard with on-device Gemma writing & reply tools.

---

## 3. Full Description *(~2,450 / 4,000 chars)*

**UOAI Keyboard** is a fast, modern, **100% offline Android keyboard** built for privacy-first typing and on-device AI productivity—with **zero ads, zero cloud tracking, and zero external internet calls**.

### Private On-Device AI Writing Assistant
Connect UOAI Keyboard with **Universal Offline AI Provider (`com.uoai.provider`)** to run Gemma 3 / Gemma 4 models completely locally on your phone over private localhost (`127.0.0.1`):
- **✅ Grammar Fix** — Corrects spelling, grammar, and punctuation while keeping your exact voice.
- **✨ Polish & Clarity** — Refines flow and readability instantly.
- **🧑 Humanize** — Turns stiff or robotic drafts into natural, warm language.
- **🪄 Enhance Prompt** — Upgrades rough ideas into clear, structured AI prompts.
- **📧 Professional Email** — Converts quick notes into ready-to-send emails.
- **👔 Formal • 🤝 Polite • 😊 Casual • 🎯 Direct** — Switch tone in one tap.
- **⚡ Shorter • • Bullets • 📝 Summary** — Condense long messages effortlessly.
- **💬 Smart Reply** — Generates concise, natural replies to selected or copied messages.
- **Remembers Your Last Tone** — Opens directly to your most recently used writing mode.
- **Lightweight App** — Zero multi-gigabyte model weights bundled in the keyboard APK.

### Designed for Everyday Speed & Comfort
- **18 Curated Themes** — Including UOAI Indigo, Nordic Slate, Dracula Night, Matcha Sage, Warm Sand, Soft Lavender, Midnight AMOLED, and High Contrast (WCAG AAA).
- **Mechanical Switch Sounds & Haptics** — Cherry Blue, Cherry Brown, Cherry Red, and Typewriter audio profiles with customizable haptic feedback.
- **Multilingual Layouts** — English (QWERTY, QWERTZ, DVORAK, Programmer), Spanish, French, German, Bengali, Russian, Turkish, Greek, Persian, and more. **Long-press the Spacebar** anytime to switch keyboard languages.
- **Smart Productivity Tools** — On-device Clipboard History, Text Editing cursor/selection pad, Quick Text Templates, Offline Voice Typing, and a Live Typing Playground (WPM & accuracy).
- **Incognito & Password Protection** — Automatically pauses learning, suggestions, and AI features in password and incognito fields.
- **Local JSON Backup & Restore** — Export and import your templates and preferences locally.

### Privacy by Architecture
- **No Ads. No Analytics. No Cloud APIs.**
- Your keystrokes, drafts, clipboard items, and AI prompts **never leave your device**.
- Open-source foundation, engineered for transparency and speed.

---

## 4. Release Notes (`v1.2.2` — What's New)

```text
• Initial release of UOAI Keyboard (com.uoai.keyboard)
• 100% offline, ad-free Android keyboard with Material 3 UI
• On-device AI Writing Assistant powered by Universal Offline AI Provider (13 productivity modes: Grammar, Polish, Humanize, Enhance Prompt, Email, Formal, Polite, Casual, Direct, Shorter, Bullets, Summary, Smart Reply)
• 18 curated keyboard themes & mechanical switch sound profiles
• Long-press Spacebar to switch keyboard languages
• Offline voice typing with runtime microphone permission prompt
```

---

## 5. Google Play Data Safety Form Answers

| Question | Answer |
|---|---|
| **Does your app collect or share any of the required user data types?** | **No** |
| **Is all user data processed locally on-device?** | **Yes** — All typing, clipboard, dictionary, templates, and localhost AI inference (`127.0.0.1:8765`) stay strictly on the user's device. |
| **Does the app contain ads?** | **No** (`AD_ID` and AdMob SDKs are completely removed). |
| **Permissions used & justification** | • `RECORD_AUDIO`: Optional runtime permission for offline voice typing.<br>• `VIBRATE`: Tactile haptic feedback on keypress.<br>• `INTERNET`: Used strictly for localhost loopback IPC (`127.0.0.1:8765`) with `com.uoai.provider` (enforced via `uoai_network_security_config.xml`; no external servers are contacted). |

---

## 6. App Access / Reviewer Notes (Play Console)

> **For Google Play Reviewers:**
> 1. Enable **UOAI Keyboard** in Android System Settings → System → Languages & input → On-screen keyboard, then select it as the active keyboard via the Quick Setup wizard on the Home screen.
> 2. All core keyboard features (typing, themes, mechanical sounds, multilingual layouts, clipboard, text editing, templates, and local rule-based text polishing) work immediately out-of-the-box with no account or login.
> 3. For full on-device LLM rewriting inside the **UOAI Assistant** toolbar panel, install the companion **Universal Offline AI Provider** (`com.uoai.provider`), load a local model, start its localhost server (`127.0.0.1:8765`), and approve one-time client access when prompted.

---

## 7. Play Store Graphics & Asset Checklist

| Asset | Required Size | Location |
|---|---|---|
| **App Icon** | `512 × 512 px` (32-bit PNG) | `playstore-assets/ic_playstore_512.png` |
| **Feature Graphic** | `1024 × 500 px` (PNG/JPG) | `playstore-assets/feature_banner_1024x500.png` |
| **Phone Screenshots** | `1080 × 1920 px` (9:16 PNG) | `playstore-assets/phone/` (6 assets) |
| **7-inch Tablet Screenshots** | `1200 × 1920 px` (PNG) | `playstore-assets/tablet-7inch/` (6 assets) |
| **10-inch Tablet Screenshots** | `1600 × 2560 px` (PNG) | `playstore-assets/tablet-10inch/` (6 assets) |
