# Play listing assets

| File | Size | Purpose |
| --- | --- | --- |
| `icon-512.png` | 512 × 512 | Full-bleed Play icon, matching the app's vector mark |
| `feature-graphic-1024x500.png` | 1024 × 500 | Kardo feature graphic with original, unbranded artwork |
| `phone-wallet.png` | 1080 × 2400 | Wallet and card organization screenshot |
| `phone-search.png` | 1080 × 2400 | Authenticated compact search screenshot |

Phone screenshots are unchanged emulator captures containing synthetic test card numbers and `TEST PERSON` records. They contain no real cardholder information. The feature graphic uses Kardo's own artwork and no bank or network branding.

Regenerate the icon and feature graphic on macOS from the repository root with `swift docs/store-assets/render.swift`. Recapture screenshots from the app when its interface changes.
