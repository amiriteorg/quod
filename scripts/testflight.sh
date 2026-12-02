#!/usr/bin/env bash
# Archive Quod and upload it to App Store Connect for TestFlight.
#
# Usage: scripts/testflight.sh [build-number]
# The build number defaults to the UTC date and time (YYYYMMDD.HHMM), so each upload is unique.
# Auth: set ASC_KEY_ID and ASC_ISSUER_ID (and optionally ASC_KEY_PATH) to use an App Store Connect
# API key with the Developer or App Manager role; otherwise the Apple account signed into Xcode is used.
# The App Store Connect app record for app.quod.games must already exist (it does).
set -euo pipefail
cd "$(dirname "$0")/.."

BUILD="${1:-$(date -u +%Y%m%d.%H%M)}"

# With an App Store Connect API key, signing and upload need no Xcode account and no UI.
# Keep the .p8 outside the repo, e.g. ~/.appstoreconnect/private_keys/AuthKey_<KEY_ID>.p8.
# ASC_KEY_ID and ASC_ISSUER_ID can also live in ~/.appstoreconnect/quod.env (KEY=value lines).
if [[ -z "${ASC_KEY_ID:-}" && -f "$HOME/.appstoreconnect/quod.env" ]]; then
  # shellcheck disable=SC1091
  set -a; source "$HOME/.appstoreconnect/quod.env"; set +a
fi
AUTH=()
if [[ -n "${ASC_KEY_ID:-}" && -n "${ASC_ISSUER_ID:-}" ]]; then
  KEY_PATH="${ASC_KEY_PATH:-$HOME/.appstoreconnect/private_keys/AuthKey_${ASC_KEY_ID}.p8}"
  [[ -f "$KEY_PATH" ]] || { echo "No API key at $KEY_PATH" >&2; exit 1; }
  AUTH=(-authenticationKeyPath "$KEY_PATH" -authenticationKeyID "$ASC_KEY_ID" -authenticationKeyIssuerID "$ASC_ISSUER_ID")
fi

xcodegen generate
rm -rf build/Quod.xcarchive build/export

xcodebuild archive \
  -project Quod.xcodeproj -scheme Quod -configuration Release \
  -destination 'generic/platform=iOS' \
  -archivePath build/Quod.xcarchive \
  -allowProvisioningUpdates ${AUTH[@]+"${AUTH[@]}"} \
  CURRENT_PROJECT_VERSION="$BUILD"

xcodebuild -exportArchive \
  -archivePath build/Quod.xcarchive \
  -exportOptionsPlist scripts/ExportOptions.plist \
  -exportPath build/export \
  -allowProvisioningUpdates ${AUTH[@]+"${AUTH[@]}"}

echo "Uploaded Quod build $BUILD. It appears in TestFlight after Apple finishes processing."
