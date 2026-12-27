#!/bin/sh
# Build FiberFix Teknisi APK (release, self-signed).
# Requirements: JDK 17+, Gradle 9.x, Android SDK platform 34 + build-tools 34/36.
set -e
cd "$(dirname "$0")"

# Sync shared profiles & hooks into assets
mkdir -p app/src/main/assets/profiles app/src/main/assets/hooks
cp -f ../profiles/*.json app/src/main/assets/profiles/
cp -f ../hooks/* app/src/main/assets/hooks/

# Android SDK location
if [ ! -f local.properties ]; then
    SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
    if [ ! -d "$SDK" ]; then SDK=/opt/homebrew/share/android-commandlinetools; fi
    echo "sdk.dir=$SDK" > local.properties
fi

# Local self-signed keystore (not committed to git)
if [ ! -f keystore.properties ]; then
    PASS="${FIBERFIX_KEYSTORE_PASS:-fiberfix2026}"
    keytool -genkeypair -v -keystore fiberfix-release.jks -alias fiberfix \
        -keyalg RSA -keysize 2048 -validity 10000 -storepass "$PASS" -keypass "$PASS" \
        -dname "CN=FiberFix Teknisi, OU=FiberFix, O=FiberFix, L=Indonesia, C=ID" >/dev/null 2>&1
    cat > keystore.properties <<EOF
storeFile=fiberfix-release.jks
storePassword=$PASS
keyAlias=fiberfix
keyPassword=$PASS
EOF
fi

gradle --no-daemon assembleRelease

VERSION=$(sed -n "s/.*versionName *['\"]\([^'\"]*\)['\"].*/\1/p" app/build.gradle | head -1)
[ -n "$VERSION" ] || VERSION=0.2.0
mkdir -p dist
OUT="dist/FiberFix-Teknisi-${VERSION}.apk"
cp -f app/build/outputs/apk/release/app-release.apk "$OUT"
echo "OK: $(pwd)/$OUT"
