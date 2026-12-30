#!/bin/zsh
# Compila la app iOS y la lanza en el simulador. Uso: ./run-sim.sh   (o ./run-sim.sh "iPhone 17 Pro")
cd "$(dirname "$0")"
NAME="${1:-iPhone 17 Pro}"
SIM=$(xcrun simctl list devices available | grep "$NAME (" | head -1 | grep -oE '[0-9A-F-]{36}')
[ -z "$SIM" ] && { echo "No encuentro el simulador '$NAME'"; exit 1; }
xcodebuild -project CoreInsightDrone.xcodeproj -scheme CoreInsightDrone \
  -destination "platform=iOS Simulator,id=$SIM" -derivedDataPath build build 2>&1 | grep -E "error:|BUILD" || exit 1
xcrun simctl boot "$SIM" 2>/dev/null
open -a Simulator
xcrun simctl terminate "$SIM" com.coreinsight.droneios 2>/dev/null
xcrun simctl install "$SIM" build/Build/Products/Debug-iphonesimulator/CoreInsightDrone.app
xcrun simctl launch "$SIM" com.coreinsight.droneios
