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
    from src.fall_motion_gate import FallMotionGate, FallMotionGateConfig
    from src.fall_state import FallStateGate
    from src.feature_extraction_v2 import FeatureVectorV2
    from src.fall_candidate import FallCandidateManager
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


class _ScriptedPoseExtractor:
    """Pose scripted by the fake detector's current frame.

    ``mode`` decides which evidence the motion gate sees after the LSTM starts
    predicting a fall:
    - ``fall``: hips go down and the torso leaves vertical (real fall);
    - ``posture_only``: torso leaves vertical but the hips stay put (bending);
    - ``descent_only``: hips go down while the torso stays vertical (sitting).
    """

    FALL_START = {1: 10, 2: 70}

    def __init__(self, classifier: _FakeClassifier, mode: str = "fall") -> None:
        self.classifier = classifier
        self.mode = mode

    def extract(self, keypoints, bbox, frame_height, prev_cog_height=None):
        frame_num = self.classifier.frame_num
        fall_start = self.FALL_START.get(1 if frame_num < 50 else 2, 10)
        elapsed = max(0, frame_num - fall_start + 1)

        cog = 0.10
        torso_deg = 5.0
        if self.mode in ("fall", "descent_only"):
            cog = 0.10 + 0.06 * elapsed
        if self.mode in ("fall", "posture_only"):
            torso_deg = min(55.0, 5.0 + 12.0 * elapsed)

        return FeatureVectorV2(
            torso_angle=torso_deg / 180.0,
            cog_height=cog,
            vertical_velocity=0.0,
            bbox_aspect_ratio=0.50,
            keypoint_confidence=0.90,
            leg_angle=0.10,
            torso_visible=1.0,
            legs_visible=1.0,
        )


def _build_pipeline(
    hud_mode: str,
    extractor=None,
    quick_hint_config: QuickHintConfig | None = None,
    window_size: int = 3,
    hud_renderer=None,
    motion_gate_config: FallMotionGateConfig | None = None,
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
    # HUD/快提示回归用静态姿态，不产生任何位移，因此显式关闭时序动作门，
    # 让这些用例继续只验证“展示层开关不改变事件”的原语义。
    pipeline.motion_gate_config = motion_gate_config or FallMotionGateConfig(enabled=False)
    pipeline.motion_gate = FallMotionGate(pipeline.motion_gate_config)
    pipeline.confirmation_frames = pipeline.motion_gate.confirmation_frames
    pipeline.fall_state_gate = FallStateGate(
        confirmation_frames=pipeline.confirmation_frames
    )
    pipeline.confidence_threshold = 0.40
    pipeline.cooldown_frames = 90
    pipeline.alarm_lost_timeout_seconds = 10.0
    pipeline._interrupted = False
    pipeline.hud_mode = hud_mode
    pipeline.hud_renderer = hud_renderer or HudRenderer(hud_mode)
    pipeline.quick_hint_config = quick_hint_config or QuickHintConfig(enabled=False)
    pipeline.quick_hint = QuickHintProcessor(pipeline.quick_hint_config)
    pipeline.candidates = FallCandidateManager()
    pipeline.runtime_epoch = 0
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
        # 事件起点取「动作起点」：脚本姿态在第 3 帧首次同时满足下移+倾斜，
        # 因此 start_frame=3，而不是 LSTM 窗口填满后的确认帧 12。
        # 这正是修复“预热期冻结基准没接通”后应有的语义（方案 B01）。
        first = hint_result["events"][0]
        self.assertEqual(first["start_frame"], 3)
        self.assertLess(first["start_frame"], 10, "事件起点必须早于窗口填满")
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


    def test_motion_gate_blocks_posture_only_and_allows_real_displacement(self):
        """The motion gate must run before alarm creation and only pass with motion."""

        def run(mode: str) -> dict:
            pipeline = _build_pipeline(
                "compact",
                motion_gate_config=FallMotionGateConfig(
                    enabled=True, min_frames=3, com_drop_ratio=0.12
                ),
            )
            pipeline.feature_extractor = _ScriptedPoseExtractor(
                pipeline.detector.classifier, mode
            )
            return self._run_pipeline(pipeline)

        fall_result = run("fall")
        self.assertEqual(fall_result["summary"]["total_falls"], 2)
        self.assertEqual([event["start_frame"] for event in fall_result["events"]], [12, 72])
        self.assertTrue(fall_result["metadata"]["motion_gate_enabled"])
        self.assertEqual(fall_result["metadata"]["motion_gate_min_frames"], 3)
        self.assertEqual(fall_result["metadata"]["motion_gate_com_drop_ratio"], 0.12)

        # 只有姿态变化（躯干偏离竖直）而没有重心下移：不许产生任何事件。
        posture_only = run("posture_only")
        self.assertEqual(posture_only["events"], [])
        self.assertEqual(posture_only["summary"]["total_falls"], 0)

        # 只有重心下移（坐下）而躯干仍然竖直：同样不许产生任何事件。
        descent_only = run("descent_only")
        self.assertEqual(descent_only["events"], [])
        self.assertEqual(descent_only["summary"]["total_falls"], 0)


if __name__ == "__main__":
    unittest.main()
