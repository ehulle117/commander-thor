# Commander Thor

4-player Magic: The Gathering Commander (you vs. 3 AI) for the AYN Thor and other dual-screen Android handhelds. It runs fully offline on [Forge](https://github.com/Card-Forge/forge)'s rules engine and AI. GPL-3.0.

Status: Phase 5 (polish: settings, save/resume, phone layout, release builds). See [PLAN.md](PLAN.md).

## Install

Download the APK from [Releases](https://github.com/ehulle117/commander-thor/releases) and open it on the device. Android 13 or newer. On a single screen the board and your hand sit side by side.

## Playing

The lobby has your seat and three AI seats (random precons unless you pick), deck import, and Settings: auto-pass when you can't respond (on), stop at opponents' end steps, fast mode. The game saves at each of your main phases; close the app and use **Resume game** in the lobby. **Quit** in a game gives it up.

## Build

Needs JDK 21, Maven, and the Android SDK (`ANDROID_HOME`).

```bash
scripts/build-forge.sh      # once per Forge version: engine jars into ~/.m2 + card-data bundle into .forge/
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
```

Build release, not debug: Forge's AI is 6 to 10 times slower in a debuggable build. Every push also builds the APK on GitHub Actions (the `commander-thor-apk` artifact).

## Controls

D-pad or left stick moves (past a screen's edge to the other screen), A selects, B cancels or goes back, X is OK / pass priority, Y zooms the focused card, L1/R1 jump to the top/bottom screen, Start jumps to Quit. Touch works everywhere too; long-press a card to zoom it.

Card images come from [Scryfall](https://scryfall.com) when first shown and are cached; without a connection cards are drawn as text. The game itself never needs the network.

## Testing without touching the device

A dual-screen emulator works when the Thor isn't connected. Use the Android 13 arm64 image with a second display (Extended controls → Displays, 1240×1080), or `adb emu multidisplay add 1 1240 1080 360 0`. The app puts its bottom screen on the second display. `adb emu screenrecord screenshot <dir> --display 1` captures that display.

The app accepts test commands from `adb` (only the shell can send them) and logs prompts and board state under the `CT` tag:

```bash
adb shell am broadcast -a commanderthor.TEST --es c 'start:Arm for Battle'   # start a game with a precon
adb shell am broadcast -a commanderthor.TEST --es c state                    # dump board, prompt and buttons
adb logcat -s CT:I
```

Other commands: `ok`, `cancel`, `card:<name>`, `player:<name>`, `answer:<n,n…>` (indexes into the open dialog; empty = none), `text:<s>`, `import:<decklist>` (lines joined with a literal `\n`; saved as "Test import"), `check` (Commander legality of every deck), `nav` (controller focus), `resume`, `saved`, `savefile`. Controller input: `adb shell input dpad keyevent KEYCODE_DPAD_DOWN`, `adb shell input gamepad keyevent KEYCODE_BUTTON_A`.

## Releasing

Push a tag like `v0.1.0`: `.github/workflows/release.yml` builds an APK signed with the release key and publishes it with `RELEASE_NOTES.md`. The key lives only in the repository secrets `RELEASE_KEYSTORE_BASE64` and `RELEASE_KEYSTORE_PASSWORD` (alias `commanderthor`). Locally, `CT_KEYSTORE`/`CT_KEYSTORE_PASSWORD` select it; without them builds use the debug key. Bump `versionCode`/`versionName` in `app/build.gradle.kts` first.
