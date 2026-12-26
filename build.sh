#!/bin/bash
set -euo pipefail

APP_NAME="BudHop"
APP_BUNDLE="$APP_NAME.app"
SDK_PATH=$(xcrun --show-sdk-path)

echo "Building $APP_NAME..."

swiftc -parse-as-library \
  -O \
  -target arm64-apple-macosx14.0 \
  -sdk "$SDK_PATH" \
  -framework IOBluetooth \
  -framework CoreBluetooth \
  -framework CoreAudio \
  -framework ServiceManagement \
  -framework AppKit \
  -framework SwiftUI \
  Sources/Models/BudsModel.swift \
  Sources/Models/BudsStatus.swift \
  Sources/Models/NoiseControlMode.swift \
  Sources/Models/EqualizerPreset.swift \
  Sources/Models/TouchControls.swift \
  Sources/Diagnostics/DiagnosticsLog.swift \
  Sources/Firmware/FirmwareBinary.swift \
  Sources/Firmware/FirmwareCatalog.swift \
  Sources/Firmware/FirmwareUpdater.swift \
  Sources/Bluetooth/CRC16.swift \
  Sources/Bluetooth/MessageId.swift \
  Sources/Bluetooth/SppMessage.swift \
  Sources/Bluetooth/AudioLinkProbe.swift \
  Sources/Bluetooth/AutoConnectPolicy.swift \
  Sources/Bluetooth/BluetoothManager.swift \
  Sources/Bluetooth/AutoSwitchChannel.swift \
  Sources/Bluetooth/AutoSwitchMessage.swift \
  Sources/Bluetooth/PlaybackWatcher.swift \
  Sources/Bluetooth/PauseForPhone.swift \
  Sources/Bluetooth/MacMedia.swift \
  Sources/App/PreviewRenderer.swift \
  Sources/Views/BudsModelUI.swift \
  Sources/Views/GlassKit.swift \
  Sources/Views/AncStrengthStepper.swift \
  Sources/Views/ListenModePicker.swift \
  Sources/Views/MenuPopoverView.swift \
  Sources/Views/ConnectToastView.swift \
  Sources/Views/WizardView.swift \
  Sources/Views/DashboardView.swift \
  Sources/Views/SoundAncView.swift \
  Sources/Views/EqualizerView.swift \
  Sources/Views/EarbudControlsView.swift \
  Sources/Views/FindMyEarbudsView.swift \
  Sources/Views/AboutView.swift \
  Sources/Views/FirmwareUpdateView.swift \
  Sources/Views/PopoverView.swift \
  Sources/App/LaunchAtLogin.swift \
  Sources/App/UpdateChecker.swift \
  Sources/App/MenuBarPreferences.swift \
  Sources/App/MenuBarGlyph.swift \
  Sources/App/StatusBarController.swift \
  Sources/App/AppDelegate.swift \
  Sources/App/BudsApp.swift \
  -o "$APP_NAME"

echo "Creating app bundle..."

rm -rf "$APP_BUNDLE"
mkdir -p "$APP_BUNDLE/Contents/MacOS"
mkdir -p "$APP_BUNDLE/Contents/Resources"

mv "$APP_NAME" "$APP_BUNDLE/Contents/MacOS/"
cp Sources/Resources/Info.plist "$APP_BUNDLE/Contents/"
[ -f Sources/Resources/AppIcon.icns ] && cp Sources/Resources/AppIcon.icns "$APP_BUNDLE/Contents/Resources/"
# The menu bar glyphs, loaded by name at run time.
cp Sources/Resources/Earbuds*.svg "$APP_BUNDLE/Contents/Resources/"

# Copy localization bundles (*.lproj) so the app follows the Mac's language.
for lproj in Sources/Resources/*.lproj; do
  [ -d "$lproj" ] && cp -R "$lproj" "$APP_BUNDLE/Contents/Resources/"
done

# Sign with a certificate that stays the same from build to build, so macOS keeps
# the Bluetooth permission across updates. Without one (CI, other people's Macs)
# fall back to ad-hoc: unsigned, TCC cannot read the Info.plist usage strings and
# the app crashes on first Bluetooth access ("missing usage description").
SIGN_ID="${BUDHOP_SIGN_ID:-BudHop Signing}"
if ! security find-identity -p codesigning 2>/dev/null | grep "\"$SIGN_ID\"" >/dev/null; then
  SIGN_ID="-"
fi
if [ "$SIGN_ID" = "-" ]; then echo "Signing (ad-hoc)..."; else echo "Signing ($SIGN_ID)..."; fi
codesign --force --sign "$SIGN_ID" \
  --identifier io.github.kylepantall.budhop \
  "$APP_BUNDLE"
codesign --verify --verbose "$APP_BUNDLE" 2>&1 | tail -1

echo "Done! Run with: open $APP_BUNDLE"
