"""Drawing-path and bounds tests using a tiny OpenCV stub.

The real project uses OpenCV; this test only verifies that the HUD's calls and
card rectangles stay inside the frame at common resolutions. It is skipped when
numpy is unavailable in the active interpreter.
"""

from __future__ import annotations

import sys
import types
import unittest
from pathlib import Path

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))

try:
    import numpy as np
except ImportError:  # pragma: no cover - depends on local env
    np = None

from src.hud import HudFeatures, HudObservation, HudRenderer  # noqa: E402


def _features() -> HudFeatures:
    return HudFeatures(
        feature_version="v2",
        torso_angle_deg=12.0,
        torso_valid=True,
        leg_angle_deg=8.0,
        legs_valid=False,
        cog_height=0.42,
        cog_delta=0.03,
        bbox_aspect_ratio=1.82,
        keypoint_confidence=0.71,
    )


def _observation(person_id: int, bbox: tuple[int, int, int, int]) -> HudObservation:
    return HudObservation(
        person_id=person_id,
        bbox=bbox,
        raw_state="fallen",
        raw_score=0.87,
        window_fill=30,
        window_capacity=30,
        gate_count=2,
        gate_required=3,
        gate_confirmed=False,
        event_threshold=0.40,
        formal_event=False,
        event_id=None,
        features=_features(),
    )


class _FakeCv2:
    FONT_HERSHEY_SIMPLEX = 0
    LINE_AA = 0

    def __init__(self) -> None:
        self.rects: list[tuple[int, int, int, int]] = []

    def getTextSize(self, text, font, scale, thickness):
        return ((int(len(text) * 7 * scale), int(14 * scale)), int(4 * scale))

    def rectangle(self, frame, first, second, color, thickness=1):
        self.rects.append(
            (int(first[0]), int(first[1]), int(second[0]), int(second[1]))
        )

    def addWeighted(self, *args, **kwargs):
        return None

    def putText(self, *args, **kwargs):
        return None


@unittest.skipIf(np is None, "numpy unavailable")
class HudDrawPathTests(unittest.TestCase):
    def setUp(self):
        self.fake = _FakeCv2()
        self.previous_cv2 = sys.modules.get("cv2")
        sys.modules["cv2"] = self.fake

    def tearDown(self):
        if self.previous_cv2 is None:
            sys.modules.pop("cv2", None)
        else:
            sys.modules["cv2"] = self.previous_cv2

    def _assert_inside(self, width: int, height: int) -> None:
        for x1, y1, x2, y2 in self.fake.rects:
            self.assertGreaterEqual(x1, 0)
            self.assertGreaterEqual(y1, 0)
            self.assertLessEqual(x2, width)
            self.assertLessEqual(y2, height)

    def test_cards_stay_inside_720p_and_1080p(self):
        for width, height in ((1280, 720), (1920, 1080), (3840, 2160)):
            with self.subTest(size=(width, height)):
                self.fake.rects.clear()
                frame = np.zeros((height, width, 3), dtype=np.uint8)
                renderer = HudRenderer("detail")
                renderer.draw(
                    frame,
                    [_observation(1, (100, 100, 300, 400))],
                    [(100, 100, 300, 400)],
                    top_reserved=70,
                    bottom_reserved=44,
                )
                self._assert_inside(width, height)

    def test_small_preview_falls_back_to_compact_and_stays_inside(self):
        width, height = 320, 240
        frame = np.zeros((height, width, 3), dtype=np.uint8)
        renderer = HudRenderer("detail")
        renderer.draw(
            frame,
            [_observation(1, (100, 100, 300, 200))],
            [(100, 100, 300, 200)],
            top_reserved=40,
            bottom_reserved=44,
        )
        self._assert_inside(width, height)
        # In a crowded/small frame the renderer must still draw a card, not
        # silently drop the only person.
        self.assertGreater(len(self.fake.rects), 0)

    def test_multiple_people_are_bounded(self):
        width, height = 1280, 720
        frame = np.zeros((height, width, 3), dtype=np.uint8)
        observations = [
            _observation(1, (50, 100, 200, 500)),
            _observation(2, (400, 120, 560, 520)),
            _observation(3, (800, 80, 980, 480)),
            _observation(4, (1050, 140, 1200, 540)),
        ]
        renderer = HudRenderer("detail")
        renderer.draw(
            frame,
            observations,
            [item.bbox for item in observations],
            top_reserved=70,
            bottom_reserved=44,
        )
        self._assert_inside(width, height)


if __name__ == "__main__":
    unittest.main()
