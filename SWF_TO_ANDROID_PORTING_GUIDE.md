# Reproducing the RaidenX SWF-to-Android port

This guide follows the [tested source revision `8591a35`](https://github.com/Rifat-Rashid/RaidenX/tree/8591a35). It covers the eight-stage portrait game, the desktop reference build, the Flash investigation and the Android size reductions through LZMA compression.

| Goal | Start here | Required input |
| --- | --- | --- |
| Build and play the existing port | [Build from Git](#1-build-from-git) | Tracked repository files |
| Produce a small APK and measure delivery size | [Package the release](#2-package-the-release) | Release bundle and Bundletool |
| Recover how the Flash game works | [Inspect the SWF](#3-inspect-the-swf) and [record a replay](#4-record-a-replay) | The matching local `r.swf`, JPEXS and a local Ruffle web player |
| Implement the same approach for a different SWF | [Rebuild the game logic](#5-rebuild-the-game-logic) | New symbol map, source traces, rules and assets for that game |
| Refresh the art or audio | [Regenerate selected assets](#6-regenerate-selected-assets) | Original movie, export tools, reference images and the optional inputs listed there |
| Understand the size changes and verify a candidate | [Reduce package size](#7-reduce-package-size) and [test the port](#8-test-the-port) | Two comparable releases and a dedicated test profile |

**The Android game runs a Java implementation of the Flash behavior.** JPEXS extracts the evidence, Ruffle provides a reference player, and the build packages converted data. The app does not need a Flash runtime, a WebView, the source SWF or a network connection to load its game assets. Replacing `r.swf` alone cannot port a different game.

## 1. Build from Git

Use Windows PowerShell from a short checkout path. The repository contains all runtime assets, Gradle wrapper files, native decoder sources and selected test fixtures. The original movie and most of the research directory are intentionally ignored by Git.

### Toolchain

| Component | Version or setting used |
| --- | --- |
| Java | JDK 21 for Gradle and command-line tools. The shared and desktop code targets Java 11. |
| Android SDK | Platform 37, Build Tools 36.0.0, Platform Tools including `adb`. Install Emulator and a system image if needed. |
| Native build | Side-by-side NDK `28.2.13676358` and CMake `3.22.1` |
| Project dependencies | Gradle wrapper 9.6.0, Android Gradle Plugin 9.5.3, libGDX 1.14.2, desugar_jdk_libs 2.1.5, XZ for Java 1.12 |
| App | `com.genius.raidenx`, minimum API 24, compile and target API 37. Portrait orientation. |
| Host checks | Python 3.14.7 and Pillow 12.2.0 were used here. Gradle does not require the Python export tools. |
| Release testing | Bundletool 1.18.3 all-in-one JAR and the local Android debug keystore |

Install the SDK components with Android Studio's SDK Manager. Use the wrapper in the repository. Its versions are pinned in [gradle-wrapper.properties](gradle/wrapper/gradle-wrapper.properties), [libs.versions.toml](gradle/libs.versions.toml) and [app/build.gradle.kts](app/build.gradle.kts). The initial build needs access to the configured dependency repositories or a populated cache.

### Clean checkout

Adjust the three local paths. Run the shell examples in order, in the same PowerShell session. If the project is already open at the desired revision, skip the clone and checkout.

```powershell
git clone https://github.com/Rifat-Rashid/RaidenX.git
Set-Location RaidenX
git switch --detach 8591a35
git status --short

$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
$env:ANDROID_HOME = 'D:\AndroidSDK'
$bundletool = 'C:\Tools\bundletool-all-1.18.3.jar'
$env:Path = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:Path"
java -version
javac -version
adb version
.\gradlew.bat --version
```

If you plan to edit the port, start a branch from this baseline with `git switch -c feature/my-port`. Keep machine-specific SDK paths in your environment or an untracked `local.properties`. Use a separate checkout for asset regeneration.

```powershell
python -m venv .venv
$py = (Resolve-Path '.\.venv\Scripts\python.exe').Path
& $py -m pip install Pillow==12.2.0

.\gradlew.bat :core:test :desktop:classes :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :app:bundleRelease -PlocalReleaseTests --console=plain
if ($LASTEXITCODE) { throw 'Gradle build failed' }
& $py -m unittest discover -s tools -p 'test_*.py'
if ($LASTEXITCODE) { throw 'Python tests failed' }
& $py tools/verify_android_package.py app/build/outputs/apk/debug/app-debug.apk app/build/outputs/bundle/release/app-release.aab
if ($LASTEXITCODE) { throw 'Package verification failed' }
```

The baseline has 206 shared JVM tests, eight Android-module JVM tests and 16 Python tests. The Gradle command builds the separate instrumentation APK. Running it on a device is a later step. `-PlocalReleaseTests` supplies the extra testing dependencies that the optimized game no longer carries.

Run `.\gradlew.bat :desktop:run` for a quick visual check. Gradle sets `core/assets` as the working directory. The desktop launcher uses the original reference textures. Use arrows to move, Z to fire, X to bomb and Space to pause.

### Launch on Android

Start a Pixel 8 AVD in Android Studio. The original validation profile used 1080 × 2400 at 420 dpi on API 37. Select the actual serial printed by ADB. Use a dedicated profile for automated tests.

```powershell
adb devices -l
$serial = 'emulator-5554'
adb -s $serial emu avd name
adb -s $serial shell getprop ro.build.version.sdk
adb -s $serial install -r app/build/outputs/apk/debug/app-debug.apk
if ($LASTEXITCODE) { throw 'Install failed. Check the device and signing key.' }
adb -s $serial shell am start -W -n com.genius.raidenx/.AndroidLauncher
```

Skip `emu avd name` on a physical phone. A same-key `install -r` retains app data. If signatures conflict, use a separate test profile or the matching key. Uninstalling or clearing app data deletes local saves and scores.

## 2. Package the release

The unsigned bundle lives in `app/build/outputs/bundle/release`. The following commands generate a universal APK signed with the local debug key for testing the optimized build. Use a local copy of [Bundletool](https://github.com/google/bundletool/releases/tag/1.18.3). Each `--overwrite` replaces only the named local APK set.

```powershell
$release = 'app/build/outputs/bundle/release'
$aab = "$release/app-release.aab"
$apk = "$release/raidenx-local-test.apk"
java -jar $bundletool validate "--bundle=$aab"
if ($LASTEXITCODE) { throw 'Invalid app bundle' }
java -jar $bundletool build-apks "--bundle=$aab" "--output=$release/universal.apks" --mode=universal --overwrite
if ($LASTEXITCODE) { throw 'Universal APK generation failed' }
& $py -c "from zipfile import ZipFile; from pathlib import Path; import sys; Path(sys.argv[2]).write_bytes(ZipFile(sys.argv[1]).read('universal.apk'))" "$release/universal.apks" $apk
if ($LASTEXITCODE) { throw 'APK extraction failed' }
& $py tools/verify_android_package.py $apk $aab
if ($LASTEXITCODE) { throw 'Release verification failed' }
Get-Item $aab,$apk | Select-Object Name,Length
Get-FileHash -Algorithm SHA256 -LiteralPath $aab,$apk
adb -s $serial install -r $apk
if ($LASTEXITCODE) { throw 'Release test install failed' }
adb -s $serial shell am start -W -n com.genius.raidenx/.AndroidLauncher
```

Measure a consistent ARM64 download estimate separately. The x86_64 emulator can run the universal APK. The ARM64 profile below serves only as a size comparison.

```powershell
'{"supportedAbis":["arm64-v8a"],"supportedLocales":["en-US"],"screenDensity":420,"sdkVersion":37}' | Set-Content -Encoding ascii "$release/arm64.json"
java -jar $bundletool build-apks "--bundle=$aab" "--output=$release/arm64.apks" "--device-spec=$release/arm64.json" --overwrite
if ($LASTEXITCODE) { throw 'Device APK generation failed' }
java -jar $bundletool get-size total "--apks=$release/arm64.apks" "--device-spec=$release/arm64.json"
```

A clean checkout of `8591a35` produced a **6,129,654-byte universal APK**, a **5,835,300-byte unsigned AAB** and a **5,188,291-byte estimated download**. The original optimization run measured 5,835,267 and 5,188,243 bytes for the latter two. Record exact tool versions, input hashes and device specification when comparing builds. Installed storage and runtime memory require separate measurements.

## 3. Inspect the SWF

Only the inspection and regeneration sections need the movie. Work in a separate checkout with the same revision as the build. Keep a read-only master and put a working copy named `r.swf` at the repository root. Keep the movie, browser captures and wholesale decompiler exports out of commits.

### Additional tools and inputs

| Tool | Purpose |
| --- | --- |
| JPEXS Free Flash Decompiler 26.4.0 | Header, tag dump, ActionScript, P-code, XML, SVG and resource exports. Use the full distribution with its libraries. |
| JPEXS 26.6.0 | Version recorded for the later lightweight artwork pipeline. Keep it separate from 26.4.0. Rasterization and atlas packing can vary between versions. |
| FFmpeg 7.1 | Extract and compare sound windows, rebuild the icon when its source is available. Use a build with MP3, Flash ADPCM, Nellymoser and WebP support. |
| Ruffle Web `@ruffle-rs/ruffle@0.7.1` | Keep `ruffle.js`, JavaScript chunks, WASM files and `package.json` together. The capture scripts use the web distribution. |
| Playwright 1.64.1 and Chromium or Chrome | Run and instrument the movie. Record the actual browser version in each trace. |
| NumPy 2.4.6, Pillow 12.2.0, local Arial Bold | Rebuild button layers, images and the gameplay digit sheet. The installed game uses the resulting assets. |

Use the `$py` environment from section 1. If Node and npm are available, the following installs the web player in an ignored local directory. Alternatively, supply the extracted package directory directly.

```powershell
$ffdec = 'C:\Tools\ffdec-26.4.0\ffdec.jar'
$artFfdec = 'C:\Tools\ffdec-26.6.0\ffdec.jar'
$ffmpeg = 'C:\Tools\ffmpeg\bin\ffmpeg.exe'
$chrome = "$env:ProgramFiles\Google\Chrome\Application\chrome.exe"
& $py -m pip install numpy==2.4.6 playwright==1.64.1
$research = (New-Item -ItemType Directory -Force -Path reverse_engineering).FullName
npm install --prefix "$research/player" --no-save --ignore-scripts '@ruffle-rs/ruffle@0.7.1'
$ruffleDir = "$research/player/node_modules/@ruffle-rs/ruffle"
Get-Item "$ruffleDir/ruffle.js","$ruffleDir/package.json",$chrome,$ffdec,$ffmpeg
Get-ChildItem "$ruffleDir/*.wasm"
java -jar $ffdec -help | Select-Object -First 2
& $ffmpeg -version | Select-Object -First 1
```

### Identify the revision before using any numeric IDs

```powershell
$expected = '333887ce6efd88aed74846120f3621c0f58a37cd91cdf448b8411fb7a9456efc'
if ((Get-FileHash .\r.swf -Algorithm SHA256).Hash -ne $expected) {
    throw 'Different movie revision. Rebuild the symbol map before using the RaidenX generators.'
}
java -jar $ffdec -header r.swf
.\tools\export-swf.ps1 -FfdecJar $ffdec
if ($LASTEXITCODE) { throw 'JPEXS export failed' }
& $py tools/verify_swf_exports.py
if ($LASTEXITCODE) { throw 'Export coverage differs from the source' }
```

The input is a 2,885,352-byte zlib-compressed `CWS` movie. Its uncompressed header length is 4,408,214 bytes. Expect SWF version 6, AVM1, 300 × 350 logical pixels, 60 frames per second and 398 root frames. The raw rectangle is 6000 × 7000 twips, or 20 twips per pixel. Stops, branches and nested clips determine elapsed time. Dividing 398 by 60 gives no meaningful campaign duration.

[export-swf.ps1](tools/export-swf.ps1) runs the following passes. [verify_swf_exports.py](tools/verify_swf_exports.py) checks the exported IDs and pairs the script paths against this revision.

| JPEXS pass | Output under `reverse_engineering/` | What to check |
| --- | --- | --- |
| `-header` and `-dumpSWF` | `header.txt`, `tags.txt` | Frame rate, dimensions, compression, actions, labels and symbol types |
| `-export script` | `actionscript/scripts/` | 5,966 ActionScript paths including nested frame and clip events |
| `-format script:pcodehex -export script` | `pcode/scripts/` | 5,966 matching paths. Inspect stack order, jumps and comparisons when decompiled code is ambiguous. |
| `-swf2xml` | `structure.xml` | 700 sprite definitions, 34,039 placements, 5,357 color transforms and six mask ranges across timelines |
| SVG shape and morph export | `vector/shapes/` and `vector/morphshapes/` | 464 shapes and 23 morphs |
| Image, sound, font, text and binary data export | `resources/` | 35 bitmaps, 74 sounds, 523 text definitions, 12 font files. Font 1574 is the thirteenth declaration and contains no glyphs. |

The [SWF tag reader](tools/swf_tags.py) exposes the uncompressed frame header and root records. For a different movie, first inventory the tag types, scripts, imports, embedded assets, fonts and external calls. A movie with AVM2 `DoABC` code needs an ActionScript 3 analysis path. This project's AVM1 probes, numeric IDs, fixtures and sample windows are revision-specific. Re-derive them before changing the source digest.

### Recover one behavior end to end

1. Find the root label and the placement that enters the scene. Follow character IDs into nested `DefineSprite` records. Track the active instance by depth, its name and lifetime. An instance moving at the same depth can inherit an earlier matrix, character or color transform.
2. Reconstruct the display list across `ShowFrame` boundaries. Apply placement changes, replacements and removals in source order. Preserve child clocks, pivots, draw order, masks, alpha, tint and button states. Record when a child continues while the parent is stopped.
3. Read the matching frame, button and `onClipEvent` scripts. Log reads and writes to the root, parent and clip variables. Cross-check the equivalent P-code before deciding ambiguous branch order or event timing.
4. Write down each rule's source path, symbol, frame, coordinate system and observable result. Prove it with a trace or controlled input. Store the test alongside the ported rule.
5. Distinguish static art from effects drawn at runtime. A sprite sheet can represent an authored pose. A live plasma arc also needs current targets, offsets, random draws and stroke order.

Useful starting points under `reverse_engineering/actionscript/scripts/` include `frame_35/DoAction.as` for controls, `DefineSprite_1613/frame_40/DoAction.as` for New Game, `DefineSprite_890_launcher/frame_219/DoAction.as` for steering, `DefineSprite_1346/` for the first waves, `DefineSprite_1472/frame_4/DoAction.as` for plasma and `DefineSprite_1816/frame_7/DoAction.as` for the mission loop.

For a small visual sample without exporting every movie frame, run the following in the research checkout.

```powershell
java -jar $ffdec -selectid '1-5,1343,1346,1465,1472,1519' -format 'shape:svg,morphshape:svg,sprite:png' -export 'shape,morphshape,sprite' reverse_engineering/asset_samples r.swf
```

## 4. Record a replay

[reference_stage1.py](tools/reference_stage1.py) builds a temporary instrumented copy, serves it with Ruffle on loopback and blocks requests outside the local origin. Keep the original movie untouched. Use an empty capture folder for each experiment.

```powershell
$run = "reverse_engineering/reference/stage1-$(Get-Date -Format yyyyMMdd-HHmmss)"
& $py tools/reference_stage1.py --swf r.swf --ffdec-jar $ffdec --ruffle-dir $ruffleDir --chrome $chrome --output $run
if ($LASTEXITCODE) { throw 'Reference capture failed' }
& $py tools/reference_compare_stage1.py --level 1 --trace "$run/trace.json"
if ($LASTEXITCODE) { throw 'Replay comparison failed' }
if ((Get-FileHash .\r.swf -Algorithm SHA256).Hash -ne $expected) { throw 'Source changed' }
```

The capture includes `trace.json` and screenshots around the title, menu, launch, movement, firing and bomb. The [comparison tool](tools/reference_compare_stage1.py) compiles the portable simulation with [StageOneReplay.java](tools/reference_comparison/StageOneReplay.java), initializes it from the first applicable row and replays the observed input masks. Bits are Left 1, Right 2, Up 4, Down 8, Fire 16 and Bomb 32. Keep the raw input sample separate from the update in which the action becomes visible.

| Original checkpoint | Reference expectation |
| --- | --- |
| Stage 1 entry | Root 369, wave frame 2, ship at (150, 315), score 0, bombs 3 and credits 15 |
| Launch release | The launcher runs its frame 219 action around sample tick 217, with ship center at (150, 256). |
| Motion | Easy and Normal move 5 units per axis per active tick. Hard moves 4. The observed Stage 1 scroll step is 0.85, although the source requests 5/6. |
| First wave | In the baseline trace, wave frames 3 to 8 first appeared at ticks 361, 406, 437, 528, 679 and 845. |
| Pause and death | Gameplay clocks freeze during pause. The sampled death restored three bombs and debited a credit after 90 ticks. Control returned 18 ticks later. |

**Interpret the comparison output.** In a fresh Ruffle 0.7.1 and Chromium 159.0.8154.59 run, all 848 wave samples matched. The ship, scroll and counters agreed through tick 360. The first reported score difference was at tick 367, when the movie had 150 and Java had 0. A previous 854-tick recording diverged at tick 368. The comparator permits later differences in some fields. A successful exit alone does not prove a complete combat match.

For a discrepancy, compare the first differing tick and the preceding tick. Check target selection, actor insertion order, nested frame, live detector position, random draws and the order of scoring events. Use `--observe-pause` or `--observe-respawn` in separate capture folders. The opening comparator expects an unpaused trace. Mark any stage seek or modified starting state in the evidence.

Use [reference_stage1_combat.py](tools/reference_stage1_combat.py), [reference_title_motion.py](tools/reference_title_motion.py) and the `reference_stage*_boss.py` scripts for narrower questions. Run `& $py tools/reference_stage1_combat.py --help` before changing probes. The matching Java replay drivers are in [tools/reference_comparison](tools/reference_comparison). Retain only reviewed, minimal fixtures in Git.

## 5. Rebuild the game logic

Use Java and libGDX for the simulation, input, display lists and 2D rendering. These parts benefit from the same code running in JVM tests, on desktop and on Android. Keep native code limited to measured needs. This port uses the libGDX native library and a small C bridge to minimp3. It does not require a second C++ game engine.

### Where each responsibility lives

| Area | Entry points and design |
| --- | --- |
| Game flow | [RaidenXGame](core/src/main/java/com/genius/raidenx/RaidenXGame.java) owns the startup, START, intro, menus, play, pause, results and recovery transitions. [GameAssets](core/src/main/java/com/genius/raidenx/GameAssets.java) resolves manifests, art and music. |
| Time and rules | [SimulationClock](core/src/main/java/com/genius/raidenx/SimulationClock.java) advances whole 60 Hz ticks and carries fractional time. [GameSimulation](core/src/main/java/com/genius/raidenx/sim/GameSimulation.java) owns the game state and its per-tick event order. |
| Waves and enemies | In [sim](core/src/main/java/com/genius/raidenx/sim), pair `StageOneTimeline` through `StageEightTimeline` with their `Motion` classes. Read the corresponding boss controllers, weapon inventory and patterns before changing a stage. |
| Rendering | [GameRenderer](core/src/main/java/com/genius/raidenx/GameRenderer.java) consumes the simulation. [CinematicLayers](core/src/main/java/com/genius/raidenx/CinematicLayers.java) replays placements. [VectorArtwork](app/src/main/java/com/genius/raidenx/VectorArtwork.java) rasterizes Android pages. |
| Device integration | [AndroidLauncher](app/src/main/java/com/genius/raidenx/AndroidLauncher.java) handles Android lifecycle, insets, keyboard and audio focus. [GameInput](core/src/main/java/com/genius/raidenx/GameInput.java) combines physical keys and touch. |
| Storage | [CheckpointStore](core/src/main/java/com/genius/raidenx/CheckpointStore.java) handles five slots. [HighScores](core/src/main/java/com/genius/raidenx/HighScores.java) holds ten results per difficulty. Android uses libGDX Preferences backed by SharedPreferences. |

Start with one vertical slice from launch to the end of Stage 1. Restore the other seven stages only after input, scrolling, spawning, collision, death, results and the save boundary are testable. The simulation is hand-ported. Asset generators do not translate AVM1 into Java.

| Stage | Root frame | Stage | Root frame |
| --- | ---: | --- | ---: |
| 1 Mildew Forest | 369 | 5 Nuclear Factory | 381 |
| 2 Basalt City | 372 | 6 Asteroid Belt | 384 |
| 3 Rocky Harbour | 375 | 7 Dread Battleship | 387 |
| 4 Golden Desert | 378 | 8 Raiden HQ | 390 |

The ending increments the mission and returns to Stage 1. Verify the transition and score carryover as well as the final boss.

### Rules that affect fidelity

- **Clock and event order.** Accumulate elapsed seconds × 60 and limit a single frame's contribution to 30 ticks. Sample input for each tick, advance the current phase and render the resulting state. Pause stops gameplay advancement. Reset the clock on lifecycle transitions so time away does not become a burst of updates. Preserve stage-specific order. For example, Golden Desert can stop the backdrop before its scroll callback.
- **Coordinate conversion.** Keep authored data in the original 300 × 350, positive-Y-down space. Convert coordinates from twips once. For a Flash matrix, `x' = a*x + c*y + tx` and `y' = b*x + d*y + ty`. Compose parent and child transforms, then apply viewport scaling. Save each cropped atlas rectangle with its pivot and pixels per world unit. Apply rounding where the original movie assigns display coordinates. Avoid rounding every intermediate product.
- **Collision and motion.** Match the hit-test clip's local origin and active frame, including invisible detectors. Use [CombatHitboxes](core/src/main/java/com/genius/raidenx/sim/CombatHitboxes.java), `ContactBounds`, `ContactGrid` and `EnemyShotBounds`. Preserve source contact order when several overlapping actors qualify. Verify both movement and collision during scrolling, boss locks, explosions, respawn and stage transitions.
- **START example.** Sprite 58 alternates engine frames independently of the movement loop. Sprite 52 shows paired flashes on frames 3–14. Keep the flash out of the body bitmap and place it at the current aircraft anchors. The purple effect on button 1085 starts when held on touch, cancels on a slide off and starts the intro on release inside. See [TitleAnimation](core/src/main/java/com/genius/raidenx/TitleAnimation.java).
- **Walker example.** Use the tracks for sprites 142 and 319, the four leg placements, independent foot and turret pivots and the stage Y transform in [stage1-boss-manifest.json](core/assets/stage1-boss-manifest.json). The feet compensate for their parents' rotation. A single rotated image cannot represent the hierarchy. Check multiple poses on both walkers.
- **Audio.** Use the original sample rates, encoder delays, seek offsets, output lengths and loop windows. Frame boundaries and MP3 file ends are insufficient for precise joins. Verify startup → title → menu, boss transitions, the ending, held fire and overlapping effects.

### Portrait and mobile behavior

[ViewportLayout](core/src/main/java/com/genius/raidenx/ViewportLayout.java) computes the safe play rectangle and scales the original scene uniformly. Keep a single inverse coordinate transform for touch and rendering. For the current port, `s = playArea.width / 300`, `flightTop = -playArea.y / s` and `flightBottom = (displayHeight - playArea.y) / s`. Pass the range to `setPortraitFlightBounds` after layout changes. It reserves 15 units at either end for the ship and updates projectile borders. Reapplying the original Flash clamp of Y 48–340 during a boss phase creates an invisible boundary.

Extend sky, stars, terrain, moving actors and timed effects through the extra portrait space. Keep the authored center, aircraft proportions and flight above START. Sample scene transitions frame by frame for seams and flicker. Use the gesture and keyboard insets for controls and name entry. Let the translucent joystick, fire and bomb buttons track different pointers. Test releasing one pointer, cancellation, focus loss and simultaneous keyboard input.

The mobile port deliberately adds a local leaderboard, full-height flight, safe-area controls and a supplied launcher cover. It also relocates the menu credit and removes the portal action from the secondary menu flow. The gameplay counters use the chosen Arial Bold appearance. A device font from Flash can differ between hosts, even when a shadow is embedded.

For save compatibility retain `raidenx-checkpoints`, `raidenx-settings-v1` and `raidenx-high-scores-v1`. The baseline checkpoint format is version 4. Test a same-key upgrade with an existing slot, settings and leaderboard entry. Keep manual slots separate from automatic lifecycle recovery.

## 6. Regenerate selected assets

**Use a disposable checkout for this section.** Run sections 1 and 3 there first. Some generators write into `core/assets`, Android resources or Java source even when related tools accept `--output`. Start with the checked-in files present. Regenerate only the affected family and its dependents. Review the diff before transferring changes.

### Inventory the inputs Git omits

| Input | Recovery path |
| --- | --- |
| `r.swf` | Supply the original from the owner and verify the hash. |
| `reverse_engineering/structure.xml`, scripts, fonts and sounds | Recreate with the JPEXS export in section 3. Keep its directory names. |
| `reverse_engineering/reference/title.png` and `main-menu.png` | The 600 × 700 inputs used here match `core/assets/gfx/title.png` and `menu.png` byte for byte. Restore those exact originals with the commands below. A fresh capture may show a different animation frame. |
| `reverse_engineering/staging/menu/extract.py`, `secondary_menus.py` and `package_menu.py` | These local authoring helpers are outside the tracked project. The first two provide imports for menu detail and interaction generators. Preserve all three for historical menu reconstruction. A Git-only build can retain the shipped menu manifests and textures. |
| `reverse_engineering/staging/launcher/raidenx-cover.png` | The high-resolution cover was supplied separately. Preserve it for icon changes. The generated Android icons are tracked. |
| Full reference runs | Capture new runs with section 4. Only a selected set of regression fixtures is versioned. |

To move the authoring inputs to another workstation, run this optional backup in the original checkout. The command checks for all five local files before creating a private ZIP outside the repository. It preserves their relative paths and refuses to replace an existing archive. Keep the ZIP private. A complete rebuild of every historical menu image from the SWF alone has not been established.

```powershell
$privateZip = Join-Path $HOME 'RaidenX-authoring-inputs.zip'
@'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys
menu = Path("reverse_engineering/staging/menu")
inputs = [Path("r.swf"), Path("reverse_engineering/staging/launcher/raidenx-cover.png"),
          menu / "extract.py", menu / "secondary_menus.py", menu / "package_menu.py"]
missing = [str(p) for p in inputs if not p.is_file()]
if missing:
    raise SystemExit("Missing local inputs " + ", ".join(missing))
with ZipFile(sys.argv[1], "x", compression=ZIP_DEFLATED) as archive:
    for path in inputs:
        archive.write(path, path.as_posix())
'@ | & $py - $privateZip
if ($LASTEXITCODE) { throw 'Private authoring backup was not created' }
Get-FileHash -Algorithm SHA256 -LiteralPath $privateZip
```

On the destination, verify the ZIP hash against the original, extract your own archive into a fresh checkout with `Expand-Archive -LiteralPath $privateZip -DestinationPath .` and run section 3. The original title and menu references can then be recovered from Git.

```powershell
$reference = 'reverse_engineering/reference'
New-Item -ItemType Directory -Force -Path $reference | Out-Null
if (!(Test-Path "$reference/title.png")) { Copy-Item core/assets/gfx/title.png "$reference/title.png" }
if (!(Test-Path "$reference/main-menu.png")) { Copy-Item core/assets/gfx/menu.png "$reference/main-menu.png" }

$probe = 'reverse_engineering/staging/verify'
New-Item -ItemType Directory -Force -Path $probe | Out-Null
& $py tools/prepare_combat_hitboxes.py --java "$probe/CombatHitboxes.java" --report "$probe/actors.json"
& $py tools/prepare_stage1_boss.py --ffdec $ffdec --output $probe
& $py tools/prepare_android_music.py --ffmpeg $ffmpeg --check
```

This is a useful small regeneration test. With JPEXS 26.4.0 the generated hitbox Java matched the tracked source after normalizing line endings. The walker manifest matched outside `atlas.frames`. Some cropped dimensions and atlas positions changed. Keep the atlas, its manifest and the corresponding Android bank from the same export. Replacing only the coordinates can misalign the feet.

### Regeneration order and commands

The following groups are a dependency map. Run a group only when you have its inputs. Existing reference sheets and manifests cover the input of a skipped group. The helper stops on the first failed tool. It expands a short name such as `assets` to `tools/prepare_assets.py`.

```powershell
function Invoke-RaidenGenerator {
    param([string]$Name)
    & $py "tools/prepare_$Name.py" @args
    if ($LASTEXITCODE) { throw "Generator failed for $Name" }
}
```

**Base world, actors and bounds.** The base pass produces the stage strips, original character art, manifest and audio mappings. The weapon pass reads the base manifest. Rebuild all affected pieces before packing the combined sheets.

```powershell
Invoke-RaidenGenerator assets --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator weapon_assets --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator projectile_atlas
Invoke-RaidenGenerator satellite_assets --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator ship_death --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator fairy_assets --ffdec $ffdec
Invoke-RaidenGenerator stage1_flyer --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator stage1_tank --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator stage1_boss --ffdec $ffdec
Invoke-RaidenGenerator stage2_boss --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator stage3_flyer --ffdec $ffdec
Invoke-RaidenGenerator stage3_boss --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator stage4_effects --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator stage5_boss --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator stage6_boss --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator stage7_asteroid --ffdec $ffdec --bounds-java core/src/main/java/com/genius/raidenx/sim/BattleshipAsteroidBounds.java
Invoke-RaidenGenerator stage7_boss --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator stage8_diamonds --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator stage8_support_tank --ffdec $ffdec
Invoke-RaidenGenerator stage8_boss --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator combat_hitboxes
```

**Menus, HUD and intro.** The legacy menu authoring scripts can reconstruct staged options using `extract.py --ffdec $ffdec --full --output reverse_engineering/staging/menu/full`, then `package_menu.py --ffdec $ffdec` and `secondary_menus.py --ffdec $ffdec`. Run the scripts by their full paths under `reverse_engineering/staging/menu/`. Compare their staging output with the current manifests before adopting changes. Keep the port's credit, button and local high-score changes.

```powershell
Invoke-RaidenGenerator title_portrait
Invoke-RaidenGenerator start_screen --ffdec-jar $ffdec
Invoke-RaidenGenerator title_effects --ffdec $ffdec
Invoke-RaidenGenerator startup_intro --ffdec-jar $ffdec --title-portrait core/assets/gfx/menu-title-portrait.png
Invoke-RaidenGenerator menu_launch --ffdec-jar $ffdec --ffmpeg $ffmpeg
if ((Test-Path reverse_engineering/staging/menu/extract.py) -and (Test-Path reverse_engineering/staging/menu/secondary_menus.py)) {
    Invoke-RaidenGenerator menu_interactions --ffdec-jar $ffdec --ffmpeg $ffmpeg
    Invoke-RaidenGenerator menu_details --ffdec $ffdec --ruffle-dir $ruffleDir --chrome $chrome
}
Invoke-RaidenGenerator stage_clear --ffdec $ffdec --ffmpeg $ffmpeg
Invoke-RaidenGenerator game_over --ffdec-jar $ffdec --ffmpeg $ffmpeg --ruffle-dir $ruffleDir --chrome $chrome
Invoke-RaidenGenerator score_labels
Invoke-RaidenGenerator flight_controls
Invoke-RaidenGenerator hud_counter_font --ruffle-dir $ruffleDir --chrome $chrome
```

The menu and control sheets use exported font 236. The HUD exporter measures Arial Bold on the authoring machine. `title_portrait` produces `title-portrait.png`. The intro uses the distinct tracked `menu-title-portrait.png`. The Game Over pass also expects `resources/sounds/1622.flv` from JPEXS. To regenerate only the launcher artwork, use `.\tools\prepare_android_icons.ps1 -Source reverse_engineering/staging/launcher/raidenx-cover.png -FFmpeg $ffmpeg`.

**Shared layers, Android graphics and audio.** Switch to the artwork JAR for the lightweight passes. The first group writes generated data. The last four commands verify it against the Android outputs.

```powershell
java -jar $artFfdec -help | Select-Object -First 2
Invoke-RaidenGenerator cinematics --ffdec $artFfdec
Invoke-RaidenGenerator lightweight_intro
Invoke-RaidenGenerator lightweight_buttons --ffdec-jar $artFfdec
Invoke-RaidenGenerator boss_layers --ffdec $artFfdec
Invoke-RaidenGenerator lightweight_smoke --ffdec $artFfdec
Invoke-RaidenGenerator lightweight_red_bomb --ffdec-jar $artFfdec
Invoke-RaidenGenerator android_art
Invoke-RaidenGenerator vector_art --ffdec $artFfdec --check
Invoke-RaidenGenerator game_vectors --ffdec $artFfdec --bank combat --check
Invoke-RaidenGenerator game_vectors --ffdec $artFfdec --bank terrain --check
Invoke-RaidenGenerator android_music --ffmpeg $ffmpeg --check
```

If the source intentionally changed, inspect each failed check before removing its `--check` flag to write new outputs. Then repeat checks, inspect `git diff --stat` and rerun sections 1, 2 and 8. [prepare_vector_art.py](tools/prepare_vector_art.py) compares the cinematic page layout with the desktop originals. A previous clean re-export stopped at `gfx/cinema-0.png`. Compare the JPEXS version, page dimensions, RGBA bytes and tile order with the pinned checkout. Keep the verified banks if parity is unresolved. Recreating all historical rasters byte for byte remains a separate task from building the verified app.

## 7. Reduce package size

The largest reduction came from changing how the game stores animation. Keep a full reference render on the workstation. In Android, ship the smallest reusable representation that reproduces it. The historical project reused the labels P0–P6 for different efforts, so the table identifies each change by function.

### Measured universal APK history

| Milestone | APK bytes | Method to reproduce |
| --- | ---: | --- |
| Original port | 188,768,351 | Desktop-style pre-rendered frames and audio as the baseline |
| Shared animation layers | 62,731,596 | Store child art once and replay ordered placements for the menu, launch, ending, START and intro. |
| Reused sprites | 40,458,500 | Share smoke, debris, explosions and bomb layers. Pack the projectile regions once. Exclude the replaced originals. |
| Original music | 24,686,943 | Store the movie's MP3 data and sample windows. Remove redundant PCM and FLAC copies from Android. |
| Vector paths and portrait art | 17,232,146 | Encode reusable paths, paints and ordered draws, rasterizing requested textures on Android. |
| Combat art | 11,332,251 | Apply the same scheme to the eight stages' actors and shared effects. |
| Terrain art | 9,095,948 | Reuse SWF fills for scrolling strips, doors, the forest opening, factory layers and galaxy frames. |
| Original MP3 effects | 8,254,569 | Deduplicate identical cues and decode the original clips before SoundPool playback. |
| Nellymoser and Flash ADPCM | 7,543,479 | Decode the remaining original formats instead of shipping WAV copies. |
| Stage 8 clip reuse | 7,510,627 | Use the shorter playback window of an existing MP3. |
| Later UI changes, API 24 and START correction | 7,276,484 | This is the baseline immediately before libGDX shrinking. |
| R8 including libGDX | 6,522,650 | Remove unreachable library code while preserving the Android test interfaces. |
| Independent LZMA streams | **6,129,654** | Compress three artwork banks, three timelines and 38 JSON files. |

These are snapshots across revisions, including intervening fixes. For a controlled experiment, build the parent and candidate with identical toolchains, ABI sets, local signing key, assets and Bundletool settings. Compare the same artifact type. Savings in different experiments can overlap.

### Implementation details

1. **Replay the display list.** [prepare_cinematics.py](tools/prepare_cinematics.py) packs shared children for menu sprite 1188, Stage 5 takeoff 1674 and ending 1819. Each `RX01` file contains the scene ID, frame table, unique placements and per-frame indices. Preserve held frames, matrices, masks and color transforms. Verify bounds and order before excluding old frame sheets.
2. **Share and rasterize art.** [prepare_vector_art.py](tools/prepare_vector_art.py) and [prepare_game_vectors.py](tools/prepare_game_vectors.py) write `RXV1` files. A texture index points to tiles and draws. Paths use signed deltas in twips. Reuse paints, gradients and bitmap fills. Retain small raster exceptions where vector export loses text or thin effects. [VectorArtwork.java](app/src/main/java/com/genius/raidenx/VectorArtwork.java) resolves these on demand. The three banks cover 103 portrait, 233 combat and 58 terrain textures.
3. **Exclude duplicates explicitly.** [app/build.gradle.kts](app/build.gradle.kts) checks replacement names, excludes original PNGs, reference sheets and aliased audio, and supplies original pages separately to the test APK. The projectile atlas has 206 regions. [prepare_android_art.py](tools/prepare_android_art.py) checks decoded RGBA before accepting a lossless alternate encoding. The proposed broad WebP conversion was never applied to this baseline.
4. **Reconstruct sound windows.** [prepare_android_music.py](tools/prepare_android_music.py) writes the index, `effects.bin` and Android test probes. There are 17 music names backed by 16 MP3 payloads, plus 69 effect names mapped to 55 playback windows in 53 clips. [FlashMusic](app/src/main/java/com/genius/raidenx/FlashMusic.java) handles windows and joins. [music.c](app/src/main/cpp/music.c) bridges minimp3. [Nellymoser](app/src/main/java/com/genius/raidenx/Nellymoser.java) and [FlashAdpcm](app/src/main/java/com/genius/raidenx/FlashAdpcm.java) handle the other formats. [GameAudio](app/src/main/java/com/genius/raidenx/GameAudio.java) prepares effects for SoundPool. Preserve decoder licenses and attribution.
5. **Shrink release code.** The release `optimization.packageScope` includes AndroidX, Kotlin, kotlinx, libGDX and XZ. Keep [libgdx.pro](app/libgdx.pro) narrow. The separate instrumentation runner calls library members that R8 cannot see, including an Android listener accessed by reflection. Test the optimized APK with that runner. The isolated libGDX change saved **753,834 bytes**.
6. **Compress the final data.** Gradle task `:app:compressGameAssets` uses XZ for Java and writes independent `.lzma` streams under `app/build/generated/compressedGameAssets`. [PackedGameFiles](app/src/main/java/com/genius/raidenx/PackedGameFiles.java) exposes the original paths, reads the little-endian size and limits the dictionary to 1 MiB and each decoded file to 8 MiB. Load only the requested asset. The audio index uses the same decoder during startup. The package verifier independently restores each stream and rejects missing, stale and duplicate data.
7. **Preserve architecture support.** Package arm64-v8a, armeabi-v7a, x86_64 and x86 in the universal test build. Keep the native libraries uncompressed and 16 KiB aligned. The separate proposal to compress native libraries was not implemented. The bundle-derived ARM64 download is smaller than the universal APK because the device receives a subset.

The LZMA pass reduced the selected payloads from 2,106,376 to 1,698,114 bytes in the universal APK. The net release saving was **392,996 bytes (6.03%)**. All 124 game asset and native library entries matched after decompression. On one five-start Pixel 8 emulator comparison, median time to the first game surface frame increased from 403 to 435 ms. Run-to-run variation was substantial. Smaller downloads do not guarantee lower RAM use or higher frame rates.

### Find the next large files

```powershell
& $py -c "from zipfile import ZipFile; import sys; z=ZipFile(sys.argv[1]); print('packed, raw, path'); [print(i.compress_size, i.file_size, i.filename) for i in sorted(z.infolist(), key=lambda x:-x.compress_size)[:25]]" $apk
```

For `.lzma` entries the raw ZIP size is still the LZMA stream length. Compare decoded sizes with the original files. Count DEX growth, native code, ZIP headers, alignment and signing overhead in the final APK. Preserve lazy loading. Avoid re-decoding a bank on every frame.

## 8. Test the port

### Automated checks

Build with `-PlocalReleaseTests` and produce `raidenx-local-test.apk` from the same bundle first. Confirm that `$serial` points to a dedicated device. The verifier installs the debug build, the test runner and the local release in turn. It temporarily uses the app's private preferences and restores settings, slots and scores. Run each suite separately and keep the results.

```powershell
$qa = "captures/qa/$(Get-Date -Format yyyyMMdd-HHmmss)"
foreach ($suite in 'default','artwork','mobile','audio','extended','campaign-touch') {
    $options = @('--serial', $serial, '--evidence', "$qa/$suite")
    if ($suite -ne 'default') { $options += "--$suite" }
    if ($suite -eq 'campaign-touch') { $options += @('--seed','1') }
    & $py -B tools/verify_local_release.py @options
    if ($LASTEXITCODE) { throw "QA failed in $suite" }
}
```

| Suite | Evidence to inspect |
| --- | --- |
| Default | Menu navigation, checkpoint restoration, name entry, scores and difficulty |
| `--artwork` | 394 texture comparisons, lossless hashes, launcher, opening, boss and ending scenes |
| `--mobile` | Resume, focus loss, multi-touch, full-height flight, keyboard input, upgrade and save state |
| `--audio` | Cue durations, channels, decoded waveforms, loss of focus and loop boundaries |
| `--extended` | Tick-by-tick campaign with sampled renders, special effects, restart and battle profiler |
| `--campaign-touch` | Real-time Android touch events through the ending into the next mission. Record the seed and first failing stage. |

A sampled campaign and a live touch campaign test different behavior. Passing one does not establish that the other passed. The live run takes longer and depends on device timing.

For full audio comparisons, supply the local SWF and FFmpeg from section 3 and use the evidence from `--audio`. Profile a representative battle separately.

```powershell
& $py tools/prepare_android_music.py --ffmpeg $ffmpeg --check --decoded-dir "$qa/audio"
& $py tools/profile_android_battle.py --serial $serial --local-release --output "$qa/battle"
adb -s $serial shell dumpsys meminfo com.genius.raidenx
```

The [package verifier](tools/verify_android_package.py) checks assets, DEX references, timelines, ABI coverage, audio windows and native alignment. The [release verifier](tools/verify_local_release.py) exercises the shipped code. Keep the source, decoded samples and screenshots for a failing case together. Compare sound on speakers and headphones as well as in PCM files. Sample-level comparisons cannot detect output latency or a Bluetooth routing issue.

### Performance and release checklist

- [ ] Compare the same combat sequence before and after each optimization. Record the Android version, ABI, device, resolution, refresh rate and thermal state. Separate simulation time, rendering CPU time, presented frames, memory and startup.
- [ ] Preserve deterministic tick order when optimizing contacts. The current port uses a spatial grid and reuses temporary state. [RaidenSpriteBatch](core/src/main/java/com/badlogic/gdx/graphics/g2d/RaidenSpriteBatch.java) batches compatible draws. Check pixels and draw counts before accepting batching changes.
- [ ] Check the first launch, screen edges, START and intro, all menu branches, the top and bottom during boss fights, pause and resume, all stages, ending and Mission 2. Repeat on a physical ARM64 device and the oldest supported API where possible.
- [ ] Verify saves, high scores and audio focus across process death and a same-key upgrade. Keep a reproducible test account or disposable device profile.
- [ ] Resolve any new lint issue and review existing warnings. The clean build had zero errors and four warnings. Document known visual and replay differences alongside the release.
- [ ] Increase the release version code for an update. The owner signs the release bundle with the appropriate key. Keep signing material outside Git. The debug-signed universal APK is for local testing.
- [ ] Record commit, source SHA-256, APK and AAB hashes, size profile and test evidence. Keep a private copy of the movie, JPEXS distributions, browser/player versions, menu helpers, icon source and representative traces.

### Troubleshooting

| Symptom | First check |
| --- | --- |
| Export IDs or counts differ | Check the SHA-256, use a fresh export directory and verify the JPEXS version before changing any mappings. |
| Missing `extract` or `secondary_menus` import | Restore the private menu helpers or skip the affected authoring pass and keep the tracked outputs. |
| Hitbox, foot or laser offset | Verify twips, parent matrices, crop pivot, layer clock and the first divergent tick. Pair the correct bank with its manifest. |
| Blank or flickering margins | Compare fill origins and visible bounds on both sides of the seam across consecutive frames. Verify that the portrait extension follows the same scrolling or camera transform. |
| Release crashes while debug works | Inspect the first exception, `app/libgdx.pro`, native ABI, asset exclusions and `.lzma` headers. Check the exact bundle-derived APK. |
| Test runner cannot find a class | Rebuild all three artifacts together with `-PlocalReleaseTests`. Check the separate runner and only keep the required missing entry points. |
| APK grows unexpectedly | Confirm the build variant and inspect ZIP entries. Look for desktop reference sheets, duplicate audio, old frame atlases or packed and unpacked copies together. Repackage with `.\gradlew.bat :app:packageDebug --rerun` to rule out incremental debug ZIP gaps. |

See [PORTING_STATUS.md](PORTING_STATUS.md) for the measurement history and [CONTRIBUTING.md](CONTRIBUTING.md) for additional replay, profiling and device-test commands. Links in older research notes can refer to local files that are intentionally absent from a clean clone.
