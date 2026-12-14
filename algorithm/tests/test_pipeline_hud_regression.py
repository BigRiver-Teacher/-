"""Full-loop regression with a simulated detector and classifier.

This checks the actual ``FallDetectionPipeline.process_video`` loop, not only
the HUD formatter. It requires the real torch/OpenCV dependencies, so it is
skipped in a lightweight interpreter. Scenarios:
- A falls, leaves, then unrelated B falls: two events, no identity merge.
- The fast hint appears before the LSTM window is full, does not create an
  event, and leaves the formal events unchanged when toggled or HUD is off.
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))

_IMPORT_ERROR: Exception | None = None
try:
    import numpy as np
    import torch  # noqa: F401
    from src.fall_state import FallStateGate
    from src.feature_extraction_v2 import FeatureVectorV2
    from src.hud import HudRenderer
    from src.incident_manager import FallIncidentManager
    from src.person_identity import LogicalPersonResolver
    from src.pipeline import FallDetectionPipeline
    from src.quick_hint import QuickHintConfig, QuickHintProcessor
    from src.track_manager import TrackManager
except ImportError as exc:  # pragma: no cover - depends on local env
    _IMPORT_ERROR = exc


class _Value:
    def __init__(self, value):
        self.value = value

    def item(self):
        return self.value


class _FakeClassifier:
    class_names = {0: "normal", 1: "fallen"}

    def __init__(self) -> None:
        self.frame_num = 0
        self.label = "normal"

    def predict(self, sequence):
        class_id = 1 if self.label == "fallen" else 0
        score = 0.90 if class_id == 1 else 0.95
        return [_Value(class_id)], [_Value(score)]


class _FakeExtractor:
    def __init__(self, feature_fn=None) -> None:
        self.feature_fn = feature_fn

    def extract(self, keypoints, bbox, frame_height, prev_cog_height=None):
        if self.feature_fn is not None:
            return self.feature_fn()
        return FeatureVectorV2(
            torso_angle=0.10,
            cog_height=0.50,
            vertical_velocity=0.0,
            bbox_aspect_ratio=0.50,
            keypoint_confidence=0.90,
            leg_angle=0.10,
            torso_visible=1.0,
            legs_visible=1.0,
        )


def _person(track_id: int, bbox: tuple[int, int, int, int]) -> SimpleNamespace:
    keypoints = np.zeros((17, 3), dtype=np.float32)
    keypoints[:, 0] = (bbox[0] + bbox[2]) / 2
    keypoints[:, 1] = (bbox[1] + bbox[3]) / 2
    keypoints[:, 2] = 1.0
    return SimpleNamespace(track_id=track_id, bbox=bbox, keypoints=keypoints)


class _FakeDetector:
    """A falls frames 0-39; B appears at 60 and falls at 70."""

    def __init__(self, classifier: _FakeClassifier) -> None:
        self.classifier = classifier

    def reset_tracker(self) -> None:
        pass

    def detect_frame(self, frame, frame_num: int):
        self.classifier.frame_num = frame_num
        if frame_num < 40:
            self.classifier.label = "normal" if frame_num < 10 else "fallen"
            return SimpleNamespace(persons=[_person(1, (20, 20, 100, 220))])
        if frame_num >= 60:
            self.classifier.label = "normal" if frame_num < 70 else "fallen"
            return SimpleNamespace(persons=[_person(2, (220, 20, 300, 220))])
        return SimpleNamespace(persons=[])


class _FakeMeta:
    width = 320
    height = 240
    fps = 10.0
    total_frames = 100
    duration_seconds = 10.0


class _FakeReader:
    def __init__(self, path):
        self.metadata = _FakeMeta()
        self.frame_num = 0

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc_val, exc_tb):
        return False

    def __iter__(self):
        return self

    def __next__(self):
        if self.frame_num >= 100:
            raise StopIteration
        result = (self.frame_num, np.zeros((240, 320, 3), dtype=np.uint8))
        self.frame_num += 1
        return result


class _FakeWriter:
    def __init__(self, *args, **kwargs):
        self.frames = []

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc_val, exc_tb):
        return False

    def write(self, frame):
        self.frames.append(frame)


class _RecordingHud:
    """Capture observations instead of drawing text in the pipeline test."""

    def __init__(self) -> None:
        self.frames: list[list] = []

    def reset(self) -> None:
        self.frames.clear()

    def draw(self, frame, observations, person_boxes=(), top_reserved=0, bottom_reserved=0):
        self.frames.append(list(observations))
        return frame


def _build_pipeline(
    hud_mode: str,
    extractor=None,
    quick_hint_config: QuickHintConfig | None = None,
    window_size: int = 3,
    hud_renderer=None,
) -> FallDetectionPipeline:
    classifier = _FakeClassifier()
    pipeline = object.__new__(FallDetectionPipeline)
    pipeline.device = "cpu"
    pipeline.detector = _FakeDetector(classifier)
    pipeline.lstm = classifier
    pipeline.class_names = classifier.class_names
    pipeline.feature_version = "v2"
    pipeline.feature_extractor = extractor or _FakeExtractor()
    pipeline.track_manager = TrackManager(window_size=window_size, stale_threshold=90)
    pipeline.person_resolver = LogicalPersonResolver(max_gap_frames=5)
    pipeline.incident_manager = FallIncidentManager()
    pipeline.fall_state_gate = FallStateGate()
    pipeline.confidence_threshold = 0.40
    pipeline.cooldown_frames = 90
    pipeline.alarm_lost_timeout_seconds = 10.0
    pipeline._interrupted = False
    pipeline.hud_mode = hud_mode
    pipeline.hud_renderer = hud_renderer or HudRenderer(hud_mode)
    pipeline.quick_hint_config = quick_hint_config or QuickHintConfig(enabled=False)
    pipeline.quick_hint = QuickHintProcessor(pipeline.quick_hint_config)
    return pipeline


@unittest.skipIf(
    _IMPORT_ERROR is not None,
    f"torch/OpenCV pipeline dependencies unavailable: {_IMPORT_ERROR}",
)
class PipelineHudRegressionTests(unittest.TestCase):
    def _run_pipeline(self, pipeline: FallDetectionPipeline) -> dict:
        with patch("src.pipeline.VideoReader", _FakeReader), patch(
            "src.pipeline.VideoWriter", _FakeWriter
        ):
            return pipeline.process_video(
                "synthetic.mp4",
                output_path="synthetic_out.mp4",
            )

    def _run(self, hud_mode: str) -> dict:
        return self._run_pipeline(_build_pipeline(hud_mode))

    def test_two_independent_falls_and_hud_switch_do_not_change_events(self):
        off_result = self._run("off")
        compact_result = self._run("compact")

        self.assertEqual(off_result["events"], compact_result["events"])
        self.assertEqual(off_result["summary"]["total_falls"], 2)
        self.assertEqual(compact_result["summary"]["total_falls"], 2)

        first, second = compact_result["events"]
        self.assertEqual(first["event_id"], 1)
        self.assertEqual(first["logical_person_id"], 1)
        self.assertEqual(first["start_frame"], 12)
        self.assertEqual(first["raw_track_ids"], [1])
        self.assertEqual(first["target_status"], "target_lost")

        # B is a different logical person and must not inherit A's start frame
        # or raw track IDs.
        self.assertEqual(second["event_id"], 2)
        self.assertEqual(second["logical_person_id"], 2)
        self.assertEqual(second["start_frame"], 72)
        self.assertEqual(second["raw_track_ids"], [2])
        self.assertNotIn(2, first["candidate_person_ids"])

    def test_quick_hint_before_window_and_formal_event_priority(self):
        def make_extractor():
            calls = {"count": 0}
            samples = [
                (0.50, 0.0),
                (0.52, 2.0),
                (0.60, 20.0),
                (0.72, 36.0),
            ]

            def feature_fn():
                index = calls["count"]
                calls["count"] += 1
                cog, torso = samples[index] if index < len(samples) else (0.72, 36.0)
                return FeatureVectorV2(
                    torso_angle=torso / 180.0,
                    cog_height=cog,
                    vertical_velocity=0.0,
                    bbox_aspect_ratio=0.50,
                    keypoint_confidence=0.90,
                    leg_angle=0.10,
                    torso_visible=1.0,
                    legs_visible=1.0,
                )

            return _FakeExtractor(feature_fn)

        hint_hud = _RecordingHud()
        hint_pipeline = _build_pipeline(
            "compact",
            extractor=make_extractor(),
            quick_hint_config=QuickHintConfig(
                enabled=True,
                display_seconds=1.2,
                release_seconds=0.4,
            ),
            window_size=10,
            hud_renderer=hint_hud,
        )
        hint_result = self._run_pipeline(hint_pipeline)

        no_hint_hud = _RecordingHud()
        no_hint_pipeline = _build_pipeline(
            "compact",
            extractor=make_extractor(),
            quick_hint_config=QuickHintConfig(enabled=False),
            window_size=10,
            hud_renderer=no_hint_hud,
        )
        no_hint_result = self._run_pipeline(no_hint_pipeline)

        off_hud = _RecordingHud()
        off_pipeline = _build_pipeline(
            "off",
            extractor=make_extractor(),
            quick_hint_config=QuickHintConfig(enabled=True),
            window_size=10,
            hud_renderer=off_hud,
        )
        off_result = self._run_pipeline(off_pipeline)

        # Toggling the hint and HUD off must not change formal events.
        self.assertEqual(hint_result["events"], no_hint_result["events"])
        self.assertEqual(hint_result["events"], off_result["events"])
        self.assertEqual(hint_result["summary"]["total_falls"], 2)
        self.assertEqual(hint_result["events"][0]["start_frame"], 12)
        self.assertEqual(off_hud.frames, [])

        observations = [item for frame in hint_hud.frames for item in frame]
        hinted = [item for item in observations if item.quick_hint_active]
        self.assertTrue(hinted)
        self.assertTrue(
            any(item.window_fill < item.window_capacity for item in hinted),
            "quick hint should appear before the LSTM window is full",
        )

        formal = [item for item in observations if item.formal_event]
        self.assertTrue(formal)
        self.assertTrue(all(not item.quick_hint_active for item in formal))


if __name__ == "__main__":
    unittest.main()
