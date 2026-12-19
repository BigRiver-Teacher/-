#!/usr/bin/env python3
"""Fall Detection CLI — process a video and detect falls.

Usage:
    python detect_falls.py --input video.mp4 --output result.mp4 --json-log events.json
"""

import argparse
import logging
import sys
from pathlib import Path

ALGORITHM_ROOT = Path(__file__).resolve().parents[1]
if str(ALGORITHM_ROOT) not in sys.path:
    sys.path.insert(0, str(ALGORITHM_ROOT))
MODEL_ROOT = Path(__file__).resolve().parent
if str(MODEL_ROOT) not in sys.path:
    sys.path.insert(0, str(MODEL_ROOT))

from settings import load_settings
from src.fall_candidate import FallCandidateConfig
from src.fall_motion_gate import FallMotionGateConfig

from src.pipeline import FallDetectionPipeline
from src.quick_hint import QuickHintConfig

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s: %(message)s",
)


def main():
    settings = load_settings()
    settings.validate_runtime()
    parser = argparse.ArgumentParser(
        description="Detect falls in video using skeleton tracking + LSTM"
    )
    parser.add_argument("--input", "-i", required=True, help="Input video file path")
    parser.add_argument("--output", "-o", default=None, help="Output annotated video path")
    parser.add_argument("--json-log", "-j", default=None, help="JSON event log output path")
    parser.add_argument(
        "--model",
        default=None,
        help="LSTM model checkpoint (v2 8-feature 2-class by default; "
        "use models/checkpoints/best.pth for the v1 5-feature 3-class model)",
    )
    parser.add_argument(
        "--yolo-model",
        default=None,
        help="YOLO pose model（默认原版：坐姿/站姿/遮挡都能出人；"
        "yolo11n-pose-fallen.pt 只认躺地人体，仅适合离线跑躺姿素材）",
    )
    parser.add_argument("--confidence", type=float, default=None, help="Fall confidence threshold")
    parser.add_argument("--cooldown", type=int, default=None, help="Cooldown frames between alerts")
    parser.add_argument("--device", default=None, help="Device: cuda, cpu, or auto")
    parser.add_argument(
        "--hud",
        choices=("off", "compact", "detail"),
        default=None,
        help="Annotated-video HUD: off (original labels), compact (default), detail",
    )
    parser.add_argument(
        "--fast-hint",
        choices=("on", "off"),
        default=None,
        help="Show the yellow motion hint before the LSTM/gate confirms a fall; "
        "default follows FALL_FAST_HINT_ENABLED",
    )

    args = parser.parse_args()

    fast_hint_enabled = settings.fast_hint_enabled if args.fast_hint is None else args.fast_hint == "on"
    model_dir = Path(settings.model_dir)
    lstm_checkpoint = args.model or settings.lstm_checkpoint
    if not Path(lstm_checkpoint).is_absolute():
        lstm_checkpoint = str(model_dir / lstm_checkpoint)
    yolo_model = args.yolo_model or settings.yolo_model
    if not Path(yolo_model).is_absolute():
        yolo_model = str(model_dir / yolo_model)
    pipeline = FallDetectionPipeline(
        yolo_model=yolo_model,
        lstm_checkpoint=lstm_checkpoint,
        device=args.device or settings.device,
        confidence_threshold=args.confidence if args.confidence is not None else settings.confidence_threshold,
        cooldown_frames=args.cooldown if args.cooldown is not None else settings.cooldown_frames,
        tracker_config=str(model_dir / settings.tracker_config),
        hud_mode=args.hud or settings.hud_mode,
        quick_hint_config=QuickHintConfig.from_env(enabled=fast_hint_enabled, settings=settings),
        motion_gate_config=FallMotionGateConfig.from_settings(settings),
        candidate_config=FallCandidateConfig.from_settings(
            settings,
            descent_threshold=settings.fast_hint_descent_threshold,
            torso_threshold_deg=settings.fast_hint_torso_deg,
            motion_lookback_seconds=settings.fast_hint_lookback_seconds,
            motion_min_history_seconds=settings.fast_hint_min_history_seconds,
        ),
    )

    result = pipeline.process_video(
        input_path=args.input,
        output_path=args.output,
        json_path=args.json_log,
        handle_signals=True,
    )

    return 0 if not result["summary"]["interrupted"] else 1


if __name__ == "__main__":
    sys.exit(main())
