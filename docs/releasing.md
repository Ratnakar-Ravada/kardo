# Closed testing

Kardo's project is `kardo-android-1487718045` (number `157137948670`), under the same **No organization** parent as Clubhouse. Billing was linked on December 9, 2026, after the billed-project quota request. The release setup uses dedicated keyless identities, a private worker pool, private storage and signing secrets.

`develop` is the working branch. Pushing to `develop` or opening a pull request does not start an Android build. Merge changes into `main`, incrementing `versionCode` for every Play upload. A push to `main` automatically runs **Kardo closed test**: Android checks, a signed Google Cloud build, verification of the upload certificate, offline permission boundary and native page alignment, then submission only to closed Alpha. Verified files are retained for seven days. Google may still review the submitted release before testers receive it.

For a manual main-branch run, **Kardo closed test** builds without publishing unless its publish option is selected. **Android checks** is reusable by the release workflow and can also be run manually on `main`; it has no push or pull-request trigger. Main requires a pull request; its build gate runs after merging and blocks publication on failure. The release environment permits only `main`. Merge with an authorized personal or GitHub App identity: pushes made by an Actions `GITHUB_TOKEN` do not start another push workflow.

Cloud resources live in Kardo's own billed project, separate from Clubhouse, in `asia-south1`. The private `kardo-android` worker pool uses `e2-standard-4` to fit Mumbai's current 4-CPU private E2 build quota and scales to zero. Bootstrap rejects an existing pool with a different machine type instead of silently keeping an incompatible worker. Temporary source and build objects expire after one day. There are no cloud connections in the installed app.

An administrator runs `python3 infra/cloudbuild/bootstrap.py --project <project-id>`. Review the script first. It creates dedicated builder, submitter and publisher identities, a private worker pool, private buckets, signing-secret containers and two separate GitHub identity pools. It does not create service account keys. Upload the four `kardo-upload-*` secret versions securely, keeping an independent backup of the upload key.

The full setup stops if billing is disabled. If a billing project quota blocks linking the new project, request a quota increase or choose another eligible billing account. `--identity-only` prepares keyless identities while that is resolved, without creating worker, bucket or signing-secret resources.

Create the GitHub environment `kardo-release`, restricted to `main`. Add the public variables printed by bootstrap and `KARDO_UPLOAD_SIGNER_SHA256` with the dedicated upload certificate SHA-256. Signing passwords and the upload key stay in Secret Manager. Grant the publisher app-scoped **view app information** and **release apps to testing tracks** access for `app.kardo` in Play Console.

Both build and publisher identity providers must allow `push` and `workflow_dispatch`, while retaining the exact repository and owner IDs, `main` branch, `kardo-release` environment and release-workflow restrictions. The bootstrap configures this condition; existing providers need the same update before automatic main-branch releases can authenticate. Repository changes alone do not activate billing or provision missing cloud resources.

The first release also needs the app entry, Play App Signing, listing, public privacy URL, declarations and tester setup in Play Console. Reuse Clubhouse's tester list and India availability. Every tester joins Kardo's own opt-in link. The workflow preserves that configuration.

Before replacing a debug installation, export its vault and keep its recovery key separately. Play installations use a different signing identity and cannot update a debug-signed app in place.
