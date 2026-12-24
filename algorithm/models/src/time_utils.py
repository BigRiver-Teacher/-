"""Small time formatting helpers without video/OpenCV dependencies."""

from __future__ import annotations


def format_timestamp(frame_num: int, fps: float) -> str:
    """Convert frame number to HH:MM:SS.ms timestamp."""
    if fps <= 0 or frame_num < 0:
        return "00:00:00.000"
    total_seconds = frame_num / fps
    hours = int(total_seconds // 3600)
    minutes = int((total_seconds % 3600) // 60)
    seconds = total_seconds % 60
    return f"{hours:02d}:{minutes:02d}:{seconds:06.3f}"
