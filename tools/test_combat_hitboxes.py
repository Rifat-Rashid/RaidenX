"""Check boss hitbox generation without the local SWF export."""

import unittest

from prepare_combat_hitboxes import java_source


class CombatHitboxesTest(unittest.TestCase):
    def test_boss_parts_share_placement_scale_but_keep_separate_bounds(self):
        def part(name, symbol, frame, width):
            return {
                "name": name, "symbol": symbol, "body_contact": True,
                "bounds_by_frame": [(0, 0, width, 10)],
                "stage_layer": {"frame": frame, "depth": 39, "symbol": 100, "scale_y": 0.99},
            }

        source = java_source([part("BASE", 1, 381, 20), part("ARM", 2, 381, 8),
                              part("NEXT", 3, 384, 24)])
        self.assertIn("BASE_STAGE_Y_SCALE", source)
        self.assertNotIn("ARM_STAGE_Y_SCALE", source)
        self.assertIn("NEXT_STAGE_Y_SCALE", source)
        self.assertIn("return BASE;", source)
        self.assertIn("return ARM;", source)


if __name__ == "__main__":
    unittest.main()
