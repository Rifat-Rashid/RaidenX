# RaidenX Android port status

**Stack — Java 11 with LibGDX 1.14.2.** The SWF uses 2D display lists, authored animation and wave timelines, and AVM1 gameplay scripts. The inspection found no native dependency. The Android and desktop launchers share a portable Java simulation. [LibGDX 1.14.2 release](https://libgdx.com/news/2026/05/gdx-1-14-1)

## Playable build

The Android app requires Android 7.0 (API 24) or newer and targets API 37.

Stage 1 uses both walker timelines from the supplied SWF. JPEXS exports 501 frames from sprite 142 and 629 from sprite 319. The four legs follow the outer display list, each foot cancels its parent's rotation, and only the turret turns to aim. The renderer applies the source stage transform before the existing portrait scale. The tests check the original leg matrices, the turret's signed return angle and four Pixel 8 poses, including two with a foot above the Flash stage. The wreck fade starts at tick 178, based on the original sound callback observed at ticks 177–178 in Ruffle.

Android touch controls now let the jet fly to both portrait edges. Enemies, incoming shots, player fire and pickups use the extended height for drawing and collision. The desktop version retains the original playfield. Three checks passed on the Pixel 8 emulator with the bundle-derived APK, covering touch steering and jet visibility at both edges, the Stage 1 launch, and backgrounding during play.

During flight the most recently pressed arrow takes priority when opposite arrows overlap. Releasing it returns control to the arrow still held. Keyboard input takes precedence over touch on the same axis. The pad checks vertical and horizontal movement independently so a sideways drag keeps the same downward input.

The Stage 1 regression checks the position of the jet on every playable tick through both bosses. The Pixel 8 test also checks the lower edge during the first fight with [overlapping arrow keys](reverse_engineering/android/boss-movement/release/boss-keyboard-bottom.png) and a [diagonal pad drag](reverse_engineering/android/boss-movement/release/boss-pad-bottom.png). A separate Easy run used Android keyboard events from launch to [Stage 1 Clear](reverse_engineering/android/boss-movement/release/natural-campaign-stage-1.png) with normal collision and damage.

The transparent steering pad, Fire, Bomb and Pause controls leave the scenery visible. Gold highlights indicate held inputs. Each control fades as the plane approaches it. The touch regions are unchanged. [Idle and pressed controls on Pixel 8](reverse_engineering/android/flight-controls/preview.png)

## Local high scores

Select **High Scores** between Load Game and Setting. Easy, Normal and Hard each keep ten results. The arrows switch boards without changing the game difficulty. The Stage column shows mission and stage, so 2-1 means Mission 2, Stage 1.

Game Over automatically records qualifying positive scores as PILOT. Tap **Add Name** to enter up to five letters or digits. Skip keeps the saved name. Tied scores retain their order. These local LibGDX preferences use a file named `raidenx-high-scores-v1` separate from the five checkpoint slots. Clearing app data erases the boards.

Gameplay uses 15-unit Arial Bold digits and 14-unit labels for the SWF's bold `_sans` fields. The score keeps its right alignment and two-unit black shadow. Font 61 contains no digits, so the glyphs approximate the Windows appearance. The original Arial Bold shadow for the lives label comes from tag 1528. Game Over and the leaderboard keep their previous Ruffle digits. [Earlier Ruffle comparison](reverse_engineering/android/high-scores/README.md)

## Audio and release checks

Android preloads 55 distinct samples for 69 independent effect names. The APK contains 53 original Flash effect clips and no WAV files. The 17 music names resolve to 16 original MP3 payloads. [The audio index](app/src/main/assets/audio-bank.json) records sample rates, offsets, lengths and repeats. The preload worker decodes [MP3](app/src/main/cpp/music.c), [Nellymoser](app/src/main/java/com/genius/raidenx/Nellymoser.java) and [Flash ADPCM](app/src/main/java/com/genius/raidenx/FlashAdpcm.java) for SoundPool. [FlashMusic](app/src/main/java/com/genius/raidenx/FlashMusic.java) joins the intro and menu into one stream. Temporary WAVs are unlinked immediately and their storage is reclaimed when the player releases them. The previous [audio audit](reverse_engineering/android/audio-release-fix/README.md) documents the original transition gap.

Before the minimum SDK moved to API 24, the Android 6 emulator ran an Easy touch campaign through all eight stages, the ending and Mission 2. Normal and Hard completed the same route in the portable simulation. The earlier Android 6 upgrade test loaded a checkpoint saved under version code 1 in a locally signed version code 2 build. Physical ARM performance, headphone routing and a Play-delivered upgrade still need verification. Production signing remains separate.

The [Stage 1 takeoff](reverse_engineering/android/full-launch/stage1.mp4) fills the portrait screen. [Launch checks and screenshots](reverse_engineering/android/full-launch/README.md) · [Mobile controls, interruptions and save recovery](reverse_engineering/android/mobile-p1/README.md)

The Android launcher uses the supplied red fighter cover. Android applies the device's icon mask, and themed icons use the silhouette of the red X. The five legacy icon densities and the adaptive cover are packaged as WebP. The fighter above START remains blue at 1.4× portrait scale.

The [earlier portrait fly-by](reverse_engineering/android/sharp-menu/flyby.mp4) extends the forest, water, airfield and sky across the menu and its submenus. [Frame comparison](reverse_engineering/android/sharp-menu/comparison.txt) ? [Menu build packages](reverse_engineering/android/sharp-menu/package.txt)

The [full-height Start screen](reverse_engineering/android/star-entry/title.mp4) uses the sharp galaxy with moving stars and drifting asteroids. The [earlier signed build](reverse_engineering/android/star-entry/package.txt) passed [two title rendering checks](reverse_engineering/android/star-entry/tests.log) and the [Start, Settings and Back check](reverse_engineering/android/star-entry/signed-smoke.txt). The [previous release checks and screenshots](reverse_engineering/android/rocky-tank/README.md) cover seven Pixel 8 emulator tests plus a cold launch and Android Back. The AAB still needs production signing before distribution.

The native port includes all eight stages, the ending and next mission, the original menu fly-by, and five local save slots. The portrait layout extends the scenery above and below the original 300 × 350 stage. [Menu artwork and timing](reverse_engineering/staging/menu/VISUALS.md) · [Previous builds and comparisons](reverse_engineering/PORTING_HISTORY.md)

The lightweight build passed 201 portable tests and one Android JVM test. The tests cover 4,840 SWF collision checks on 56 enemy symbols and four [Rocky Harbour replays](reverse_engineering/reference/stage3-tank/README.md). The [previous signed build](reverse_engineering/android/actor-edges/README.md) cleared all eight stages on Easy by touch and entered Mission 2 on the Pixel 8 emulator. Average presentation rates by stage ranged from 59.81 to 59.92 FPS. [Menu comparison](reverse_engineering/android/swf-menu-reentry/menu-comparison.png) · [Battle profile](reverse_engineering/android/battle-pacing/README.md)

### Lightweight Android build

For P1, all 16 checks in `verify_local_release.py --artwork` passed on the Pixel 8 emulator. They cover decoded texture pixels, the menu and launch, boss scenes from each of the eight stages, all three bombs and the ending through entry into the next mission. These are targeted scene tests. The full continuous playthrough linked above used an earlier build.

For P2, all six release audio checks passed on the Pixel 8 emulator. The 16 playback streams matched all 10,488,617 reference samples in length, with a maximum difference of one 16-bit amplitude unit. Tests covered 69 effect names, music loop and completion behavior, volume, focus loss, pause and the menu-to-game transition. The [recorded handoff](reverse_engineering/android/lightweight-audio/transition.wav) had zero 20 ms windows below -60 dBFS within the three-second excerpt. The recorder's timestamps were irregular, so a physical phone is still needed to assess latency and sync.

The universal APK on `lightweight-core-flash-audio` is **7.51 MB**, down **743,942 bytes (9.01%)** from the sprite-batching build. All four CPU architectures and all eight stages remain in the APK. Production signing remains with the developer.

| Build | Universal test APK |
| --- | ---: |
| Original Android port | 188,768,351 bytes |
| P0 | 62,731,596 bytes |
| P1 | 40,458,500 bytes |
| P2 | 24,686,943 bytes |
| P3 and P4 | 17,232,146 bytes |
| P5 | 11,332,251 bytes |
| P6 | 9,095,948 bytes |
| Original MP3 effects | 8,254,569 bytes |
| Nellymoser and Flash ADPCM | 7,543,479 bytes |
| Reuse the Stage 8 MP3 clip | 7,510,627 bytes |
| Loop sparks while START is held | 7,527,011 bytes |
| Bold gameplay counters and red fighter cover | 7,395,307 bytes |
| Minimum Android 7.0 (API 24) | 7,276,324 bytes |
| START jet and laser timing | 7,276,484 bytes |
| R8 optimization for libGDX | 6,522,650 bytes |
| LZMA compression for artwork, timelines and manifests | 6,129,654 bytes |

Expanding R8 to libGDX saved 753,834 bytes (10.36%) in the universal APK.
The unsigned bundle went from 6,800,181 to 6,231,782 bytes. Bundletool 1.18.3
estimated a download of 5,496,704 bytes, down from 6,243,767 bytes, for an
ARM64 device running API 37 at 420 dpi with the en-US locale. Both builds
used the same game assets and native libraries. The number of classes across
all DEX files fell from 1,857 to 752. The optimized release passed the
eight-stage campaign and all 394 artwork comparisons on an API 37 emulator.

The next build compressed 44 game files independently. Their combined APK
size fell from 2,106,376 to 1,698,114 bytes. The three vector banks saved
310,052 bytes, the three timelines saved 66,913 bytes and the 38 JSON files
saved 31,297 bytes. With the decoder and packaging changes included, the
universal APK saved 392,996 bytes (6.03%). The unsigned bundle fell from
6,231,782 to 5,835,267 bytes. The same ARM64 profile gave an estimated
download of 5,188,243 bytes, down 308,461 bytes (5.61%). All 124 game asset
and native library entries matched the previous release after decompression.

In the final Pixel 8 API 37 emulator comparison, the median first game surface
frame went from 403 ms to 435 ms over five cold starts per build. The emulator
showed substantial run-to-run variation. Treat these as launch samples only.
The last post-launch PSS samples were 79,100 KiB and 82,937 KiB respectively.
They include temporary decoder allocations and do not measure steady gameplay.

* **P0** uses the SWF display lists for the animated menu (1188), Stage 5 takeoff (1674) and ending (1819). The startup, START and confirmation animations also reuse layers. The original portrait layout and audio timeline still drive the scenes. Backgrounds extend beyond the authored Flash area, so the extra scenery and filtered edges can differ from the previous frame sheets.
* **START** stays plain until you hold it on Android or hover over it on desktop. Each hold starts the purple sparks from frame one. Sliding off the button clears the sparks. Releasing on START launches the intro. JPEXS identifies sprite 1084 on the Over and Down states of button 1085. The [exporter](tools/prepare_lightweight_buttons.py) holds the parent at frame 110 and lets its eight copies of sprite 1083 continue their 75-frame loops.
* **Menu** and confirmation draw the original author credit at the bottom left, inside the Android gesture insets. The website button and its hit target have been removed from these screens.
* **P1** shares one page for explosions, shell parts and debris in Stages 2, 3, 4, 5 and 8. The Stage 2 and 3 bosses reuse smoke particles. The red bomb reuses four glow layers. Android omits 206 individual projectile images that are already in the projectile atlas. Nineteen textures use lossless WebP. The Pixel test compares their decoded RGBA bytes with hashes of the source images.
* **P2** replaces the packaged FLAC copies with original music plus sample timing data, and shares identical WAV files across effects. Music and effects now occupy 3,485,186 bytes in the APK. The four builds of the minimp3 decoder add 136,512 bytes. Android builds use NDK 28.2.13676358 and CMake 3.22.1.
* **P3** stores the original Flash paths, fills, masks and placements in one shared file. Android draws each requested texture at load time and libGDX reuses it for animation. The intro prepares the largest menu page on a background thread. The app can recreate the textures when the graphics context changes.
* **P4** uses those drawings for START, the intro, menu fly-by and controls, pause and save menus, Stage 5 takeoff, Game Over, retry and the ending. The original scene timing, layer positions and portrait framing still drive the animations. The Game Over background extends the aircraft artwork into both portrait margins.
* **P5** shares the combat drawings across all eight stages. The 233 textures use 554,254 packaged bytes. Android prepares the next blue and purple bomb pages in the background. Thin blue rays use the original coverage masks, and a handful of small sprites and exhaust effects retain their sampled pixels. The Pixel 8 debug run passed all 233 texture comparisons and loaded every page of both bombs.
* **P6** rebuilds all 50 scrolling strips from the original stage artwork and reuses the SWF fills. The bank also covers the forest launch extension, doors, two factory layers and four galaxy frames. It occupies 571,014 packaged bytes. The renderer applies the half-brightness tint after drawing each strip and preserves transparency during stage transitions. Tests check the first and last row separately to catch visible seams.

The 108 original portrait textures occupied 8,098,272 bytes in the P2 APK. Their first replacement occupied 658,049 bytes and combined 2,025 shared paths with solid colors, gradients, original bitmap fills and small images for device-font text that JPEXS omits from vector exports. The START jet now animates its engines and muzzle flashes separately, so the current bank omits five baked frames and holds 103 textures in 657,129 bytes. Original desktop textures remain available for comparison. The game does not load the SWF or parse SVG files on Android.

The new textures use the same dimensions as the originals. The download shrinks while GPU texture memory remains similar. The intro can temporarily hold one extra menu page in memory. Fine edges and gradient shading can differ slightly between JPEXS and Android. Loading time, memory pressure and visual fidelity still need a physical phone check.

On the Pixel 8 emulator (Android 17, 1080 × 2400), all 108 textures passed the release comparison against the desktop PNGs. The test measures differences in opacity and visible color relative to the area covered by the artwork. It measured under 3% error for 106 textures. The largest differences were on the small START homing effect (9.85%) and the second page of fading ending bonus outlines (7.03%). The prefetched menu page and a fresh rendering of that page matched exactly.

The P4 build passed 17 release artwork checks and 11 additional emulator checks. Fresh JPEXS exports of the P5 and P6 files reproduced the checked-in data byte for byte.

### P6 Android QA

Seven Luna agents checked the bundle-derived build, the portable simulation and the original SWF resources. **66 of 67 distinct Android tests passed** across the Pixel 8 and Pixel 10 emulators on Android 17. The live touch campaign is still open. The app APK was identical across the checks. Its SHA-256 is `a003ca53069adfc243c87ada0f827d11ade967eb3860b0e707ccde6fb46de0a1`.

* **Campaign** — On the Pixel 10 emulator the test pilot supplied input every simulation tick, with the renderer drawing samples every 240 ticks. It cleared eight stages on Easy, scored 1,233,920 and continued to Mission 2 with 2,233,920. The 201 portable tests passed, including Normal and Hard campaigns.
* **Live touch** — On the Pixel 8 emulator the pilot ran out of lives in Stage 3 at 274,830 points. At 540 × 1200 with the same aspect ratio and seed, it ran out of lives in Stage 4 at 370,330. The display returned to 1080 × 2400 after the test. Both runs ended at Game Over. A full real-time touch clear on this build remains unverified.
* **Artwork** — All 399 texture comparisons passed, including checks on the top and bottom rows of the scrolling strips. The largest scenery difference was 0.80% on the intro doors. Tiny shots and smoke rings have visible differences in edge smoothing at high zoom. All eight stages and boss fights were sampled.
* **Saves and controls** — The Android tests covered both edges of the screen, boss movement, pause, keyboard and touch input, scoring, and an in-place APK update. A checkpoint earned in Stage 1 reloaded in a new process. The initial artwork run passed its 20 tests but lost a temporary cache folder during cleanup. The verifier now keeps backups in private persistent storage. The subsequent mobile, audio, menu and extended suites completed their restores.
* **Audio and packaging** — All 16 music streams matched their reference lengths across 10,488,617 samples with a maximum difference of one 16-bit amplitude unit. Both release archives passed the package checks. The ten Python tests and SWF resource verification passed.

The Golden Desert profile sampled about 12 seconds per build at 1080 × 2400 on the Pixel 8 emulator. Both builds advanced at approximately 60 simulation ticks per second, leaving several game ticks between visual updates. The short paired runs showed similar presentation rates. A physical ARM phone is needed to assess input latency and frame pacing under load.

| Host load | P4 presented FPS | P6 presented FPS | P4 95th percentile interval | P6 95th percentile interval |
| --- | ---: | ---: | ---: | ---: |
| Both emulators running | 6.86 | 7.11 | 266.95 ms | 279.75 ms |
| Pixel 8 only, reversed test order | 10.49 | 10.44 | 181.31 ms | 193.32 ms |

See [Full Android QA](CONTRIBUTING.md#full-android-qa) for the replay commands.

### Original MP3 effects

The first MP3 effects build reused 21 original SWF MP3s for 33 sound cues. They replaced 22 packaged WAVs because two files with different headers contained the same samples. That bank occupied 80,417 bytes inside the APK. The preload worker decodes each unique sound into its original playback window before handing it to SoundPool. The desktop WAVs remain the comparison references.

The Pixel 10 emulator on Android 17 produced the same sample rates, durations and measured onsets as the P6 WAVs. Of 439,246 samples across the 21 unique clips, 437,903 matched exactly and 1,343 differed by one 16-bit unit. The maximum change in RMS level was below 0.00004 dB. This comparison covers the digital audio delivered to SoundPool. Speaker output and physical-device latency remain unmeasured.

All eight release audio checks passed, including delayed playback, interruption and loop boundaries. A cue requested during decoding gets a handle immediately so it can be paused or stopped. A one-shot effect still pending after 350 ms expires to prevent late playback. All 16 decoded music streams matched the previous release test build byte for byte and passed the full-length comparison against the original sample windows.

### Nellymoser and Flash ADPCM

The two decoders saved **711,090 bytes (8.61%)** in the universal test APK. Reusing the existing satellite MP3 for the shorter Stage 8 diamond defeat sound saved another **32,852 bytes**. The total reduction was **743,942 bytes (9.01%)**. The measurements include the new decoder code, metadata, archive alignment and the [Nellymoser attribution](app/src/main/assets/nellymoser-license.txt).

| Build | Universal test APK | Unsigned AAB | Debug APK | Packaged WAVs |
| --- | ---: | ---: | ---: | ---: |
| Sprite batching, `893c853` | 8,254,569 B | 7,743,821 B | 12,048,200 B | 34 |
| Both decoders, `b74f506` | 7,543,479 B | 7,154,642 B | 11,344,275 B | 1 |
| Stage 8 reuse, `0b2486e` | 7,510,627 B | 7,131,248 B | 11,319,676 B | 0 |

All three APKs used the same bundletool universal build and local debug key. The original WAVs occupied 844,116 bytes. The packed effects bank grew from 80,417 to 183,740 bytes inside the APK. It contains 30 Nellymoser clips, two Flash ADPCM clips and 21 MP3 clips. Flash sound 46 plays for 3,159 samples in gameplay and 3,161 on the title screen. Sound 1060 repeats 15 times during the score count. Sound 21 stops after 12,164 samples for the Stage 8 cue.

#### Audio comparison

The [per-clip measurements](docs/flash-audio-comparison.csv) cover the 55 distinct sounds behind all 69 cues. The 34 replaced WAVs came directly from the baseline APK. The other 21 effects and 16 music streams used saved Android decoder output from the performance build. Its audio assets and four native MP3 decoder binaries matched the baseline APK byte for byte.

| Source | Playback windows | Changed 16-bit values | Largest difference | Largest absolute RMS level change |
| --- | ---: | ---: | ---: | ---: |
| Nellymoser | 30 | 70 of 358,494 | 1 | 0.00000477 dB |
| Flash ADPCM, including stereo | 3 | 0 of 50,618 | 0 | 0 dB |
| Stage 8 MP3 cut | 1 | 38 of 12,164 | 1 | 0.00000507 dB |
| Previously decoded MP3 effects | 21 | 0 of 439,246 | 0 | 0 dB |

Sample rates, channel counts, durations and measured onsets were unchanged. Onset means the first frame with an absolute sample value above 500 on either channel. The CSV counts frames in `samples` and individual channel values in `changed`. All 10,488,617 music samples matched the previous Android output exactly. The independent FFmpeg comparison found a maximum difference of one unit across the music streams. These measurements describe the samples sent to Android. They do not measure speaker output or physical-device latency.

The Pixel 10 emulator on Android 17 passed all eight [release audio checks](CONTRIBUTING.md), including cold playback, loop and completion behavior, muting and audio focus. The automated pilot cleared all eight stages. The held stage-clear menu and Stage 8 boss tests also passed. The build passed 211 JVM tests, six Python audio tests, bundle validation and package checks on all three final artifacts.

### Gameplay performance

The simulation prepares the current and previous projectile bounds once per tick and checks nearby targets in the original Flash callback order. It reuses projectiles, collision data, impacts and explosions. Android starts preparing terrain pages and music during launch and stage results. Each worker holds at most two upcoming items. The graphics thread still uploads textures and may need to finish a page or track on an immediate checkpoint jump.

The [desktop benchmark](tools/ProfileCampaign.java) compared the baseline with profiling enabled (`bdc80d6`) and the optimized build (`532b7ea`) on JDK 21. Both completed the eight-stage Hard campaign in 87,213 gameplay ticks with 2,930,810 points. After four warmup runs, the median of five runs went from 5.229 to 3.782 microseconds per simulation tick. Allocation fell from 1,692 to 1,178 bytes per tick. The spatial grid reduced candidate pairs from 3,466,111 to 99,331. Both the Normal and Hard replay fingerprints matched the baseline.

The Golden Desert battle used a Pixel 10 emulator at 1080 × 2424 on x86_64, API 37. The table shows medians of three 12-second samples per build, alternating between the same two builds.

| Measurement | Baseline | Optimized |
| --- | ---: | ---: |
| Collision time per frame | 0.110 ms | 0.093 ms |
| Simulation including collision time per frame | 0.333 ms | 0.316 ms |
| Game render CPU time per frame | 1.42 ms | 1.54 ms |
| 95th percentile frame interval | 21.05 ms | 20.94 ms |
| Game frames per second | 59.75 | 59.26 |
| Frames presented per second | 55.41 | 56.17 |
| Simulation ticks per second | 60.01 | 59.98 |

The emulator showed lower collision time and mixed overall frame results. These runs do not establish a sustained frame rate improvement on physical Android phones. See the [benchmark instructions](CONTRIBUTING.md) for reproduction.

The release test APK passed ten gameplay checks covering the full campaign, weapon combinations, impact effects, boss animation, stage results and checkpoint recovery. All 205 core tests, three Android host tests and five Python audio tests passed.

### Android sprite batching

The Android gameplay renderer now groups up to eight textures in one draw. Sprites stay in Flash layer order, including transparent shots and effects. A full buffer, a ninth texture or a blend or transform change starts a new draw. The standard LibGDX renderer still handles scenery, menus and touch controls, and is the fallback if the device cannot use the new shader.

The Golden Desert benchmark alternated the previous build (`ec0482f`) and the batched renderer (`696f8f8`) three times on a Pixel 10 emulator at 1080 × 2424, x86_64, API 37, GLES 2. Each run warmed up for four seconds and measured the next twelve. These are the medians of the paired runs.

| Measurement | Previous | Batched |
| --- | ---: | ---: |
| SpriteBatch draws per frame | 11.24 | 3.00 |
| Game render CPU time per frame | 1.78 ms | 1.26 ms |
| Graphics thread CPU time per frame | 2.68 ms | 2.08 ms |
| 95th percentile game frame interval | 23.50 ms | 22.01 ms |
| Game frames per second | 59.18 | 59.67 |
| Frames presented per second | 53.83 | 54.92 |
| Simulation ticks per second | 60.00 | 60.00 |

The draw count and render CPU time fell in all three pairs. The change in presented FPS was small. SurfaceFlinger measured 51.52, 53.83 and 54.59 FPS before batching and 54.92, 54.92 and 55.24 after. A separate exploratory run measured 43.14 FPS with batching, illustrating the variability of emulator presentation. Physical ARM frame pacing remains unverified.

The [pixel comparison](app/src/androidTest/java/com/genius/raidenx/SpriteBatchComparison.java) checks the full RGBA output of the two renderers. Three Golden Desert frames and an overlap test with ten textures, blend changes and more than 1,000 sprites matched exactly.

After adding the sampler lookup safeguard, the final release test APK passed all eight targeted emulator checks. These covered the pixel comparison, all eight stages, the portrait runway, the Stage 1 walker, the Golden Desert boss, two weapon and bomb scenarios, and checkpoint recovery. All 208 host tests passed.

### Build outputs

| Deliverable | Location |
| --- | --- |
| Android debug APK | [app-debug.apk](app/build/outputs/apk/debug/app-debug.apk), 10,457,286 bytes |
| Android release bundle | [app-release.aab](app/build/outputs/bundle/release/app-release.aab), 5,835,267 bytes before signing |
| Installable release test APK | [raidenx-local-test.apk](app/build/outputs/bundle/release/raidenx-local-test.apk), 6,129,654 bytes (local Android debug key) |
| Reference and emulator evidence | [Fidelity ledger](reverse_engineering/FIDELITY.md) · [Fullscreen Stage 1](reverse_engineering/android/pixel8-release/stage-unlock.png) · [Basalt City checkpoint](reverse_engineering/android/pixel8-stage2/basalt-city.png) |

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:bundleRelease :core:test :desktop:classes
python tools/verify_android_package.py app/build/outputs/apk/debug/app-debug.apk app/build/outputs/bundle/release/app-release.aab
```

For the bundle-derived local APK, set `$bundletool` to the Bundletool JAR. Bundletool 1.18.3 used the standard Android debug key on this machine.

```powershell
$release = 'app/build/outputs/bundle/release'
$apkSet = Join-Path $env:TEMP 'raidenx-local-test.apks'
java -jar $bundletool validate "--bundle=$release/app-release.aab"
java -jar $bundletool build-apks "--bundle=$release/app-release.aab" "--output=$apkSet" --mode=universal --overwrite
python -c "from pathlib import Path; from sys import argv; from zipfile import ZipFile; Path(argv[2]).write_bytes(ZipFile(argv[1]).read('universal.apk'))" $apkSet "$release/raidenx-local-test.apk"
python tools/verify_android_package.py "$release/raidenx-local-test.apk" "$release/app-release.aab"
```

After installing the debug APK and its instrumentation APK, run the live Stage 1 save round trip with `python tools/verify_android_checkpoint_lifecycle.py --adb D:/AndroidSDK/platform-tools/adb.exe --serial emulator-5556 --natural --evidence reverse_engineering/android/checkpoint-lifecycle`. To play to mission 2 and capture each Results screen, use `--campaign` for Android keys or `--campaign-touch` for the on-screen controls, with a new evidence directory.

The bundle and both APKs contain LibGDX and minimp3 native libraries for `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`. The ELF and ZIP alignment checks pass at 16 KiB. Earlier LibGDX runtime checks covered 4 KiB and 16 KiB x86_64 emulator kernels. [16 KiB runtime record](reverse_engineering/android/16k-runtime/README.md)

The Pixel 8 emulator ran at 1080 × 2400. In a short menu sample the previous APK submitted 21 frames in 1.934 seconds and the P1 APK submitted 24 frames in 2.052 seconds. These are render submissions during an instrumented menu test. The measurements do not establish the frame rate on a physical phone.

The battle profiler measures the render loop and the frames presented during the same interval. In the latest [back-to-back test](reverse_engineering/android/audio-release-fix/README.md), the earlier build presented 22.32 FPS and the candidate presented 22.42 FPS on a busy host. Both maintained 60 simulation ticks per second. Physical-device frame rate is unverified.

## What the SWF contains

The export check matched all shape, morph, bitmap, text and sound IDs and all 5,966 ActionScript paths to P-code. Font 1574 declares zero glyphs. The other 12 fonts have TTF exports. [Vector artwork](reverse_engineering/vector) · [Export checks](reverse_engineering/export-coverage.txt)

| Item | Finding |
| --- | --- |
| Input | [`r.swf`](r.swf), 2,885,352 bytes, SHA-256 `333887ce6efd88aed74846120f3621c0f58a37cd91cdf448b8411fb7a9456efc` |
| Format | SWF 6, `CWS` (zlib), 4,408,214 bytes uncompressed, 300 × 350 px, 60 FPS, 398 root frames. The root timeline branches and stops on labels, so 398 frames does not describe the length of a run. [FFDec header](reverse_engineering/header.txt) |
| Code | AVM1 `DoAction` and clip/button events. FFDec 26.4.0 exported 5,966 ActionScript files and 5,966 corresponding P-code files. The tag inventory has no AVM2 `DoABC` tags. |
| Presentation | 700 sprite definitions, 464 static vector shapes, 23 morphs, 35 bitmaps, 13 font definitions, 523 text definitions, and 74 embedded sounds. Across all timelines there are 34,039 placement records, including 5,357 with color transforms and six with mask ranges. These totals cover the entire movie. [Tag dump](reverse_engineering/tags.txt) · [Structure XML](reverse_engineering/structure.xml) |
| External features | FFDec exports contain eight `GetURL` opcodes for portal and credits links. The tag and opcode scans found zero asset import tags and zero `GetURL2` opcodes. The game has five local save slots via `SharedObject`. [Save initialization](reverse_engineering/actionscript/scripts/DefineSprite_1289/frame_2/DoAction.as#L3) |

FFmpeg decoded all 74 audio payloads. FFDec exported 39 MP3 files and 35 FLV-wrapped audio files containing Nellymoser or ADPCM. Its extra `-1.wav` has no audio samples. The stage-one music uses embedded sound `lv1` (ID 1053) and loops on completion. [Music script](reverse_engineering/actionscript/scripts/DefineSprite_1539/frame_1/DoAction.as) · [Audio exports](reverse_engineering/resources/sounds)

## Gameplay recovered from AVM1

- New Game resets score, starts mission 1 with 3 bombs, 15 credits, and level-one Vulcan, and jumps to `loadframe`. The stage-one launcher enables steering, firing, and bombing together at its nested frame 219. [New Game](reverse_engineering/actionscript/scripts/DefineSprite_1613/frame_40/DoAction.as) · [Launcher](reverse_engineering/actionscript/scripts/DefineSprite_890_launcher/frame_219/DoAction.as)
- The default controls are arrows, Z to fire, and X to bomb. Directional input is evaluated independently on each axis every active tick. Ship movement is 5 px per axis on Easy and Normal and 4 on Hard. The ship center is clamped to `x = 15…285`, `y = 48…340`. The Stage 1 script requests `+5/6` px per active tick. Ruffle advances it by 0.85 px per tick after Flash display-coordinate rounding, which the port reproduces. [Controls](reverse_engineering/actionscript/scripts/frame_35/DoAction.as#L6) · [Movement](reverse_engineering/actionscript/scripts/frame_368/PlaceObject2_1519_247/CLIPACTIONRECORD%20onClipEvent%28enterFrame%29.as) · [Scroll](reverse_engineering/actionscript/scripts/DefineSprite_1343/frame_1/DoAction.as) · [Original playback evidence](reverse_engineering/FIDELITY.md)
- The eight embedded stages start at root frames 369, 372, 375, 378, 381, 384, 387, and 390. They are Mildew Forest, Basalt City, Rocky Harbour, Golden Desert, Nuclear Factory, Asteroid Belt, Dread Battleship, and Raiden HQ. Stage one uses nested timeline 1346 to spawn waves. The ending increments the mission counter and returns to `lev1`. [Stage 1 timeline scripts](reverse_engineering/actionscript/scripts/DefineSprite_1346) · [Mission loop](reverse_engineering/actionscript/scripts/DefineSprite_1816/frame_7/DoAction.as)
- The homing plasma effect builds curved, layered strokes at runtime using target positions and random offsets. Preserve the targeting and random update order and draw the strokes with a small reusable 2D mesh. The sprite export captures authored art but cannot capture all live plasma shapes. [Plasma script](reverse_engineering/actionscript/scripts/DefineSprite_1472/frame_4/DoAction.as#L87)

## Reference playback

Ruffle Web `@ruffle-rs/ruffle` 0.7.1 in Chromium loaded the local SWF with external requests blocked. Click **Start**, wait for the sponsor intro to finish, and press **Enter** on **New Game**. The repeatable runs captured the first wave, a bomb, death and respawn, and game over. A targeted Stage 1 results probe also entered Basalt City. The ledger records which references were captured with a seek and where the Java replay first diverges. [Reference traces and device evidence](reverse_engineering/FIDELITY.md)

[Title](reverse_engineering/reference/title.png) · [Main menu](reverse_engineering/reference/main-menu.png) · [Stage 1](reverse_engineering/reference/stage-start.png) · [Move and fire](reverse_engineering/reference/stage-fire.png) · [Bomb](reverse_engineering/reference/stage-bomb.png) · [First wave](reverse_engineering/reference/stage-wave.png)

## Remaining fidelity work

1. Extend combat comparison beyond the verified checkpoints. Current replays cover sampled detector registration ties, ship-explosion red-bomb overlap in all eight stages, and shared weapons on two satellites, including the full level-one Nuclear blast and sampled Laser/blue bomb and Plasma/purple bomb combinations. Stage 7 moving asteroids match the captured opening contact and the controlled red-bomb defeat sequence. Further enemy families, weapon combinations and collider edge cases still need source comparisons. [Shared weapon contacts](reverse_engineering/reference/stage1-mixed-contacts/README.md) · [Plasma contacts](reverse_engineering/reference/stage1-plasma-purple/README.md) · [Later-stage red-bomb replay](reverse_engineering/android/later-stage-red-bomb/README.md) · [Stage 7 asteroid replay](reverse_engineering/reference/stage7-red-asteroid/README.md)
2. Compare title outcomes under additional initial states and contact edge cases. The combined replays cover 16,980 sampled ticks, and controlled probes cover asteroid border and defeat cases. [Title source evidence](reverse_engineering/staging/startup_intro/README.md) · [Longer replays](reverse_engineering/reference/after-start-intro/title-shared-random.md#longer-title-and-impact-replays)
3. Verify dense battles on physical Android hardware. The only connected device is the Pixel 8 emulator. Production signing remains pending.

## Reproduce the extraction

Run these commands from the project root with a local [FFDec 26.4.0 JAR](https://github.com/jindrapetrik/jpexs-decompiler/wiki/Commandline-arguments) specified in `$ffdec`.

```powershell
.\tools\export-swf.ps1 -FfdecJar $ffdec
python tools/verify_swf_exports.py
python tools/prepare_assets.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_weapon_assets.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_projectile_atlas.py
python tools/prepare_stage1_tank.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_stage1_boss.py --ffdec $ffdec
python tools/prepare_fairy_assets.py --ffdec $ffdec
python tools/prepare_combat_hitboxes.py
python tools/prepare_stage2_boss.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_stage3_boss.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_stage4_effects.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_stage5_boss.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_stage6_boss.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_stage7_boss.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_stage8_boss.py --ffdec $ffdec --ffmpeg $ffmpeg
python tools/prepare_stage7_asteroid.py --ffdec $ffdec --bounds-java core/src/main/java/com/genius/raidenx/sim/BattleshipAsteroidBounds.java
# The export machine needs Arial Bold installed. The app only loads the glyph sheet.
python tools/prepare_hud_counter_font.py --ruffle-dir $ruffleDir --chrome $chrome
python tools/prepare_title_portrait.py
.\tools\prepare_android_icons.ps1 -Source reverse_engineering/staging/launcher/raidenx-cover.png -FFmpeg $ffmpeg
```

To refresh the lightweight artwork after changing the source exports, use the checked-in reference sheets and the supplied SWF. The generators were verified with JPEXS 26.6.0. The Android artwork tool compares lossless WebP and indexed PNG. The vector generator checks the cinematic page layout and builds the shared portrait file.

```powershell
python tools/prepare_cinematics.py --ffdec $ffdec
python tools/prepare_lightweight_intro.py
python tools/prepare_lightweight_buttons.py --ffdec-jar $ffdec
python tools/prepare_boss_layers.py --ffdec $ffdec
python tools/prepare_lightweight_smoke.py --ffdec $ffdec
python tools/prepare_lightweight_red_bomb.py --ffdec-jar $ffdec
python tools/prepare_android_art.py
python tools/prepare_vector_art.py --ffdec $ffdec
python tools/prepare_game_vectors.py --ffdec $ffdec
python tools/test_vector_art.py
python tools/prepare_android_music.py --ffmpeg $ffmpeg
python tools/test_boss_layers.py
```

For the release artwork checks, first build the bundle-derived local APK described above. Keep the local test APK and the debug build on the same local key. The verifier restores the device's saved progress, settings and scores.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest -PlocalReleaseTests
python tools/verify_local_release.py --adb $adb --serial emulator-5556 --artwork --evidence "$env:TEMP/raidenx-artwork"
python tools/verify_local_release.py --adb $adb --serial emulator-5556 --audio --evidence "$env:TEMP/raidenx-audio"
python tools/prepare_android_music.py --ffmpeg $ffmpeg --check --decoded-dir "$env:TEMP/raidenx-audio"
```

The extraction script invokes the following FFDec operations.

```powershell
New-Item -ItemType Directory -Force reverse_engineering | Out-Null
java -jar $ffdec -header r.swf
java -jar $ffdec -dumpSWF r.swf | Set-Content reverse_engineering/tags.txt
java -jar $ffdec -export script reverse_engineering/actionscript r.swf
java -jar $ffdec -format script:pcodehex -export script reverse_engineering/pcode r.swf
java -jar $ffdec -swf2xml r.swf reverse_engineering/structure.xml
java -jar $ffdec -format 'shape:svg,morphshape:svg' -export 'shape,morphshape' reverse_engineering/vector r.swf
java -jar $ffdec -export 'image,sound,font,text,binaryData' reverse_engineering/resources r.swf
java -jar $ffdec -selectid 1-5,1343,1346,1465,1472,1519 -format shape:svg,morphshape:svg,sprite:png -export shape,morphshape,sprite reverse_engineering/asset_samples r.swf
```

The sample exports include the [player ship frames](reverse_engineering/asset_samples/sprites/DefineSprite_1519) and [morph-shape artwork](reverse_engineering/asset_samples/morphshapes).
