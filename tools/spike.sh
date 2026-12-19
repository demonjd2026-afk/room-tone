#!/bin/bash
# Builds and installs the spike, starts it, waits while you press "1. Read the room", then saves the app's log.
set -e
cd "$(dirname "$0")/.."
ADB="$HOME/Library/Android/sdk/platform-tools/adb"

if ! "$ADB" devices | grep -q "emulator-.*device$"; then
  echo "The PICO Emulator is not running. Start it first, wait for the room to appear, then run this again."
  exit 1
fi

# Remove the old install first: the system remembers a window's size from the first install.
"$ADB" uninstall dev.roomtone.app >/dev/null 2>&1 || true
./gradlew -q :app:installDebug
# By default the permission is taken away first, so the app's own request can be seen working.
# Run with --grant to grant it directly instead.
if [ "$1" = "--grant" ]; then
  "$ADB" shell pm grant dev.roomtone.app com.picovr.permission.SPATIAL_DATA || true
else
  "$ADB" shell pm revoke dev.roomtone.app com.picovr.permission.SPATIAL_DATA 2>/dev/null || true
fi
"$ADB" logcat -c
"$ADB" shell am start -n dev.roomtone.app/.LaunchActivity > /dev/null

echo
echo "The app is open in the emulator."
echo "If a permission prompt appears, allow it. Then click  Read this room,  Design a treatment,  24,  then tap  Ceiling  to keep it clear."
for i in 60 50 40 30 20 10; do echo "  saving the log in $i seconds"; sleep 10; done

"$ADB" logcat -d -s RoomTone AndroidRuntime > spike-log.txt
{
  echo "== permissions"
  "$ADB" shell dumpsys package dev.roomtone.app | grep -i -A12 "requested permissions" | head -40
  "$ADB" shell dumpsys package dev.roomtone.app | grep -i "SPATIAL\|granted=" | head -20
  echo "== system lines about tracking, planes, the stage and this app"
  "$ADB" logcat -d | grep -i -E "plane|sensedata|sense_data|spatial_data|SPATIAL_DATA|scene.?understand|roomtone|room-stage|trackingstate|mrservice" | grep -v " RoomTone: stage: state=" | tail -150
} > spike-wide.txt 2>&1
echo "Saved spike-log.txt and spike-wide.txt. Tell Claude: done."
