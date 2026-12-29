# KOX Chat for Android · 2.6.0

Native Kotlin app for Android 8.0 and newer. Android views render the entire app. The client contacts the KOX Chat Vercel API over HTTPS. Neon and media credentials stay on the server. The repository contains the Android client only. Keep the Vercel Git deployment setting disabled for this repository so Android builds do not replace the website.

## Upgrading from 2.5

This test build uses a separate application ID, `chat.kox.mobile`. GitHub generated a temporary signing certificate for 2.5.0. Keep the older app installed to retain its chat keys and local files. Rejoin through a code and approval. Existing chat owners keep owner privileges in the installation where they created the room. Full two-person rooms may need a new room for a new installation.

## Run

Open the project in Android Studio or use JDK 17 with Android SDK 35 and Build Tools 35.0.0.

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions builds a debug APK, verifies the signing structure and includes a SHA-256 checksum in the KOX-Chat-Android-2.6.0 artifact. This is for testing only. Each clean runner generates a different debug key. Switching between builds with different signing keys requires uninstalling the previous app, which erases the local keys and history. For distribution, use a stable private release key outside the repository.

## First conversation

1. Tap New chat and save your name and birth date. A photo, bio and location are optional. Only share a code with people you trust.
2. Create a room and send its code to someone who uses KOX Chat on Android or the web. The owner name and optional shared photo appear when they check the code. The owner receives their name and birth date for approval.
3. Review the request in the conversation. Compare the security code in chat settings over a trusted channel.
4. Tap + for photos, files or a poll. Hold a message for actions such as reply, save and react. Chat settings include read receipts, conversion to a group, member roles and permissions.
5. Settings controls profile, accent, device authentication, notifications and media download. Local copies outlive the server delivery window. Use Reset before uninstalling to request removal of the associated server data.

## Scope and verification

The app uses P-256 key agreement and AES-GCM compatible with KOX web. The Android Keystore protects the local database key. Room membership, routing metadata, timestamps and owner cards are handled by the server. This client does not rotate existing group keys after a member leaves. Opening a new room creates a fresh key. Exported files are outside the app's control.

## Notifications

Open Settings → Notifications, enable alerts and grant Android permission. Choose categories, sound and previews. Room settings can mute a conversation. When the app lock is on, previews stay private. Tapping a notification selects the matching room after unlocking.

In the foreground KOX refreshes the current conversation and checks other rooms in rotation. With notifications enabled, JobScheduler requests periodic checks about every 15 minutes with network access. Actual delivery depends on Android scheduling, battery and network conditions. Live sync is an optional one-hour foreground data sync with a visible stop button. There is no Firebase or always-on push provider. Force-stopping the app suspends delivery. Pending uploads and large transfers are best kept in the foreground.

## Local data

Android Keystore protects database records. The optional 4–10 digit PIN gates the app interface. It does not change the keystore key. The system device lock can be used instead or as a fallback. Hide a chat by holding it, then restore it under History → Hidden. Drafts are local. The image and text preview supports files up to 12 MiB. Other documents including PDFs can be saved and opened in an Android app. Donation requests use the existing server and require a UPI app.

## Tests

JVM and Robolectric tests cover key agreement, authenticated messages, file rules, screen navigation, layouts, notification privacy and routing, PINs, date checks and encrypted local history. Rendered screens are in app/build/screens and use fictional sample messages. Tests do not contact production or emulate a physical phone’s hardware keystore. Validate battery behavior, large files, different screen sizes, accessibility and interrupted transfers on devices before distributing a release build.
