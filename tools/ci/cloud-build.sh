#!/usr/bin/env bash
set -euo pipefail
umask 077
export KARDO_KEYSTORE_PATH="$(mktemp /tmp/kardo-upload-XXXXXX)"
trap 'rm -f "$KARDO_KEYSTORE_PATH" /tmp/kardo-bundletool.jar' EXIT
printf '%s' "$KARDO_KEYSTORE_BASE64" | base64 --decode > "$KARDO_KEYSTORE_PATH"
unset KARDO_KEYSTORE_BASE64
./gradlew --no-daemon --max-workers=4 testDebugUnitTest lintRelease bundleRelease
curl --fail --silent --show-error --location --retry 3 \
  https://github.com/google/bundletool/releases/download/1.18.2/bundletool-all-1.18.2.jar \
  --output /tmp/kardo-bundletool.jar
printf '%s  %s\n' 378b5434cd1378bef6b2bc527b8c7f0ff2584b273830335bce54d6d0813c8584 /tmp/kardo-bundletool.jar | sha256sum --check --status
mkdir -p out
cp app/build/outputs/bundle/release/app-release.aab out/kardo.aab
python3 tools/ci/verify-bundle.py out/kardo.aab /tmp/kardo-bundletool.jar out
cp out/kardo.aab out/manifest.json out/SHA256SUMS .
