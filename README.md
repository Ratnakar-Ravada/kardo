# Kardo

A private Android card wallet that makes everyday details quick to reach. Save a card, choose a favorite, and copy individual fields after a secure unlock. Built for Android 12+ with a navy, teal, and blue interface, short transitions, and system haptics.

## Use

- Create your wallet using a strong biometric or your phone’s PIN/password.
- Scan a card’s number and expiry on-device, review the result, and save. Manual entry requires only the number. Other details are optional.
- Search by keyword or full/partial card number after unlocking. Group and combine filters by bank, card product, type, network, or tier. Groups and cards sort A–Z.
- Review detected metadata or enter your own. New banks, products, types, networks, and tiers become reusable custom options.
- Add the search widget from Settings or your launcher. Unlock, type a query, and press Search to see up to three matches with individual copy actions. Android may disable widgets after an explicit Force stop until you reopen the app.
- Tap Share beside a card, deselect any unwanted fields, authenticate, and choose an app. All available fields, including CVV, start selected. The destination receives readable text and may upload or retain it.
- Export an encrypted backup to a local folder. Keep the recovery key separately. Restore needs both the export and that key, and replaces the current wallet only after verification and authentication.

## Privacy

Kardo has no internet permission, account, telemetry, or background service. All saved card fields and custom options are encrypted with AES-256-GCM. Search runs inside the authenticated session and has no separate search index or history. Android Keystore protects the vault key and requires authentication. Vault files are excluded from automatic cloud backups and device transfers. Camera captures stay in memory, and screenshots, insecure display capture, and Recents previews are protected using Android controls.

The [privacy policy](docs/privacy-policy.md) is bundled in the app and readable before unlock or from Settings.

Copying hands a value to Android’s clipboard and the destination app. Kardo marks clips sensitive and clears its own clip after 45 seconds while focused. Android 13+ also provides automatic clipboard expiry. On Android 12, background clipboard expiry is not guaranteed. Other keyboards or clipboard tools may retain copies. Screen-capture protection also depends on Android and device integrity.

Uninstalling, losing the phone, or resetting its screen lock may make the local vault inaccessible. Keep an export and recovery key. Exported files are encrypted, but the destination folder and other apps can manage or sync them. There is no recovery service. NFC, account records, document attachments, and cloud sync are future work.

## Build

Open in Android Studio with SDK 36 and JDK 17+ (the build is verified with JDK 21), or run

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
./gradlew connectedDebugAndroidTest
```

The phone APK is at `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`. A universal debug APK is in the same folder. Optimized ARM64 release builds are about 13 MB. See [closed testing](docs/releasing.md) for signed bundles, release branches and Google Cloud builds. Gradle downloads build dependencies, and the installed app works offline from its first launch.

Kotlin and native Android Views power the UI. CameraX captures one image per scan. Tesseract4Android and the bundled `tessdata_fast` English model perform OCR locally, with manual review for glare, embossed numbers, and unusual layouts. Artwork includes 23 verified bank identities, with neutral styling for other banks. Official bank logos and palettes are bundled with source links in `app/src/main/assets/banks.json`. Logo wordmarks preserve their supplied artwork. HDFC and ICICI card text use bundled Open Sans and Mulish with their open-font licenses. Other card text uses system fonts where bank font redistribution rights are unverified. Reference catalogs provide editable suggestions, and number prefixes alone do not establish bank, type, or tier. Older vaults and backups remain readable. Model attribution is bundled in `app/src/main/assets/tessdata/LICENSE`.
