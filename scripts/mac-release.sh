#!/usr/bin/env bash
# Build and ship Quod for Mac: one archive, two exports.
#
#   scripts/mac-release.sh [build-number]
#
# 1. Archives the QuodMac target (Mac Catalyst, Mac idiom) with automatic signing.
# 2. Exports it for the Mac App Store and uploads it to App Store Connect (scripts/ExportOptions.plist).
# 3. Exports it again with the local Developer ID certificate and the "Quod Mac Direct" profile
#    (scripts/ExportOptions-DeveloperID.plist), notarizes and staples the app, wraps it in a disk
#    image with an Applications link, then signs, notarizes and staples the image.
# 4. Copies the image to site/public/downloads/Quod-<version>.dmg and points /download/mac at it.
#    Deploy the site afterwards (cd site && bunx wrangler@4 deploy).
#
# Needs: the App Store Connect API key (~/.appstoreconnect/quod.env), the Developer ID Application
# certificate in the login keychain (the API key cannot cloud-sign Developer ID), and this Mac
# registered as a development device. The App Store version itself is created and submitted in
# App Store Connect (or through its API) once the uploaded build has processed.
set -euo pipefail
cd "$(dirname "$0")/.."

BUILD="${1:-$(date -u +%Y%m%d.%H%M)}"
set -a; source "$HOME/.appstoreconnect/quod.env"; set +a
KEY_PATH="${ASC_KEY_PATH:-$HOME/.appstoreconnect/private_keys/AuthKey_${ASC_KEY_ID}.p8}"
AUTH=(-authenticationKeyPath "$KEY_PATH" -authenticationKeyID "$ASC_KEY_ID" -authenticationKeyIssuerID "$ASC_ISSUER_ID")
NOTARY=(--key "$KEY_PATH" --key-id "$ASC_KEY_ID" --issuer "$ASC_ISSUER_ID" --wait)

xcodegen generate
rm -rf build/QuodMac.xcarchive build/mac-store build/mac-direct build/dmg-stage

xcodebuild archive -project Quod.xcodeproj -scheme QuodMac -configuration Release \
  -destination 'generic/platform=macOS,variant=Mac Catalyst' -archivePath build/QuodMac.xcarchive \
  -allowProvisioningUpdates "${AUTH[@]}" CURRENT_PROJECT_VERSION="$BUILD"

# Mac App Store: export and upload.
xcodebuild -exportArchive -archivePath build/QuodMac.xcarchive -exportOptionsPlist scripts/ExportOptions.plist \
  -exportPath build/mac-store -allowProvisioningUpdates "${AUTH[@]}"

# Direct download: Developer ID, notarized and stapled.
xcodebuild -exportArchive -archivePath build/QuodMac.xcarchive -exportOptionsPlist scripts/ExportOptions-DeveloperID.plist \
  -exportPath build/mac-direct
APP=build/mac-direct/Quod.app
VERSION=$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "$APP/Contents/Info.plist")
ditto -c -k --keepParent "$APP" build/mac-direct/Quod.zip
xcrun notarytool submit build/mac-direct/Quod.zip "${NOTARY[@]}"
xcrun stapler staple "$APP"

DMG="build/Quod-$VERSION.dmg"
mkdir build/dmg-stage && ditto "$APP" build/dmg-stage/Quod.app && ln -s /Applications build/dmg-stage/Applications
hdiutil create -volname Quod -srcfolder build/dmg-stage -ov -format ULFO -fs APFS "$DMG" -quiet
codesign --sign "Developer ID Application" --timestamp "$DMG"
xcrun notarytool submit "$DMG" "${NOTARY[@]}"
xcrun stapler staple "$DMG"
spctl -a -vvv -t open --context context:primary-signature "$DMG"

mkdir -p site/public/downloads
cp "$DMG" site/public/downloads/
printf '# The Mac app'"'"'s stable download link; point it at each new notarized disk image.\n/download/mac /downloads/Quod-%s.dmg 302\n' "$VERSION" > site/public/_redirects
shasum -a 256 "$DMG"
echo "Quod $VERSION ($BUILD): uploaded to App Store Connect; $DMG copied to the site. Deploy the site next."
