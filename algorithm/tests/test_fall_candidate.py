"""Semantics tests for the fall candidate manager.

These cover the logic-level cases from the delivery plan (B01/B03/B05/B06 and
the lifetime rules). They do not measure detection accuracy: feature vectors are
synthetic and the LSTM is not involved.
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path
from types import SimpleNamespace

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))

import numpy as np  # noqa: E402

from src.fall_candidate import (  # noqa: E402
    RELEASE_NORMAL,
    RELEASE_OBSERVATION_GAP,
    RELEASE_TIMEOUT,
    SOURCE_MODEL_FALL,
    SOURCE_MOTION_ONSET,
    VERDICT_CREATED,
    VERDICT_ELIGIBLE,
    VERDICT_EXPIRED,
    VERDICT_RELEASED,
    VERDICT_UPDATED,
    FallCandidateConfig,
    FallCandidateManager,
)

FPS = 12.0
BBOX = (100.0, 200.0, 300.0, 600.0)  # height 400
FRAME_HEIGHT = 720.0


def sequence(cogs: list[float]) -> np.ndarray:
    """Build an 8-column v2 feature window with the given CoG column."""
    rows = np.zeros((len(cogs), 8), dtype=np.float32)
    rows[:, 1] = np.asarray(cogs, dtype=np.float32)
    return rows


def features(torso_deg: float = 0.0, visible: float = 1.0) -> SimpleNamespace:
    return SimpleNamespace(torso_angle=torso_deg / 180.0, torso_visible=visible)


def observe(
    manager: FallCandidateManager,
    *,
    person_id: int = 1,
    frame_num: int = 0,
    cogs: list[float] | None = None,
    state: str = "normal",
    score: float = 0.10,
    confirmation_count: int = 0,
    confirmation_required: int = 3,
    cog_valid: bool = True,
    torso_deg: float = 0.0,
    has_incident: bool = False,
    confidence_threshold: float = 0.40,
):
    return manager.observe(
        person_id=person_id,
        frame_num=frame_num,
        fps=FPS,
        sequence=sequence(cogs if cogs is not None else [0.40] * 6),
        bbox=BBOX,
        frame_height=FRAME_HEIGHT,
        features=features(torso_deg),
        cog_valid=cog_valid,
        raw_state=state,
        raw_score=score,
        confidence_threshold=confidence_threshold,
        confirmation_count=confirmation_count,
        confirmation_required=confirmation_required,
        has_incident=has_incident,
        feature_version="v2",
    )


class TestMotionOnsetCandidate(unittest.TestCase):
    def test_creates_candidate_on_descent_and_tilt(self):
        manager = FallCandidateManager()
        verdict = observe(
            manager,
            cogs=[0.40, 0.40, 0.40, 0.40, 0.40, 0.75],
            torso_deg=45.0,
        )
        self.assertEqual(verdict.kind, VERDICT_CREATED)
        self.assertIsNotNone(verdict.candidate)
        self.assertEqual(verdict.candidate.source, SOURCE_MOTION_ONSET)
        self.assertAlmostEqual(verdict.candidate.baseline_cog, 0.40, places=3)
        self.assertGreaterEqual(verdict.candidate.baseline_valid_observations, 1)
        self.assertTrue(manager.has_candidate(1))

    def test_requires_torsion(self):
        manager = FallCandidateManager()
        verdict = observe(
            manager,
            cogs=[0.40, 0.40, 0.40, 0.40, 0.40, 0.75],
            torso_deg=20.0,
        )
        self.assertEqual(verdict.kind, "NONE")
        self.assertFalse(manager.has_candidate(1))

    def test_requires_descent(self):
        manager = FallCandidateManager()
        verdict = observe(
            manager,
            cogs=[0.40, 0.40, 0.41, 0.41, 0.42, 0.43],
            torso_deg=60.0,
        )
        self.assertEqual(verdict.kind, "NONE")

    def test_backfilled_cog_is_not_evidence(self):
        """B05: a missing-hip frame falling back to 0.5 must not freeze a baseline."""
        manager = FallCandidateManager()
        verdict = observe(
            manager,
            cogs=[0.50, 0.50, 0.50, 0.50, 0.50, 0.95],
            torso_deg=60.0,
            cog_valid=False,
        )
        self.assertEqual(verdict.kind, "NONE")
        self.assertFalse(manager.has_candidate(1))

    def test_motion_ttl_is_not_refreshed_by_suppression(self):
        """B03: suppressing frames must not extend the candidate lifetime."""
        manager = FallCandidateManager()
        created = observe(
            manager,
            cogs=[0.40, 0.40, 0.40, 0.40, 0.40, 0.75],
            torso_deg=45.0,
        )
        self.assertEqual(created.kind, VERDICT_CREATED)
        expiry = created.candidate.expires_frame

        # Keep suppressing (low-confidence fall) every frame; lifetime is fixed.
        for frame in range(1, int(4.0 * FPS) + 1):
            manager.observe(
                person_id=1,
                frame_num=frame,
                fps=FPS,
                sequence=sequence([0.40, 0.40, 0.40, 0.40, 0.40, 0.75]),
                bbox=BBOX,
                frame_height=FRAME_HEIGHT,
                features=features(45.0),
                cog_valid=True,
                raw_state="falling",
                raw_score=0.10,
                confidence_threshold=0.40,
                confirmation_count=0,
                confirmation_required=3,
                has_incident=False,
                feature_version="v2",
            )
            if frame >= expiry:
                break
        self.assertFalse(manager.has_candidate(1), "候选到期后必须被清除")


class TestNormalRelease(unittest.TestCase):
    def test_normal_streak_releases_candidate(self):
        """B01: recovering to normal must drop the old gesture's evidence."""
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40, 0.40, 0.40, 0.40, 0.40, 0.75], torso_deg=45.0)
        self.assertTrue(manager.has_candidate(1))

        verdict = None
        for frame in range(1, 8):
            verdict = observe(
                manager,
                frame_num=frame,
                cogs=[0.40, 0.40, 0.40, 0.40, 0.40, 0.75],
                state="normal",
                score=0.90,
            )
            if verdict.kind == VERDICT_RELEASED:
                break
        self.assertEqual(verdict.kind, VERDICT_RELEASED)
        self.assertEqual(verdict.reason, RELEASE_NORMAL)
        self.assertFalse(manager.has_candidate(1))

    def test_low_confidence_normal_does_not_release(self):
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40, 0.40, 0.40, 0.40, 0.40, 0.75], torso_deg=45.0)
        for frame in range(1, 10):
            observe(
                manager,
                frame_num=frame,
                cogs=[0.40, 0.40, 0.40, 0.40, 0.40, 0.75],
                state="normal",
                score=0.10,
            )
        self.assertTrue(manager.has_candidate(1))

    def test_short_normal_burst_keeps_candidate(self):
        """A two-frame normal blip inside a fall must not cancel the candidate."""
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40, 0.40, 0.40, 0.40, 0.40, 0.75], torso_deg=45.0)
        for frame in (1, 2):
            observe(
                manager,
                frame_num=frame,
                cogs=[0.40, 0.40, 0.40, 0.40, 0.40, 0.75],
                state="normal",
                score=0.90,
            )
        self.assertTrue(manager.has_candidate(1), "未达 250ms 不得取消")


class TestExpiry(unittest.TestCase):
    def test_model_candidate_expires_by_ttl(self):
        manager = FallCandidateManager()
        verdict = observe(
            manager,
            cogs=[0.40] * 6,
            state="falling",
            score=0.90,
        )
        self.assertEqual(verdict.kind, VERDICT_CREATED)
        self.assertEqual(verdict.candidate.source, SOURCE_MODEL_FALL)
        expiry = verdict.candidate.expires_frame

        last = None
        for frame in range(1, expiry + 2):
            last = observe(
                manager,
                frame_num=frame,
                cogs=[0.40] * 6,
                state="falling",
                score=0.10,
            )
            if last.kind == VERDICT_EXPIRED:
                break
        self.assertEqual(last.kind, VERDICT_EXPIRED)
        self.assertEqual(last.reason, RELEASE_TIMEOUT)

    def test_observation_gap_expires(self):
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40] * 6, state="falling", score=0.90)
        verdict = observe(manager, frame_num=10, cogs=[0.40] * 6)
        self.assertEqual(verdict.kind, VERDICT_EXPIRED)
        self.assertEqual(verdict.reason, RELEASE_OBSERVATION_GAP)

    def test_discard_missing_releases(self):
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40] * 6, state="falling", score=0.90)
        released = manager.discard_missing(set(), frame_num=1)
        self.assertEqual(len(released), 1)
        self.assertFalse(manager.has_candidate(1))


class TestPromotion(unittest.TestCase):
    def test_requires_confirmation_frames(self):
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40] * 6, state="falling", score=0.90)
        verdict = observe(
            manager,
            frame_num=1,
            cogs=[0.40] * 6,
            state="falling",
            score=0.90,
            confirmation_count=1,
            confirmation_required=3,
        )
        self.assertEqual(verdict.kind, VERDICT_UPDATED)

    def test_eligible_when_evidence_sufficient(self):
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40] * 6, state="falling", score=0.90)
        verdict = observe(
            manager,
            frame_num=1,
            cogs=[0.40] * 6,
            state="falling",
            score=0.90,
            confirmation_count=3,
            confirmation_required=3,
        )
        self.assertEqual(verdict.kind, VERDICT_ELIGIBLE)
        self.assertIsNotNone(verdict.baseline_cog)

    def test_existing_incident_clears_candidate(self):
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40] * 6, state="falling", score=0.90)
        verdict = observe(
            manager,
            frame_num=1,
            cogs=[0.40] * 6,
            state="falling",
            score=0.90,
            has_incident=True,
        )
        self.assertEqual(verdict.kind, "NONE")
        self.assertFalse(manager.has_candidate(1))

    def test_take_removes_and_counts(self):
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40] * 6, state="falling", score=0.90)
        candidate = manager.take(1)
        self.assertIsNotNone(candidate)
        self.assertTrue(candidate.promoted)
        self.assertEqual(manager.promoted_count, 1)
        self.assertFalse(manager.has_candidate(1))

    def test_candidate_is_per_person(self):
        manager = FallCandidateManager()
        observe(manager, person_id=1, cogs=[0.40] * 6, state="falling", score=0.90)
        observe(manager, person_id=2, cogs=[0.40] * 6, state="normal", score=0.90)
        self.assertTrue(manager.has_candidate(1))
        self.assertFalse(manager.has_candidate(2))


class TestConfig(unittest.TestCase):
    def test_defaults_are_conservative(self):
        config = FallCandidateConfig()
        self.assertEqual(config.model_ttl_seconds, 1.0)
        self.assertEqual(config.motion_ttl_seconds, 4.0)
        self.assertLessEqual(config.max_observation_gap_seconds, 0.25)

    def test_reset_clears_state(self):
        manager = FallCandidateManager()
        observe(manager, cogs=[0.40] * 6, state="falling", score=0.90)
        manager.reset()
        self.assertFalse(manager.has_candidate(1))
        self.assertEqual(manager.active_person_ids(), set())


if __name__ == "__main__":
    unittest.main()
