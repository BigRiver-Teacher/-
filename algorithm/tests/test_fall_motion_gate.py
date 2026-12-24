"""Pre-alarm motion/displacement gate tests.

The gate sits between the confirmation gate and alarm creation. These tests
only check its own decision; HUD output and event objects are untouched.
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

from src.fall_motion_gate import (  # noqa: E402
    MIN_CONFIRMATION_FRAMES,
    FallMotionGate,
    FallMotionGateConfig,
)

# 320x240 画面、人体框高 200px：0.12 的框高比例 = 0.10 的画面归一化重心位移
BBOX = (20.0, 20.0, 100.0, 220.0)
FRAME_HEIGHT = 240.0


def _sequence(cog_values):
    """Feature window rows in v2 order; index 1 is the normalized CoG height."""
    return [(0.10, cog, 0.0, 0.50, 0.90, 0.10, 1.0, 1.0) for cog in cog_values]


def _features(torso_deg: float, visible: bool = True):
    return SimpleNamespace(
        torso_angle=torso_deg / 180.0,
        torso_visible=1.0 if visible else 0.0,
        cog_height=0.10,
        body_angle=0.10,
    )


def _gate(**overrides) -> FallMotionGate:
    values = {
        "enabled": True,
        "min_frames": 3,
        "com_drop_ratio": 0.12,
        "torso_threshold_deg": 35.0,
    }
    values.update(overrides)
    return FallMotionGate(FallMotionGateConfig(**values))


class FallMotionGateDecisionTests(unittest.TestCase):
    def test_posture_change_without_displacement_is_blocked(self):
        """弯腰/抬手：躯干偏离竖直，但重心没有下移，不能报警。"""
        decision = _gate().evaluate(
            features=_features(60.0),
            sequence=_sequence([0.10, 0.10, 0.10]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
        )
        self.assertFalse(decision.allowed)
        self.assertEqual(decision.reason, "COM_DROP_TOO_SMALL")
        self.assertEqual(decision.com_drop_ratio, 0.0)

    def test_posture_and_displacement_are_required_together(self):
        """真实跌倒：重心下移 >= 12% 框高，且躯干偏离竖直 >= 35°。"""
        decision = _gate().evaluate(
            features=_features(45.0),
            sequence=_sequence([0.10, 0.16, 0.22]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
        )
        self.assertTrue(decision.allowed)
        self.assertEqual(decision.reason, "MOTION_CONFIRMED")
        self.assertGreaterEqual(decision.com_drop_ratio, 0.12)
        self.assertGreaterEqual(decision.torso_deviation_deg, 35.0)
        self.assertEqual(decision.window_frames, 3)

    def test_displacement_with_vertical_torso_is_blocked(self):
        """坐下：重心下移但躯干仍然竖直，不能报警。"""
        decision = _gate().evaluate(
            features=_features(8.0),
            sequence=_sequence([0.10, 0.16, 0.22]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
        )
        self.assertFalse(decision.allowed)
        self.assertEqual(decision.reason, "TORSO_TOO_VERTICAL")

    def test_upward_movement_is_blocked(self):
        decision = _gate().evaluate(
            features=_features(45.0),
            sequence=_sequence([0.30, 0.20, 0.10]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
        )
        self.assertFalse(decision.allowed)
        # 基准改为「窗口内最高点」后，整体上移的人（重心单调变小）位移比为 0，
        # 仍应因位移不足被拒绝。
        self.assertEqual(decision.reason, "COM_DROP_TOO_SMALL")
        self.assertAlmostEqual(decision.com_drop_ratio, 0.0)

    def test_old_descent_does_not_allow_first_alarm_during_recovery(self):
        decision = _gate().evaluate(
            features=_features(48.0),
            sequence=_sequence([0.10, 0.30, 0.65, 0.64, 0.56, 0.51]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
            frozen_baseline_cog=0.10,
        )
        self.assertGreaterEqual(decision.com_drop_ratio, 0.12)
        self.assertEqual(decision.reason, "COM_RISING_DURING_CONFIRMATION")
        self.assertFalse(decision.allowed)

    def test_stationary_floor_pose_can_confirm_without_waiting_for_more_descent(self):
        decision = _gate().evaluate(
            features=_features(70.0),
            sequence=_sequence([0.10, 0.30, 0.65, 0.66, 0.65, 0.65]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
            frozen_baseline_cog=0.10,
        )
        self.assertTrue(decision.allowed)

    def test_confirmation_count_below_minimum_is_blocked(self):
        decision = _gate().evaluate(
            features=_features(45.0),
            sequence=_sequence([0.10, 0.16, 0.22]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=2,
        )
        self.assertFalse(decision.allowed)
        self.assertEqual(decision.reason, "CONFIRMATION_PENDING")

    def test_missing_geometry_or_history_is_blocked(self):
        no_bbox = _gate().evaluate(
            features=_features(45.0),
            sequence=_sequence([0.10, 0.16, 0.22]),
            bbox=(20.0, 20.0, 100.0, 20.0),
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
        )
        self.assertFalse(no_bbox.allowed)
        self.assertEqual(no_bbox.reason, "INVALID_GEOMETRY")

        no_history = _gate().evaluate(
            features=_features(45.0),
            sequence=None,
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
        )
        self.assertFalse(no_history.allowed)
        self.assertEqual(no_history.reason, "NO_WINDOW_HISTORY")

    def test_invalid_torso_feature_is_blocked(self):
        decision = _gate().evaluate(
            features=_features(60.0, visible=False),
            sequence=_sequence([0.10, 0.16, 0.22]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
        )
        self.assertFalse(decision.allowed)
        self.assertEqual(decision.reason, "TORSO_TOO_VERTICAL")
        self.assertIsNone(decision.torso_deviation_deg)

    def test_v1_body_angle_is_supported(self):
        features = SimpleNamespace(body_angle=50.0 / 180.0)
        decision = _gate().evaluate(
            features=features,
            sequence=_sequence([0.10, 0.16, 0.22]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
            feature_version="v1",
        )
        self.assertTrue(decision.allowed)
        self.assertAlmostEqual(decision.torso_deviation_deg, 50.0)

    def test_disabled_gate_allows_everything_and_restores_legacy_frames(self):
        gate = _gate(enabled=False, min_frames=5)
        decision = gate.evaluate(
            features=_features(1.0),
            sequence=_sequence([0.10, 0.10, 0.10]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
        )
        self.assertTrue(decision.allowed)
        self.assertFalse(decision.enabled)
        self.assertEqual(decision.reason, "GATE_DISABLED")
        self.assertEqual(gate.confirmation_frames, MIN_CONFIRMATION_FRAMES)


class FallMotionGateConfigTests(unittest.TestCase):
    def test_defaults_are_safe(self):
        with patch.dict(os.environ, {}, clear=False):
            for name in (
                "FALL_MOTION_GATE_ENABLED",
                "FALL_MOTION_MIN_FRAMES",
                "FALL_MOTION_COM_DROP_RATIO",
            ):
                os.environ.pop(name, None)
            config = FallMotionGateConfig.from_env(torso_threshold_deg=35.0)
        self.assertTrue(config.enabled)
        self.assertEqual(config.min_frames, 3)
        self.assertEqual(config.com_drop_ratio, 0.12)
        self.assertEqual(config.torso_threshold_deg, 35.0)

    def test_min_frames_never_drops_below_three(self):
        with patch.dict(os.environ, {"FALL_MOTION_MIN_FRAMES": "1"}):
            config = FallMotionGateConfig.from_env()
        self.assertEqual(config.min_frames, 3)

    def test_invalid_numbers_fall_back_to_defaults(self):
        with patch.dict(
            os.environ,
            {
                "FALL_MOTION_MIN_FRAMES": "abc",
                "FALL_MOTION_COM_DROP_RATIO": "9.9",
            },
        ):
            config = FallMotionGateConfig.from_env()
        self.assertEqual(config.min_frames, 3)
        self.assertEqual(config.com_drop_ratio, 0.12)

    def test_invalid_boolean_keeps_the_gate_enabled(self):
        with patch.dict(os.environ, {"FALL_MOTION_GATE_ENABLED": "maybe"}):
            config = FallMotionGateConfig.from_env()
        self.assertTrue(config.enabled)

    def test_gate_can_be_switched_off_for_rollback(self):
        with patch.dict(os.environ, {"FALL_MOTION_GATE_ENABLED": "false"}):
            config = FallMotionGateConfig.from_env()
        self.assertFalse(config.enabled)


class TestFrozenBaseline(unittest.TestCase):
    """候选冻结基准：窗口不足时仍能用动作前真实观测验证位移。"""

    def _gate(self) -> FallMotionGate:
        return _gate()

    def test_missing_history_still_rejects_without_baseline(self):
        gate = self._gate()
        decision = gate.evaluate(
            features=_features(60.0),
            sequence=_sequence([0.30]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
            feature_version="v2",
        )
        self.assertFalse(decision.allowed)
        self.assertEqual(decision.reason, "NO_WINDOW_HISTORY")

    def test_frozen_baseline_bypasses_window_requirement(self):
        gate = self._gate()
        decision = gate.evaluate(
            features=_features(60.0),
            sequence=_sequence([0.30]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
            feature_version="v2",
            frozen_baseline_cog=0.10,
        )
        self.assertTrue(decision.allowed)
        self.assertEqual(decision.baseline_source, "FROZEN")
        # 原公式不变：(current - reference) * frame_height / bbox_height
        expected = (0.30 - 0.10) * FRAME_HEIGHT / (BBOX[3] - BBOX[1])
        self.assertAlmostEqual(decision.com_drop_ratio, expected, places=5)

    def test_frozen_baseline_still_requires_torsion(self):
        gate = self._gate()
        decision = gate.evaluate(
            features=_features(10.0),
            sequence=_sequence([0.30]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
            feature_version="v2",
            frozen_baseline_cog=0.10,
        )
        self.assertFalse(decision.allowed)
        self.assertEqual(decision.reason, "TORSO_TOO_VERTICAL")

    def test_frozen_baseline_still_requires_descent(self):
        gate = self._gate()
        decision = gate.evaluate(
            features=_features(60.0),
            sequence=_sequence([0.30]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
            feature_version="v2",
            frozen_baseline_cog=0.28,
        )
        self.assertFalse(decision.allowed)
        self.assertEqual(decision.reason, "COM_DROP_TOO_SMALL")

    def test_window_baseline_is_default(self):
        gate = self._gate()
        decision = gate.evaluate(
            features=_features(60.0),
            sequence=_sequence([0.10, 0.10, 0.30]),
            bbox=BBOX,
            frame_height=FRAME_HEIGHT,
            confirmation_count=3,
            feature_version="v2",
        )
        self.assertTrue(decision.allowed)
        self.assertEqual(decision.baseline_source, "WINDOW")


if __name__ == "__main__":
    unittest.main()
