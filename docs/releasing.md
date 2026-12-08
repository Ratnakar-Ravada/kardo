# Closed testing

Kardo's project is `kardo-android-1487718045` (number `157137948670`), under the same **No organization** parent as Clubhouse. Keyless identities are configured. Billing activation is awaiting Google's billed-project quota review, requested on December 8, 2026. The worker pool, storage and signing-secret provisioning will finish after that approval.

`dev` is the working branch. Merge checked changes into `main`, incrementing `versionCode` for every Play upload. Run **Kardo closed test** on `main`. It checks the app, builds a signed bundle in Google Cloud, verifies the upload certificate, offline permission boundary and native page alignment, then saves the verified files for seven days. Select the publish option to submit only to closed Alpha.

Cloud resources live in Kardo's own billed project, separate from Clubhouse, in `asia-south1`. The Android worker pool scales to zero. Temporary source and build objects expire after one day. There are no cloud connections in the installed app.

An administrator runs `python3 infra/cloudbuild/bootstrap.py --project <project-id>`. Review the script first. It creates dedicated builder, submitter and publisher identities, a private worker pool, private buckets, signing-secret containers and two separate GitHub identity pools. It does not create service account keys. Upload the four `kardo-upload-*` secret versions securely, keeping an independent backup of the upload key.

The full setup stops if billing is disabled. If a billing project quota blocks linking the new project, request a quota increase or choose another eligible billing account. `--identity-only` prepares keyless identities while that is resolved, without creating worker, bucket or signing-secret resources.

Create the GitHub environment `kardo-release`, restricted to `main`. Add the public variables printed by bootstrap and `KARDO_UPLOAD_SIGNER_SHA256` with the dedicated upload certificate SHA-256. Signing passwords and the upload key stay in Secret Manager. Grant the publisher app-scoped **view app information** and **release apps to testing tracks** access for `app.kardo` in Play Console.

The first release also needs the app entry, Play App Signing, listing, public privacy URL, declarations and tester setup in Play Console. Reuse Clubhouse's tester list and India availability. Every tester joins Kardo's own opt-in link. The workflow preserves that configuration.

Before replacing a debug installation, export its vault and keep its recovery key separately. Play installations use a different signing identity and cannot update a debug-signed app in place.
