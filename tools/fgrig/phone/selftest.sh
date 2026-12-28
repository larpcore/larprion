#!/bin/sh
# Runs the frame generation self-test (engine on synthetic frames: cost tiers, float and half, per-pass GPU times, picture score) on the attached phone.
# The lab build is a second app (com.larprion.emu.lab) that installs beside the real Laprion: nothing of the real app is touched, nothing is uninstalled.
#   build:  ./gradlew :app:assembleDebug -PlabSuffix=1      (app/build/outputs/apk/debug/app-debug.apk)
#   usage:  sh selftest.sh <lab apk> <out text file> [adb serial]
APK="$1"; OUT="$2"; SERIAL="$3"
ADB="${ADB:-D:/Tools/android-sdk/platform-tools/adb.exe}"
[ -n "$SERIAL" ] && ADB="$ADB -s $SERIAL"
export MSYS_NO_PATHCONV=1
$ADB get-state >/dev/null 2>&1 || { echo "no phone attached (adb devices)"; exit 1; }
$ADB install -r "$APK" || exit 1
$ADB logcat -c
$ADB shell am start -n com.larprion.emu.lab/com.orion.emu.debug.AccelProbeActivity >/dev/null
echo "running on the phone; waiting for the end marker (up to 5 minutes)"
for i in $(seq 1 60); do
  sleep 5
  if $ADB logcat -d -s AccelProbe:I | grep -q "== done =="; then break; fi
done
$ADB logcat -d -s AccelProbe:I | sed -e 's/^.*AccelProbe *: //' > "$OUT"
echo "wrote $OUT ($(wc -l < "$OUT") lines)"
grep -E "GPU:|PSNR|passes" "$OUT"
