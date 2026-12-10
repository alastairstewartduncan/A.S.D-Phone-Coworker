# A.S.D Coworker

An agentic AI app for Android (built for Pixel): chat with an agent that works inside projects, uses tools, and runs tasks on a schedule. Choose the AI provider and model for each job.

## Install

Every push to `main` builds an APK on GitHub Actions and publishes it under **Releases** (`build-N`). Open the latest release on the phone, download `ASD-Coworker-N.apk` and install it. Builds share one signing key, so each new build installs over the last.

First run: **Settings → Providers**, add an API key, then **Fetch** and pick a model for *Chat* and *Scheduled tasks*.

## What's in phase 1

| Area | Status |
|---|---|
| Projects with their own chat, instructions and private file folder | ✅ |
| Agent loop with tool calling (up to 15 steps per turn) | ✅ |
| Tools: `get_datetime`, `list_files`, `read_file`, `write_file`, `append_file`, `http_get` | ✅ |
| Providers: Anthropic, OpenAI, Gemini, OpenRouter, Ollama / LM Studio on a home server (any OpenAI-compatible URL) | ✅ |
| Provider + model chosen per job, model list fetched from the provider | ✅ |
| API keys encrypted with the Android Keystore | ✅ |
| Scheduled tasks (daily at a time, or every N ≥ 15 min) via WorkManager, results saved to `runs/` in the project + notification | ✅ |
| Run log with tokens, tool calls and duration | ✅ |
| Import files into a project | ✅ |

## Roadmap

- **Phase 2:** MCP servers (Streamable HTTP, Kotlin MCP SDK), Skills (SKILL.md folders, loaded on demand), meeting recording → transcript (Whisper on-device or cloud) → minutes / actions / fit-gap summaries.
- **Phase 3:** Workflows and triggers: geofence, Wi-Fi, charging, notification rules, NFC, share sheet, Quick Settings tile, widget. Per-workflow tool allowlists and "ask before sending/deleting".
- **Phase 4:** Offline models: Gemini Nano (ML Kit Prompt API, Pixel 9/10) and Gemma via LiteRT/MediaPipe, with automatic fallback when there's no signal.

## Layout

```
app/src/main/java/com/asd/coworker/
  ai/        provider-neutral messages, Anthropic + OpenAI-compatible adapters, HTTP
  agent/     agent loop, runner (chat + scheduled), built-in tools
  data/      Room entities/DAOs, per-project file store
  settings/  providers, jobs, DataStore + Keystore-encrypted keys
  work/      WorkManager scheduling and notifications
  ui/        Compose screens and view models
```

Build locally: open in Android Studio, or `./gradlew assembleDebug` (JDK 17+).

## Pixel Watch app (optional)

Each release also has `ASD-Coworker-Watch-N.apk`. To install it on the watch:
1. On the watch: Settings → Developer options → turn on ADB debugging and Wireless debugging (tap the build number 7 times to unlock Developer options).
2. On a PC with Android platform tools: `adb pair <watch-ip>:<pair-port>` then `adb connect <watch-ip>:<port>`.
3. `adb install ASD-Coworker-Watch-N.apk`

The watch app talks to the phone app (ask by voice, today's focus, run workflows). Both must come from the same release build so their signatures match.

## Home PC server

See `pc-server/README.md` for an MCP server that gives the agent your PC's files, your apps' databases, Garmin data and Ollama over Tailscale.
