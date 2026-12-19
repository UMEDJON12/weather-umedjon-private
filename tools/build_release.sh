#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# Signing comes from the WEATHER_* environment variables or from keystore.properties
# in the project root. This script never creates another key.
if [ -z "${WEATHER_KEYSTORE:-}" ] && [ ! -f keystore.properties ]; then
  echo "No signing configuration: set WEATHER_KEYSTORE, WEATHER_STORE_PASSWORD and WEATHER_KEY_PASSWORD, or place keystore.properties and signing/ in the project root." >&2
  exit 1
fi
./gradlew --no-daemon testDebugUnitTest lintRelease assembleRelease
APK=app/build/outputs/apk/release/app-release.apk
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
APKSIGNER="$SDK/build-tools/36.0.0/apksigner"
if [ -n "$SDK" ] && [ -x "$APKSIGNER" ]; then
  CERTS=$("$APKSIGNER" verify --print-certs "$APK")
  if grep -q "f396b2bfc8e5dc74a03681a2abb8e1145d16b981bb97b80c095f8901d8d418d4" <<<"$CERTS"; then
    echo "OK: $APK is signed with the original UMEDJON release certificate"
  else
    echo "ERROR: $APK is not signed with the original release certificate" >&2
    exit 1
  fi
else
  echo "Built $APK. Set ANDROID_HOME to verify the certificate automatically."
fi
# Next: python3 tools/prepare_update.py Weather-UMEDJON-v<version>.apk --notes docs/RELEASE-NOTES-<version>.txt --output update.json
