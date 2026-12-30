# AI Animator Android

This native Android app creates a draggable floating prompt menu and connects to OpenRouter to generate beginner-friendly, step-by-step animation plans for Roblox Animate It!.

## Included
- Local API-key entry screen.
- API key encrypted with Android Keystore on the device.
- Permission flow for display-over-other-apps.
- Draggable, minimizable floating control panel with prompt input, separate accessibility/Roblox/Animate It! statuses, and accessible-control summaries.
- OpenRouter request using the `openrouter/free` model route.
- Validated AI-generated JSON plans with 2–8 chronological keyframes (body part, Turn/Move tool, axis, amount, and note) displayed as instructions in the floating menu.
- Approval-gated guided sessions with pause, resume, stop, restart, preview, previous/next keyframe navigation, and progress display.
- Verified accessibility actions: body-part selection, Turn/Move tool selection, timeline navigation through an exposed seekbar/range control, and Play activation. Each action is queue/poll based and only dispatched inside Roblox.
- Automatic 3D rotation/position editing is not claimed; axis amounts and gizmo movement remain manual because Roblox's 3D interface may not expose a verified control.
- Local plan history on the phone, including reopen, delete, clear, and execution status.

The app only activates controls that Android exposes. It does not use invented coordinates or dispatch gestures. Follow the generated instructions for unexposed 3D gizmos: select the body part and tool, move the timeline, apply the axis amount manually, then verify the result visually. Press Play to preview and save/export through Animate It! manually.

## Accessibility helper status
The opt-in accessibility helper is restricted to `com.roblox.client`. It detects Roblox window events and checks up to 250 accessible nodes. A private SharedPreferences heartbeat reports whether the service is connected. After approval, the app can dispatch one exact-label click for a body part or Turn/Move tool, set an exposed seekbar/range timeline control, or click an exposed Play control. It does not use coordinates or dispatch gestures, and it does not inspect or store unrelated app content. Roblox's 3D transform gizmos may not be exposed; those operations remain manual until physical-device testing proves a reliable control. Detecting Roblox does not verify that Animate It! is open.

## Build
Use Java 17 and Android SDK Platform 35. A Gradle 8.9 wrapper is included. From the repository root, run `cd AI-Animator-App && ./gradlew :app:testDebugUnitTest :app:assembleDebug`. The debug APK is written to `AI-Animator-App/app/build/outputs/apk/debug/app-debug.apk`. You can also open `AI-Animator-App` in Android Studio and select **Build > Build Bundle(s) / APK(s) > Build APK(s)**. Minimum Android version: Android 8.0 (API 26).

## Key safety
Enter the key only on the phone. Do not paste it into chat, screenshots, source code, or a shared APK. A parent/account owner should manage the provider account, terms, and usage limits.
