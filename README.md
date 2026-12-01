<p align="center">
  <picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/header-dark.png">
  <img src="assets/header-light.png" alt="Bmax" width="520">
</picture><br>
  <img src="assets/badges/version.svg" alt="version: 1.0.0">
  <img src="assets/badges/android.svg" alt="install: Android 9+">
  <img src="assets/badges/ui.svg" alt="UI: Kotlin / Compose">
</p>

# Bmax

An on-device AI assistant for Android. Ask questions, point the camera at something, dictate anywhere you can type, and let Max tap, scroll and read the screen for you. Every model runs locally on your phone: no account, no cloud, nothing leaves the device.

**Kotlin · Jetpack Compose · Cactus on-device inference**

## Your phone, with an assistant inside

- **Ask Max anything.** Chat with the assistant, pick the model that fits the question, and try prompts in the Playground.
- **See through the camera.** Bmax Lens describes what you're looking at with a local vision model.
- **Voice everywhere.** A voice keyboard for any app, Quick Settings tiles, an assistant shortcut and a floating bubble, so Max is one tap away.
- **Let Max work the screen.** On your command it can tap a button by name, type, search, scroll and read what is on screen to summarise or check it. It never types into password fields.
- **Run flows.** Chain actions into routines and fire them with a single command.
- **A library of local models.** Download and manage on-device text, vision, speech and utility models, and use them across the app.

## In the app

<p align="center">
  <img src="assets/splash.jpg" alt="Bmax home" width="15%">
  <img src="assets/ask.jpg" alt="Ask Bmax" width="15%">
  <img src="assets/models.jpg" alt="On-device model library" width="15%">
  <img src="assets/flows.jpg" alt="Flows" width="15%">
  <img src="assets/flow-detail.jpg" alt="Flow steps" width="15%">
  <img src="assets/anywhere.jpg" alt="Bmax Anywhere" width="15%">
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

## Credits

- **Cactus**: on-device inference engine.
- **Desert Ant Labs**: on-device model builds.
- **AndroidX / Jetpack Compose**: application and UI libraries.
- **Instrument Sans** and **JetBrains Mono**: app fonts.
