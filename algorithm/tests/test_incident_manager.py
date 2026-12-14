"""Incident identity and continuity regression tests.

The key rule: without appearance/ReID evidence, a new person falling after an
unrelated target was lost must get an independent event, not inherit the old
one's start frame and raw track IDs.
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))

from src.incident_manager import FallIncidentManager  # noqa: E402


class IncidentManagerTests(unittest.TestCase):
    def test_new_person_after_lone_lost_target_gets_independent_event(self):
        manager = FallIncidentManager()
        first = manager.report_fall(1, 10, 40, 0.90)
        self.assertEqual(len(manager.all_incidents), 1)

        manager.refresh_visible_people(set(), 50, 300)
        self.assertEqual(first.target_status, "target_lost")

        second = manager.report_fall(2, 20, 100, 0.90)

        self.assertIsNot(second, first)
        self.assertEqual(len(manager.all_incidents), 2)
        self.assertEqual(second.person_id, 2)
        self.assertEqual(second.start_frame, 100)
        self.assertEqual(second.raw_track_ids, {20})
        self.assertEqual(first.raw_track_ids, {10})
        self.assertEqual(first.start_frame, 40)
        self.assertEqual(first.target_status, "target_lost")
        self.assertNotIn(2, first.candidate_person_ids)

    def test_appearance_evidence_can_reconnect_a_lone_lost_event(self):
        manager = FallIncidentManager(reid_match_threshold=0.85)
        first = manager.report_fall(1, 10, 40, 0.90)
        manager.refresh_visible_people(set(), 50, 300)

        reconnected = manager.report_fall(
            2, 20, 100, 0.92, appearance_similarity=0.90
        )

        self.assertIs(reconnected, first)
        self.assertEqual(len(manager.all_incidents), 1)
        self.assertEqual(reconnected.person_id, 2)
        self.assertEqual(reconnected.start_frame, 40)
        self.assertEqual(reconnected.raw_track_ids, {10, 20})
        self.assertEqual(reconnected.target_status, "target_reconnected")
        self.assertEqual(reconnected.confidence, 0.92)

    def test_weak_appearance_evidence_creates_independent_event(self):
        manager = FallIncidentManager(reid_match_threshold=0.85)
        manager.report_fall(1, 10, 40, 0.90)
        manager.refresh_visible_people(set(), 50, 300)

        second = manager.report_fall(2, 20, 100, 0.90, appearance_similarity=0.50)

        self.assertEqual(len(manager.all_incidents), 2)
        self.assertEqual(second.start_frame, 100)
        self.assertEqual(second.raw_track_ids, {20})

    def test_repeated_fall_for_same_person_updates_one_event(self):
        manager = FallIncidentManager()
        first = manager.report_fall(1, 10, 40, 0.90)
        again = manager.report_fall(1, 10, 45, 0.95)

        self.assertIs(again, first)
        self.assertEqual(len(manager.all_incidents), 1)
        self.assertEqual(again.start_frame, 40)
        self.assertEqual(again.end_frame, 45)
        self.assertEqual(again.confidence, 0.95)


if __name__ == "__main__":
    unittest.main()
