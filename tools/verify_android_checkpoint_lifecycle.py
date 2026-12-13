"""Verify Android checkpoint restoration or play through the full campaign.

Install app-debug.apk and app-debug-androidTest.apk on the specified device first.
By default the test seeds a Stage 1 boss-clear boundary and saves through the
regular UI. Use --natural to play through the first stage before saving,
--campaign to play all eight stages with keys, or --campaign-touch to play
with the on-screen controls. Both campaign modes continue into mission 2.
The verifier restores the original preferences after the selected route.
"""

import argparse
from contextlib import contextmanager
from pathlib import Path
from queue import Empty, Queue
import re
import subprocess
import sys
from threading import Thread
from time import monotonic


PACKAGE = "com.genius.raidenx"
PREFS = "shared_prefs/raidenx-checkpoints.xml"
SETTINGS = "shared_prefs/raidenx-settings-v1.xml"
SCORES = "shared_prefs/raidenx-high-scores-v1.xml"
TEST = f"{PACKAGE}.PortraitGameplayTest#savesAndRestoresCheckpointAcrossLifecycle"
NATURAL_TEST = f"{PACKAGE}.PortraitGameplayTest#savesNormallyClearStageAndRestoresAfterRestart"
CAMPAIGN_TEST = f"{PACKAGE}.PortraitGameplayTest#playsCampaignThroughNormalAndroidControls"
RUNNER = f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner"
PID = r"[1-9][0-9]*"
FINGERPRINT = r"[A-Za-z0-9_.,]+"
SCREENSHOTS = (
    "checkpoint-results-before-save.png",
    "checkpoint-after-activity-recreation.png",
    "checkpoint-after-process-restart.png",
)
NATURAL_SCREENSHOTS = (
    "natural-results-before-save.png",
    "natural-checkpoint-after-process-restart.png",
)
CAMPAIGN_STAGES = tuple(str(stage) for stage in range(1, 9))
CAMPAIGN_END_SCREENSHOTS = ("natural-campaign-ending.png", "natural-campaign-next-mission.png")


def run(adb, *args, expected=(0,), timeout=30):
    result = subprocess.run([*adb, *args], capture_output=True, timeout=timeout)
    if result.returncode not in expected:
        details = (result.stdout + result.stderr).decode(errors="replace").strip()
        raise RuntimeError(f"adb {' '.join(args)} failed ({result.returncode}): {details}")
    return result


def force_stop(adb):
    run(adb, "shell", "am", "force-stop", PACKAGE)
    alive = run(adb, "shell", "pidof", PACKAGE, expected=(0, 1)).stdout.strip()
    if alive:
        raise RuntimeError(f"RaidenX is still running after force-stop: {alive.decode()}")


def run_case(adb, test, extras, status_fields, timeout=180):
    arguments = [part for name, value in extras.items() for part in ("-e", name, value)]
    result = run(adb, "shell", "am", "instrument", "-w", "-r", "-e", "class", test,
                 *arguments, RUNNER, timeout=timeout)
    report = result.stdout.decode(errors="replace")
    print(report, flush=True)
    if not re.search(r"^OK \(1 test\)[ \t]*\r?$", report, re.MULTILINE):
        raise RuntimeError(f"Checkpoint lifecycle case failed: {test} {extras}")
    status = {}
    for key, pattern in status_fields.items():
        values = set(re.findall(rf"^INSTRUMENTATION_STATUS: {key}=({pattern})[ \t]*\r?$", report, re.MULTILINE))
        if len(values) != 1:
            raise RuntimeError(f"Expected one valid {key} from {test}")
        status[key] = values.pop()
    return status


def read_lines(stream, output):
    try:
        for line in stream:
            output.put(line)
    finally:
        output.put(None)


def run_campaign(adb, stages, timeout=1800, *, touch=False, seed=None):
    command = [*adb, "shell", "am", "instrument", "-w", "-r", "-e", "class", CAMPAIGN_TEST,
               "-e", "naturalCampaign", "true"]
    if touch:
        command.extend(("-e", "naturalCampaignControls", "touch"))
    if seed is not None:
        command.extend(("-e", "naturalCampaignSeed", str(seed)))
    command.append(RUNNER)
    deadline = monotonic() + timeout
    output = Queue()
    milestones = []
    controls = []
    touch_stages = []
    with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf-8",
                          errors="replace") as process:
        Thread(target=read_lines, args=(process.stdout, output), daemon=True).start()
        try:
            while True:
                remaining = deadline - monotonic()
                if remaining <= 0:
                    raise Empty
                line = output.get(timeout=remaining)
                if line is None:
                    break
                print(line, end="", flush=True)
                line = line.rstrip()
                if line.startswith("INSTRUMENTATION_STATUS: campaignControls="):
                    controls.append(line.partition("=")[2])
                elif touch and line.startswith("INSTRUMENTATION_STATUS: campaignInput="):
                    fields = dict(part.split("=", 1) for part in line.partition("=")[2].split(","))
                    if fields.get("edgesSent") == "0" and int(fields.get("touchEvents", 0)) > 0:
                        touch_stages.append(fields["stage"])
                elif line.startswith("INSTRUMENTATION_STATUS: campaignStage="):
                    stage = line.partition("=")[2]
                    stages.append(stage)
                    milestones.append(f"stage {stage}")
                elif line.startswith("INSTRUMENTATION_STATUS: campaignNextMission="):
                    milestones.append(f"mission {line.partition('=')[2]}")
                elif line == "OK (1 test)":
                    milestones.append(line)
            status = process.wait(timeout=max(0, deadline - monotonic()))
        except (Empty, subprocess.TimeoutExpired) as error:
            raise RuntimeError(f"Android campaign exceeded its {timeout}-second limit.") from error
        finally:
            if process.poll() is None:
                process.kill()
                process.wait()
    expected = [*(f"stage {stage}" for stage in CAMPAIGN_STAGES), "mission 2", "OK (1 test)"]
    if status != 0 or milestones != expected:
        raise RuntimeError(f"Android campaign verification failed (adb exit {status}, milestones {milestones}).")
    if touch and (controls != ["touch"] or tuple(touch_stages) != CAMPAIGN_STAGES):
        raise RuntimeError(f"Expected touch input on each stage, received controls {controls} on stages {touch_stages}.")


def save_evidence(adb, evidence, screenshots, directory="cache"):
    evidence.mkdir(parents=True, exist_ok=True)
    failures = []
    for screenshot in screenshots:
        try:
            content = run(adb, "exec-out", "run-as", PACKAGE, "cat", f"{directory}/{screenshot}").stdout
            if not content.startswith(b"\x89PNG\r\n\x1a\n"):
                raise RuntimeError("Expected a PNG capture")
            (evidence / screenshot).write_bytes(content)
        except (RuntimeError, OSError, subprocess.SubprocessError) as error:
            failures.append(f"{screenshot}: {error}")
    if failures:
        details = "\n".join(failures)
        raise RuntimeError(f"Could not save all campaign or checkpoint evidence.\n{details}")


@contextmanager
def preserve_preferences(adb, files):
    force_stop(adb)
    package_shell = [*adb, "shell", "run-as", PACKAGE]
    # Android may evict cache entries while installing the bundle-derived APK.
    # Use private persistent storage that is also excluded from Android backup.
    run(package_shell, "mkdir", "-p", "no_backup")
    backup_dir = run(package_shell, "mktemp", "-d", "no_backup/raidenx-checkpoint-XXXXXX").stdout.decode().strip()
    if not re.fullmatch(r"no_backup/raidenx-checkpoint-[A-Za-z0-9]+", backup_dir):
        raise RuntimeError(f"Unexpected checkpoint backup path: {backup_dir!r}")

    backups = {}
    for original in files:
        # Android may recover an interrupted SharedPreferences write from the .bak file.
        for path in (original, original + ".bak"):
            backup = None
            if run(package_shell, "test", "-f", path, expected=(0, 1)).returncode == 0:
                backup = f"{backup_dir}/{Path(path).name}"
                run(package_shell, "cp", path, backup)
            backups[path] = backup
    try:
        yield
    finally:
        try:
            force_stop(adb)
        except (RuntimeError, OSError, subprocess.SubprocessError) as error:
            raise RuntimeError(f"Could not stop RaidenX to restore preferences. Backups remain in {backup_dir}.") from error
        failures = []
        for path, backup in backups.items():
            try:
                if backup is None:
                    run(package_shell, "rm", "-f", path)
                else:
                    run(package_shell, "cp", backup, path)
            except (RuntimeError, OSError, subprocess.SubprocessError) as error:
                failures.append(f"{path}: {error}")
        if failures:
            details = "\n".join(failures)
            raise RuntimeError(f"Could not restore all preferences. Backups remain in {backup_dir}.\n{details}")
        for backup in backups.values():
            if backup is not None:
                run(package_shell, "rm", backup)
        run(package_shell, "rmdir", backup_dir)


def check_restart(adb, *, natural):
    """Exercise an installed debug or release APK inside the caller's preferences backup."""
    if natural:
        writer = run_case(adb, NATURAL_TEST, {"naturalCheckpointPhase": "write"},
                          {"checkpointWriterPid": PID, "naturalCheckpointExpected": FINGERPRINT}, timeout=420)
        reader_args = {**writer, "naturalCheckpointPhase": "read"}
        test = NATURAL_TEST
    else:
        writer = run_case(adb, TEST, {"keepLifecycleSlot": "true"}, {"checkpointWriterPid": PID})
        reader_args = writer
        test = TEST
    writer_pid = writer["checkpointWriterPid"]
    force_stop(adb)
    reader_pid = run_case(adb, test, reader_args, {"checkpointReaderPid": PID})["checkpointReaderPid"]
    if reader_pid == writer_pid:
        raise RuntimeError("Checkpoint loaded in the original Android process")
    print(f"Checkpoint saved in PID {writer_pid} and loaded in PID {reader_pid} after force-stop.")


def verify(adb, evidence=None, *, natural=False):
    files = (PREFS, SETTINGS) if natural else (PREFS,)
    with preserve_preferences(adb, files):
        check_restart(adb, natural=natural)
        if evidence is not None:
            save_evidence(adb, evidence, NATURAL_SCREENSHOTS if natural else SCREENSHOTS)


def verify_campaign(adb, evidence=None, *, touch=False, seed=None):
    stages = []
    with preserve_preferences(adb, (SETTINGS, SCORES)):
        try:
            run_campaign(adb, stages, touch=touch, seed=seed)
        except (RuntimeError, OSError, subprocess.SubprocessError, KeyboardInterrupt):
            completed = [f"natural-campaign-stage-{stage}.png" for stage in CAMPAIGN_STAGES if stage in stages]
            if evidence is not None and completed:
                try:
                    save_evidence(adb, evidence, completed)
                except (RuntimeError, OSError, subprocess.SubprocessError) as error:
                    print(error, file=sys.stderr, flush=True)
            raise
        print("Verified all eight stages and continued into mission 2.", flush=True)
        if evidence is not None:
            screenshots = tuple(f"natural-campaign-stage-{stage}.png" for stage in CAMPAIGN_STAGES)
            save_evidence(adb, evidence, screenshots + CAMPAIGN_END_SCREENSHOTS)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb", help="ADB executable")
    parser.add_argument("--serial", required=True, help="ADB device serial")
    parser.add_argument("--evidence", type=Path, help="Save the selected test's PNGs to this directory")
    parser.add_argument("--seed", type=int, help="Repeat gameplay random draws in a campaign test")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--natural", action="store_true", help="Play Stage 1 and save normally before restarting")
    mode.add_argument("--campaign", action="store_true", help="Play through mission 1 with Android keys")
    mode.add_argument("--campaign-touch", action="store_true", help="Play through mission 1 with the on-screen controls")
    options = parser.parse_args()
    if options.seed is not None and not (options.campaign or options.campaign_touch):
        parser.error("--seed requires --campaign or --campaign-touch")
    if options.seed is not None and not -(2**63) <= options.seed < 2**63:
        parser.error("--seed must fit a signed 64-bit integer")
    adb = [options.adb, "-s", options.serial]
    if options.campaign or options.campaign_touch:
        verify_campaign(adb, options.evidence, touch=options.campaign_touch, seed=options.seed)
    else:
        verify(adb, options.evidence, natural=options.natural)
