# Working on RaidenX

Start each change from an up-to-date `main` on a fresh `feature/<topic>`
or `fix/<topic>` branch. Use a separate `release/<version>` branch for
each release. Push the branch and include the checks you ran and their
results in the pull request. Merge into `main` after the checks pass.

Add a regression test for each bug fix and cover new behavior with tests.
Run focused tests while editing, then check the shared game code and both
launchers from the repository root in PowerShell. The Python tests require
Pillow. Playwright is only needed for browser captures.

```powershell
.\gradlew.bat :core:test :desktop:classes :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
python -m unittest discover -s tools -p "test_*.py"
```

To measure the shared simulation, run the Hard campaign benchmark on JDK 21
after the core tests. Keep the machine idle and use the same JVM options
for both builds.

```powershell
.\gradlew.bat :core:testFixturesClasses
java -Xms256m -Xmx256m -cp "core/build/classes/java/main;core/build/classes/java/testFixtures" tools/ProfileCampaign.java
```

The benchmark warms up four times and reports the median of five measured
campaigns. It times gameplay ticks and counts allocated bytes on the same
thread. Pilot decisions and stage transitions are outside the timed regions.
Check the tick count and score before comparing runs. The Normal and Hard
campaign tests also check a per-tick fingerprint of events, score, enemies
and projectile positions rounded to Flash coordinates.

Use the Android battle profiler below for actual frame pacing. Compare
multiple runs at the same resolution. Its simulation time excludes the
measured collision passes. Draw and effect dispatch are wall times on the
game thread. SurfaceFlinger measures the frames presented by Android.

The Android playfield uses [RaidenSpriteBatch](core/src/main/java/com/badlogic/gdx/graphics/g2d/RaidenSpriteBatch.java)
to draw up to eight textures in sprite order. It accesses the package-private
SpriteBatch vertex buffer in libGDX 1.14.2. On a library upgrade, check the
vertex format, capacity and flush behavior. Run the Android artwork suite
to compare the original and batched pixels in three Golden Desert frames
and a scene that exceeds the batch limits.

Running Android lint and packaging together also checks that they both depend on
the generated artwork references. Only the instrumentation APK includes these
reference images. The artwork tests compare the rendered textures against them.

For Android UI, input or lifecycle changes, run
`.\gradlew.bat :app:connectedDebugAndroidTest` on a device or emulator.
For releases, also build and check the bundle.

```powershell
.\gradlew.bat :app:bundleRelease
python tools/verify_android_package.py app/build/outputs/apk/debug/app-debug.apk app/build/outputs/bundle/release/app-release.aab
```

The Android build uses NDK 28.2.13676358 and CMake 3.22.1 to build the
bundled minimp3 decoder. The shared MP3 files in `core/assets/audio`
contain the original SWF payloads. Android decodes the requested track
and applies the Flash seek offset and sample count. It joins the 79,196
intro samples at 11,025 Hz to the menu at 22,050 Hz before playing either.
The old FLAC files are local references and stay out of the app.

After changing a music source or WAV export, regenerate the Android bank
and test probes with the local SWF and FFmpeg. The generator verifies that
the original MP3, Nellymoser and Flash ADPCM data reproduce the desktop
WAVs exactly in FFmpeg after applying the clip lengths, offsets and repeats.
It stores each encoded sound once in `effects.bin`. Different cuts of the
same sound have separate entries in `audio-bank.json`. Cues with identical
samples share a decoded sound and keep independent playback controls.

```powershell
python tools/prepare_android_music.py --ffmpeg $ffmpeg
python tools/prepare_android_music.py --ffmpeg $ffmpeg --check
python tools/test_audio_effects.py -v
.\gradlew.bat :app:testDebugUnitTest --tests "*FlashCodecsTest"
```

The release verifier's `--audio` run compares all 69 cues with the desktop
WAVs, including both channels of the stereo startup effect. It checks sample
rate, channel count, length and every 16-bit sample, allowing one unit of
decoder rounding. The JVM tests require exact ADPCM output. With
`--evidence` it saves the actual SoundPool inputs as `effect-*.wav`, the
per-cue measurements in `effect-comparison.json` and the decoded music as
`*.pcm`. To compare all music samples as well, run
`python tools/prepare_android_music.py --ffmpeg $ffmpeg --check --decoded-dir $evidence`.

To test an optimized build, build the debug app, the instrumentation APK
and the release bundle together. Generate the universal test APK using
the Bundletool commands in PORTING_STATUS.md. The verifier prepares a
separate debug-signed runner with the Java compatibility classes JUnit needs.
R8 optimizes libGDX without seeing calls from that runner. If a new release
check uses another libGDX class or member, keep just that entry point in
`app/libgdx.pro` if needed. Run `--extended` to check the battle profiler's
access to the Android listener as well as the eight-stage campaign.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:bundleRelease -PlocalReleaseTests
# Generate raidenx-local-test.apk from that bundle before running the checks.
python tools/verify_local_release.py --serial $serial --mobile
python tools/verify_local_release.py --serial $serial --audio --evidence "$env:TEMP/raidenx-audio"
python tools/prepare_android_music.py --ffmpeg $ffmpeg --check --decoded-dir "$env:TEMP/raidenx-audio"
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

## Android asset compression

Gradle runs `:app:compressGameAssets` for both debug and release. It compresses
each top-level JSON manifest, cinematic `.layers` file and `gfx/*.rxv` bank
separately with XZ for Java. Edit the original files at their usual paths.
Gradle writes the `.lzma` streams under `app/build/generated/compressedGameAssets`.
The desktop build reads the originals.

On Android, `PackedGameFiles` resolves the original libGDX paths and decodes
one file at a time. The audio index also uses that decoder during startup.
The decoder limits the dictionary to 1 MiB and each decoded asset to 8 MiB.
If a new bank exceeds that limit, split it or review the memory budget
before updating the build, decoder and verifier together. Run
`tools/verify_android_package.py` on the APK and bundle to check every
decoded byte against its source and reject duplicate originals.

## Portrait artwork

Android uses `app/src/main/assets/gfx/portraits.rxv` for the intro, menus and
cinematics. Combat artwork lives in `combat.rxv` and scrolling stage backgrounds in `terrain.rxv`.
The desktop PNGs are the reference for size, placement and color.
Normal builds use the checked-in files. To change them, run the generators with
the local `r.swf` and JPEXS 26.6.0. Add `--check` to compare a fresh export
against the checked-in file without replacing it. The game generator accepts
`--bank combat` or `--bank terrain` for rebuilding one file at a time.

```powershell
python tools/prepare_vector_art.py --ffdec $ffdec
python tools/prepare_game_vectors.py --ffdec $ffdec
python tools/test_vector_art.py
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
python tools/verify_android_package.py app/build/outputs/apk/debug/app-debug.apk
```

The Android test APK carries the original pages separately.
`VectorArtworkTest` compares their visible
colors and opacity to the Android output and checks that the menu can be
recreated. The release verifier includes this test in `--artwork`.

### Full Android QA

Build the local test APK and matching test runner as described in
[the porting notes](PORTING_STATUS.md). Run each suite on its own on the
selected emulator. The default suite checks menus, scores and saves.
`--extended` covers the smaller combat effects, checkpoint launches,
pause inputs and a save earned by completing Stage 1. It also drives
the simulation one tick at a time, rendering a sample every 240 ticks
and saving one frame per stage. The separate `--campaign-touch` run
uses Android touch events in real time through the ending and Mission 2.

```powershell
$serial = "emulator-5556"
foreach ($suite in "default", "artwork", "mobile", "audio", "extended", "campaign-touch") {
    $options = @("--serial", $serial, "--evidence", "captures/qa/$suite")
    if ($suite -ne "default") { $options += "--$suite" }
    if ($suite -eq "campaign-touch") { $options += @("--seed", "1") }
    python -B tools/verify_local_release.py @options
    if ($LASTEXITCODE -ne 0) { throw "QA failed in $suite" }
}
```

The verifier restores the original settings, scores and saves from private
storage after each run. It leaves the locally signed universal APK installed
after successful verification. Screenshots and decoded music are local test
evidence and stay out of the release.
