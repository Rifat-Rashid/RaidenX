"""Capture game-loop and SurfaceFlinger timing for the Golden Desert test battle."""

import argparse
from hashlib import sha256
from pathlib import Path
import re
import shlex
import statistics
import subprocess
from time import monotonic, sleep


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.genius.raidenx"
PROFILE = f"{PACKAGE}.AndroidBattleProfile"
RUNNER = f"{PACKAGE}.test/androidx.test.runner.AndroidJUnitRunner"
DEBUG_APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
TEST_APK = ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"


def command(adb, *args):
    return subprocess.check_output([*adb, *args], encoding="utf-8", errors="replace", timeout=30).strip()


def surface_layer(adb):
    layers = command(adb, "shell", "dumpsys", "SurfaceFlinger", "--list")
    pattern = rf"RequestedLayerState\{{([^\r\n]*?SurfaceView\[{re.escape(PACKAGE)}/.*?\]\(BLAST\)#\d+) "
    candidates = re.findall(pattern, layers)
    return candidates[-1] if candidates else None


def presentation_sample(adb, layer):
    response = command(adb, "shell", f"dumpsys SurfaceFlinger --latency {shlex.quote(layer)}")
    refresh, *rows = response.splitlines() if response else ["0"]
    timestamps = [int(row.split()[1]) for row in rows if len(row.split()) == 3]
    return int(refresh), {timestamp for timestamp in timestamps if 0 < timestamp < 2**63 - 1}


def profile(adb, output, tag):
    command(adb, "shell", "am", "force-stop", PACKAGE)
    previous_log = set(command(adb, "logcat", "-d", "-s", "RaidenXBattleProfile:I").splitlines())
    launch = [*adb, "shell", "am", "instrument", "-w", "-r", "-e", "class", PROFILE, RUNNER]
    report_path = output / f"{tag}-instrumentation.txt"
    start = monotonic()
    layer = None
    stamps = set()
    refresh = 0
    memory = ""

    with report_path.open("wb") as report:
        with subprocess.Popen(launch, stdout=report, stderr=subprocess.STDOUT) as process:
            try:
                while process.poll() is None and monotonic() - start < 65:
                    layer = layer or surface_layer(adb)
                    if layer:
                        period, recent = presentation_sample(adb, layer)
                        refresh = period or refresh
                        stamps.update(recent)
                    if not memory and monotonic() - start >= 9 and stamps:
                        picture = subprocess.check_output([*adb, "exec-out", "screencap", "-p"], timeout=30)
                        if not picture.startswith(b"\x89PNG\r\n\x1a\n"):
                            raise RuntimeError("Expected a PNG from the live battle")
                        (output / f"{tag}-boss.png").write_bytes(picture)
                        memory = command(adb, "shell", "dumpsys", "meminfo", PACKAGE)
                    sleep(.55)
                if process.poll() is None:
                    raise RuntimeError("Android battle profile timed out")
                if process.returncode != 0:
                    raise RuntimeError(f"Instrumentation exited with status {process.returncode}")
            finally:
                if process.poll() is None:
                    process.kill()

    if not re.search(r"^OK \(1 test\)", report_path.read_text(encoding="utf-8"), re.MULTILINE):
        raise RuntimeError(f"Battle instrumentation failed. See {report_path}")
    latest_log = command(adb, "logcat", "-d", "-s", "RaidenXBattleProfile:I").splitlines()
    battle = next((line for line in reversed(latest_log)
                   if "Golden Desert GLES" in line and line not in previous_log), None)
    if battle is None:
        raise RuntimeError("The battle profiler did not emit a new timing report")

    # Both System.nanoTime and SurfaceFlinger present fences use the device monotonic clock.
    window = re.search(r"sample_ns=(\d+)\.\.(\d+)", battle)
    if window is None:
        raise RuntimeError("Rebuild the instrumentation APK to include the measured battle window")
    begin, end = map(int, window.groups())
    presentation = sorted(timestamp for timestamp in stamps if begin <= timestamp <= end)
    intervals = [(right - left) / 1_000_000 for left, right in zip(presentation, presentation[1:])]
    if len(intervals) < 2:
        raise RuntimeError("Too few SurfaceFlinger presentation timestamps")
    span = (presentation[-1] - presentation[0]) / 1_000_000_000
    coverage = span * 1_000_000_000 / (end - begin)
    if coverage < 0.9:
        raise RuntimeError(f"Presentation sample covers only {coverage:.1%} of the battle window")
    p95 = statistics.quantiles(intervals, n=20, method="inclusive")[-1]
    summary = [
        command(adb, "shell", "wm", "size").replace("\n", "; "),
        battle,
        f"SurfaceFlinger refresh period {refresh / 1_000_000:.2f} ms",
        f"Presentation coverage {coverage:.2%} of the measured battle",
        f"{len(presentation)} presented frames in {span:.3f} s; {len(intervals) / span:.2f} FPS",
        f"Presented interval median {statistics.median(intervals):.2f} ms; p95 {p95:.2f} ms",
    ]
    (output / f"{tag}-presentation.txt").write_text("\n".join(map(str, presentation)) + "\n", encoding="utf-8")
    (output / f"{tag}-meminfo.txt").write_text(memory + "\n", encoding="utf-8")
    (output / f"{tag}-summary.txt").write_text("\n".join(summary) + "\n", encoding="utf-8")
    print("\n".join(summary), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--local-release", action="store_true",
                        help="Profile the locally signed bundle-derived APK with its separate test runner")
    parser.add_argument("--size", action="append", default=[],
                        help="Add a temporary display size after the native-size run, in WxH form")
    args = parser.parse_args()
    if any(not re.fullmatch(r"[1-9]\d*x[1-9]\d*", size) for size in args.size):
        parser.error("--size expects WxH with positive dimensions")

    adb = [args.adb, "-s", args.serial]
    args.output.mkdir(parents=True, exist_ok=True)
    if args.local_release:
        from verify_local_release import RELEASE, build_local_runner, install
        packages = RELEASE, build_local_runner(adb)
        install(adb, packages[0])
        install(adb, packages[1], test=True)
    else:
        packages = DEBUG_APK, TEST_APK
        for apk in packages:
            print(command(adb, "install", "-r", str(apk)), flush=True)
    digests = [f"{apk.relative_to(ROOT)} SHA-256 {sha256(apk.read_bytes()).hexdigest()}"
               for apk in packages]
    for prop in ("ro.product.model", "ro.product.cpu.abi", "ro.build.version.sdk", "ro.kernel.qemu"):
        digests.append(f"{prop}={command(adb, 'shell', 'getprop', prop)}")
    (args.output / "build.txt").write_text("\n".join(digests) + "\n", encoding="utf-8")
    previous = re.search(r"Override size: (\d+x\d+)", command(adb, "shell", "wm", "size"))
    try:
        profile(adb, args.output, "native")
        for size in args.size:
            command(adb, "shell", "wm", "size", size)
            profile(adb, args.output, size)
    finally:
        if args.size:
            command(adb, "shell", "wm", "size", previous.group(1) if previous else "reset")


if __name__ == "__main__":
    main()
