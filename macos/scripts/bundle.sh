#!/usr/bin/env bash
# Builds TimeEconomy.app (a menu bar app) into macos/build/. Usage: scripts/bundle.sh [--install]
# --install copies it to ~/Applications and adds it as a login item.
set -euo pipefail
cd "$(dirname "$0")/.."

swift build -c release --product TimeEconomy
BIN="$(swift build -c release --show-bin-path)/TimeEconomy"

APP="build/TimeEconomy.app"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
cp "$BIN" "$APP/Contents/MacOS/TimeEconomy"
cp -R helper "$APP/Contents/Resources/helper"
cp Resources/AppIcon.icns "$APP/Contents/Resources/AppIcon.icns"

cat > "$APP/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleIdentifier</key><string>app.timeeconomy.mac</string>
    <key>CFBundleName</key><string>Time Economy</string>
    <key>CFBundleDisplayName</key><string>Time Economy</string>
    <key>CFBundleIconFile</key><string>AppIcon</string>
    <key>CFBundleExecutable</key><string>TimeEconomy</string>
    <key>CFBundlePackageType</key><string>APPL</string>
    <key>CFBundleShortVersionString</key><string>0.1.0</string>
    <key>CFBundleVersion</key><string>1</string>
    <key>LSMinimumSystemVersion</key><string>14.0</string>
    <key>LSUIElement</key><true/>
    <key>NSHighResolutionCapable</key><true/>
    <key>NSAppleEventsUsageDescription</key><string>Time Economy reads the address of your browser's open tab, so Browsing time is only used while a blocked site is in front.</string>
</dict>
</plist>
PLIST

# Ad-hoc signature so macOS will run it locally and allow notifications.
codesign --force --deep --sign - "$APP"
echo "Built $PWD/$APP"

if [[ "${1:-}" == "--install" ]]; then
    mkdir -p "$HOME/Applications"
    rm -rf "$HOME/Applications/TimeEconomy.app"
    cp -R "$APP" "$HOME/Applications/"
    osascript -e 'tell application "System Events" to make login item at end with properties {path:"'"$HOME"'/Applications/TimeEconomy.app", hidden:true}' >/dev/null || true
    echo "Installed to ~/Applications and added as a login item"
fi
