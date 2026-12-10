# Kardo

A private Android card wallet that makes everyday details quick to reach. Save a card, choose a favorite, and copy individual fields after a secure unlock. Built for Android 12+ with a navy, teal, and blue interface, short transitions, and system haptics.

## Use

- Create your wallet using a strong biometric or your phone’s PIN/password.
- Tap Add card to take a photo, choose existing card photos, or enter details manually. If recognition cannot identify card details, choose another image or continue manually.
- Choose Portrait or Landscape to fit the full card, then scan both sides. Recognition handles numbers split across 2–4 rows and retries rotated text when needed. Review card fields and printed bank/network/tier suggestions before saving. Manual entry requires only the number.
- Scan the letter-and-number security grid on a debit card’s reverse. Review each cell, keep leading zeros, and copy cells individually after authentication. The optional grid editor stays collapsed until needed.
- Search by keyword or full/partial card number after unlocking. Group and combine filters by bank, card product, type, network, or tier. Groups and cards sort A–Z.
- Review detected metadata or enter your own. New banks, products, types, networks, and tiers become reusable custom options.
- Swipe the featured card between its front and quick-copy details, or open a card for Card, Details, Grid and About pages. Labelled tabs also work without swiping. Reveal and Share stay within reach; revealed values hide after 15 seconds or when you leave the page. Copying authenticates without closing the card.
- Add the search widget from Settings or your launcher. Unlock, type a query, and press Search to see up to three matches with individual copy actions. Android may disable widgets after an explicit Force stop until you reopen the app.
- Tap Share beside a card and authenticate to preview its fields. Deselect anything unwanted, then authenticate to send through your chosen app. All available fields, including CVV and grid cells, start selected. The destination receives readable text and may upload or retain it.
- Export an encrypted backup to a local folder. Keep the recovery key separately. Restore needs both the export and that key, and replaces the current wallet only after verification and authentication.

## Privacy

Kardo has no internet permission, account, telemetry, or background service. All saved card fields and custom options are encrypted with AES-256-GCM. Search runs inside the authenticated session and has no separate search index or history. Android Keystore protects the vault key and requires authentication. Vault files are excluded from automatic cloud backups and device transfers. Camera captures and selected photos are processed offline in memory; Kardo never saves a photo copy. Original photos remain in your gallery or source app. Screenshots, insecure display capture, and Recents previews are protected using Android controls.

The landing page shows the offline guarantee and links to Kardo’s Android app settings. Internet access is already absent; Android does not offer a universal per-app internet toggle that Kardo can switch itself.

The [privacy policy](docs/privacy-policy.md) is bundled in the app and readable before unlock or from Settings.

Copying hands a value to Android’s clipboard and the destination app. Kardo marks clips sensitive and clears its own clip after 45 seconds while focused. Android 13+ also provides automatic clipboard expiry. On Android 12, background clipboard expiry is not guaranteed. Other keyboards or clipboard tools may retain copies. Screen-capture protection also depends on Android and device integrity.

Uninstalling, losing the phone, or resetting its screen lock may make the local vault inaccessible. Keep an export and recovery key. Exported files are encrypted, but the destination folder and other apps can manage or sync them. There is no recovery service. NFC, account records, document attachments, and cloud sync are future work.

## Build

Open in Android Studio with SDK 36 and JDK 17+ (the build is verified with JDK 21), or run

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
./gradlew connectedDebugAndroidTest
```

The phone APK is at `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`. A universal debug APK is in the same folder. Optimized ARM64 builds are about 23 MB. See [closed testing](docs/releasing.md) for signed bundles, release branches and Google Cloud builds. Gradle downloads build dependencies, and the installed app works offline from its first launch. CI checks the merged app manifest and fails if a dependency adds internet permission.

Kotlin and native Android Views power the UI. CameraX captures still images on demand. Tesseract4Android and the bundled accuracy-focused `tessdata_best` English model perform OCR locally. The larger model trades storage and scan time for recognition quality; no continuous OCR runs in the background. Rotation retries run only when the first read lacks the needed details, reuse one OCR engine and release rejected images immediately. Both-side results stay in memory and are cleared when scanning leaves the foreground. Glare, embossing and unusual layouts can still need correction. Printed details provide editable metadata suggestions, never a guarantee of the exact tier.

Artwork includes 23 verified bank identities, with neutral styling for other banks. Official bank logos and palettes are bundled with source links in `app/src/main/assets/banks.json`. Logo wordmarks preserve their supplied artwork. HDFC and ICICI card text use bundled Open Sans and Mulish with their open-font licenses. Other card text uses system fonts where bank font redistribution rights are unverified. Number prefixes alone do not establish bank, type, or tier. Older vaults and backups remain readable. [OCR model attribution and checksum](app/src/main/assets/tessdata/NOTICE) are bundled alongside its license.
