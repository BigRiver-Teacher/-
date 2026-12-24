"""End-to-end fall detection pipeline: video → annotated output + JSON log."""

import json
import logging
import signal
import threading
import time
from contextlib import ExitStack
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path

import numpy as np
import torch
from tqdm import tqdm

from models.fall_detector import FallDetector
from src.detector import PersonDetector
from src.fall_candidate import (
    VERDICT_ELIGIBLE,
    FallCandidateConfig,
    FallCandidateManager,
)
from src.fall_motion_gate import FallMotionGate, FallMotionGateConfig
from src.fall_state import FallStateGate
from src.feature_extraction import FeatureExtractor
from src.feature_extraction_v2 import FeatureExtractorV2
from src.hud import (
    HudObservation,
    HudRenderer,
    features_from_vector,
    normalize_hud_mode,
    resolve_status,
    status_color,
)
from src.model_config import resolve_model_config
from src.incident_manager import FallIncidentManager
from src.person_identity import LogicalPersonResolver, PersonObservation
from src.quick_hint import INACTIVE, QuickHintConfig, QuickHintProcessor
from src.track_manager import TrackManager
from src.utils import (
    COLOR_GREEN,
    COLOR_ORANGE,
    COLOR_RED,
    draw_alert,
    draw_bbox,
    draw_skeleton,
    draw_status_bar,
)
from src.video_io import VideoReader, VideoWriter, format_timestamp

logger = logging.getLogger(__name__)


@dataclass
class FrameContext:
    """Per-run state the frame loop mutates.

    Keeping it explicit is what lets a live segment reuse the exact same
    ``_process_frame`` code path as a whole file without hidden globals.
    """

    fps: float
    width: int
    height: int
    total_frames: int
    draw_enabled: bool
    unique_people: set[int] = field(default_factory=set)
    falls_detected: int = 0
    # live 会话把源视频相对毫秒映射到展示层；文件检测保持 0。
    source_offset_ms: float = 0.0


@dataclass(frozen=True)
class PersonAnalysis:
    logical_person_id: int
    raw_track_id: int
    bbox: tuple
    keypoints: np.ndarray
    model_state: str | None
    confidence: float | None
    confirmed_event_id: int | None
    display_state: str
    window_progress: tuple[int, int]
    motion_warning: bool = False
    motion_warning_evidence: bool = False
    observed_normal: bool = False

    @property
    def visible_flags(self):
        return self.keypoints[:, 2] >= .5


@dataclass(frozen=True)
class FrameAnalysis:
    session_id: str
    frame_id: int
    capture_pts_ns: int
    inference_done_ns: int
    epoch: int
    persons: tuple[PersonAnalysis, ...]
    new_events: tuple[dict, ...]
    updated_events: tuple[dict, ...]
    window_progress: int
    continuity_state: str

# State colors
STATE_COLORS = {
    "normal": COLOR_GREEN,
    "falling": COLOR_RED,
    "fallen": COLOR_ORANGE,
}


def _label_scale(scale: float) -> float:
    """Keep person labels readable without growing with high-resolution frames."""
    return min(float(scale), 1.0)


def _identity_is_confirmed(
    raw_track_id: int,
    logical_ids: dict[int, int],
    ambiguous_raw_ids: set[int],
) -> bool:
    """Return whether a detection can safely inherit a person's history."""
    return raw_track_id in logical_ids and raw_track_id not in ambiguous_raw_ids


def _fall_label_is_allowed(
    person_id: int, incident_person_id: int, target_status: str
) -> bool:
    """Only draw FALLEN on the confirmed target of an active event."""
    return person_id == incident_person_id and target_status in {
        "target_observed",
        "target_reconnected",
    }


class FallDetectionPipeline:
    """Full pipeline: video → YOLO detection → tracking → features → LSTM → output."""

    def __init__(
        self,
        yolo_model: str = "yolo11n-pose.pt",
        lstm_checkpoint: str = "models/checkpoints/best.pth",
        device: str | None = None,
        confidence_threshold: float = 0.40,
        cooldown_frames: int = 90,
        tracker_config: str = "configs/botsort.yaml",
        hud_mode: str = "compact",
        quick_hint_config: QuickHintConfig | None = None,
        motion_gate_config: FallMotionGateConfig | None = None,
        candidate_config: FallCandidateConfig | None = None,
    ):
        if device is None:
            self.device = "cuda" if torch.cuda.is_available() else "cpu"
        else:
            self.device = device

        logger.info(f"Initializing pipeline on {self.device}...")

        # YOLO detector
        self.detector = PersonDetector(
            model_name=yolo_model,
            device=self.device,
            confidence_threshold=0.3,
            tracker_config=tracker_config,
        )

        # LSTM classifier and feature extractor must agree on checkpoint width.
        ckpt = torch.load(lstm_checkpoint, map_location=self.device, weights_only=False)
        feature_version, input_size, self.class_names = resolve_model_config(ckpt)
        self.lstm = FallDetector(input_size=input_size, num_classes=len(self.class_names))
        self.lstm.load_state_dict(ckpt["model_state_dict"])
        self.lstm.to(self.device)
        self.lstm.eval()
        logger.info(f"LSTM loaded from {lstm_checkpoint}")

        # Feature extraction
        self.feature_version = feature_version
        self.feature_extractor = FeatureExtractorV2() if feature_version == "v2" else FeatureExtractor()
        self.track_manager = TrackManager(window_size=30, stale_threshold=90)
        self.person_resolver = LogicalPersonResolver(max_gap_frames=60)
        self.incident_manager = FallIncidentManager()

        # Settings
        self.confidence_threshold = confidence_threshold
        self.cooldown_frames = cooldown_frames
        # HUD is a presentation layer; changing it must not change decisions.
        self.hud_mode = normalize_hud_mode(hud_mode)
        self.hud_renderer = HudRenderer(self.hud_mode)
        self.quick_hint_config = quick_hint_config or QuickHintConfig()
        self.quick_hint = QuickHintProcessor(self.quick_hint_config)

        # 报警前的“时序动作 + 位置变化”校验门：躯干阈值复用快提示的既有常量，
        # 不新增数值；关闭时确认门回到改造前的默认 3 帧。
        self.motion_gate_config = motion_gate_config or FallMotionGateConfig.from_env(
            torso_threshold_deg=self.quick_hint_config.torso_change_threshold_deg
        )
        self.motion_gate = FallMotionGate(self.motion_gate_config)
        self.confirmation_frames = self.motion_gate.confirmation_frames
        self.fall_state_gate = FallStateGate(
            confirmation_frames=self.confirmation_frames
        )

        # 候选证据管理：动作起点前冻结重心基准 + 固定期限 + 正常释放。
        self.candidates = FallCandidateManager(
            candidate_config or FallCandidateConfig.from_env(
                descent_threshold=self.quick_hint_config.descent_threshold,
                torso_threshold_deg=self.quick_hint_config.torso_change_threshold_deg,
                motion_lookback_seconds=self.quick_hint_config.lookback_seconds,
                motion_min_history_seconds=self.quick_hint_config.min_history_seconds,
            )
        )

        # State
        self._interrupted = False
        self.runtime_epoch = 0
        self.alarm_lost_timeout_seconds = 10.0

    def reset_runtime(self, *, epoch: int = 0) -> None:
        """Clear every cross-frame state while keeping the loaded models.

        ``process_video`` calls this once per file. The live session service
        calls it when a session starts and again whenever continuity breaks
        (source-time gap, fps or resolution change), so a reset never implies a
        model reload and never leaks one interval's identities into the next.
        """
        self._interrupted = False
        self.runtime_epoch = epoch
        self._live_video_format = None
        self.track_manager.reset()
        self.person_resolver.reset()
        self.incident_manager.reset()
        self.fall_state_gate = FallStateGate(
            confirmation_frames=self.confirmation_frames
        )
        self.hud_renderer.reset()
        self.quick_hint.reset()
        self.candidates.reset()
        self.detector.reset_tracker()
        self._motion_suppressed_logged: dict[int, str] = {}
        self._stream_mode = False

    def process_video(
        self,
        input_path: str | Path,
        output_path: str | Path | None = None,
        json_path: str | Path | None = None,
        *,
        handle_signals: bool = False,
    ) -> dict:
        """Process a video file for fall detection.

        Args:
            input_path: Path to input video.
            output_path: Path for annotated output video (None to skip).
            json_path: Path for JSON event log (None to skip).

        Returns:
            Dict with events, summary, and metadata.
        """
        input_path = Path(input_path)
        self.reset_runtime()

        # Setup signal handler for graceful Ctrl+C
        # signal 只能在主线程安装：异步检测运行在线程池里，
        # 硬安装会抛 "signal only works in main thread"，故非主线程时跳过。
        install_signal_handler = handle_signals and threading.current_thread() is threading.main_thread()
        original_handler = signal.getsignal(signal.SIGINT) if install_signal_handler else None
        original_term_handler = signal.getsignal(signal.SIGTERM) if install_signal_handler else None
        if install_signal_handler:
            signal.signal(signal.SIGINT, self._handle_interrupt)
            signal.signal(signal.SIGTERM, self._handle_interrupt)

        start_time = time.time()
        # 逐帧统计在 FrameContext 里；这里保留一个引用供结果汇总使用。
        ctx: FrameContext | None = None

        try:
            # ExitStack 保证 VideoWriter 在任何异常路径下都会被 __exit__ 释放；
            # 手动 __enter__/__exit__ 会在推理抛错时留下未关闭的句柄和损坏的 mp4。
            with VideoReader(input_path) as reader, ExitStack() as stack:
                meta = reader.metadata
                writer = None

                if output_path:
                    output_path = Path(output_path)
                    writer = VideoWriter(output_path, meta.width, meta.height, meta.fps)
                    stack.enter_context(writer)

                # All drawing is skipped when no annotated video is requested.
                draw_enabled = writer is not None

                logger.info(
                    f"Processing {input_path.name}: "
                    f"{meta.width}x{meta.height} @ {meta.fps:.1f}fps, "
                    f"{meta.total_frames} frames ({meta.duration_seconds:.1f}s)"
                )

                ctx = FrameContext(
                    fps=meta.fps,
                    width=meta.width,
                    height=meta.height,
                    total_frames=meta.total_frames,
                    draw_enabled=writer is not None,
                )
                for frame_num, frame in tqdm(
                    reader, total=meta.total_frames, desc="Processing"
                ):
                    if self._interrupted:
                        logger.info("Interrupted by user, saving partial output...")
                        break
                    self._process_frame(frame, frame_num, ctx)
                    # 标注视频必须逐帧写回：_process_frame 只改 frame 像素，
                    # 不持有 writer（reader/writer 的归属在调用方）。
                    if writer:
                        writer.write(frame)

                    # Periodic cleanup
                    if frame_num % 100 == 0:
                        self.track_manager.cleanup(frame_num)

        finally:
            if install_signal_handler:
                signal.signal(signal.SIGINT, original_handler)
                signal.signal(signal.SIGTERM, original_term_handler)

        processing_time = time.time() - start_time

        # Build result
        result = {
            "metadata": {
                "input_file": str(input_path),
                "processing_date": datetime.now().isoformat(),
                "model_version": "1.0",
                "hud_mode": self.hud_mode,
                "fast_hint_enabled": self.quick_hint_config.enabled,
                "motion_gate_enabled": self.motion_gate_config.enabled,
                "motion_gate_min_frames": self.motion_gate_config.min_frames,
                "motion_gate_com_drop_ratio": self.motion_gate_config.com_drop_ratio,
                "confidence_threshold": self.confidence_threshold,
                "video_fps": meta.fps,
                "video_duration": format_timestamp(meta.total_frames, meta.fps),
                "total_frames": meta.total_frames,
                "resolution": f"{meta.width}x{meta.height}",
            },
            "events": [
                incident.to_dict(meta.fps) for incident in self.incident_manager.all_incidents
            ],
            "summary": {
                "total_falls": len(self.incident_manager.all_incidents),
                "persons_tracked": len(ctx.unique_people) if ctx is not None else 0,
                "processing_time_seconds": round(processing_time, 1),
                "interrupted": self._interrupted,
            },
        }

        # Save JSON
        if json_path:
            json_path = Path(json_path)
            json_path.parent.mkdir(parents=True, exist_ok=True)
            with open(json_path, "w") as f:
                json.dump(result, f, indent=2)
            logger.info(f"Event log saved to {json_path}")

        # Print summary
        logger.info(f"\n{'='*60}")
        logger.info("RESULTS")
        logger.info(f"{'='*60}")
        logger.info(f"Falls detected: {len(self.incident_manager.all_incidents)}")
        logger.info(f"People tracked: {len(ctx.unique_people) if ctx is not None else 0}")
        logger.info(f"Processing time: {processing_time:.1f}s")
        if output_path:
            logger.info(f"Output video: {output_path}")
        if json_path:
            logger.info(f"Event log: {json_path}")

        return result

    def process_segment(
        self,
        input_path: str | Path,
        *,
        frame_offset: int = 0,
        output_path: str | Path | None = None,
    ) -> dict:
        """Process one segment while **keeping** cross-segment state.

        This is the live-camera entry point. Unlike :meth:`process_video` it does
        not reset the tracker, the logical-person resolver, the LSTM window, the
        incident manager or the candidate evidence, so consecutive slices of one
        continuous recording behave like a single long video.

        The caller owns continuity: it must call :meth:`reset_runtime` when a
        session starts and again whenever the source timeline breaks (dropped
        slice, fps/resolution change). ``frame_offset`` is the session-global
        index of this segment's first frame, keeping the LSTM window and every
        frame-based lifetime monotonic across slices.
        """
        input_path = Path(input_path)
        # 不在这里重置 self._interrupted：live 会话的取消标志由服务端设置，
        # 逐帧循环会检查它；文件入口通过 reset_runtime 清零。
        first_new_incident = len(self.incident_manager.all_incidents)
        segment_first_frame = frame_offset

        with VideoReader(input_path) as reader, ExitStack() as stack:
            meta = reader.metadata
            expected_fps = getattr(self, "live_expected_fps", meta.fps)
            actual_format = (meta.fps, meta.width, meta.height)
            if abs(meta.fps - expected_fps) > 0.01:
                raise ValueError("Live segment FPS changed; restart the session with the new FPS")
            previous_format = getattr(self, "_live_video_format", None)
            if previous_format is not None and actual_format != previous_format:
                raise ValueError("Live segment resolution changed; continuity must be reset")
            self._live_video_format = actual_format
            writer = None
            if output_path:
                output_path = Path(output_path)
                writer = VideoWriter(output_path, meta.width, meta.height, meta.fps)
                stack.enter_context(writer)

            ctx = FrameContext(
                fps=meta.fps,
                width=meta.width,
                height=meta.height,
                total_frames=meta.total_frames,
                draw_enabled=writer is not None,
            )

            for local_num, frame in reader:
                if self._interrupted:
                    break
                frame_num = frame_offset + local_num
                self._process_frame(frame, frame_num, ctx)
                if writer:
                    writer.write(frame)
                if frame_num % 100 == 0:
                    self.track_manager.cleanup(frame_num)

        all_incidents = self.incident_manager.all_incidents
        return {
            "metadata": {
                "input_file": str(input_path),
                "video_fps": meta.fps,
                "resolution": f"{meta.width}x{meta.height}",
                "total_frames": meta.total_frames,
                "frame_offset": frame_offset,
            },
            # 本段新建或更新的快照（end_frame 落在本段内）
            "events": [
                incident.to_dict(meta.fps)
                for incident in all_incidents
                if incident.end_frame >= segment_first_frame
                or incident in all_incidents[first_new_incident:]
            ],
            # 本段首次确认的事件
            "new_events": [
                incident.to_dict(meta.fps) for incident in all_incidents[first_new_incident:]
            ],
            "summary": {
                "segment_new_falls": len(all_incidents) - first_new_incident,
                "session_total_falls": len(all_incidents),
                "persons_tracked": len(ctx.unique_people),
                "interrupted": self._interrupted,
            },
        }

    def analyze_frame(self, frame, *, session_id, frame_id, source_pts_ns, fps):
        """Analyze an actual source observation without touching its pixels.

        Rules use source-time ticks; omitted samples never become fake LSTM
        observations. The stream owner resets runtime after a continuity gap.
        """
        h, w = frame.shape[:2]
        self._stream_mode = True
        ctx = FrameContext(fps, w, h, 0, False)
        # Nanosecond truncation of an exact sampling boundary must not turn
        # observation 1 into tick 0 (e.g. int(1e9 / 12)).
        tick = int(source_pts_ns * fps / 1e9 + 1e-6)
        self.track_manager.cleanup(tick)
        # Live sessions retain only bounded recent identity/event history.
        resolver = self.person_resolver
        resolver._persons = {pid: p for pid, p in resolver._persons.items()
                             if tick - p.last_seen_frame <= resolver.max_gap_frames}
        resolver._raw_to_person = {rid: pid for rid, pid in resolver._raw_to_person.items()
                                   if pid in resolver._persons}
        # A stable logical person can acquire many raw IDs during a long run.
        resolver._raw_to_person = dict(list(resolver._raw_to_person.items())[-2048:])
        for person in resolver._persons.values():
            if len(person.raw_track_ids) > 128:
                person.raw_track_ids = set(sorted(person.raw_track_ids)[-128:])
        keep = set(resolver._persons)
        self._motion_suppressed_logged = {pid: reason for pid, reason in
            self._motion_suppressed_logged.items() if pid in keep}
        self.candidates._release_log = {pid: reason for pid, reason in
            self.candidates._release_log.items() if pid in keep}
        incidents = self.incident_manager
        incidents.all_incidents[:] = incidents.all_incidents[-128:]
        retained = {i.event_id for i in incidents.all_incidents}
        incidents._by_person = {pid: i for pid, i in incidents._by_person.items()
            if i.event_id in retained and tick - i.last_seen_frame <= fps * 10}
        before = len(self.incident_manager.all_incidents)
        persons = self._process_frame(frame, tick, ctx)
        events = tuple(i.to_dict(fps) for i in self.incident_manager.all_incidents)
        progress = min((p.window_progress[0] for p in persons), default=0)
        return FrameAnalysis(
            session_id, frame_id, source_pts_ns, time.monotonic_ns(),
            self.runtime_epoch, tuple(persons), events[before:], events,
            progress, "ready" if not persons or progress >= self.track_manager.window_size else "warming",
        )

    @staticmethod
    def render_frame(frame, analysis):
        """Pure presentation: read a snapshot, never query live model state."""
        if analysis is None:
            return frame
        for person in analysis.persons:
            color = STATE_COLORS.get(person.display_state, COLOR_GREEN)
            if person.motion_warning:
                color = COLOR_ORANGE
            draw_skeleton(frame, person.keypoints, color=color,
                          confidence_threshold=0.5, bbox=person.bbox)
            draw_bbox(frame, person.bbox, color=color)
            if person.motion_warning:
                label = f"P:{person.logical_person_id} MOTION WARNING"
            elif person.model_state is None:
                label = f"P:{person.logical_person_id} WARMING {person.window_progress[0]}/{person.window_progress[1]}"
            else:
                label = f"P:{person.logical_person_id} {person.display_state.upper()}"
            FallDetectionPipeline._draw_label_scaled(
                frame, person.bbox, label, color, person.display_state, 1.0)
        return frame

    def _process_frame(
        self,
        frame,
        frame_num: int,
        ctx: "FrameContext",
    ) -> list[PersonAnalysis]:
        """Process one frame end to end; shared by files and live segments.

        The caller owns the video reader/writer, so a live segment and a whole
        file run exactly the same detection / tracking / gate / candidate / HUD
        code path. No reset happens here.
        """
        # 1. Detect + Track
        frame_result = self.detector.detect_frame(frame, frame_num)
        observations = [
            PersonObservation(person.track_id, person.bbox, person.keypoints)
            for person in frame_result.persons
            if person.track_id >= 0
        ]
        visible_boxes = [
            person.bbox
            for person in frame_result.persons
            if person.track_id >= 0
        ]
        logical_ids = self.person_resolver.resolve_frame(observations, frame_num)
        ambiguous_raw_ids = self.person_resolver.ambiguous_raw_ids

        # 2. Extract features + classify per person
        active_person_ids = set()
        hud_observations: list[HudObservation] = []
        structured_persons = []
        for person in frame_result.persons:
            if person.track_id < 0:
                continue

            raw_track_id = person.track_id
            scale = max(ctx.height / 720, 1.0)
            if not _identity_is_confirmed(
                raw_track_id, logical_ids, ambiguous_raw_ids
            ):
                if ctx.draw_enabled:
                    self._draw_label_scaled(
                        frame,
                        person.bbox,
                        "TARGET UNCERTAIN",
                        COLOR_ORANGE,
                        "normal",
                        scale,
                    )
                continue

            person_id = logical_ids[raw_track_id]
            active_person_ids.add(person_id)
            ctx.unique_people.add(person_id)

            if getattr(self, '_stream_mode', False):
                track = self.track_manager.tracks.get(person_id)
                if track and frame_num - track.last_seen_frame > 2.5:
                    self.track_manager.tracks.pop(person_id)
                    self.candidates.take(person_id)
                    self.quick_hint.clear(person_id)
                    self.fall_state_gate.discard_missing(set(self.track_manager.tracks))

            # Extract features
            prev_cog = self.track_manager.get_prev_cog_height(person_id)
            features = self.feature_extractor.extract(
                person.keypoints, person.bbox, ctx.height, prev_cog
            )
            self.track_manager.update(person_id, features, frame_num)

            # Reuse the same motion clue for live warnings and rendered files.
            # It has no effect on the model or formal confirmation gate.
            quick_hint_status = INACTIVE
            if self.quick_hint_config.enabled and (
                getattr(self, "_stream_mode", False) or (ctx.draw_enabled and self.hud_mode != "off")
            ):
                quick_hint_status = self.quick_hint.update(
                    person_id,
                    features,
                    frame_num,
                    ctx.fps,
                    self.feature_version,
                )

            # Keep the raw LSTM result separate from the gate's
            # display state. The HUD must show the predicted
            # class's own score, not a normal score relabelled as
            # a fall probability.
            raw_state: str | None = None
            raw_score: float | None = None
            state = "normal"
            conf = 0.0
            seq = self.track_manager.get_sequence(person_id)
            if seq is not None:
                raw_state, raw_score = self._classify(seq)
                state, conf = raw_state, raw_score
            # 预热期（窗口未满）LSTM 不能跑，但候选证据必须能看到已观测的帧：
            # 否则“第 1 帧就跌倒、第 30 帧后才开始分类”的快速跌倒永远没有
            # 动作起点基准，动作门开启时会被整段抑制。
            evidence_seq, evidence_validity = self.track_manager.get_partial_sequence_with_validity(person_id)
            # Only above-threshold fall predictions count toward confirmation.
            if state in ("falling", "fallen") and conf < self.confidence_threshold:
                state, conf = "normal", 0.0

            decision = self.fall_state_gate.update(person_id, state, conf)
            state = decision.display_state
            if state == "normal":
                conf = 0.0
            self.track_manager.set_classification(person_id, state, conf)

            # 候选证据更新必须排在本帧“是否新建事件”之前：
            # 恢复正常的最后一帧要能先取消旧候选，否则仍可能补建误报。
            # 期限、正常释放、动作起点冻结基准都在管理器内部完成。
            verdict = self.candidates.observe(
                person_id=person_id,
                frame_num=frame_num,
                fps=ctx.fps,
                sequence=evidence_seq,
                sequence_cog_validity=evidence_validity,
                bbox=person.bbox,
                frame_height=ctx.height,
                features=features,
                cog_valid=bool(getattr(features, "cog_valid", True)),
                raw_state=raw_state,
                raw_score=raw_score,
                confidence_threshold=self.confidence_threshold,
                confirmation_count=decision.confirmation_count,
                confirmation_required=decision.confirmation_required,
                has_incident=self.incident_manager.has_incident(person_id),
                feature_version=self.feature_version,
            )

            # Handle fall events
            incident = None
            if state in ("falling", "fallen") and conf >= self.confidence_threshold:
                # 报警前置校验：除确认门帧数外，还要求时序上真的发生了
                # “重心向下位移 + 躯干偏离竖直”。门不通过时不创建事件、
                # 不推进 incident，HUD 沿用既有中性显示（本门不改 HUD）。
                # 候选已冻结动作前基准时用它评估，避免窗口滚动导致证据丢失。
                frozen_baseline = (
                    verdict.baseline_cog
                    if verdict.kind == VERDICT_ELIGIBLE
                    else None
                )
                motion_decision = self.motion_gate.evaluate(
                    features=features,
                    sequence=self._valid_motion_sequence(evidence_seq, evidence_validity),
                    bbox=person.bbox,
                    frame_height=ctx.height,
                    confirmation_count=decision.confirmation_count,
                    feature_version=self.feature_version,
                    frozen_baseline_cog=frozen_baseline,
                )
                # 已经建立的事件保持连续性：门只拦截“新建事件”，
                # 避免真实跌倒的事件中途丢标签、end_frame 提前冻结。
                if motion_decision.allowed or self.incident_manager.has_incident(
                    person_id
                ):
                    # 候选晋级时用候选记录的事件起点：
                    # MOTION_ONSET 取动作起点，MODEL_FALL 取首次确认帧，
                    # 让快速跌倒的 onset 不被 LSTM 的确认延迟吃掉。
                    start_frame = frame_num
                    if (
                        verdict.kind == VERDICT_ELIGIBLE
                        and verdict.candidate is not None
                        and verdict.candidate.event_start_frame <= frame_num
                    ):
                        start_frame = verdict.candidate.event_start_frame
                    incident = self._handle_fall_event(
                        person_id, raw_track_id, frame_num, state, conf, ctx.fps,
                        event_start_frame=start_frame,
                    )
                    if verdict.kind == VERDICT_ELIGIBLE:
                        promoted = self.candidates.take(person_id)
                        logger.info(
                            f"跌倒候选晋级: Person {person_id} "
                            f"source={promoted.source if promoted else '?'} "
                            f"onset_frame={start_frame} "
                            f"confirmed_frame={frame_num} "
                            f"com_drop={motion_decision.com_drop_ratio:.3f} "
                            f"baseline={motion_decision.baseline_source}"
                        )
                    ctx.falls_detected = len(self.incident_manager.all_incidents)
                else:
                    # 同一人只在“抑制原因变化”时记一条，避免逐帧刷屏
                    if self._motion_suppressed_logged.get(person_id) != motion_decision.reason:
                        self._motion_suppressed_logged[person_id] = motion_decision.reason
                        logger.info(
                            f"报警被时序动作门抑制: Person {person_id} "
                            f"frame {frame_num} reason={motion_decision.reason} "
                            f"com_drop={motion_decision.com_drop_ratio:.3f}"
                            f"/{motion_decision.com_drop_required:.3f} "
                            f"recent_com_rise={motion_decision.com_rise_ratio:.3f} "
                            f"torso={motion_decision.torso_deviation_deg}/"
                            f"{motion_decision.torso_required_deg} "
                            f"window={motion_decision.window_frames} "
                            f"baseline={motion_decision.baseline_source}"
                        )
                    # 证据不足时的候选由 FallCandidateManager 按固定期限保存，
                    # 不再用“整段存活”的本地元组，避免旧动作被后来的动作激活。

                if incident is None:
                    # 展示层不登记跌倒类状态：顶部告警横幅只读这个分类，
                    # 无事件时不应在标注视频里打出 PERSON FALLEN。
                    # HUD 卡片读的是原始预测与确认门计数，不受影响。
                    self.track_manager.set_classification(
                        person_id, "normal", 0.0
                    )

            # Draw on frame — scale sizes to resolution
            # Determine display state and color
            show_fall_label = (
                state in ("falling", "fallen")
                and conf >= self.confidence_threshold
                and incident is not None
                and _fall_label_is_allowed(
                    person_id, incident.person_id, incident.target_status
                )
            )
            display_state = state if show_fall_label else "normal"
            color = STATE_COLORS.get(display_state, COLOR_GREEN)

            # Formal event wins and explicitly clears the hint.
            if show_fall_label:
                self.quick_hint.clear(person_id)
                quick_hint_status = INACTIVE

            valid_motion_pose = bool(getattr(features, "cog_valid", True)) and bool(
                getattr(features, "torso_visible", False)
            )
            motion_warning = quick_hint_status.active and valid_motion_pose
            structured_persons.append(PersonAnalysis(
                person_id, raw_track_id, tuple(person.bbox), person.keypoints.copy(),
                raw_state, raw_score,
                incident.event_id if show_fall_label else None,
                display_state, self.track_manager.get_buffer_progress(person_id),
                motion_warning=motion_warning,
                motion_warning_evidence=motion_warning and quick_hint_status.evidence_current,
                observed_normal=(valid_motion_pose and not quick_hint_status.active
                    and raw_state == "normal" and raw_score is not None
                    and raw_score >= self.confidence_threshold and verdict.candidate is None),
            ))

            if ctx.draw_enabled:
                if self.hud_mode == "off":
                    # Original annotation style, kept as the
                    # comparison baseline for HUD off/on tests.
                    state_labels = {
                        "normal": "NORMAL",
                        "falling": "FALLING",
                        "fallen": "FALLEN",
                    }
                    if incident is not None and not show_fall_label:
                        label = "TARGET UNCERTAIN"
                        label_color = COLOR_ORANGE
                    elif display_state != "normal":
                        label = (
                            f"P:{person_id} "
                            f"{state_labels[display_state]} {conf:.0%}"
                        )
                        label_color = color
                    else:
                        label = f"P:{person_id} {state_labels[display_state]}"
                        label_color = color

                    draw_skeleton(
                        frame, person.keypoints, color=label_color,
                        confidence_threshold=0.5,
                        bbox=person.bbox,
                        thickness=max(2, int(2 * scale)),
                        point_radius=max(4, int(4 * scale)),
                    )
                    self._draw_label_scaled(
                        frame, person.bbox, label, label_color, state, scale
                    )
                elif incident is not None and not show_fall_label:
                    # Never attach an active event to a person the
                    # incident manager has not confirmed as target.
                    self.quick_hint.clear(person_id)
                    self._draw_label_scaled(
                        frame,
                        person.bbox,
                        f"P:{person_id} TARGET UNCERTAIN",
                        COLOR_ORANGE,
                        "normal",
                        scale,
                    )
                else:
                    window_fill, window_capacity = (
                        self.track_manager.get_buffer_progress(person_id)
                    )
                    hud_observation = HudObservation(
                        person_id=person_id,
                        bbox=person.bbox,
                        raw_state=raw_state,
                        raw_score=raw_score,
                        window_fill=window_fill,
                        window_capacity=window_capacity,
                        gate_count=decision.confirmation_count,
                        gate_required=decision.confirmation_required,
                        gate_confirmed=decision.is_confirmed,
                        event_threshold=self.confidence_threshold,
                        formal_event=show_fall_label,
                        event_id=incident.event_id if incident is not None else None,
                        features=features_from_vector(
                            features, self.feature_version
                        ),
                        quick_hint_active=quick_hint_status.active,
                        quick_hint_reason=quick_hint_status.reason,
                        quick_hint_start_frame=quick_hint_status.start_frame,
                    )
                    hud_observations.append(hud_observation)
                    hud_color = status_color(
                        resolve_status(hud_observation), raw_state
                    )
                    draw_skeleton(
                        frame, person.keypoints, color=hud_color,
                        confidence_threshold=0.5,
                        bbox=person.bbox,
                        thickness=max(2, int(2 * scale)),
                        point_radius=max(4, int(4 * scale)),
                    )
                    draw_bbox(
                        frame,
                        person.bbox,
                        color=hud_color,
                        thickness=max(2, int(2 * _label_scale(scale))),
                    )

        # Do not let a missing/replaced person inherit a hint.
        self.quick_hint.retain(active_person_ids)
        # 离场的人不能把候选带走：无此人的帧也要清理其候选。
        self.candidates.discard_missing(active_person_ids, frame_num)

        # Draw alerts based on current per-person state
        self.fall_state_gate.discard_missing(active_person_ids)
        lost_timeout = ctx.fps * self.alarm_lost_timeout_seconds
        self.incident_manager.refresh_visible_people(
            active_person_ids, frame_num, lost_timeout
        )
        if ctx.draw_enabled:
            incidents_by_person = {
                incident.person_id: incident
                for incident in self.incident_manager.active_incidents()
            }
            alert_scale = max(ctx.height / 720, 1.0)
            has_falling = False
            has_fallen = False
            fallen_duration = 0.0
            alert_incident = None

            for person in frame_result.persons:
                if person.track_id < 0:
                    continue
                if not _identity_is_confirmed(
                    person.track_id, logical_ids, ambiguous_raw_ids
                ):
                    continue
                person_id = logical_ids[person.track_id]
                t_state, t_conf = self.track_manager.get_classification(person_id)
                if t_state == "falling" and t_conf >= self.confidence_threshold:
                    has_falling = True
                elif t_state == "fallen" and t_conf >= self.confidence_threshold:
                    has_fallen = True
                    if person_id in incidents_by_person:
                        incident = incidents_by_person[person_id]
                        alert_incident = incident
                        fallen_duration = max(
                            fallen_duration,
                            (frame_num - incident.start_frame)
                            / max(ctx.fps, 1),
                        )

            # Keep the alert during a short detection loss, but never draw a stale bbox.
            for incident in self.incident_manager.active_incidents():
                if (
                    incident.target_status
                    in ("target_lost", "target_pending_confirmation")
                    and frame_num - incident.last_seen_frame <= lost_timeout
                ):
                    has_fallen = True
                    alert_incident = incident
                    fallen_duration = max(
                        fallen_duration,
                        (frame_num - incident.start_frame)
                        / max(ctx.fps, 1),
                    )

            if has_falling:
                draw_alert(
                    frame, "!! FALL DETECTED !!",
                    color=COLOR_RED,
                    font_scale=1.2 * alert_scale,
                    thickness=max(3, int(3 * alert_scale)),
                )
            elif has_fallen:
                event_label = "PERSON FALLEN"
                if alert_incident is not None:
                    if alert_incident.target_status == "target_lost":
                        event_label = (
                            f"FALL EVENT #{alert_incident.event_id}: TARGET LOST"
                        )
                    elif alert_incident.target_status == "target_pending_confirmation":
                        event_label = (
                            f"FALL EVENT #{alert_incident.event_id}: TARGET PENDING"
                        )
                draw_alert(
                    frame,
                    f"{event_label} ({fallen_duration:.1f}s)",
                    color=COLOR_ORANGE,
                    font_scale=1.2 * alert_scale,
                    thickness=max(3, int(3 * alert_scale)),
                )

            # Reserve the banner and status-bar areas; cards may not
            # cover either of them.
            if self.hud_mode != "off" and hud_observations:
                self.hud_renderer.draw(
                    frame,
                    hud_observations,
                    visible_boxes,
                    top_reserved=(
                        int(70 * alert_scale)
                        if (has_falling or has_fallen)
                        else 0
                    ),
                    bottom_reserved=44,
                )

            # Status bar
            draw_status_bar(
                frame, frame_num, ctx.total_frames,
                ctx.fps, len(active_person_ids), ctx.falls_detected,
            )

        return structured_persons


    @staticmethod
    def _draw_label_scaled(frame, bbox, label, color, state, scale):
        """Draw a compact label above the current bounding box."""
        import cv2

        x1, y1, x2, y2 = [int(v) for v in bbox]
        ui_scale = _label_scale(scale)
        bbox_thick = max(2, int(2 * ui_scale))
        cv2.rectangle(frame, (x1, y1), (x2, y2), color, bbox_thick)

        font = cv2.FONT_HERSHEY_SIMPLEX
        font_scale_val = 0.55 * ui_scale
        font_thick = max(1, int(1.5 * ui_scale))
        padding = int(4 * ui_scale)

        (tw, th), baseline = cv2.getTextSize(label, font, font_scale_val, font_thick)

        # Position label above bbox, or below if no room
        if y1 - th - baseline - padding * 2 >= 0:
            lbl_y2 = y1
            lbl_y1 = y1 - th - baseline - padding * 2
        else:
            lbl_y1 = y1
            lbl_y2 = y1 + th + baseline + padding * 2

        lbl_x1 = x1
        lbl_x2 = x1 + tw + padding * 2

        # Background
        cv2.rectangle(frame, (lbl_x1, lbl_y1), (lbl_x2, lbl_y2), color, -1)

        # Text — white for fall/fallen states, black for normal
        text_color = (255, 255, 255) if state != "normal" else (0, 0, 0)
        if y1 - th - padding * 2 >= 0:
            text_y = lbl_y2 - baseline - padding
        else:
            text_y = lbl_y1 + th + padding
        cv2.putText(
            frame, label, (lbl_x1 + padding, text_y),
            font, font_scale_val, text_color, font_thick, cv2.LINE_AA,
        )

    def _classify(self, sequence: np.ndarray) -> tuple[str, float]:
        """Classify a feature sequence using the LSTM."""
        x = torch.FloatTensor(sequence).unsqueeze(0).to(self.device)
        preds, confs = self.lstm.predict(x)
        class_id = preds[0].item()
        confidence = confs[0].item()
        class_name = self.class_names.get(class_id, "normal")
        return class_name, confidence

    @staticmethod
    def _valid_motion_sequence(sequence, validity):
        """Mask missing CoG only for rules; never alter the model input."""
        if sequence is None or validity is None:
            return sequence
        masked = sequence.copy()
        for index, valid in enumerate(validity):
            if not valid:
                masked[index, 1] = np.nan
        return masked

    def _handle_fall_event(
        self,
        person_id: int,
        raw_track_id: int,
        frame_num: int,
        state: str,
        conf: float,
        fps: float,
        event_start_frame: int | None = None,
    ):
        """Report a fall into the event-first incident manager."""
        incident_count = len(self.incident_manager.all_incidents)
        incident = self.incident_manager.report_fall(
            person_id=person_id,
            raw_track_id=raw_track_id,
            frame_num=frame_num,
            confidence=conf,
            start_frame=event_start_frame,
        )
        if len(self.incident_manager.all_incidents) > incident_count:
            logger.info(
                f"FALL DETECTED: Event {incident.event_id}, Person {person_id} "
                f"at frame {frame_num} "
                f"({format_timestamp(frame_num, fps)}) conf={conf:.2f}"
            )
        return incident

    def _handle_interrupt(self, signum, frame):
        self._interrupted = True


