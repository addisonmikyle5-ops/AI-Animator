# AI Animator Android — Stage 1

This native Android project creates a draggable floating menu and connects its prompt box to OpenRouter.

## Included
- Local API-key entry screen.
- API key encrypted with Android Keystore on the device.
- Permission flow for display-over-other-apps.
- Floating menu with prompt input.
- OpenRouter request using the `openrouter/free` model route.
- AI-generated animation plan displayed in the floating menu.

## Not included yet
It does NOT control Roblox, move the avatar, or operate Animate It's editor. That is a separate stage requiring testing of the game's visible controls and Android accessibility behavior. It cannot access Roblox's private game memory.

## Build
Open this folder in Android Studio, sync Gradle, then build the debug APK. Minimum Android version: Android 8.0 (API 26). This ZIP is source code, not an APK.

## Key safety
Enter the key only on the phone. Do not paste it into chat, screenshots, source code, or a shared APK. A parent/account owner should manage the provider account, terms, and usage limits.
