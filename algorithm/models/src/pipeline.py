"""End-to-end fall detection pipeline: video → annotated output + JSON log."""

import json
import logging
import signal
import threading
import time
from contextlib import ExitStack
from datetime import datetime
from pathlib import Path

import numpy as np
import torch
from tqdm import tqdm

from models.fall_detector import FallDetector
from src.detector import PersonDetector
from src.fall_motion_gate import FallMotionGate, FallMotionGateConfig

# 跌倒候选的事后补证窗口（帧）：LSTM 触发时人往往刚开始倒，位移证据要晚几帧才出现
PENDING_LOOKAHEAD_FRAMES = 30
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

        # State
        self._interrupted = False
        self.alarm_lost_timeout_seconds = 10.0

    def process_video(
        self,
        input_path: str | Path,
        output_path: str | Path | None = None,
        json_path: str | Path | None = None,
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
        self._interrupted = False
        self.track_manager.reset()
        self.person_resolver.reset()
        self.incident_manager.reset()
        self.fall_state_gate = FallStateGate(
            confirmation_frames=self.confirmation_frames
        )
        self.hud_renderer.reset()
        self.quick_hint.reset()
        self.detector.reset_tracker()
        self._motion_suppressed_logged: dict[int, str] = {}
        self._pending_fall: dict[int, tuple[int, str, float]] = {}

        # Setup signal handler for graceful Ctrl+C
        # signal 只能在主线程安装：异步检测运行在线程池里，
        # 硬安装会抛 "signal only works in main thread"，故非主线程时跳过。
        in_main_thread = threading.current_thread() is threading.main_thread()
        original_handler = signal.getsignal(signal.SIGINT)
        if in_main_thread:
            signal.signal(signal.SIGINT, self._handle_interrupt)

        start_time = time.time()
        falls_detected = 0
        unique_people = set()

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

                for frame_num, frame in tqdm(
                    reader, total=meta.total_frames, desc="Processing"
                ):
                    if self._interrupted:
                        logger.info("Interrupted by user, saving partial output...")
                        break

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
                    for person in frame_result.persons:
                        if person.track_id < 0:
                            continue

                        raw_track_id = person.track_id
                        scale = max(meta.height / 720, 1.0)
                        if not _identity_is_confirmed(
                            raw_track_id, logical_ids, ambiguous_raw_ids
                        ):
                            if draw_enabled:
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
                        unique_people.add(person_id)

                        # Extract features
                        prev_cog = self.track_manager.get_prev_cog_height(person_id)
                        features = self.feature_extractor.extract(
                            person.keypoints, person.bbox, meta.height, prev_cog
                        )
                        self.track_manager.update(person_id, features, frame_num)

                        # Presentation-only fast clue. It uses the already
                        # extracted per-frame features and runs before the LSTM
                        # classification; it cannot create events or alerts.
                        quick_hint_status = INACTIVE
                        if (
                            draw_enabled
                            and self.hud_mode != "off"
                            and self.quick_hint_config.enabled
                        ):
                            quick_hint_status = self.quick_hint.update(
                                person_id,
                                features,
                                frame_num,
                                meta.fps,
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

                        decision = self.fall_state_gate.update(person_id, state, conf)
                        state = decision.display_state
                        if state == "normal":
                            conf = 0.0
                        self.track_manager.set_classification(person_id, state, conf)

                        # Handle fall events
                        incident = None
                        if state in ("falling", "fallen") and conf >= self.confidence_threshold:
                            # 报警前置校验：除确认门帧数外，还要求时序上真的发生了
                            # “重心向下位移 + 躯干偏离竖直”。门不通过时不创建事件、
                            # 不推进 incident，HUD 沿用既有中性显示（本门不改 HUD）。
                            motion_decision = self.motion_gate.evaluate(
                                features=features,
                                sequence=seq,
                                bbox=person.bbox,
                                frame_height=meta.height,
                                confirmation_count=decision.confirmation_count,
                                feature_version=self.feature_version,
                            )
                            # 已经建立的事件保持连续性：门只拦截“新建事件”，
                            # 避免真实跌倒的事件中途丢标签、end_frame 提前冻结。
                            if motion_decision.allowed or self.incident_manager.has_incident(
                                person_id
                            ):
                                incident = self._handle_fall_event(
                                    person_id, raw_track_id, frame_num, state, conf, meta.fps
                                )
                                falls_detected = len(self.incident_manager.all_incidents)
                            else:
                                # 同一人只在“抑制原因变化”时记一条，避免逐帧刷屏
                                if self._motion_suppressed_logged.get(person_id) != motion_decision.reason:
                                    self._motion_suppressed_logged[person_id] = motion_decision.reason
                                    logger.info(
                                        f"报警被时序动作门抑制: Person {person_id} "
                                        f"frame {frame_num} reason={motion_decision.reason} "
                                        f"com_drop={motion_decision.com_drop_ratio:.3f}"
                                        f"/{motion_decision.com_drop_required:.3f} "
                                        f"torso={motion_decision.torso_deviation_deg}/"
                                        f"{motion_decision.torso_required_deg} "
                                        f"window={motion_decision.window_frames}"
                                    )
                                # 记为待补证候选：后续 LOOKAHEAD 帧内若出现
                                # “重心下移 + 躯干偏离”，以候选帧为起点补建事件
                                self._pending_fall.setdefault(
                                    person_id, (frame_num, state, conf)
                                )

                            if incident is None:
                                # 展示层不登记跌倒类状态：顶部告警横幅只读这个分类，
                                # 无事件时不应在标注视频里打出 PERSON FALLEN。
                                # HUD 卡片读的是原始预测与确认门计数，不受影响。
                                self.track_manager.set_classification(
                                    person_id, "normal", 0.0
                                )

                        # 候选补证：触发当帧位移证据不足时，在随后的窗口内用
                        # “事后位移 + 姿态”补证，通过后以候选帧作为事件起点，
                        # 避免真实跌倒在“刚开始倒”的瞬间被门直接丢弃。
                        if person_id in self._pending_fall:
                            pending_frame = self._pending_fall[person_id][0]
                            if (
                                frame_num - pending_frame > PENDING_LOOKAHEAD_FRAMES
                                or self.incident_manager.has_incident(person_id)
                            ):
                                self._pending_fall.pop(person_id, None)
                            else:
                                late_decision = self.motion_gate.evaluate(
                                    features=features,
                                    sequence=seq,
                                    bbox=person.bbox,
                                    frame_height=meta.height,
                                    confirmation_count=None,
                                    feature_version=self.feature_version,
                                )
                                if late_decision.allowed:
                                    (
                                        pending_frame,
                                        pending_state,
                                        pending_conf,
                                    ) = self._pending_fall.pop(person_id)
                                    self._handle_fall_event(
                                        person_id,
                                        raw_track_id,
                                        pending_frame,
                                        pending_state,
                                        pending_conf,
                                        meta.fps,
                                    )
                                    falls_detected = len(
                                        self.incident_manager.all_incidents
                                    )
                                    logger.info(
                                        f"跌倒候选补证通过: Person {person_id} "
                                        f"start_frame={pending_frame} "
                                        f"confirmed_frame={frame_num} "
                                        f"com_drop={late_decision.com_drop_ratio:.3f} "
                                        f"torso={late_decision.torso_deviation_deg}"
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

                        if draw_enabled:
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

                    # Draw alerts based on current per-person state
                    self.fall_state_gate.discard_missing(active_person_ids)
                    lost_timeout = meta.fps * self.alarm_lost_timeout_seconds
                    self.incident_manager.refresh_visible_people(
                        active_person_ids, frame_num, lost_timeout
                    )
                    if draw_enabled:
                        incidents_by_person = {
                            incident.person_id: incident
                            for incident in self.incident_manager.active_incidents()
                        }
                        alert_scale = max(meta.height / 720, 1.0)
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
                                        / max(meta.fps, 1),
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
                                    / max(meta.fps, 1),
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
                            frame, frame_num, meta.total_frames,
                            meta.fps, len(active_person_ids), falls_detected,
                        )

                    # Write annotated frame
                    if writer:
                        writer.write(frame)

                    # Periodic cleanup
                    if frame_num % 100 == 0:
                        self.track_manager.cleanup(frame_num)

        finally:
            if in_main_thread:
                signal.signal(signal.SIGINT, original_handler)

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
                "persons_tracked": len(unique_people),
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
        logger.info(f"Persons tracked: {len(unique_people)}")
        logger.info(f"Processing time: {processing_time:.1f}s")
        if output_path:
            logger.info(f"Output video: {output_path}")
        if json_path:
            logger.info(f"Event log: {json_path}")

        return result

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

    def _handle_fall_event(
        self,
        person_id: int,
        raw_track_id: int,
        frame_num: int,
        state: str,
        conf: float,
        fps: float,
    ):
        """Report a fall into the event-first incident manager."""
        incident_count = len(self.incident_manager.all_incidents)
        incident = self.incident_manager.report_fall(
            person_id=person_id,
            raw_track_id=raw_track_id,
            frame_num=frame_num,
            confidence=conf,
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


