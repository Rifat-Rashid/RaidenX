"""Check the locally signed APK on the 1080 x 2400 Pixel 8 emulator. Requires Pillow."""
import argparse
from hashlib import sha256
from io import BytesIO
from pathlib import Path
import subprocess
import time
from PIL import Image

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--adb", default="adb")
parser.add_argument("--serial", required=True)
parser.add_argument("--evidence", type=Path, required=True)
args = parser.parse_args()
adb = [args.adb, "-s", args.serial]
evidence = args.evidence
evidence.mkdir(parents=True, exist_ok=True)
apk = Path(__file__).resolve().parents[1] / "app/build/outputs/bundle/release/raidenx-local-test.apk"
package = "com.genius.raidenx"

def command(*args):
    return subprocess.check_output(adb + list(args)).decode().strip()

def screenshot():
    return subprocess.check_output(adb + ["exec-out", "screencap", "-p"], timeout=25)

def yellow(image, box):
    return sum(r > 200 and g > 165 and b < 75 for r, g, b in image.crop(box).get_flattened_data())

def capture_selection(name, box, count_matching=yellow):
    for _ in range(36):
        png = screenshot()
        image = Image.open(BytesIO(png)).convert("RGB")
        assert image.size == (1080, 2400), image.size
        if count_matching(image, box) > 1400:
            (evidence / name).write_bytes(png)
            return
        time.sleep(.35)
    raise RuntimeError(f"Highlight did not reach {name}")

print(command("install", "-r", str(apk)), flush=True)
remote = command("shell", "pm", "path", package).removeprefix("package:")
actual = command("shell", "sha256sum", remote).split()[0]
assert actual == sha256(apk.read_bytes()).hexdigest()
print(f"Installed APK SHA-256 {actual}", flush=True)
print(command("shell", "wm", "size"), flush=True)
command("shell", "am", "force-stop", package)
print(command("shell", "am", "start", "-W", "-n", package + "/.AndroidLauncher"), flush=True)
capture_selection("signed-title.png", (362, 1610, 720, 1773), lambda image, box: sum(
    min(rgb) > 150 and max(rgb) - min(rgb) < 15 for rgb in image.crop(box).get_flattened_data()))
command("shell", "input", "tap", "540", "1694")
main_highlight = (252, 1460, 770, 1590)
capture_selection("signed-main-menu.png", main_highlight)
print("Title Start entered fullscreen portrait main menu", flush=True)
command("shell", "input", "tap", "540", "1748")
capture_selection("signed-settings.png", (145, 1484, 250, 1565))
print("Settings opened by touch", flush=True)
command("shell", "input", "keyevent", "4")
capture_selection("signed-main-menu-restored.png", (252, 1685, 770, 1810))
print("Android Back returned to the main menu with Settings selected", flush=True)
