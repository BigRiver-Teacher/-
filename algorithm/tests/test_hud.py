"""Semantics and layout tests for the presentation-only HUD."""

from __future__ import annotations

import sys
import unittest
from pathlib import Path
from types import SimpleNamespace

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))

from src.hud import (  # noqa: E402
    STATUS_BELOW_THRESHOLD,
    STATUS_CHECKING,
    STATUS_EVENT,
    STATUS_MONITORING,
    STATUS_QUICK_HINT,
    STATUS_WARMING_UP,
    HudFeatures,
    HudObservation,
    build_card,
    features_from_vector,
    normalize_hud_mode,
    place_card,
    use_detail_view,
)


def v2_features(**overrides) -> HudFeatures:
    values = {
        "feature_version": "v2",
        "torso_angle_deg": 12.0,
        "torso_valid": True,
        "leg_angle_deg": 8.0,
        "legs_valid": False,
        "cog_height": 0.42,
        "cog_delta": 0.03,
        "bbox_aspect_ratio": 1.82,
        "keypoint_confidence": 0.71,
    }
    values.update(overrides)
    return HudFeatures(**values)


def v1_features(**overrides) -> HudFeatures:
    values = {
        "feature_version": "v1",
        "torso_angle_deg": 12.0,
        "torso_valid": None,
        "leg_angle_deg": None,
        "legs_valid": None,
        "cog_height": 0.42,
        "cog_delta": 0.03,
        "bbox_aspect_ratio": 1.82,
        "keypoint_confidence": 0.71,
    }
    values.update(overrides)
    return HudFeatures(**values)


def observation(**overrides) -> HudObservation:
    values = {
        "person_id": 1,
        "bbox": (100.0, 100.0, 300.0, 400.0),
        "raw_state": None,
        "raw_score": None,
        "window_fill": 18,
        "window_capacity": 30,
        "gate_count": 0,
        "gate_required": 3,
        "gate_confirmed": False,
        "event_threshold": 0.40,
        "formal_event": False,
        "event_id": None,
        "features": v2_features(),
    }
    values.update(overrides)
    return HudObservation(**values)


class HudStatusTests(unittest.TestCase):
    def test_warming_card_exposes_window_and_hides_score(self):
        card = build_card(observation(raw_state=None, raw_score=None, window_fill=18))
        rows = dict(card.rows)
        self.assertEqual(card.status, STATUS_WARMING_UP)
        self.assertEqual(rows["WINDOW"], "18 / 30")
        self.assertEqual(rows["LSTM"], "--")
        self.assertNotIn("%", rows["LSTM"])

    def test_quick_hint_before_window_shows_progress_and_reason(self):
        card = build_card(
            observation(
                raw_state=None,
                raw_score=None,
                window_fill=18,
                window_capacity=30,
                quick_hint_active=True,
                quick_hint_reason="FAST DROP + TORSO CHANGE",
            )
        )
        rows = dict(card.rows)
        self.assertEqual(card.status, STATUS_QUICK_HINT)
        self.assertEqual(rows["WINDOW"], "18 / 30")
        self.assertEqual(rows["LSTM"], "--")
        self.assertEqual(rows["REASON"], "FAST DROP + TORSO CHANGE")

    def test_quick_hint_does_not_rewrite_normal_model_score(self):
        card = build_card(
            observation(
                raw_state="normal",
                raw_score=0.96,
                window_fill=30,
                window_capacity=30,
                quick_hint_active=True,
                quick_hint_reason="FAST DROP + TORSO CHANGE",
            )
        )
        rows = dict(card.rows)
        self.assertEqual(card.status, STATUS_QUICK_HINT)
        self.assertEqual(rows["LSTM"], "NORMAL 96%")

    def test_model_checking_outranks_quick_hint(self):
        card = build_card(
            observation(
                raw_state="fallen",
                raw_score=0.87,
                window_fill=30,
                window_capacity=30,
                gate_count=2,
                gate_confirmed=False,
                quick_hint_active=True,
                quick_hint_reason="FAST DROP + TORSO CHANGE",
            )
        )
        rows = dict(card.rows)
        self.assertEqual(card.status, STATUS_CHECKING)
        self.assertEqual(rows["GATE"], "2 / 3")

    def test_formal_event_outranks_quick_hint(self):
        card = build_card(
            observation(
                raw_state="fallen",
                raw_score=0.90,
                window_fill=30,
                window_capacity=30,
                gate_count=3,
                gate_confirmed=True,
                formal_event=True,
                event_id=3,
                quick_hint_active=True,
                quick_hint_reason="FAST DROP + TORSO CHANGE",
            )
        )
        self.assertEqual(card.status, STATUS_EVENT)

    def test_monitoring_uses_predicted_class_score(self):
        card = build_card(
            observation(
                raw_state="normal",
                raw_score=0.96,
                window_fill=30,
                window_capacity=30,
            )
        )
        rows = dict(card.rows)
        self.assertEqual(card.status, STATUS_MONITORING)
        self.assertEqual(rows["LSTM"], "NORMAL 96%")
        self.assertNotIn("FALL", rows["LSTM"])

    def test_checking_reads_gate_progress_without_claiming_event(self):
        card = build_card(
            observation(
                raw_state="fallen",
                raw_score=0.87,
                window_fill=30,
                window_capacity=30,
                gate_count=2,
                gate_confirmed=False,
            )
        )
        rows = dict(card.rows)
        self.assertEqual(card.status, STATUS_CHECKING)
        self.assertEqual(rows["LSTM"], "FALLEN 87%")
        self.assertEqual(rows["GATE"], "2 / 3")

    def test_gate_display_is_clamped_but_not_the_actual_counter(self):
        card = build_card(
            observation(
                raw_state="fallen",
                raw_score=0.87,
                window_fill=30,
                window_capacity=30,
                gate_count=100,
                gate_required=3,
                gate_confirmed=False,
            )
        )
        self.assertEqual(dict(card.rows)["GATE"], "3 / 3")

    def test_below_event_threshold_is_distinct_from_gate(self):
        card = build_card(
            observation(
                raw_state="fallen",
                raw_score=0.30,
                window_fill=30,
                window_capacity=30,
                gate_count=3,
                gate_confirmed=True,
            )
        )
        rows = dict(card.rows)
        self.assertEqual(card.status, STATUS_BELOW_THRESHOLD)
        self.assertEqual(rows["GATE"], "3 / 3")
        self.assertEqual(rows["LSTM"], "FALLEN 30%")

    def test_formal_event_status_and_id(self):
        card = build_card(
            observation(
                raw_state="fallen",
                raw_score=0.90,
                window_fill=30,
                window_capacity=30,
                gate_count=3,
                gate_confirmed=True,
                formal_event=True,
                event_id=7,
            ),
            detail=True,
        )
        rows = dict(card.rows)
        self.assertEqual(card.status, STATUS_EVENT)
        self.assertEqual(rows["EVENT ID"], "#7")

    def test_invalid_v2_features_are_not_displayed_as_zero(self):
        card = build_card(
            observation(
                features=v2_features(
                    torso_angle_deg=None,
                    torso_valid=False,
                    leg_angle_deg=None,
                    legs_valid=False,
                )
            )
        )
        rows = dict(card.rows)
        self.assertEqual(rows["TORSO"], "N/A")
        self.assertEqual(rows["FEATURES"], "TORSO N/A | LEGS N/A")
        self.assertNotIn("0 deg", " ".join(rows.values()))

    def test_v1_marks_v2_only_validity_unsupported(self):
        card = build_card(observation(features=v1_features()))
        rows = dict(card.rows)
        self.assertEqual(rows["BODY"], "12 deg")
        self.assertEqual(rows["FEATURES"], "V1 (NO VALIDITY)")
        self.assertNotIn("TORSO", rows)

    def test_detail_card_has_geometry_and_threshold(self):
        card = build_card(
            observation(raw_state="normal", raw_score=0.90, window_fill=30, window_capacity=30),
            detail=True,
        )
        rows = dict(card.rows)
        self.assertIn("COG dNorm", rows)
        self.assertIn("BBOX", rows)
        self.assertIn("KP", rows)
        self.assertIn("LEG", rows)
        self.assertIn("WINDOW", rows)
        self.assertEqual(rows["EVENT >="], "40%")

    def test_velocity_reports_direction_and_is_not_a_physical_speed(self):
        card = build_card(
            observation(raw_state="normal", raw_score=0.9, features=v2_features(cog_delta=0.03)),
            detail=True,
        )
        value = dict(card.rows)["COG dNorm"]
        self.assertIn("DOWN 0.030", value)
        self.assertNotIn("m/s", value)

        negative = build_card(
            observation(raw_state="normal", raw_score=0.9, features=v2_features(cog_delta=-0.02)),
            detail=True,
        )
        self.assertIn("UP 0.020", dict(negative.rows)["COG dNorm"])

        flat = build_card(
            observation(raw_state="normal", raw_score=0.9, features=v2_features(cog_delta=0.0)),
            detail=True,
        )
        self.assertIn("FLAT 0.000", dict(flat.rows)["COG dNorm"])


class HudFeatureConversionTests(unittest.TestCase):
    def test_v2_angle_is_converted_to_degrees_for_display_only(self):
        vector = SimpleNamespace(
            torso_angle=0.5,
            torso_visible=1.0,
            leg_angle=0.25,
            legs_visible=1.0,
            cog_height=0.5,
            vertical_velocity=0.0,
            bbox_aspect_ratio=1.0,
            keypoint_confidence=0.8,
        )
        features = features_from_vector(vector, "v2")
        self.assertEqual(features.torso_angle_deg, 90.0)
        self.assertEqual(features.leg_angle_deg, 45.0)
        self.assertTrue(features.torso_valid)

    def test_v2_invalid_flag_does_not_show_default_zero(self):
        vector = SimpleNamespace(
            torso_angle=0.0,
            torso_visible=0.0,
            leg_angle=0.0,
            legs_visible=1.0,
            cog_height=0.5,
            vertical_velocity=0.0,
            bbox_aspect_ratio=1.0,
            keypoint_confidence=0.8,
        )
        features = features_from_vector(vector, "v2")
        self.assertFalse(features.torso_valid)
        self.assertIsNone(features.torso_angle_deg)
        self.assertEqual(features.leg_angle_deg, 0.0)
        self.assertTrue(features.legs_valid)

    def test_v1_has_no_invented_torso_validity(self):
        vector = SimpleNamespace(
            body_angle=0.5,
            cog_height=0.5,
            vertical_velocity=0.0,
            bbox_aspect_ratio=1.0,
            keypoint_confidence=0.8,
        )
        features = features_from_vector(vector, "v1")
        self.assertEqual(features.torso_angle_deg, 90.0)
        self.assertIsNone(features.torso_valid)
        self.assertIsNone(features.leg_angle_deg)
        self.assertEqual(features.feature_version, "v1")


class HudLayoutTests(unittest.TestCase):
    def test_place_card_prefers_right_side_when_room_exists(self):
        x, y = place_card(
            card_width=200,
            card_height=120,
            bbox=(100, 100, 300, 400),
            frame_width=1280,
            frame_height=720,
            safe_top=60,
            safe_bottom=44,
        )
        self.assertEqual((x, y), (308, 100))

    def test_place_card_flips_left_near_right_edge(self):
        x, _ = place_card(
            card_width=200,
            card_height=120,
            bbox=(1100, 100, 1250, 300),
            frame_width=1280,
            frame_height=720,
            safe_top=0,
            safe_bottom=44,
        )
        self.assertEqual(x, 892)

    def test_place_card_stays_inside_frame(self):
        x, y = place_card(
            card_width=200,
            card_height=120,
            bbox=(-50, -50, 10, 20),
            frame_width=320,
            frame_height=240,
            safe_top=0,
            safe_bottom=30,
        )
        self.assertGreaterEqual(x, 0)
        self.assertGreaterEqual(y, 0)
        self.assertLessEqual(x + 200, 320)
        self.assertLessEqual(y + 120, 240)

    def test_place_card_avoids_occupied_rect(self):
        x, _ = place_card(
            card_width=200,
            card_height=120,
            bbox=(300, 100, 400, 300),
            frame_width=1280,
            frame_height=720,
            occupied=[(408, 100, 608, 220)],
            safe_top=0,
            safe_bottom=44,
        )
        self.assertEqual(x, 92)

    def test_detail_is_disabled_for_crowds_and_small_previews(self):
        self.assertTrue(use_detail_view("detail", 3, 1280, 720))
        self.assertFalse(use_detail_view("detail", 4, 1280, 720))
        self.assertFalse(use_detail_view("detail", 1, 480, 720))
        self.assertFalse(use_detail_view("compact", 1, 1280, 720))

    def test_bad_mode_falls_back_to_compact(self):
        self.assertEqual(normalize_hud_mode("verbose"), "compact")
        self.assertEqual(normalize_hud_mode("detail"), "detail")


if __name__ == "__main__":
    unittest.main()
