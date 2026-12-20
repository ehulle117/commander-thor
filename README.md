# Commander Thor

4-player Magic: The Gathering Commander (you vs. 3 AI) for the AYN Thor and other dual-screen Android handhelds. It runs fully offline on [Forge](https://github.com/Card-Forge/forge)'s rules engine and AI. GPL-3.0.

Status: Phase 1 (app skeleton). See [PLAN.md](PLAN.md).

## Build

Needs JDK 21, Maven, and the Android SDK (`ANDROID_HOME`).

```bash
scripts/build-forge.sh      # once per Forge version: engine jars into ~/.m2 + card-data bundle into .forge/
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
```

Build release, not debug: Forge's AI is 6 to 10 times slower in a debuggable build. Every push also builds the APK on GitHub Actions (the `commander-thor-apk` artifact).
