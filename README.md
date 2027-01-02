# KOX Chat for Android · 2.9.0

Native Kotlin app for Android 8.0 and newer. Android views render the entire app. The client contacts the KOX Chat Vercel API over HTTPS. Neon and media credentials stay on the server. The repository contains the Android client only. Keep the Vercel Git deployment setting disabled for this repository so Android builds do not replace the website.

## Upgrading from 2.7

The 2.9.0 release uses the same application ID, `chat.kox.mobile`, with version code 290. Install the signed build over the official signed 2.7 or 2.8 release. Keep your app data. The temporary signing key generated on the GitHub runner for 2.6 is unavailable. Android will reject an in-place installation over that build. Uninstalling deletes local chats, encrypted media and keys. Keep 2.6 if you need them. Save important files and room codes first. Rejoining by code needs approval and does not recover local messages or owner rights. Full direct chats may require a new room.

## Release build

Use JDK 17 with SDK 35 and Android Build Tools 35.0.0.

```sh
bash gradlew testDebugUnitTest assembleRelease -x lintVitalRelease
```

GitHub Actions archives the unsigned release and checksum. Sign it privately with the same release key for 2.7 and every upgrade, then verify with `apksigner verify --verbose --print-certs`. The 2.7 signer certificate SHA-256 fingerprint is `38:68:0A:27:D3:E8:37:11:82:4F:2D:86:B9:06:DC:86:2D:9C:68:FF:52:B9:26:DB:63:EC:EB:55:4C:49:39:2C`. Increase the version code each time. Keep private keys and passwords outside Git and CI artifacts. The Vercel version field is advisory only.

## First conversation

1. Tap New chat and save your name and birth date. A photo, bio and location are optional. Only share a code with people you trust.
2. Create a room and send its code to someone who uses KOX Chat on Android or the web. Code lookup hides owner details. The owner receives their name and birth date for approval.
3. Review the request in the conversation. Compare the security code in chat settings over a trusted channel.
4. Tap + for photos, files or a poll. Hold a message for actions such as reply, save and react. Chat settings include read receipts, conversion to a group, member roles and permissions.
5. Settings controls profile, accent, device authentication, notifications and media download. Local copies outlive the server delivery window. Use Reset before uninstalling to request removal of the associated server data.

## Scope and verification

The app uses P-256 key agreement and AES-GCM compatible with KOX web. The Android Keystore protects the local database key. Room membership, routing metadata, timestamps and membership approvals are handled by the server. This client does not rotate existing group keys after a member leaves. Opening a new room creates a fresh key. Exported files are outside the app's control.

## Notifications

Open Settings → Notifications, enable alerts and grant Android permission. Choose categories, sound and previews. Room settings can mute a conversation. When the app lock is on, previews stay private. Tapping a notification selects the matching room after unlocking.

Normal mode targets one-second foreground checks, with active-room priority, batched inbox checks and a separate outbox. Timing depends on network conditions and server load. With notifications and missed-alert checks enabled, Android schedules a small private check every 15 minutes or later. It returns counters and membership status without messages, media, or a read acknowledgement. It runs only outside the app and turns off in Power mode. No always-on service runs. For optional closed-app alerts, choose Connect server alerts, allow notifications in a supported browser and return to KOX. A dedicated browser service worker receives generic messages through Web Push. The browser requires permission and network access. No message text or decryption key is passed to the browser for these alerts. Reconnect after clearing browser data.

Power mode reduces foreground checks to about every three seconds. It stops polling and pauses network activity when the app leaves the foreground. Enable it while online and wait for server disconnection before closing if browser alerts were linked. Pending changes are retried in the foreground. Alerts already sent to the browser may still arrive.

## Local history in 2.9.0

Ending a chat closes the server room. Open the original chat in the list to read the messages and downloaded attachments already on this Android device. A message removed by an admin stays marked as a local copy. The server cannot restore missed files or data cleared from the device. Download important attachments before the server deadline. To remove a closed conversation, open its settings and choose Remove local chat.

## Local data

Android Keystore protects database records. The optional 4–10 digit PIN gates the app interface. It does not change the keystore key. The system device lock can be used instead or as a fallback. Hide a chat by holding it, then restore it under History → Hidden. Drafts are local. Download full files manually. Image, text and PDF previews support files up to 12 MiB. Other documents can be saved and opened in an Android app. Donate opens a UPI app after a user chooses an amount. The destination is checked against the expected QR digest.

## Saved messages

Saved copies are independent of chat and server retention. Optional PIN (4 or more digits) or password protection wraps a device-only collection key. Export creates a readable ZIP with a JSON index and attached files. A full data reset or uninstall destroys the collection. Biometric unlock uses a per-use Android Keystore key on compatible Android 9+ devices. Changing the Saved lock removes biometric access. The menu in Chats and Settings opens the feature finder.

## Tests

JVM and Robolectric tests cover queued message ordering, power mode, encrypted file export, pairing validation, key agreement, authenticated messages, file rules, screen navigation, layouts, notification privacy and routing, PINs, date checks and encrypted local history. Rendered screens are in app/build/screens and use fictional sample messages. Tests do not contact production or emulate a physical phone’s hardware keystore. Validate battery behavior, large files, different screen sizes, accessibility and interrupted transfers on devices before distributing a release build.

## Conversation controls in 2.9.0

Tap the info icon or hold a message to see reactions, Reply, Save, Copy, sent time, available read times and more actions. Tap a highlighted reaction again to remove it. Saved bookmarks are separate from Save on a file card. Save writes a copy to the selected folder. Open with gives the chosen app temporary read access to a single attachment. That app can retain a copy.

The active conversation reuses rows during presence, typing and read updates. Navigation and the compose area stay still. The Latest button returns to the end of a conversation. APK updates keep the same application identity.

## Saved and live alerts in 2.9.0

Open Saved settings to remove the separate lock, manage device biometrics, or require unlocking before saving. By default the bookmark action can seal new copies using a public key even while reading is locked. Unlock an older protected collection once to enable this. Preview, Share and Open with work from Saved even if the source chat was removed. Download alone writes to a user-selected external location.

Swipe a message left to reply. In Notifications, enable missed checks and choose Live alerts for 1 hour for a temporary Android foreground service. While away, it checks counters about every ten seconds plus network time. Tap Stop in the persistent notification to finish early. The service does not start automatically. Power mode turns it off. Android may limit or end sessions. A paired browser may notify separately during live mode.
