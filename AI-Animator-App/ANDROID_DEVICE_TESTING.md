# Android / Animate It! device verification checklist

## What CI does and does not prove

GitHub Actions runs JVM unit tests and builds/verifies the APK. It does not install Roblox, inspect Animate It's live accessibility tree, or prove that any control action changes the editor. This checkout has no `adb` executable, connected Android device, or supplied screen recording. No emulator or physical-device interaction has been performed here.

## Safe device test setup

1. Install the debug APK on a test Android phone. Save an OpenRouter key locally in the app; do not capture or share the key in screenshots/video.
2. Grant **Display over other apps** through Android's own settings.
3. Enable the AI Animator accessibility helper through Android Accessibility settings. Confirm the app reports it enabled and connected.
4. Open Roblox and enter Animate It!. Keep the app in the foreground and make sure no account, purchase, or security dialog is open.
5. Generate and review a harmless test plan. Do not approve a multi-keyframe run until single-control checks pass.

## Required acceptance tests

Record each result as **passed**, **failed**, or **not exposed**; keep the exact device model, Android version, display size/orientation, Roblox version, and Animate It! editor state.

| Test | Pass criteria |
| --- | --- |
| Roblox foreground detection | Roblox is reported only when its package is foreground; switching away clears its control summary. |
| Body-part node inspection | Each supported part is identified as exactly one visible, clickable node, if exposed. Duplicate/missing labels must stop the action. |
| Body-part selection | After the click, accessibility reports selected/checked state for the requested part. A dispatched click without that state is **not** a pass. |
| Turn/Move selection | The exact tool node is unique and accessibility reports it selected before the next step. |
| Timeline | The timeline exposes a range; after `ACTION_SET_PROGRESS`, its reported current value matches the requested value within tolerance. Also compare the editor's displayed time. |
| Play/preview | Play is exposed and actionable; after activation a Pause control/state appears and playback visibly starts. |
| Joint transform | With a single approved keyframe, verify actual X/Y/Z Turn and Move values on a disposable project. Check resulting pose visually and numerically if Animate It! exposes values. |
| Keyframe creation | Confirm Animate It! creates/updates exactly one keyframe at the intended time and pose; repeat the same run to check duplicate behavior. |
| Recovery | Pause, resume, stop, switch away from Roblox, disconnect accessibility, and remove overlay permission during a disposable run. No later action may fire after a stop, lost foreground, or unverified control. |
| Multi-keyframe run | Only after all prior tests pass, run at least three chronological keyframes and verify each timeline position, selected part/tool, pose, and keyframe in the editor. |

## Current automation boundary

The service uses exact accessibility labels and Android accessibility node actions. It rejects ambiguous matching labels, verifies selected/checked state after selection, verifies the exposed timeline range value, and verifies playback only when a Pause control appears. If Android does not expose the expected state, the sequence stops and reports the reason.

This does not operate Animate It's 3D gizmos. No verified accessible field or control for applying a joint's numeric X/Y/Z transform or confirming keyframe creation has been established. Do not add a coordinate/gesture calibration based on assumed positions. A future visual/gesture adapter needs explicit MediaProjection consent, device/display-specific calibration, confidence thresholds, foreground/window checks, revalidation before every gesture, and the acceptance tests above on real devices before it can be enabled by default.
