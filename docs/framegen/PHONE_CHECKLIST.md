# Orion FG: what to run when the phone is attached

Kit (outside the repo, rebuilt from this tree on 2026-12-17): `D:\Project NOName\phone-kit\`
* `orion-lab-debug.apk`: package `com.larprion.emu.lab`, installs **beside** Laprion (own data, nothing of the real app touched). Holds the frame generation self-test.
  Rebuild: `./gradlew :app:assembleDebug -PlabSuffix=1`.
* `orion-local-release.apk`: this tree built as `com.larprion.emu` (versionCode 29), signed with the release key (cert SHA-256 `dc7b4349...30d7d`). For real games. A local
  build: **never publish it**. `adb install -r` only; if the phone's Orion was signed by another key Android refuses it and nothing changes. Rebuild:
  `ORION_KEYSTORE_PROPS=<keystore props> ./gradlew :app:assembleRelease`.
* `selftest.sh`, `fglog.sh`, `fglog_summary.py`: below. `adb` is `D:/Tools/android-sdk/platform-tools/adb.exe` (set `ADB=` to change); Git Bash needs `MSYS_NO_PATHCONV=1`.

## 1. Self-test (about 1 minute, no game needed)
`sh selftest.sh orion-lab-debug.apk selftest.txt`
Read: the `GPU:` line (is `shaderFloat16` yes?), then for each run `GPU x ms ... PSNR` and the `passes (ms)` line.
* Does half precision (Mali) cut the final pass and the total against float? Expected: the same picture (PSNR within 0.05 dB), the `final` pass faster or equal.
* Do tiers 1 and 2 cost about 0.65x and 0.5x of tier 0 (the guard's assumption, `kTierCost`)? If not, correct the table in `fg_pacing.hpp`.
* `pixels still the marker colour` must be 0 %.
Feed the numbers back into `tools/fgrig/pacesim.cpp` (cost classes `light/mid/heavy` are guesses until then).

## 2. A real game with Orion FG
1. `adb install -r orion-local-release.apk` (keeps data, containers, sign-ins; never `pm clear`, never uninstall).
2. Start a game, turn Orion FG on in the in-game menu (Display > Orion FG), play 2 minutes, then `sh fglog.sh session.log 120`.
3. `fglog_summary.py` prints: the engine line (`tier N`, `half precision`), the pipeline cache line (first run `0 bytes read`, second run the file size), cost guard events,
   the game fps median/min, shown fps, share of seconds generating, GPU ms per generated frame (median, p90, max).
Scenarios worth one log each: auto at 60 Hz and the panel's highest rate; fixed x2 and x4; a target fps; a 30 fps game and a 60 fps game; a heavy scene (guard events);
Balanced and Quality.

## 3. What to check by eye
HUD ghosting and a doubled crosshair, thin lines, fast pans, camera cuts, stutter right after tier changes (the log says when), the first second after enabling FG.

## 4. If it goes wrong
`adb logcat -d -s FrameGen AutoFilter AccelProbe` first. A driver that rejects the half forms falls back to float (the engine line says `float precision`); a rejected cache is ignored;
`cost guard: engine tier` lines show the guard working. Turn FG off in the menu to compare.
