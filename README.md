# Commander Thor

4-player Magic: The Gathering Commander (you vs. 3 AI) for the AYN Thor and other dual-screen Android handhelds. It runs fully offline on [Forge](https://github.com/Card-Forge/forge)'s rules engine and AI. GPL-3.0.

Status: Phase 4 (dual-screen layout, controller navigation, card images). See [PLAN.md](PLAN.md).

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

Other commands: `ok`, `cancel`, `card:<name>`, `player:<name>`, `answer:<n,n…>` (indexes into the open dialog; empty = none), `text:<s>`, `import:<decklist>` (lines joined with a literal `\n`; saved as "Test import"), `check` (Commander legality of every deck), `nav` (controller focus). Controller input: `adb shell input dpad keyevent KEYCODE_DPAD_DOWN`, `adb shell input gamepad keyevent KEYCODE_BUTTON_A`.
