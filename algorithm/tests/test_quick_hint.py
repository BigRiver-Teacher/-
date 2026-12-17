"""Fast motion-hint state machine tests.

The hint is presentation-only: it may be active before the LSTM window is
full, but these tests never assert event creation or alert writing.
"""

from __future__ import annotations

import os
import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))

from src.quick_hint import (  # noqa: E402
    INACTIVE,
    QuickHintConfig,
    QuickHintProcessor,
)


def _features(
    cog: float, torso_deg: float, visible: bool = True, cog_valid: bool = True
):
    return SimpleNamespace(
        cog_height=cog,
        cog_valid=cog_valid,
        torso_angle=torso_deg / 180.0,
        torso_visible=1.0 if visible else 0.0,
        vertical_velocity=0.0,
        bbox_aspect_ratio=0.5,
        keypoint_confidence=0.9,
    )


def _config(**overrides) -> QuickHintConfig:
    values = {
        "enabled": True,
        "lookback_seconds": 0.40,
        "min_history_seconds": 0.10,
        "descent_threshold": 0.20,
        "descent_support_threshold": 0.10,
        "torso_change_threshold_deg": 35.0,
        "torso_support_threshold_deg": 20.0,
        "display_seconds": 0.60,
        "release_seconds": 0.20,
        "cooldown_seconds": 0.50,
        "max_history_seconds": 2.0,
    }
    values.update(overrides)
    return QuickHintConfig(**values)


def _feed(processor, fps, samples, person_id=1, feature_version="v2"):
    status = INACTIVE
    for frame_num, cog, torso, visible in samples:
        status = processor.update(
            person_id,
            _features(cog, torso, visible),
            frame_num,
            fps,
            feature_version,
        )
    return status


def _trigger_samples():
    # At t=0.4 the reference is t=0: drop 0.22, torso change 36 degrees.
    return [
        (0, 0.50, 0.0, True),
        (1, 0.52, 2.0, True),
        (2, 0.55, 5.0, True),
        (3, 0.60, 10.0, True),
        (4, 0.72, 36.0, True),
    ]


class QuickHintTriggerTests(unittest.TestCase):
    def test_fast_drop_with_torso_change_triggers(self):
        processor = QuickHintProcessor(_config())
        status = _feed(processor, 10.0, _trigger_samples())
        self.assertTrue(status.active)
        self.assertEqual(status.reason, "FAST DROP + TORSO CHANGE")
        self.assertEqual(status.start_frame, 4)

    def test_torso_change_path_with_supporting_drop_triggers(self):
        processor = QuickHintProcessor(_config())
        status = _feed(
            processor,
            10.0,
            [
                (0, 0.50, 0.0, True),
                (1, 0.52, 2.0, True),
                (2, 0.55, 5.0, True),
                (3, 0.58, 10.0, True),
                (4, 0.62, 40.0, True),
            ],
        )
        self.assertTrue(status.active)

    def test_both_signals_trigger(self):
        processor = QuickHintProcessor(_config())
        status = _feed(
            processor,
            10.0,
            [
                (0, 0.50, 0.0, True),
                (1, 0.54, 5.0, True),
                (2, 0.60, 12.0, True),
                (3, 0.68, 28.0, True),
                (4, 0.76, 45.0, True),
            ],
        )
        self.assertTrue(status.active)

    def test_invalid_torso_never_triggers(self):
        processor = QuickHintProcessor(_config())
        status = _feed(
            processor,
            10.0,
            [
                (0, 0.50, 0.0, False),
                (1, 0.54, 10.0, False),
                (2, 0.60, 30.0, False),
                (3, 0.70, 60.0, False),
                (4, 0.80, 80.0, False),
            ],
        )
        self.assertFalse(status.active)

    def test_invalid_cog_never_triggers_from_fallback_value(self):
        processor = QuickHintProcessor(_config())
        status = INACTIVE
        samples = [
            (0, 0.50, 0.0, True),
            (1, 0.54, 10.0, True),
            (2, 0.60, 30.0, True),
            (3, 0.70, 60.0, True),
            (4, 0.80, 80.0, True),
        ]
        for frame_num, cog, torso, visible in samples:
            status = processor.update(
                1, _features(cog, torso, visible, cog_valid=False),
                frame_num, 10.0, "v2"
            )
        self.assertFalse(status.active)

    def test_small_jitter_does_not_trigger(self):
        processor = QuickHintProcessor(_config())
        status = _feed(
            processor,
            10.0,
            [
                (0, 0.50, 0.0, True),
                (1, 0.51, 2.0, True),
                (2, 0.52, 3.0, True),
                (3, 0.51, 2.0, True),
                (4, 0.52, 3.0, True),
            ],
        )
        self.assertFalse(status.active)

    def test_sitting_or_bending_alone_does_not_trigger(self):
        processor = QuickHintProcessor(_config())
        status = _feed(
            processor,
            10.0,
            [
                (0, 0.50, 0.0, True),
                (1, 0.53, 5.0, True),
                (2, 0.58, 12.0, True),
                (3, 0.63, 20.0, True),
                (4, 0.66, 25.0, True),
            ],
        )
        self.assertFalse(status.active)

    def test_stale_history_after_a_gap_does_not_trigger(self):
        processor = QuickHintProcessor(_config())
        status = _feed(
            processor,
            10.0,
            [
                (0, 0.50, 0.0, True),
                (20, 0.80, 60.0, True),
            ],
        )
        self.assertFalse(status.active)

    def test_upward_movement_does_not_trigger(self):
        processor = QuickHintProcessor(_config())
        status = _feed(
            processor,
            10.0,
            [
                (0, 0.80, 40.0, True),
                (1, 0.72, 35.0, True),
                (2, 0.62, 20.0, True),
                (3, 0.55, 5.0, True),
                (4, 0.50, 0.0, True),
            ],
        )
        self.assertFalse(status.active)

    def test_v1_is_disabled_without_inventing_validity(self):
        processor = QuickHintProcessor(_config())
        status = _feed(processor, 10.0, _trigger_samples(), feature_version="v1")
        self.assertFalse(status.active)


class QuickHintLifecycleTests(unittest.TestCase):
    def test_display_timeout_clears_hint(self):
        config = _config(display_seconds=0.50, release_seconds=10.0)
        processor = QuickHintProcessor(config)
        status = _feed(processor, 10.0, _trigger_samples())
        self.assertTrue(status.active)

        # Same high posture, no new evidence; release is disabled by test config,
        # so only the display timeout can close the hint.
        status = _feed(processor, 10.0, [(9, 0.72, 36.0, True)])
        self.assertFalse(status.active)

    def test_sustained_motion_does_not_retrigger_every_frame(self):
        config = _config(display_seconds=0.50, release_seconds=10.0, cooldown_seconds=0.50)
        processor = QuickHintProcessor(config)
        status = _feed(processor, 10.0, _trigger_samples())
        self.assertTrue(status.active)

        # Continue the same motion after display timeout; armed=False means no
        # immediate new hint.
        for frame_num in (9, 10, 11):
            status = processor.update(
                1, _features(0.72, 36.0), frame_num, 10.0, "v2"
            )
            if frame_num < 9:
                continue
        self.assertFalse(status.active)

    def test_person_switch_and_reset_do_not_inherit(self):
        processor = QuickHintProcessor(_config())
        self.assertTrue(_feed(processor, 10.0, _trigger_samples(), person_id=1).active)

        processor.retain({2})
        status = processor.update(2, _features(0.72, 36.0), 20, 10.0, "v2")
        self.assertFalse(status.active)

        self.assertTrue(_feed(processor, 10.0, _trigger_samples(), person_id=1).active)
        processor.reset()
        status = processor.update(1, _features(0.72, 36.0), 40, 10.0, "v2")
        self.assertFalse(status.active)

    def test_duration_is_time_based_at_different_fps(self):
        config = _config(display_seconds=0.30, release_seconds=10.0)
        for fps in (10.0, 30.0):
            with self.subTest(fps=fps):
                processor = QuickHintProcessor(config)
                # Build the same 0.4s pattern with different frame counts.
                samples = []
                for frame_num in range(int(0.4 * fps) + 1):
                    t = frame_num / fps
                    progress = min(1.0, t / 0.4)
                    samples.append(
                        (
                            frame_num,
                            0.50 + 0.22 * progress,
                            36.0 * progress,
                            True,
                        )
                    )
                status = _feed(processor, fps, samples)
                self.assertTrue(status.active)

                # At t=0.5 the hint is still within its 0.3s display window.
                status = processor.update(
                    1, _features(0.72, 36.0), int(0.5 * fps), fps, "v2"
                )
                self.assertTrue(status.active)
                # At t=0.8 it has expired regardless of fps.
                status = processor.update(
                    1, _features(0.72, 36.0), int(0.8 * fps), fps, "v2"
                )
                self.assertFalse(status.active)


class QuickHintConfigTests(unittest.TestCase):
    def test_invalid_boolean_disables_hint(self):
        with patch.dict(os.environ, {"FALL_FAST_HINT_ENABLED": "maybe"}):
            config = QuickHintConfig.from_env()
        self.assertFalse(config.enabled)

    def test_invalid_numbers_fall_back_to_defaults(self):
        with patch.dict(
            os.environ,
            {
                "FALL_FAST_HINT_DESCENT_THRESHOLD": "not-a-number",
                "FALL_FAST_HINT_TORSO_DEG": "-3",
            },
        ):
            config = QuickHintConfig.from_env()
        self.assertEqual(config.descent_threshold, 0.20)
        self.assertEqual(config.torso_change_threshold_deg, 35.0)


if __name__ == "__main__":
    unittest.main()
