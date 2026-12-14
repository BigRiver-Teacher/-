"""Window-progress tests for the HUD.

Skipped when numpy is not installed in the current interpreter; the service
environment installs it through algorithm/requirements.txt.
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))


class TrackManagerProgressTests(unittest.TestCase):
    def test_buffer_progress_is_read_only_and_actual(self):
        try:
            from src.feature_extraction import FeatureVector
            from src.track_manager import TrackManager
        except ImportError as exc:  # pragma: no cover - depends on local env
            self.skipTest(f"numpy/feature modules unavailable: {exc}")

        manager = TrackManager(window_size=30)
        features = FeatureVector(
            body_angle=0.0,
            cog_height=0.5,
            vertical_velocity=0.0,
            bbox_aspect_ratio=0.4,
            keypoint_confidence=0.8,
        )
        fill, capacity = manager.get_buffer_progress(1)
        self.assertEqual((fill, capacity), (0, 30))

        for frame in range(1, 19):
            manager.update(1, features, frame)
        fill, capacity = manager.get_buffer_progress(1)
        self.assertEqual((fill, capacity), (18, 30))

        for frame in range(19, 31):
            manager.update(1, features, frame)
        fill, capacity = manager.get_buffer_progress(1)
        self.assertEqual((fill, capacity), (30, 30))
        self.assertIsNotNone(manager.get_sequence(1))


if __name__ == "__main__":
    unittest.main()
