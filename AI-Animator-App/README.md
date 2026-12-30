# AI Animator Android

This native Android app creates a draggable floating prompt menu and connects to OpenRouter to generate beginner-friendly, step-by-step animation plans for Roblox Animate It!.

## Included
- Local API-key entry screen.
- API key encrypted with Android Keystore on the device.
- Permission flow for display-over-other-apps.
- Draggable, minimizable floating control panel with prompt input, separate accessibility/Roblox/Animate It! statuses, and accessible-control summaries.
- OpenRouter request using the `openrouter/free` model route.
- Validated AI-generated JSON plans with 2–8 chronological keyframes (body part, Turn/Move tool, axis, amount, and note) displayed as instructions in the floating menu.
- Approval-gated guided sessions with pause, resume, stop, previous/next keyframe navigation, and progress display. Every movement remains a manual user action; the app does not click or gesture in Roblox.

The app does not directly control Roblox. Follow the generated instructions in Animate It!: use the timeline scrubber to select each time, tap the named body part, choose Turn or Move, adjust the listed axis, and press Play to preview.

## Accessibility helper status
The opt-in accessibility helper currently detects Roblox window events and checks up to 250 accessible nodes in Roblox windows. A private SharedPreferences heartbeat reports whether the service is connected; the overlay reads only this status and the current Roblox window's interactive-node count and exact matches for a small list of known control labels. It does not inspect other apps' content, click controls, perform gestures, capture the screen, or execute animation plans. Roblox's 3D controls may not be exposed to Android accessibility; when they are unavailable, use the manual instructions above. Detecting Roblox does not verify that Animate It! is open.

## Build
Use Java 17 and Android SDK Platform 35. A Gradle 8.9 wrapper is included. From the repository root, run `cd AI-Animator-App && ./gradlew :app:testDebugUnitTest :app:assembleDebug`. The debug APK is written to `AI-Animator-App/app/build/outputs/apk/debug/app-debug.apk`. You can also open `AI-Animator-App` in Android Studio and select **Build > Build Bundle(s) / APK(s) > Build APK(s)**. Minimum Android version: Android 8.0 (API 26).

## Key safety
Enter the key only on the phone. Do not paste it into chat, screenshots, source code, or a shared APK. A parent/account owner should manage the provider account, terms, and usage limits.
