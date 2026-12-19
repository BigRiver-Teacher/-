"""Confirmation-gate progress tests used by the HUD explanation."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))

from src.fall_state import FallStateGate  # noqa: E402


class FallStateGateTests(unittest.TestCase):
    def test_confirmation_count_is_exposed_read_only(self):
        gate = FallStateGate(confirmation_frames=3, release_frames=3)

        first = gate.update(1, "fallen", 0.9)
        self.assertEqual(first.display_state, "normal")
        self.assertEqual(first.confirmation_count, 1)
        self.assertEqual(first.confirmation_required, 3)
        self.assertFalse(first.is_confirmed)

        second = gate.update(1, "fallen", 0.9)
        self.assertEqual(second.confirmation_count, 2)
        self.assertEqual(second.display_state, "normal")

        third = gate.update(1, "fallen", 0.9)
        self.assertEqual(third.confirmation_count, 3)
        self.assertEqual(third.display_state, "fallen")
        self.assertTrue(third.is_confirmed)

    def test_normal_prediction_releases_only_after_release_window(self):
        gate = FallStateGate(confirmation_frames=3, release_frames=3)
        for _ in range(3):
            gate.update(1, "fallen", 0.9)

        first_normal = gate.update(1, "normal", 0.0)
        self.assertEqual(first_normal.display_state, "normal")
        self.assertTrue(first_normal.is_confirmed)
        self.assertEqual(first_normal.confirmation_count, 0)
        self.assertEqual(first_normal.release_count, 1)

        second_normal = gate.update(1, "normal", 0.0)
        self.assertTrue(second_normal.is_confirmed)

        third_normal = gate.update(1, "normal", 0.0)
        self.assertFalse(third_normal.is_confirmed)
        self.assertEqual(third_normal.release_count, 3)

    def test_zero_score_does_not_count_as_fall_evidence(self):
        gate = FallStateGate()
        decision = gate.update(1, "fallen", 0.0)
        self.assertEqual(decision.display_state, "normal")
        self.assertEqual(decision.confirmation_count, 0)

    def test_custom_confirmation_threshold_is_reported(self):
        gate = FallStateGate(confirmation_frames=5)
        decision = gate.update(1, "falling", 0.5)
        self.assertEqual(decision.confirmation_required, 5)
        self.assertEqual(decision.confirmation_count, 1)

    def test_missing_person_state_is_discarded(self):
        gate = FallStateGate()
        gate.update(1, "fallen", 0.9)
        gate.update(2, "fallen", 0.9)
        gate.discard_missing({2})
        decision = gate.update(1, "normal", 0.0)
        self.assertEqual(decision.confirmation_count, 0)


if __name__ == "__main__":
    unittest.main()
