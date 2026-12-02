#!/usr/bin/env bash
# Archive Quod and upload it to App Store Connect for TestFlight.
#
# Usage: scripts/testflight.sh [build-number]
# The build number defaults to the UTC date and time (YYYYMMDD.HHMM), so each upload is unique.
# Needs Xcode signed in to the team in scripts/ExportOptions.plist, and an App Store Connect
# app record for app.quod.games (create it once, or upload the first build from Xcode's Organizer).
set -euo pipefail
cd "$(dirname "$0")/.."

BUILD="${1:-$(date -u +%Y%m%d.%H%M)}"

xcodegen generate
rm -rf build/Quod.xcarchive build/export

xcodebuild archive \
  -project Quod.xcodeproj -scheme Quod -configuration Release \
  -destination 'generic/platform=iOS' \
  -archivePath build/Quod.xcarchive \
  -allowProvisioningUpdates \
  CURRENT_PROJECT_VERSION="$BUILD"

xcodebuild -exportArchive \
  -archivePath build/Quod.xcarchive \
  -exportOptionsPlist scripts/ExportOptions.plist \
  -exportPath build/export \
  -allowProvisioningUpdates

echo "Uploaded Quod build $BUILD. It appears in TestFlight after Apple finishes processing."
