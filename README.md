<p align="center">
  <picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/header-v3-dark.png">
  <img src="assets/header-v3-light.png" alt="Bmax" width="520">
</picture><br>
  <img src="assets/badges/version.svg" alt="version: 1.0.0">
  <img src="assets/badges/android.svg" alt="install: Android 9+">
  <img src="assets/badges/ui.svg" alt="UI: Kotlin / Compose">
</p>

# Bmax: Beyond Maximus

A native Android app that makes tiny single-task models from Cactus and Desert Ant ready to use on your phone. Built for developers and AI enthusiasts who want to try these models on real hardware: no account, no cloud, every model runs locally. Includes **Bmax Voice**, an offline voice keyboard (Whistle model) that works anywhere you can type, as an alternative to Wispr Flow.

**Kotlin · Jetpack Compose · Cactus on-device inference**

## What you can do with it

- **Try the models directly.** Download tiny single-task text, vision, speech and utility models from the Models screen and run them in the Playground.
- **Ask Max.** Chat with the local models and let Max tap, scroll and read the screen for you. It never types into password fields.
- **See through the camera.** Bmax Lens describes what you're looking at with a local vision model.
- **Type by voice, offline.** The Bmax Voice keyboard, Quick Settings tiles, an assistant shortcut and a floating bubble work in any app.
- **Run flows.** Chain model actions into routines and fire them with a single command.
- **Nothing leaves the device.** No account, no cloud; screen reading skips password fields entirely.

## In the app

<p align="center">
  <img src="assets/ask.jpg" alt="Ask Bmax" width="18%">
  <img src="assets/models.jpg" alt="On-device model library" width="18%">
  <img src="assets/flows-nobar.jpg" alt="Flows" width="18%">
  <img src="assets/flow-detail-nobar.jpg" alt="Flow steps" width="18%">
  <img src="assets/anywhere.jpg" alt="Bmax Anywhere" width="18%">
</p>

## Get started

1. Install **Bmax-v1.0.0.apk** from this repository's **Releases** page.
2. Open the app and download the models you want from the **Models** screen. Wi-Fi is recommended for the first download.
3. Enable the pieces you want: the voice keyboard, the assistant shortcut, Quick Settings tiles or the bubble.

Requires **Android 9 or later** on a 64-bit ARM phone (arm64-v8a). Model downloads and optional production features are the only network access; inference stays on the device.

## On-device by design

Text, vision and speech inference run locally through the **Cactus** engine, bundled as a native library. What the assistant sees or hears is used to answer your command and is not stored or sent anywhere. Screen reading skips password fields entirely, and Max refuses to type into them.

## Build from source

Requires **JDK 17**, **Android SDK 37**, **NDK 28.2.13676358** and **CMake**.

```bash
./gradlew assembleRelease
```

The project uses Kotlin 2.3.0, Jetpack Compose, Android Gradle Plugin 8.13.0 and the Desert Ant model libraries (`ai.desertant`). The prebuilt Cactus engine for arm64-v8a ships in `app/src/main/cpp/cactus`. An optional Desert Ant Labs production key can be added as `DAL_API_KEY` in `local.properties`; the app runs without it.

## Star History

<p align="center">
  <img src="assets/star-history-2026-12.svg" alt="Bmax star history chart" width="600">
</p>

*Star growth as of December 2026 (snapshot).*

## Credits

- **Cactus**: on-device inference engine.
- **Desert Ant Labs**: on-device model builds.
- **AndroidX / Jetpack Compose**: application and UI libraries.
- **Instrument Sans** and **JetBrains Mono**: app fonts.
