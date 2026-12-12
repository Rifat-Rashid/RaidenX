"""Check packaged effect timing without FFDec, a device or the source movie."""

from io import BytesIO
import json
from pathlib import Path
import struct
import unittest
import wave

from verify_local_release import compare_effect


ASSETS = Path(__file__).resolve().parents[1] / "core" / "assets"

# Native sample rate and audible samples from DefineSound and StartSound.
# Keep these independent of the generated manifests to catch a bad re-export.
WINDOWS = {
    "plasma-hit": (11025, 732),
    "plasma-discharge": (11025, 732),
    "bomb-blast": (11025, 22050),
    "explosion": (11025, 22050),
    "bomb-blue-blast": (11025, 20786),
    "tank-hit": (11025, 11715),
    "weapon-pickup-bomb": (22050, 17685),
    "startup-enemy-shot": (11025, 1569),
    "menu-load-error": (11025, 6656),
    "menu-launch": (22050, 40069),
    "laser-fire": (11025, 3765),
    "ending-bonus": (22050, 20223),
    "boss1-charge": (11025, 13523),
    "stage2-boss-swarm-transition": (11025, 12127),
    "stage3-boss-opening-volley": (11025, 11025),
    "stage5-boss-enemy-shot": (11025, 1569),
}


class AudioEffectsTest(unittest.TestCase):
    def test_android_mp3_windows_cover_original_cues(self):
        folder = ASSETS.parents[1] / "app/src/main/assets"
        bank = json.loads((folder / "audio-bank.json").read_bytes())
        aliases = bank["aliases"]
        effects = bank["effects"]
        self.assertEqual(21, len(effects))
        self.assertEqual(33, sum(aliases.get(p.name, p.name) in effects
                                 for p in (ASSETS / "audio").glob("*.wav")))
        self.assertEqual("satellite-destruction.wav", aliases["stage4-damage-flash.wav"])
        self.assertEqual("satellite-destruction.wav", aliases["stage5-boss-final-transition.wav"])
        self.assertNotIn("plasma-discharge.wav", effects)
        self.assertEqual(732, effects["plasma-hit.wav"]["samples"])
        self.assertEqual(1661, effects["stage-clear-reveal.wav"]["seek"])
        offset = 0
        for name, spec in sorted(effects.items(), key=lambda item: item[1]["offset"]):
            self.assertEqual(offset, spec["offset"])
            self.assertGreater(spec["length"], 0)
            offset += spec["length"]
            with wave.open(str(ASSETS / "audio" / name)) as clip:
                self.assertEqual((1, 2, spec["rate"], spec["samples"]), clip.getparams()[:4])
        self.assertEqual(offset, (folder / "effects.bin").stat().st_size)

    def test_waveform_check_rejects_delay_gain_and_rate_changes(self):
        def wave_bytes(samples, rate=11025):
            out = BytesIO()
            with wave.open(out, "wb") as clip:
                clip.setparams((1, 2, rate, 0, "NONE", "not compressed"))
                clip.writeframes(struct.pack(f"<{len(samples)}h", *samples))
            return out.getvalue()

        original = wave_bytes([0, 1200, -1500, 0])
        result = compare_effect(original, wave_bytes([0, 1199, -1501, 0]))
        self.assertEqual(1, result["peak_error"])
        self.assertEqual(2, result["changed"])
        for changed in (wave_bytes([0, 0, 1200, -1500]), wave_bytes([0, 600, -750, 0]),
                        wave_bytes([0, 1200, -1500, 0], 22050), wave_bytes([0, 1200, -1500])):
            with self.assertRaises(ValueError):
                compare_effect(original, changed)

    def test_authored_windows_and_onsets(self):
        for name, (rate, count) in WINDOWS.items():
            with self.subTest(name=name), wave.open(str(ASSETS / "audio" / f"{name}.wav")) as clip:
                self.assertEqual((1, 2), (clip.getnchannels(), clip.getsampwidth()))
                self.assertEqual((rate, count), (clip.getframerate(), clip.getnframes()))
                pcm = clip.readframes(count)
                self.assertEqual(count * 2, len(pcm))
                samples = struct.iter_unpack("<h", pcm)
                onset = next((i for i, (value,) in enumerate(samples) if abs(value) > 500), count)
                self.assertLess(1000 * onset / rate, 15, "late or silent effect")

    def test_manifest_windows(self):
        for manifest in ("asset-manifest.json", "weapon-manifest.json"):
            data = json.loads((ASSETS / manifest).read_bytes())
            for name, sound in data["audio"].items():
                if name.endswith(".wav"):
                    with self.subTest(name=name), wave.open(str(ASSETS / name)) as clip:
                        self.assertEqual(sound["sample_rate"], clip.getframerate())
                        self.assertEqual(sound["samples"], clip.getnframes())
            for name, seek in (("plasma-hit", 1633), ("bomb-blast", 1669), ("bomb-blue-blast", 1661)):
                self.assertEqual(seek, data["audio"][f"audio/{name}.wav"]["seek_samples"])
            self.assertEqual(1474, data["audio"]["audio/laser-fire.wav"]["swf_sound"])

    def test_shared_symbols_have_identical_pcm(self):
        def pcm(name):
            with wave.open(str(ASSETS / "audio" / f"{name}.wav")) as clip:
                return clip.readframes(clip.getnframes())

        for left, right in (("bomb-blast", "explosion"), ("startup-enemy-shot", "stage5-boss-enemy-shot"),
                            ("boss1-charge", "stage2-boss-swarm")):
            with self.subTest(name=left):
                self.assertTrue(pcm(left) == pcm(right), f"{left} differs from {right}")


if __name__ == "__main__":
    unittest.main()
