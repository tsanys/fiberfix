#!/bin/sh
# Build FiberFix Desktop untuk macOS (Apple Silicon).
# Jalankan dari folder deploy_kit/desktop:  sh build_mac.sh
set -e
cd "$(dirname "$0")"
ARCH="${ARCH:-arm64}"
if [ ! -d node_modules/electron ]; then
    npm install --no-audit --no-fund
fi
npx electron-packager . "FiberFix Desktop" \
    --platform=darwin \
    --arch="$ARCH" \
    --out=dist \
    --overwrite \
    --asar \
    --extra-resource=../profiles \
    --extra-resource=../hooks \
    --app-bundle-id=id.fiberfix.desktop \
    --app-version=0.3.1 \
    --darwin-dark-mode-support

APP="dist/FiberFix Desktop-darwin-${ARCH}/FiberFix Desktop.app"
# Electron packager 19+ expects .icon on macOS 26; replace bundled icns manually
cp -f assets/icon.icns "$APP/Contents/Resources/electron.icns"
# Ad-hoc sign after modifying the bundle
codesign --force --deep --sign - "$APP" >/dev/null 2>&1 || true

ZIP="dist/FiberFix Desktop-0.3.1-macOS-${ARCH}.zip"
rm -f "$ZIP"
ditto -c -k --sequesterRsrc --keepParent "$APP" "$ZIP"
echo "OK: $APP"
echo "ZIP: $ZIP"
