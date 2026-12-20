# Phase 0 spikes: results (2026-12-20, AYN Thor Max, Android 13)

Throwaway code to answer two questions before building the app. Both answers are **yes**.

## (a) Can Forge's engine run a 4-AI Commander game on the Thor?

**Yes, at a playable speed.** The same seed (42) and the same 4 precons were run on the Mac and on the Thor. Both runs played the same game, 53 turns with the same winner.

| | Mac (M-series, JDK 21) | Thor, **release** APK | Thor, debug APK |
|---|---|---|---|
| Engine start (`FModel.initialize`) | 5.4 s | **9.0 s** | 13.6 s |
| Whole game | 25 s | **76 s** | 493 s |
| Average turn | 0.45 s | **1.4 s** (median 0.95 s, 90th percentile 2.3 s) | 10.5 s |
| Slowest turn | 2.2 s | **6.5 s** | 74 s |
| Memory | fits in a 400 MB heap | **367 MB used of 512 MB** (`largeHeap`) | 266 MB |

Decks: Abzan Armor [TDC], Adaptive Enchantment [C18], Ahoy Mateys [LCC], Witherbloom Witchcraft [C21]. Opponents use Forge's default AI, and no Monte Carlo search was turned on.

What this means:
- Between your turns you wait for 3 AI turns, typically about 3 s and at worst around 15 s. That is fine, given a "thinking…" indicator and auto-yield.
- **Ship only release builds.** A debuggable build is 6 to 10 times slower and gives a misleading picture of speed.
- The 9 s engine start must happen once, in the background, while menus show.
- Memory is the tightest limit: 367 of 512 MB. Keep the UI's image cache small, or move it off the Java heap. Re-measure once real card images are added.

## (b) Does the bottom screen work for touch, and how do the buttons behave?

**Bottom screen (display 4, "Screen-2", 1240×1080 landscape, flagged as a presentation display):**
- `DisplayManager.getDisplays(DISPLAY_CATEGORY_PRESENTATION)` finds it, and a `Presentation` draws on it.
- Real finger taps arrive across the whole screen, including 2- and 3-finger touches. 75 real taps were logged. **The `Presentation` approach works, so no fallback is needed.**

**Buttons ("Odin Controller", a gamepad and joystick device):**
- A, B, X and Y arrive as `KEYCODE_BUTTON_A`, `_B`, `_X` and `_Y`. L1, R1, L2 and R2 arrive as the matching `KEYCODE_BUTTON_*` codes.
- The **D-pad arrives as hat-axis motion** (`AXIS_HAT_X`/`AXIS_HAT_Y`, source joystick), not as D-pad key presses. Handle it in `dispatchGenericMotionEvent`.
- **Any button the app does not consume, Android turns into another key.** B becomes Back, which closes the app. A becomes D-pad center, X becomes Delete, and Y becomes Space or Back. The app must consume every gamepad key.
- **Tapping the bottom screen moves key focus to the bottom window.** After that, the buttons go to the `Presentation` and not the Activity. Both windows must send keys to one shared handler.

## Other gotchas found
- Forge's `res/` folder (473 MB, about 57k files) must sit on the device. The spike copied it by hand with adb into `Android/data/commanderthor.spike/files/forge/`. Phase 1 needs a real install step. Commander probably needs only part of it: `adventure/` alone is 156 MB.
- macOS `tar` adds hidden `._*` metadata files, and Forge then fails to start with an error reading them as card data. Pack with `COPYFILE_DISABLE=1 tar --no-xattrs`.
- Android has no `InvocationHandler.invokeDefault`, and `org.jupnp` must stay on the classpath because `IGuiBase` method signatures refer to it. Netty, Jetty, TestNG, Mockito and AssertJ can be excluded.

## Reproduce
```bash
# 1. Forge engine jars into ~/.m2 (JDK 21)
git clone --depth 1 --branch forge-2.0.16 https://github.com/Card-Forge/forge.git forge-src
cd forge-src && JAVA_HOME=/opt/homebrew/opt/openjdk@21 mvn -q -pl forge-gui -am install -DskipTests
# 2. Build and install (needs ANDROID_HOME; Gradle 9.9, AGP 9.5.3)
cd spikes/phase0 && gradle assembleRelease && adb install -r app/build/outputs/apk/release/app-release.apk
# 3. Copy Forge resources to the app
COPYFILE_DISABLE=1 tar --no-xattrs -C forge-src/forge-gui -czf res.tgz res
adb push res.tgz /data/local/tmp/ && adb shell "mkdir -p /sdcard/Android/data/commanderthor.spike/files/forge && cd \$_ && tar xzf /data/local/tmp/res.tgz"
# 4. Run the AI game (results in logcat tag Spike and files/spike_log.txt)
adb shell am start -S -n commanderthor.spike/.MainActivity --ez run true
```
