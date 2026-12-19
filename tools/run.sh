#!/bin/bash
# Builds the app, installs it on the running PICO Emulator, starts it, and saves the app's log a minute later.
set -e
cd "$(dirname "$0")/.."
ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"

if ! "$ADB" devices | grep -q "emulator-.*device$"; then
  echo "The PICO Emulator is not running. Start it first, wait for the room to appear, then run this again."
  exit 1
fi

# Remove the old install first: the system remembers a window's size from the first install.
"$ADB" uninstall dev.roomtone.app >/dev/null 2>&1 || true
./gradlew -q :app:installDebug
"$ADB" logcat -c
"$ADB" shell am start -n dev.roomtone.app/.LaunchActivity > /dev/null

echo
echo "Room Tone is open in the emulator. Make sure the eye-and-hand tool is selected in the emulator's toolbar."
echo "Press  Read this room,  allow the prompt, then  Design a treatment."
for i in 60 50 40 30 20 10; do echo "  saving the log in $i seconds"; sleep 10; done
"$ADB" logcat -d -s RoomTone AndroidRuntime > run-log.txt
echo "Saved run-log.txt."
