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
- Approval-gated accessibility commands with unique IDs, expected-result descriptions, requested/dispatched/acknowledged/verifying/verified/failure/timeout states. Body-part/tool selection proceeds only when the node exposes selected state; timeline changes proceed only when the reported range value matches; preview is verified only when a Pause control appears.
- Optional Android MediaProjection capture started only after an in-app explanation and Android's own screen-sharing approval. Frames are handled in memory only, cleared after local processing, and examined only when the accessibility helper has a fresh observation that Roblox is foreground. The foreground service notification remains visible, and capture can be stopped from Googie or Android.
- Bundled on-device ML Kit text recognition for exact visible labels (for example body-part names and Turn/Move). It reports pixel bounding boxes and a temporal-stability score, rejects duplicate labels as ambiguous, and does not authorize gestures. OCR cannot identify unlabeled character geometry, 3D gizmos, playhead position, or icon-only keyframe controls; accessibility evidence remains a separate source.
- Automatic 3D rotation/position editing is not claimed; axis amounts and gizmo movement remain manual because Roblox's 3D interface may not expose a verified control.
- Local plan history on the phone, including reopen, rename, delete, clear, and execution status.

The app only activates controls that Android exposes. It does not use invented coordinates or dispatch gestures. The optional capture flow uses Android's MediaProjection consent and foreground-service requirements; denying consent captures nothing. No captured frame is saved or sent to OpenRouter. Follow the generated instructions for unexposed 3D gizmos: select the body part and tool, move the timeline, apply the axis amount manually, then verify the result visually. The app cannot verify or claim keyframe creation. Press Play to preview and save/export through Animate It! manually.

## Accessibility helper status
The opt-in accessibility helper is restricted to `com.roblox.client`. It detects Roblox window events and checks up to 250 accessible nodes. A private SharedPreferences heartbeat reports whether the service is connected. After approval, the app can request an exact-label click for a body part or Turn/Move tool, set an exposed seekbar/range timeline control, or click an exposed Play control. It also reports exact accessible labels for axis, playhead and keyframe targets if Roblox exposes them, without implying those labels are selectable. Each operation has a unique ID and expected result; the next dependent operation is halted unless that expected state is reported by accessibility. An Android-accepted request alone is not considered success. It does not use coordinates or dispatch gestures, and it does not inspect or store unrelated app content. Roblox's 3D transform gizmos and keyframe creation remain unautomated and unverified. Detecting Roblox does not verify that Animate It! is open.

## Physical-device verification
No physical device or emulator was available in the development environment. Use [ANDROID_DEVICE_TESTING.md](ANDROID_DEVICE_TESTING.md) to verify consent/revocation, foreground-only frame processing, node exposure, selection/tool state, timeline values, playback, joint transforms, and keyframe creation before relying on automation.

## Build
Use Java 17 and Android SDK Platform 35. A Gradle 8.9 wrapper is included. From the repository root, run `cd AI-Animator-App && ./gradlew :app:testDebugUnitTest :app:assembleDebug`. The debug APK is written to `AI-Animator-App/app/build/outputs/apk/debug/app-debug.apk`. You can also open `AI-Animator-App` in Android Studio and select **Build > Build Bundle(s) / APK(s) > Build APK(s)**. Minimum Android version: Android 8.0 (API 26).

## Key safety
Enter the key only on the phone. Do not paste it into chat, screenshots, source code, or a shared APK. A parent/account owner should manage the provider account, terms, and usage limits.
