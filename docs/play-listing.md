# Google Play listing

## Store text

**App name** — Kardo – Offline Card Wallet

**Short description** — Your cards, organized offline. Unlock, search, scan and copy in seconds.

**Full description**

Keep everyday card details close with Kardo, an offline card wallet for Android 12 and newer.

Save a card number and add optional expiry, name, nickname, security code or letter-and-number security grid. Scan both sides with your camera or choose existing front and back photos from your device. Review the recognized details before saving, or enter them manually if a photo cannot be identified. Card recognition runs on your phone with a bundled model; Kardo saves no photo copy.

Find the right card quickly

• Search by keyword or a complete or partial card number after unlocking.
• Group cards by bank, card product, type, network or tier, with alphabetical sorting.
• Combine filters and add reusable custom options.
• Open the search widget for a compact window showing up to three matches.

Copy and share with control

• Copy individual fields after authenticating.
• Select fields to share as text using Android's app chooser.
• Review selected fields carefully. Saved security codes are included by default and can be deselected.

Built around local storage

• Encrypted card storage protected by Android Keystore.
• Strong biometric unlock with your phone's PIN/password fallback.
• Automatic locking when you leave the app.
• Android screenshot and Recents preview protection.
• No internet permission, online account, advertising, analytics or background sync.
• Encrypted export and restore with a separate recovery key.

Keep an encrypted backup and its recovery key separately. Losing your phone or its security keys can make local data inaccessible. Pasted or shared details become readable to the receiving app, which may retain or upload them. A selected backup folder may sync under its provider's settings. Device security and clipboard behavior depend on Android and your device.

Kardo stores reference records and has no payment or bank-account connection. Bank and card-network names identify your records. Kardo is independently developed and has no bank or network affiliation. Store other people's details only with permission.

## Listing setup

| Field | Value |
| --- | --- |
| Package | `app.kardo` |
| Default language | English (United States), `en-US` |
| App or game | App |
| Pricing | Free |
| Suggested category | Finance |
| Support email | ratnakarravada11@gmail.com |
| Closed testing | Reuse Clubhouse tester email list, India availability |
| Privacy policy | [Kardo Privacy Policy](https://ratnakar-ravada.github.io/kardo/privacy/) |

Use Kardo's own artwork in the icon and feature graphic. Phone screenshots must show synthetic example records only. Official bank artwork in the app does not imply affiliation or grant redistribution rights.

## App access instructions

Kardo uses the review device's Android authentication. It has no app account, server login, paid access or invitation requirement inside the app.

1. Use an Android 12+ device with a secure screen lock configured in Android Settings. A phone PIN/password is sufficient; biometric enrollment is optional.
2. Open Kardo, tap **Create my wallet**, and complete Android's system authentication with the review device's own screen-lock credential.
3. Tap **Add card** and use synthetic details. Example number `4242 4242 4242 4242`, expiry `12/30`, name `ALEX MORGAN`, nickname `Demo card` and optional CVV `123`. These values are examples for reviewing the interface. Do not enter real payment data.
4. Review search, grouping, filters, card details and individual copying. Authentication prompts use the review device's screen lock each time.
5. From **Settings**, add the search widget or use the Android launcher's widget picker. Open it, authenticate, search and press the keyboard Search action to show compact results.
6. For sharing, tap **Share** beside a card, select fields, authenticate and choose an app. Use only the synthetic record.
7. Camera permission is optional. Tap **Scan card** for the camera, or **Add card → Choose photos** for local photo import without camera access. Review extracted fields before saving; unclear or non-card images offer manual entry.
8. The privacy policy is accessible on the initial screen and in **Settings**. Leaving Kardo locks the wallet.

No credentials need to be supplied by the developer. A reviewer's device credential must never be sent to the developer.

## Declarations to review in Play Console

| Item | Current app behavior |
| --- | --- |
| Ads | No ads or advertising SDK |
| App account | No account creation or login; Android authentication only |
| Data collection | No app or bundled SDK transmission off-device; no internet permission |
| Sharing | Explicit field selection and Android chooser, clipboard copy, and user-selected encrypted export destination |
| Camera | Optional foreground card scan, on-device OCR, captured images stay in memory |
| Deletion | Delete a card, replace the vault on restore, clear app storage or uninstall; independently delete exports and external copies |
| Financial functions | Stores user-entered reference details; no payments, transfers, lending, bank access or financial advice |
| Target audience | Intended for adult owners or authorized users of payment cards; select the applicable adult age range |
| Content rating | Complete the questionnaire for this utility; no public user-generated feed or in-app chat |

Google's Data safety definitions exclude processing only on the device and provide an exception for certain user-initiated transfers. Review those definitions against the current build when completing the form. A destination app or file provider can independently send selected content off-device. Complete the financial features declaration using the actual choices shown in Console, including a description of local reference storage if requested.

Sources — [Google Play User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311), [Data safety definitions](https://support.google.com/googleplay/android-developer/answer/10787469), [Financial features declaration](https://support.google.com/googleplay/android-developer/answer/13849271).

## Release notes

Import existing card photos entirely offline. Choose front and back together, review extracted details, or enter them manually when a photo is unclear or does not appear to contain a card. Photo imports support rotation and large-image downsampling, without broad media permissions or saved photo copies.
