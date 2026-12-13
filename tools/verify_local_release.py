"""Verify a bundle-derived APK signed with the same local key as the instrumented build.

Install over the local debug build to retain app data. The test package is separate
from the shipped APK. Restore settings and checkpoints through the debug package
afterwards, then leave the local release APK installed.
"""

import argparse
from io import BytesIO
import json
import math
from hashlib import sha256
import os
from pathlib import Path
from shutil import which
import subprocess
import struct
import wave
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from verify_android_checkpoint_lifecycle import (
    CAMPAIGN_END_SCREENSHOTS, CAMPAIGN_STAGES, NATURAL_SCREENSHOTS, check_restart,
    PACKAGE, PID, PREFS, SCORES, SETTINGS, TEST as CHECKPOINT_TEST,
    force_stop, preserve_preferences, run, run_campaign, run_case, save_evidence,
)


OUTPUTS = Path(__file__).resolve().parents[1] / "app/build/outputs"
DEBUG = OUTPUTS / "apk/debug/app-debug.apk"
TEST = OUTPUTS / "apk/androidTest/debug/app-debug-androidTest.apk"
RELEASE = OUTPUTS / "bundle/release/raidenx-local-test.apk"
CASES = (
    "bootsInPortraitAndAcceptsMovementFireBombAndCancellationTogether",
    "mutedStageMusicAdvancesAndOnlyPausesWithTheGame",
    "savesAndRestoresCheckpointAcrossLifecycle",
    "rendersRaidenHqOnTheHiddenNuclearLaunchTick",
    "navigatesAuthoredMenuSelectionsByKeyboardAndTouch",
    "loadsRockyHarbourThroughTheCheckpointMenu",
    "showsTheOriginalGameOverRankingAndRestartsTheIntro",
    "scoreMatchesTheSwfTextFieldsAtFourTimesScale",
    "highScoresPersistFromGameOverAndBrowseWithoutChangingDifficulty",
)
ARTWORK_CASES = (
    "spriteBatchKeepsEveryBattlePixelAndReducesDraws",
    "loadsEveryBlueAndPurpleBombPageDuringPlayback",
    "drawsTheEndingAndContinuesIntoTheNextMission",
    "bootsInPortraitAndAcceptsMovementFireBombAndCancellationTogether",
    "stageOneDoorsAndRunwayReachThePortraitEdges",
    "stageOneWalkersRenderFourRegisteredFeetAndIndependentTurrets",
    "drawsBasaltCityCarrierSwarmDamageAndDefeat",
    "drawsRockyHarbourBossTurretDamageAndWreck",
    "drawsGoldenDesertDamageAndDefeatEffects",
    "drawsNuclearFactoryBossPhasesAndHandoffs",
    "drawsAsteroidBeltTurretsDamageAndWreck",
    "drawsDreadBattleshipExhaustDamageAndDefeat",
    "drawsRaidenHqShellsAndTheRotatingCore",
    "pausesAndCentersTheRedBombBeforeResumingItsShake",
    "firesCheckpointLaserAndNuclearMissilesAndUsesTheBlueBomb",
    "firesCheckpointPlasmaAndHomingMissilesAndUsesThePurpleBomb",
    "navigatesAuthoredMenuSelectionsByKeyboardAndTouch",
)
AUDIO_CASES = (
    "coldEffectsCanBeControlledBeforeSoundPoolFinishesLoading",
    "preloadsEffectsAndLoopsAtOriginalMusicBoundaries",
    "everyAndroidStreamCanReachItsLoopOrCompletion",
    "mutedStageMusicAdvancesAndOnlyPausesWithTheGame",
    "audioInterruptionPausesRunAndDoesNotAutoResumeOnGain",
    "bootsInPortraitAndAcceptsMovementFireBombAndCancellationTogether",
)
EXTENDED_CASES = (
    "drawsBothTitleMuzzleGlowsAtTheAircraft",
    "titleJetOnlyFlashesDuringTheLaserBurst",
    "startSparksOnlyMoveWhileHeldAndReleaseStartsIntro",
    "movesSponsorStarsWhileTheArtworkFrameIsHeld",
    "rendersTheTitleAsteroidAtItsLiveAnchor",
    "drawsTheAuthoredMildewForestFlyerDefeat",
    "drawsVulcanSpreadAndTwinSparksAtTheirSourceTransforms",
    "drawsTheRegisteredMildewForestTankHullAndMuzzleFlash",
    "drawsTheMildewForestTankDefeatAndScrollsItsWreckAfterPause",
    "drawsTheAuthoredSatelliteSmokeAndDestruction",
    "drawsTheRedBombShakeAtTheSourceScale",
    "drawsTheAuthoredShipBurstBeforeDebitingTheCredit",
    "holdsVolumeArrowAndCancelsPauseVolumePreview",
    "restartsThePauseGlintWhenTheOpeningKeyIsReleased",
    "discardsPauseTouchesWhenTheKeyboardChangesPanels",
    "mainMenuWaitsForBothOverlappingHardwareKeysToRelease",
    "loadsBasaltCityThroughTheCheckpointMenu",
    "drawsTheRockyHarbourFlyerDiveAndDefeat",
    "loadsGoldenDesertThroughTheCheckpointMenu",
    "loadsNuclearFactoryThroughTheCheckpointMenu",
    "loadsAsteroidBeltThroughTheCheckpointMenu",
    "loadsDreadBattleshipThroughTheCheckpointMenu",
    "loadsRaidenHqAndRestoresTheMissionNumber",
    "drawsTheAuthoredStageSevenAsteroidDefeat",
    "showsBothFairyRescueClipsAndPausesTheirTimeline",
    "showsResidualCombatOnTheHeldStageClearMenu",
    "confirmsEndingOnKeyDownAndContinuesAfterBothKeysRelease",
)
MOBILE_CASES = (
    "transparentControlsFadeOnlyNearTheJet",
    "preloadsEffectsAndLoopsAtOriginalMusicBoundaries",
    "everyAndroidStreamCanReachItsLoopOrCompletion",
    "portraitSteeringReachesBothEdgesAndRendersTheJet",
    "stageOneBossAllowsDownwardReversalsByKeyboardAndPad",
    "stageOneWalkersRenderFourRegisteredFeetAndIndependentTurrets",
    "audioInterruptionPausesRunAndDoesNotAutoResumeOnGain",
    "restoredRunWaitsForPlayerAndLeavesManualSavesAlone",
    "backgroundingClearsHeldFireAndKeepsTheClockPaused",
    "fireTapBetweenSimulationTicksFiresOnceAndCancellationClearsIt",
    "bootsInPortraitAndAcceptsMovementFireBombAndCancellationTogether",
    "mutedStageMusicAdvancesAndOnlyPausesWithTheGame",
)


def build_local_runner(adb):
    """The release app shrinks j$.util. JUnit also needs methods only in the debug runtime."""
    executable = Path(which(adb[0]) or adb[0]).resolve()
    sdk = Path(os.getenv("ANDROID_HOME") or executable.parents[1])
    build_tools = max((p for p in (sdk / "build-tools").iterdir() if p.name.replace(".", "").isdigit()),
                      key=lambda p: tuple(map(int, p.name.split("."))))
    align = build_tools / ("zipalign.exe" if os.name == "nt" else "zipalign")
    signer = build_tools / ("apksigner.bat" if os.name == "nt" else "apksigner")
    keystore = Path(os.getenv("ANDROID_USER_HOME") or Path.home() / ".android") / "debug.keystore"
    dex, = (OUTPUTS.parent / "intermediates/desugar_lib_dex/debug").rglob("classes*.dex")
    runner = TEST.with_name("raidenx-local-runner.apk")
    # Never re-sign the app. Only this local instrumentation APK gets the extra DEX.
    with TemporaryDirectory() as temp:
        unsigned = Path(temp) / "runner.apk"
        aligned = Path(temp) / "aligned.apk"
        with ZipFile(TEST) as original, ZipFile(unsigned, "w") as package:
            for name in original.namelist():
                if name.startswith("META-INF/") and name.endswith((".RSA", ".SF", ".MF", ".DSA", ".EC")):
                    continue
                package.writestr(name, original.read(name))
            count = sum(name.endswith(".dex") for name in original.namelist())
            package.write(dex, f"classes{count + 1}.dex")
        subprocess.run([align, "-f", "-P", "16", "4", unsigned, aligned], check=True)
        subprocess.run([signer, "sign", "--ks", keystore, "--ks-pass", "pass:android",
                        "--key-pass", "pass:android", "--out", runner, aligned], check=True)
    return runner


def install(adb, apk, *, test=False):
    package = PACKAGE + ".test" if test or apk == TEST else PACKAGE
    result = run(adb, "install", "-r", str(apk), timeout=120)
    if b"Success" not in result.stdout:
        raise RuntimeError(result.stdout.decode(errors="replace"))
    path = run(adb, "shell", "pm", "path", package).stdout.decode().strip()
    if not path.startswith("package:") or "\n" in path:
        raise RuntimeError(f"Expected one installed APK for {package}")
    if run(adb, "shell", "which", "sha256sum", expected=(0, 1)).stdout.strip():
        digest = run(adb, "shell", "sha256sum", path[8:]).stdout.decode().split()[0]
    else:
        # Android 6 doesn't include sha256sum.
        digest = sha256(run(adb, "exec-out", "cat", path[8:], timeout=120).stdout).hexdigest()
    if digest != sha256(apk.read_bytes()).hexdigest():
        raise RuntimeError(f"Installed APK differs from {apk}")
    print(f"Installed {apk.name} SHA-256 {digest}", flush=True)


def compare_effect(reference, rendered):
    """Compare all interleaved PCM values passed to SoundPool with the reference WAV."""
    def samples(data):
        with wave.open(BytesIO(data)) as wav:
            if wav.getnchannels() not in (1, 2) or wav.getsampwidth() != 2:
                raise ValueError("Expected a mono or stereo 16-bit effect")
            count = wav.getnframes()
            channels = wav.getnchannels()
            return wav.getframerate(), channels, struct.unpack(f"<{count*channels}h", wav.readframes(count))

    rate, channels, original = samples(reference)
    actual_rate, actual_channels, actual = samples(rendered)
    if rate != actual_rate or channels != actual_channels or len(original) != len(actual):
        raise ValueError("Changed effect sample rate, channel count or duration")
    errors = [abs(a - b) for a, b in zip(original, actual)]
    peak = max(errors)
    if peak > 1:
        raise ValueError(f"Effect differs by {peak} PCM units, expected at most one rounding step")
    def onset(values):
        return next((i // channels for i, v in enumerate(values) if abs(v) > 500), len(values) // channels)

    power = sum(v*v for v in original)
    actual_power = sum(v*v for v in actual)
    return dict(rate=rate, channels=channels, samples=len(actual)//channels,
                onset_change=onset(actual)-onset(original),
                level_change_db=10*math.log10(actual_power/power) if power and actual_power else None,
                peak_error=peak, changed=sum(d != 0 for d in errors),
                rms_error=math.sqrt(sum(d * d for d in errors) / len(errors)))


def verify_effects(adb, evidence):
    root = OUTPUTS.parents[2]
    bank = json.loads((root / "app/src/main/assets/audio-bank.json").read_bytes())
    results = {}
    decoded = {}
    for name in bank["effects"]:
        path = f"no_backup/effect-{name}"
        decoded[name] = run(adb, "exec-out", "run-as", PACKAGE, "cat", path).stdout
        if not decoded[name].startswith(b"RIFF"):
            raise ValueError(f"Missing decoded effect {name}")
        run(adb, "shell", "run-as", PACKAGE, "rm", path)
        if evidence:
            (evidence / ("effect-" + name)).write_bytes(decoded[name])
    for path in sorted((root / "core/assets/audio").glob("*.wav")):
        name = bank["aliases"].get(path.name, path.name)
        if name not in decoded:
            raise ValueError(f"Missing audio bank entry for {path.name}")
        try:
            results[path.name] = compare_effect(path.read_bytes(), decoded[name])
            results[path.name].update(source=name, codec=bank["effects"][name]["codec"])
        except ValueError as error:
            raise ValueError(f"{path.name}: {error}") from error
    if evidence:
        (evidence / "effect-comparison.json").write_text(json.dumps(results, indent=2), encoding="utf-8")
    print(f"Compared {len(decoded)} decoded effects across {len(results)} cues, "
          f"peak 16-bit difference {max(r['peak_error'] for r in results.values())}")


def verify(adb, evidence, campaign, seed, mobile=False, artwork=False, audio=False, extended=False):
    for apk in (DEBUG, TEST, RELEASE):
        if not apk.is_file():
            raise FileNotFoundError(apk)
    runner = build_local_runner(adb)
    install(adb, DEBUG)
    install(adb, runner, test=True)
    if extended:
        captures = [*NATURAL_SCREENSHOTS, "basalt-city.png", "golden-desert.png", "nuclear-factory.png",
                    "asteroid-belt.png", "dread-battleship.png", "raiden-hq.png",
                    "fairy-departure-paused-portrait.png", "fairy-return-paused-portrait.png",
                    "stage-clear-live-shot-portrait.png"]
        captures.extend(f"rendered-stage-{n}.png" for n in CAMPAIGN_STAGES)
    elif audio:
        captures = ["main-menu-portrait.png", "controls-idle.png"]
    elif artwork:
        captures = [
            "title-animation-portrait.png", "startup-portrait.png", "startup-credits-portrait.png",
            "main-menu-portrait.png", "main-menu-portrait-later.png", "settings-menu-portrait.png",
            "new-game-confirmation-portrait.png", "controls-idle.png", "ending-opening.png",
            "walker-1-285.png", "walker-2-112.png", "basalt-city-carrier-defeat-portrait.png",
            "rocky-harbour-boss-damage-portrait.png", "rocky-harbour-boss-wreck-portrait.png", "golden-desert-boss-portrait.png",
            "nuclear-factory-boss-final-damage.png", "asteroid-belt-boss-defeat.png", "dread-battleship-boss-defeat.png",
            "raiden-hq-core-defeat.png",
        ]
    elif mobile:
        captures = ["checkpoint-results-before-save.png", "checkpoint-after-activity-recreation.png",
                    "checkpoint-after-process-restart.png", "pause-menu-portrait.png",
                    "flight-top.png", "flight-bottom.png", "controls-idle.png", "controls-firing.png",
                    "boss-keyboard-bottom.png", "boss-pad-bottom.png",
                    "walker-1-161.png", "walker-1-285.png", "walker-2-82.png", "walker-2-112.png"]
    elif campaign:
        captures = [f"natural-campaign-stage-{n}.png" for n in CAMPAIGN_STAGES]
        captures.extend(CAMPAIGN_END_SCREENSHOTS)
    else:
        captures = ["main-menu-portrait.png", "checkpoint-results-before-save.png",
                    "checkpoint-after-activity-recreation.png", "main-menu-settings-selected-portrait.png",
                    "settings-controls-portrait.png", "settings-graphics-portrait.png",
                    "settings-difficulty-portrait.png", "load-menu-empty-slot-portrait.png",
                    "load-menu-slot-selected-portrait.png", "load-launch-portrait.png",
                    "rocky-harbour.png", "game-over-announcement-portrait.png", "game-over-ranking-portrait.png",
                    "score-geometry.png", "score-result.png", "score-name.png", "score-highlight.png",
                    "score-restored.png", "score-menu.png"]
    directory = "no_backup" if audio else "cache"
    images = [f"{directory}/{name}" for name in captures]
    with preserve_preferences(adb, (PREFS, SETTINGS, SCORES)):
        if evidence:
            run(adb, "shell", "run-as", PACKAGE, "rm", "-f", *images)
        try:
            if mobile:
                # Exercise an in-place package replacement without changing the project's version code.
                writer = run_case(adb, CHECKPOINT_TEST, {"keepLifecycleSlot": "true"}, {"checkpointWriterPid": PID})
                force_stop(adb)
            install(adb, RELEASE)
            if audio or mobile:
                run_case(adb, f"{PACKAGE}.FlashMusicTest#decoderPreservesFlashSampleWindowsAndMenuJoin",
                         {"exportPcm": "true"} if audio and evidence else {}, {})
            if mobile:
                reader = run_case(adb, CHECKPOINT_TEST, writer, {"checkpointReaderPid": PID})
                print("Loaded the debug save after APK replacement.", writer, reader, flush=True)
                for case in MOBILE_CASES:
                    run_case(adb, f"{PACKAGE}.PortraitGameplayTest#{case}", {}, {})
            elif audio:
                run_case(adb, f"{PACKAGE}.FlashMusicTest#prepareOriginalEffectsForSoundPool",
                         {"exportPcm": "true"}, {})
                keep = {"keep-" + image: "true" for image in captures} if evidence else {}
                for case in AUDIO_CASES:
                    run_case(adb, f"{PACKAGE}.PortraitGameplayTest#{case}", keep, {})
            elif artwork:
                run_case(adb, f"{PACKAGE}.TextureEncodingTest#decodedPixelsMatchTheSourcePngs", {}, {})
                run_case(adb, f"{PACKAGE}.VectorArtworkTest#comparePortraitArtworkToOriginalPages", {}, {})
                run_case(adb, f"{PACKAGE}.VectorArtworkTest#compareCombatArtworkToOriginalPages", {}, {})
                run_case(adb, f"{PACKAGE}.VectorArtworkTest#compareTerrainArtworkToOriginalPages", {}, {})
                run_case(adb, f"{PACKAGE}.LauncherIconTest#launcherShowsTheRedXAndFighter", {}, {})
                for case in ARTWORK_CASES:
                    run_case(adb, f"{PACKAGE}.PortraitGameplayTest#{case}", {}, {})
            elif campaign:
                run_campaign(adb, [], touch=True, seed=seed)
            elif extended:
                run_case(adb, f"{PACKAGE}.LauncherIconTest#launcherShowsTheRedXAndFighter", {}, {})
                # Exercise the libGDX listener accessed by name after R8 runs.
                run_case(adb, f"{PACKAGE}.AndroidBattleProfile#measuresTheLiveGoldenDesertBossFight", {}, {})
                run_case(adb, f"{PACKAGE}.PortraitGameplayTest#rendersAllEightStagesWithTickByTickPilotInput",
                         {}, {}, timeout=420)
                for case in EXTENDED_CASES:
                    run_case(adb, f"{PACKAGE}.PortraitGameplayTest#{case}", {}, {})
                check_restart(adb, natural=True)
            else:
                for case in CASES:
                    run_case(adb, f"{PACKAGE}.PortraitGameplayTest#{case}", {}, {})
        finally:
            force_stop(adb)
            install(adb, DEBUG)
    print("Restored the original checkpoints, scores and settings.", flush=True)
    try:
        if audio:
            if evidence:
                evidence.mkdir(parents=True, exist_ok=True)
            verify_effects(adb, evidence)
        if evidence:
            save_evidence(adb, evidence, captures, directory)
            if audio:
                run(adb, "shell", "run-as", PACKAGE, "rm", "-f", *images)
                index = OUTPUTS.parents[1] / "src/androidTest/assets/audio-probes.json"
                for name, reference in json.loads(index.read_bytes()).items():
                    path = f"no_backup/{name}.pcm"
                    data = run(adb, "exec-out", "run-as", PACKAGE, "cat", path).stdout
                    if len(data) != 2 * reference["samples"]:
                        raise ValueError(f"Missing or truncated decoded audio for {name}")
                    (evidence / (name + ".pcm")).write_bytes(data)
                    run(adb, "shell", "run-as", PACKAGE, "rm", path)
    finally:
        install(adb, RELEASE)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--evidence", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--campaign-touch", action="store_true")
    mode.add_argument("--artwork", action="store_true", help="Test the lightweight package, menu, bosses and ending")
    mode.add_argument("--audio", action="store_true", help="Test playback and export decoded PCM with --evidence")
    mode.add_argument("--extended", action="store_true", help="Check remaining scene details and an earned save after restart")
    mode.add_argument("--mobile", action="store_true", help="Test interruptions, input and same-key APK replacement")
    parser.add_argument("--seed", type=int)
    args = parser.parse_args()
    if args.seed is not None and (not args.campaign_touch or not -(2**63) <= args.seed < 2**63):
        parser.error("--seed requires --campaign-touch and a signed 64-bit integer")
    verify([args.adb, "-s", args.serial], args.evidence, args.campaign_touch, args.seed, args.mobile,
           args.artwork, args.audio, args.extended)
