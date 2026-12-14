#!/usr/bin/env python3
"""Fall Detection CLI — process a video and detect falls.

Usage:
    python detect_falls.py --input video.mp4 --output result.mp4 --json-log events.json
"""

import argparse
import logging
import sys

from src.pipeline import FallDetectionPipeline
from src.quick_hint import QuickHintConfig

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s: %(message)s",
)


def main():
    parser = argparse.ArgumentParser(
        description="Detect falls in video using skeleton tracking + LSTM"
    )
    parser.add_argument("--input", "-i", required=True, help="Input video file path")
    parser.add_argument("--output", "-o", default=None, help="Output annotated video path")
    parser.add_argument("--json-log", "-j", default=None, help="JSON event log output path")
    parser.add_argument(
        "--model",
        default="models/checkpoints/v2_hard_samples_20260903/last.pth",
        help="LSTM model checkpoint (v2 8-feature 2-class by default; "
        "use models/checkpoints/best.pth for the v1 5-feature 3-class model)",
    )
    parser.add_argument(
        "--yolo-model",
        default="yolo11n-pose.pt",
        help="YOLO pose model（默认原版：坐姿/站姿/遮挡都能出人；"
        "yolo11n-pose-fallen.pt 只认躺地人体，仅适合离线跑躺姿素材）",
    )
    parser.add_argument("--confidence", type=float, default=0.40, help="Fall confidence threshold")
    parser.add_argument("--cooldown", type=int, default=90, help="Cooldown frames between alerts")
    parser.add_argument("--device", default=None, help="Device: cuda, cpu, or auto")
    parser.add_argument(
        "--hud",
        choices=("off", "compact", "detail"),
        default="compact",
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

    fast_hint_enabled = None if args.fast_hint is None else args.fast_hint == "on"
    pipeline = FallDetectionPipeline(
        yolo_model=args.yolo_model,
        lstm_checkpoint=args.model,
        device=args.device,
        confidence_threshold=args.confidence,
        cooldown_frames=args.cooldown,
        hud_mode=args.hud,
        quick_hint_config=QuickHintConfig.from_env(enabled=fast_hint_enabled),
    )

    result = pipeline.process_video(
        input_path=args.input,
        output_path=args.output,
        json_path=args.json_log,
    )

    return 0 if not result["summary"]["interrupted"] else 1


if __name__ == "__main__":
    sys.exit(main())
