#!/bin/sh
# Compila y corre la prueba (solo necesita las Command Line Tools, no Xcode).
set -e
cd "$(dirname "$0")"
mkdir -p build/modcache
B="$(pwd)/build"
# Las Command Line Tools de esta Mac traen un module.modulemap viejo (2023) duplicado: se tapa con uno vacío
: > "$B/vacio.modulemap"
cat > "$B/overlay.yaml" <<EOT
{ "version": 0, "case-sensitive": "false", "roots": [
  { "type": "directory", "name": "/Library/Developer/CommandLineTools/usr/include/swift",
    "contents": [ { "type": "file", "name": "module.modulemap", "external-contents": "$B/vacio.modulemap" } ] } ] }
EOT
swiftc -O -target arm64-apple-macos14.0 -module-cache-path "$B/modcache" -vfsoverlay "$B/overlay.yaml" -o build/velomini-prueba \
  ../VeloMiniCompanion/LinkProtocol.swift ../VeloMiniCompanion/CycloLink.swift main.swift \
  -Xlinker -sectcreate -Xlinker __TEXT -Xlinker __info_plist -Xlinker Info.plist
if [ "$1" = "--solo-formato" ]; then exec build/velomini-prueba "$@"; fi

# macOS solo da Bluetooth a apps con nombre propio: se empaqueta y se abre como app
APP="$B/VeloMiniPrueba.app"
mkdir -p "$APP/Contents/MacOS"
cp build/velomini-prueba "$APP/Contents/MacOS/velomini-prueba"
cat > "$APP/Contents/Info.plist" <<EOT
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>CFBundleExecutable</key><string>velomini-prueba</string>
  <key>CFBundleIdentifier</key><string>mx.velomini.prueba-mac</string>
  <key>CFBundleName</key><string>VeloMini Prueba</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>LSUIElement</key><true/>
  <key>NSBluetoothAlwaysUsageDescription</key><string>Probar el enlace con el ciclocomputador VeloMini.</string>
</dict></plist>
EOT
codesign --force --sign - "$APP" >/dev/null 2>&1
rm -f "$B/salida.txt"
open -W -n --stdout "$B/salida.txt" --stderr "$B/salida.txt" "$APP" --args "$@"
cat "$B/salida.txt"
