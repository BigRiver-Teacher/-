"""Warm-up evidence: a fall that starts before the LSTM window is full.

Before the fix, ``pipeline`` handed ``track_manager.get_sequence()`` to the
candidate manager. That method returns ``None`` until 30 frames are buffered, so
``_motion_onset_baseline`` always bailed out and no MOTION_ONSET candidate could
ever exist during warm-up — the "keep the early evidence" path was dead code.

These tests drive ``_process_frame`` directly so the per-frame candidate state
is observable. They also pin the other half of the contract: the LSTM must still
only run on a complete window.

谁在什么条件下产生候选（这些用例的语义）：
- 快速跌倒（0.45s 内重心下移超过框高 20%）在窗口未满时即可建立 MOTION_ONSET；
- 只有姿态倾斜、重心不动（弯腰/坐下）不应建立候选；
- 模型确认后，事件起点取动作起点而不是 LSTM 的确认延迟帧。
"""

from __future__ import annotations

import sys
import unittest
from dataclasses import replace
from pathlib import Path
from types import SimpleNamespace

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))

_IMPORT_ERROR: Exception | None = None
try:
    import numpy as np

    from src.fall_candidate import FallCandidateManager
    from src.fall_motion_gate import FallMotionGate, FallMotionGateConfig
    from src.fall_state import FallStateGate
    from src.feature_extraction_v2 import FeatureVectorV2
    from src.incident_manager import FallIncidentManager
    from src.person_identity import LogicalPersonResolver
    from src.pipeline import FallDetectionPipeline, FrameContext
    from src.quick_hint import QuickHintConfig, QuickHintProcessor
    from src.track_manager import TrackManager
except ImportError as exc:  # pragma: no cover - depends on local env
    _IMPORT_ERROR = exc


WINDOW = 30
FPS = 10.0
HEIGHT = 240
# 第 0 帧站立；第 1 帧起跌倒。0.08/帧 ≈ 0.8 秒内走完整个画面高度，
# 与真实快速跌倒相当（0.45s 回看窗口内的下移量远超 20% 框高阈值）。
FALL_START = 1
COG_STEP = 0.08


class _CountingClassifier:
    class_names = {0: "normal", 1: "fallen"}

    def __init__(self) -> None:
        self.frame_num = 0
        self.label = "fallen"
        self.calls = 0
        self.sequence_lengths: list[int] = []

    def predict(self, sequence):
        self.calls += 1
        # 真实 _classify 传入的是 (1, 窗口, 特征) 的张量；这里记录帧数而不是 batch。
        if hasattr(sequence, "shape") and getattr(sequence, "dim", lambda: 0)() == 3:
            self.sequence_lengths.append(int(sequence.shape[1]))
        else:
            self.sequence_lengths.append(len(sequence))
        class_id = 1 if self.label == "fallen" else 0
        score = 0.90 if class_id == 1 else 0.95
        return [SimpleNamespace(item=lambda: class_id)], [
            SimpleNamespace(item=lambda: score)
        ]


class _Detector:
    def __init__(self, classifier: _CountingClassifier) -> None:
        self.classifier = classifier

    def reset_tracker(self) -> None:
        pass

    def detect_frame(self, frame, frame_num: int):
        self.classifier.frame_num = frame_num
        self.classifier.label = "normal" if frame_num < FALL_START else "fallen"
        keypoints = np.zeros((17, 3), dtype=np.float32)
        bbox = (20, 20, 100, 220)
        keypoints[:, 0] = (bbox[0] + bbox[2]) / 2
        keypoints[:, 1] = (bbox[1] + bbox[3]) / 2
        keypoints[:, 2] = 1.0
        return SimpleNamespace(
            persons=[SimpleNamespace(track_id=1, bbox=bbox, keypoints=keypoints)]
        )


class _ScriptedExtractor:
    """CoG descends fast from frame 1; torso leaves vertical from frame 1."""

    def __init__(self, classifier: _CountingClassifier) -> None:
        self.classifier = classifier

    def extract(self, keypoints, bbox, frame_height, prev_cog_height=None):
        frame_num = self.classifier.frame_num
        elapsed = max(0, frame_num - FALL_START + 1)
        cog = 0.10 if frame_num < FALL_START else min(0.85, 0.10 + COG_STEP * elapsed)
        torso_deg = 5.0 if frame_num < FALL_START else 45.0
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


def _build(gate_enabled: bool = True) -> tuple[FallDetectionPipeline, _CountingClassifier]:
    classifier = _CountingClassifier()
    pipeline = object.__new__(FallDetectionPipeline)
    pipeline.device = "cpu"
    pipeline.detector = _Detector(classifier)
    pipeline.lstm = classifier
    pipeline.class_names = classifier.class_names
    pipeline.feature_version = "v2"
    pipeline.feature_extractor = _ScriptedExtractor(classifier)
    pipeline.track_manager = TrackManager(window_size=WINDOW, stale_threshold=90)
    pipeline.person_resolver = LogicalPersonResolver(max_gap_frames=5)
    pipeline.incident_manager = FallIncidentManager()
    pipeline.motion_gate_config = FallMotionGateConfig(enabled=gate_enabled)
    pipeline.motion_gate = FallMotionGate(pipeline.motion_gate_config)
    pipeline.confirmation_frames = pipeline.motion_gate.confirmation_frames
    pipeline.fall_state_gate = FallStateGate(
        confirmation_frames=pipeline.confirmation_frames
    )
    pipeline.confidence_threshold = 0.40
    pipeline.cooldown_frames = 90
    pipeline.alarm_lost_timeout_seconds = 10.0
    pipeline._interrupted = False
    pipeline.hud_mode = "off"
    pipeline.hud_renderer = SimpleNamespace(
        reset=lambda: None,
        draw=lambda frame, *a, **kw: frame,
    )
    pipeline.quick_hint_config = QuickHintConfig(enabled=False)
    pipeline.quick_hint = QuickHintProcessor(pipeline.quick_hint_config)
    pipeline.candidates = FallCandidateManager()
    pipeline.runtime_epoch = 0
    return pipeline, classifier


@unittest.skipIf(_IMPORT_ERROR is not None, f"依赖缺失: {_IMPORT_ERROR}")
class PrewarmEvidenceTest(unittest.TestCase):
    def _frames(self, pipeline, classifier, count: int):
        """Run frames one by one, yielding (frame_num, candidate, lstm_calls)."""
        ctx = FrameContext(
            fps=FPS, width=320, height=HEIGHT, total_frames=count, draw_enabled=False
        )
        for frame_num in range(count):
            pipeline._process_frame(
                np.zeros((HEIGHT, 320, 3), dtype=np.uint8), frame_num, ctx
            )
            yield frame_num, pipeline.candidates.get(1), classifier.calls

    def test_candidate_is_created_before_window_is_full(self):
        pipeline, classifier = _build()
        onset = None
        for frame_num, candidate, lstm_calls in self._frames(
            pipeline, classifier, WINDOW - 1
        ):
            if lstm_calls:
                self.assertGreaterEqual(
                    frame_num, WINDOW - 1, "窗口未满时 LSTM 不应被调用"
                )
            if candidate is not None and onset is None:
                onset = candidate.onset_frame
                self.assertEqual(candidate.source, "MOTION_ONSET")
                self.assertEqual(candidate.baseline_frame, 0)

        self.assertIsNotNone(onset, "预热期必须能创建动作起点候选（原实现恒为 0）")
        self.assertLess(onset, WINDOW)
        # 站立帧 + 2 帧最小历史即可判定：候选应在最初几帧内建立。
        self.assertLessEqual(onset, 6)
        self.assertEqual(classifier.calls, 0, "预热期不应有任何 LSTM 推理")

    def test_prewarm_candidate_promotes_once_lstm_confirms(self):
        pipeline, classifier = _build()
        onset = None
        for frame_num, candidate, _ in self._frames(pipeline, classifier, 40):
            if candidate is not None and candidate.source == "MOTION_ONSET":
                onset = candidate.onset_frame
            if frame_num == WINDOW - 1:
                self.assertIsNotNone(candidate, "窗口填满时预热候选仍应存活")

        events = pipeline.incident_manager.all_incidents
        self.assertEqual(len(events), 1, "快速跌倒必须在模型确认后晋级为事件")
        self.assertIsNotNone(onset)
        # 事件起点取动作起点，而不是 LSTM 的确认延迟帧。
        self.assertEqual(events[0].start_frame, onset)
        self.assertLess(events[0].start_frame, WINDOW)
        # LSTM 输入契约不变：每一次推理都必须收到完整窗口。
        self.assertTrue(classifier.sequence_lengths)
        self.assertEqual(set(classifier.sequence_lengths), {WINDOW})

    def test_live_motion_warning_comes_from_measured_movement_before_confirmation(self):
        from camera_stream_service import CameraSession
        from test_camera_stream import config

        for action in ('fast_descent', 'bend', 'sit'):
            with self.subTest(action=action):
                pipeline, classifier = _build()
                pipeline.quick_hint_config = QuickHintConfig()
                pipeline.quick_hint = QuickHintProcessor(pipeline.quick_hint_config)
                pipeline.reset_runtime()
                session = CameraSession(pipeline, dict(config(), analysis_fps=FPS), lambda: None)
                original = pipeline.feature_extractor.extract

                def extract(*args, **kwargs):
                    pose = original(*args, **kwargs)
                    if action == 'bend':
                        return replace(pose, cog_height=.1)
                    if action == 'sit':
                        return replace(pose, torso_angle=5 / 180)
                    return pose

                pipeline.feature_extractor.extract = extract
                image = np.zeros((HEIGHT, 320, 3), dtype=np.uint8)
                for tick in range(37):
                    analysis = pipeline.analyze_frame(image, session_id=session.id, frame_id=tick,
                        source_pts_ns=round(tick * 1e9 / FPS), fps=FPS)
                    session._record_detection_events(analysis)
                status = session.snapshot()
                if action == 'fast_descent':
                    warning, = status['suspected_events']
                    formal, = status['events']
                    self.assertLess(warning['warning_frame'], WINDOW)
                    self.assertLess(warning['warning_frame'], formal['confirmed_frame'])
                    self.assertEqual(warning['episode_id'], formal['episode_id'])
                    self.assertNotIn('confidence', warning)
                else:
                    self.assertEqual(status['suspected_events'], [])
                    self.assertEqual(status['events'], [])

    def test_earliest_full_confirmation_on_floor_and_no_first_alarm_on_rise(self):
        for recovering in (False, True):
            with self.subTest(recovering=recovering):
                pipeline, classifier = _build()
                pipeline.reset_runtime()
                original = pipeline.feature_extractor.extract

                def extract(*args, **kwargs):
                    features = original(*args, **kwargs)
                    tick = classifier.frame_num
                    # In the recovery scenario the first three LSTM outputs
                    # are still FALL while the same tracked person is rising.
                    rise = (0.81, 0.72, 0.61)
                    if recovering and 29 <= tick <= 31:
                        return replace(features, cog_height=rise[tick - 29])
                    if tick >= 32:
                        return replace(features, cog_height=0.50, torso_angle=5.0 / 180)
                    return features

                pipeline.feature_extractor.extract = extract
                confirmations = []
                observed_fall_labels = []
                image = np.zeros((HEIGHT, 320, 3), dtype=np.uint8)
                for tick in range(37):
                    analysis = pipeline.analyze_frame(image, session_id='recovery',
                        frame_id=tick, source_pts_ns=int(tick * 1e9 / FPS), fps=FPS)
                    confirmations.extend((event["start_frame"], event["confirmed_frame"])
                                         for event in analysis.new_events)
                    if any(person.confirmed_event_id is not None for person in analysis.persons):
                        observed_fall_labels.append(tick)
                if recovering:
                    self.assertEqual(confirmations, [])
                    self.assertEqual(observed_fall_labels, [])
                else:
                    self.assertEqual(len(confirmations), 1)
                    onset, confirmed = confirmations[0]
                    self.assertLess(onset, WINDOW)
                    self.assertEqual(confirmed, WINDOW + 1)
                    self.assertEqual(observed_fall_labels[0], confirmed)

    def test_normal_gesture_without_descent_creates_no_candidate(self):
        pipeline, classifier = _build()

        def static_feature(*_args, **_kwargs):
            return FeatureVectorV2(
                torso_angle=45.0 / 180.0,
                cog_height=0.10,
                vertical_velocity=0.0,
                bbox_aspect_ratio=0.50,
                keypoint_confidence=0.90,
                leg_angle=0.10,
                torso_visible=1.0,
                legs_visible=1.0,
            )

        pipeline.feature_extractor.extract = static_feature
        for _ in self._frames(pipeline, classifier, WINDOW - 1):
            pass
        self.assertIsNone(
            pipeline.candidates.get(1), "只有姿态倾斜、重心未下移不应建立候选"
        )

    def test_gate_disabled_still_finds_the_early_start(self):
        pipeline, classifier = _build(gate_enabled=False)
        onset = None
        for _, candidate, _ in self._frames(pipeline, classifier, 40):
            if candidate is not None and candidate.source == "MOTION_ONSET":
                onset = candidate.onset_frame

        events = pipeline.incident_manager.all_incidents
        self.assertEqual(len(events), 1)
        # 门关闭时事件起点同样不晚于窗口，行为不能被开关改变。
        self.assertLess(events[0].start_frame, WINDOW)
        self.assertEqual(events[0].start_frame, onset)


if __name__ == "__main__":
    unittest.main()
