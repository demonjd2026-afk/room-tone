#!/bin/bash
# Saves what the app has logged so far to run-log.txt. Run it after trying something, while the emulator is still open.
cd "$(dirname "$0")/.."
ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
"$ADB" logcat -d -s RoomTone AndroidRuntime > run-log.txt
echo "Saved run-log.txt ($(wc -l < run-log.txt | tr -d ' ') lines)."
