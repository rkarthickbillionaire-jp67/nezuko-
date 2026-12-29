# KOX Chat for Android · 2.5.0

Native Kotlin app for Android 8.0 and newer. Android views render the entire app. The client contacts the KOX Chat Vercel API over HTTPS. Neon and media credentials stay on the server. The repository contains the Android client only. Keep the Vercel Git deployment setting disabled for this repository so Android builds do not replace the website.

## Run

Open the project in Android Studio or use JDK 17 with Android SDK 35 and Build Tools 35.0.0.

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions builds a debug APK, verifies the signing structure and includes a SHA-256 checksum in the KOX-Chat-Android-2.5.0 artifact. This is for testing only. Each clean runner generates a different debug key. Switching between builds with different signing keys requires uninstalling the previous app, which erases the local keys and history. For distribution, use a stable private release key outside the repository.

## First conversation

1. Tap New chat and save your name and birth date. A photo, bio and location are optional. Only share a code with people you trust.
2. Create a room and send its code to someone who uses KOX Chat on Android or the web. The owner name and optional shared photo appear when they check the code. The owner receives their name and birth date for approval.
3. Review the request in the conversation. Compare the security code in chat settings over a trusted channel.
4. Tap + for photos, files or a poll. Hold a message for actions such as reply, save and react. Chat settings include read receipts, conversion to a group, member roles and permissions.
5. Settings controls profile, accent, device authentication, notifications and media download. Local copies outlive the server delivery window. Use Reset before uninstalling to request removal of the associated server data.

## Scope and verification

The app uses P-256 key agreement and AES-GCM compatible with KOX web. The Android Keystore protects the local database key. Room membership, routing metadata, timestamps and owner cards are handled by the server. This client does not rotate existing group keys after a member leaves. Opening a new room creates a fresh key. Exported files are outside the app's control.

Automatic sync and notification checks run while the app is open. No Android background push service is configured. History and keys are installation-specific. This build uses Android screen credentials for app lock. It does not include the website donation flow, a separate KOX PIN or all website customizations. Large transfers need sufficient local storage and should be kept in the foreground.

Offline JVM and Robolectric tests cover key agreement, authenticated messages, file rules, native screen navigation, date checks and encrypted local history. They do not contact production or emulate a physical device's hardware keystore. Test real devices, backgrounding, interrupted transfers, large files and accessibility before distributing a release build.

