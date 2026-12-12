# Working on RaidenX

Start each change from an up-to-date `main` on a fresh `feature/<topic>`
or `fix/<topic>` branch. Use a separate `release/<version>` branch for
each release. Push the branch and include the checks you ran and their
results in the pull request. Merge into `main` after the checks pass.

Add a regression test for each bug fix and cover new behavior with tests.
Run focused tests while editing, then check the shared game code and both
launchers from the repository root in PowerShell.

```powershell
.\gradlew.bat :core:test :desktop:classes :app:testDebugUnitTest :app:assembleDebug
python tools/test_audio_effects.py
```

For Android UI, input or lifecycle changes, run
`.\gradlew.bat :app:connectedDebugAndroidTest` on a device or emulator.
For releases, also build and check the bundle.

```powershell
.\gradlew.bat :app:bundleRelease
python tools/verify_android_package.py app/build/outputs/apk/debug/app-debug.apk app/build/outputs/bundle/release/app-release.aab
```

The shared music files in `core/assets/audio` retain the original MP3 payloads.
Android streams the trimmed FLAC versions under `app/src/main/assets/music`.
The intro and menu share a single stream so the screen transition does
not wait on another decoder. The main menu starts after the first 79,196
samples at the original 11,025 Hz rate.
After changing a music source, use the local SWF and FFmpeg to restore the
sample boundaries and verify the decoded audio.

```powershell
python tools/prepare_android_music.py --ffmpeg $ffmpeg
python tools/prepare_android_music.py --ffmpeg $ffmpeg --check
python tools/test_audio_effects.py -v
```

To test an optimized build, build the debug app, the instrumentation APK
and the release bundle together. Generate the universal test APK using
the Bundletool commands in PORTING_STATUS.md. The verifier prepares a
separate debug-signed runner with the Java compatibility classes JUnit needs.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:bundleRelease -PlocalReleaseTests
# Generate raidenx-local-test.apk from that bundle before running the checks.
python tools/verify_local_release.py --serial $serial --mobile
python tools/verify_local_release.py --serial $serial --campaign-touch --seed 1
python tools/profile_android_battle.py --serial $serial --local-release --output $profileDir
```

Use a dedicated phone profile for release testing. Record the ABI, Android
version, model and display size with the battle results. Check the same
fight on the phone speaker, then attach and disconnect wired and Bluetooth
headphones during firing. Listen for missing or doubled effects, interruptions
and music that continues while paused. Verify that accepting a call pauses
the game and returning requires Resume. Attach the route and listening notes
to the measurements. A seek test can confirm loop and completion events
without detecting audible gaps or speaker distortion.

For upgrade checks on a dedicated test device, keep the baseline installed.
Run `savesAndRestoresCheckpointAcrossLifecycle` with `keepLifecycleSlot=true`.
Build the candidate with `-PlocalTestVersionCode=2` for a version 1 baseline,
or choose a number above the installed version. Install the same-key candidate
with `adb install -r`. Pass the reported `checkpointWriterPid` to the same
test in the new process. Confirm that the saved loadout, difficulty, initials
and score all survive. This test uses slot 5. Use a disposable profile.

Shared runtime assets belong in `core/assets`. The core tests read selected JSON
and CSV fixtures from `reverse_engineering/reference`. Add a new fixture
only when a test needs it, and stage its exact path with `git add -f --`
after reviewing the contents. Keep other reference exports, signing keys,
local settings, the source SWF, recordings and build outputs out of Git.
