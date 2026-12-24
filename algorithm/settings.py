"""Shared, validated runtime settings for the HTTP service and CLI."""
from __future__ import annotations

import logging
import math
import os
from dataclasses import dataclass
from pathlib import Path
from typing import Mapping

from dotenv import dotenv_values

logger = logging.getLogger(__name__)
DEFAULT_CORS_ORIGINS = "http://localhost:5173,http://127.0.0.1:5173,http://localhost:4173,http://127.0.0.1:4173"


def _value(name: str, default: str, *, env: Mapping[str, str], file_values: Mapping[str, str | None]) -> str:
    if name in env:
        value = env[name]
        return value.strip()
    value = file_values.get(name)
    if value is not None and value.strip():
        return value.strip()
    return default


def _integer(name: str, default: int, *, env, file_values, minimum: int | None = None, maximum: int | None = None) -> int:
    raw = _value(name, str(default), env=env, file_values=file_values)
    try:
        value = int(raw)
        if minimum is not None and value < minimum:
            raise ValueError()
        if maximum is not None and value > maximum:
            raise ValueError()
        return value
    except ValueError:
        logger.warning("Invalid %s=%r. Using default %s", name, raw, default)
        return default


def _number(name: str, default: float, *, env, file_values, minimum: float | None = None, maximum: float | None = None) -> float:
    raw = _value(name, str(default), env=env, file_values=file_values)
    try:
        value = float(raw)
        if not math.isfinite(value):
            raise ValueError()
        if minimum is not None and value < minimum:
            raise ValueError()
        if maximum is not None and value > maximum:
            raise ValueError()
        return value
    except ValueError:
        logger.warning("Invalid %s=%r. Using default %s", name, raw, default)
        return default


def _boolean(name: str, default: bool, *, env, file_values) -> bool:
    raw = _value(name, str(default).lower(), env=env, file_values=file_values).lower()
    if raw in {"1", "true", "yes", "on"}:
        return True
    if raw in {"0", "false", "no", "off"}:
        return False
    logger.warning("Invalid %s value. Using default %s", name, default)
    return default


def _origins(name: str, default: str, *, env, file_values) -> tuple[str, ...]:
    raw = _value(name, default, env=env, file_values=file_values)
    return tuple(origin.strip() for origin in raw.split(",") if origin.strip())


@dataclass(frozen=True)
class AlgorithmSettings:
    model_dir: str = "models"
    yolo_model: str = "yolo11n-pose.pt"
    lstm_checkpoint: str = "models/checkpoints/v2_hard_samples_20260903/last.pth"
    device: str | None = None
    confidence_threshold: float = 0.40
    cooldown_frames: int = 90
    tracker_config: str = "configs/botsort.yaml"
    upload_dir: str = "uploads"
    output_dir: str = "outputs"
    max_workers: int = 1
    hud_mode: str = "compact"
    api_key: str = ""
    cors_origins: tuple[str, ...] = ("http://localhost:5173", "http://127.0.0.1:5173", "http://localhost:4173", "http://127.0.0.1:4173")
    host: str = "0.0.0.0"
    port: int = 8001
    reload: bool = False
    max_upload_mb: int = 500
    output_retention_days: int = 3
    task_ttl_seconds: int = 3600
    task_timeout_seconds: int = 600
    live_max_queue_age_ms: float = 6000.0
    stream_preload: bool = True
    camera_index: int = 0
    stream_native_camera_indexes: tuple[int, ...] = ()
    stream_width: int = 640
    stream_height: int = 480
    stream_analysis_fps: float = 12.0
    stream_delay_ms: int = 1200
    stream_idle_ttl_seconds: float = 30.0
    stream_closed_handle_ttl_seconds: float = 60.0
    fast_hint_enabled: bool = True
    fast_hint_lookback_seconds: float = 0.45
    fast_hint_min_history_seconds: float = 0.18
    fast_hint_descent_threshold: float = 0.20
    fast_hint_descent_support_threshold: float = 0.10
    fast_hint_torso_deg: float = 35.0
    fast_hint_torso_support_deg: float = 20.0
    fast_hint_display_seconds: float = 1.2
    fast_hint_release_seconds: float = 0.4
    fast_hint_cooldown_seconds: float = 1.2
    fast_hint_max_history_seconds: float = 3.0
    motion_gate_enabled: bool = True
    motion_min_frames: int = 3
    motion_com_drop_ratio: float = 0.12
    pending_model_ttl_seconds: float = 1.0
    pending_motion_ttl_seconds: float = 4.0
    pending_normal_release_seconds: float = 0.25
    pending_normal_release_frames: int = 3
    pending_max_observation_gap_seconds: float = 0.25
    pending_baseline_observations: int = 5

    def validate_runtime(self) -> None:
        """Check model assets and writable runtime directories before service start."""
        root = Path(self.model_dir)
        yolo_path = Path(self.yolo_model)
        if not yolo_path.is_absolute():
            yolo_path = root / yolo_path
        tracker_path = Path(self.tracker_config)
        if not tracker_path.is_absolute():
            tracker_path = root / tracker_path
        missing = [str(tracker_path)] if not tracker_path.is_file() else []
        if not yolo_path.is_file():
            alternatives = (root / "yolo11n-pose.pt", root / "yolo11n-pose-fallen.pt")
            if not any(candidate.is_file() for candidate in alternatives):
                missing.append(str(yolo_path))
        lstm_path = Path(self.lstm_checkpoint)
        if not lstm_path.is_absolute():
            lstm_path = root / lstm_path
        if not lstm_path.is_file():
            fallback = root / "models/checkpoints/best.pth"
            if fallback.is_file() and self.lstm_checkpoint == "models/checkpoints/v2_hard_samples_20260903/last.pth":
                lstm_path = fallback
            else:
                missing.append(str(lstm_path))
        if missing:
            raise FileNotFoundError("Required algorithm asset is missing: " + ", ".join(missing))
        self._validate_runtime_paths()

    def _validate_runtime_paths(self) -> None:
        for directory in (Path(self.upload_dir), Path(self.output_dir)):
            directory.mkdir(parents=True, exist_ok=True)
            if directory.parent.exists() and not os.access(directory.parent, os.W_OK):
                raise OSError(f"Runtime directory parent is not writable: {directory.parent}")
            probe = directory / ".write-check"
            try:
                probe.touch(exist_ok=False)
                probe.unlink()
            except OSError as exc:
                raise OSError(f"Runtime directory is not writable: {directory}") from exc

    def public_summary(self) -> dict[str, object]:
        """Safe startup diagnostics. Never return credentials or absolute paths."""
        return {
            "model_dir": Path(self.model_dir).name,
            "yolo_model": Path(self.yolo_model).name,
            "lstm_checkpoint": Path(self.lstm_checkpoint).name,
            "upload_dir": Path(self.upload_dir).name,
            "output_dir": Path(self.output_dir).name,
            "port": self.port,
            "max_upload_mb": self.max_upload_mb,
            "cors_origin_count": len(self.cors_origins),
            "api_key_configured": bool(self.api_key),
        }


def load_settings(*, env: Mapping[str, str] | None = None, config_file: str | Path | None = None) -> AlgorithmSettings:
    """Load config using process environment, .env file, then code defaults."""
    environment = dict(os.environ if env is None else env)
    path = Path(config_file) if config_file is not None else Path(__file__).resolve().with_name(".env")
    file_values = dotenv_values(path) if path.is_file() else {}
    value = lambda name, default: _value(name, default, env=environment, file_values=file_values)
    integer = lambda name, default, minimum=None, maximum=None: _integer(name, default, env=environment, file_values=file_values, minimum=minimum, maximum=maximum)
    number = lambda name, default, minimum=None, maximum=None: _number(name, default, env=environment, file_values=file_values, minimum=minimum, maximum=maximum)
    boolean = lambda name, default: _boolean(name, default, env=environment, file_values=file_values)
    model_dir = Path(value("FALL_MODEL_DIR", "models"))
    if not model_dir.is_absolute():
        model_dir = path.parent / model_dir
    upload_dir = Path(value("FALL_UPLOAD_DIR", "uploads"))
    if not upload_dir.is_absolute():
        upload_dir = path.parent / upload_dir
    output_dir = Path(value("FALL_OUTPUT_DIR", "outputs"))
    if not output_dir.is_absolute():
        output_dir = path.parent / output_dir
    native_indexes = value("FALL_STREAM_NATIVE_CAMERA_INDEXES", "")
    try:
        indexes = tuple(sorted({int(index) for index in native_indexes.split(",")})) if native_indexes else ()
        if any(index < 0 or index > 20 for index in indexes):
            raise ValueError
    except ValueError:
        logger.warning("Invalid FALL_STREAM_NATIVE_CAMERA_INDEXES; expected comma-separated indexes from 0 to 20")
        indexes = ()
    settings = AlgorithmSettings(
        model_dir=str(model_dir.resolve()),
        yolo_model=value("FALL_YOLO_MODEL", "yolo11n-pose.pt"),
        lstm_checkpoint=value("FALL_LSTM_CHECKPOINT", "models/checkpoints/v2_hard_samples_20260903/last.pth"),
        device=value("FALL_DEVICE", "") or None,
        confidence_threshold=number("FALL_CONFIDENCE_THRESHOLD", 0.40, 0.0, 1.0),
        cooldown_frames=integer("FALL_COOLDOWN_FRAMES", 90, 0),
        tracker_config=value("FALL_TRACKER_CONFIG", "configs/botsort.yaml"),
        upload_dir=str(upload_dir.resolve()),
        output_dir=str(output_dir.resolve()),
        max_workers=integer("FALL_MAX_WORKERS", 1, 1),
        hud_mode=value("FALL_HUD_MODE", "compact").lower(),
        api_key=value("FALL_API_KEY", ""),
        cors_origins=_origins("FALL_CORS_ALLOWED_ORIGINS", DEFAULT_CORS_ORIGINS, env=environment, file_values=file_values),
        host=value("FALL_HOST", "0.0.0.0"),
        port=integer("FALL_PORT", 8001, 1, 65535),
        reload=boolean("FALL_RELOAD", False),
        max_upload_mb=integer("FALL_MAX_UPLOAD_MB", 500, 1),
        output_retention_days=integer("FALL_OUTPUT_RETENTION_DAYS", 3),
        task_ttl_seconds=integer("FALL_TASK_TTL_SECONDS", 3600),
        task_timeout_seconds=integer("FALL_TASK_TIMEOUT_SECONDS", 600, 1),
        stream_preload=boolean("FALL_STREAM_PRELOAD", True),
        camera_index=integer("FALL_CAMERA_INDEX", 0, 0, 20),
        stream_native_camera_indexes=indexes,
        stream_width=integer("FALL_STREAM_WIDTH", 640, 160, 1920),
        stream_height=integer("FALL_STREAM_HEIGHT", 480, 120, 1080),
        stream_analysis_fps=number("FALL_STREAM_ANALYSIS_FPS", 12.0, 8.0, 30.0),
        stream_delay_ms=integer("FALL_STREAM_DELAY_MS", 1200, 1000, 1800),
        live_max_queue_age_ms=number("DEMO_MAX_QUEUE_AGE_MS", 6000.0, 1.0),
        stream_idle_ttl_seconds=number("FALL_LIVE_SESSION_IDLE_TTL_SECONDS", 30.0, 0.0),
        stream_closed_handle_ttl_seconds=number("FALL_LIVE_CLOSED_HANDLE_TTL_SECONDS", 60.0, 0.0),
        fast_hint_lookback_seconds=number("FALL_FAST_HINT_LOOKBACK_SECONDS", 0.45, 0.05),
        fast_hint_min_history_seconds=number("FALL_FAST_HINT_MIN_HISTORY_SECONDS", 0.18, 0.0),
        fast_hint_descent_threshold=number("FALL_FAST_HINT_DESCENT_THRESHOLD", 0.20, 0.001),
        fast_hint_descent_support_threshold=number("FALL_FAST_HINT_DESCENT_SUPPORT_THRESHOLD", 0.10, 0.0),
        fast_hint_torso_deg=number("FALL_FAST_HINT_TORSO_DEG", 35.0, 0.1),
        fast_hint_torso_support_deg=number("FALL_FAST_HINT_TORSO_SUPPORT_DEG", 20.0, 0.0),
        fast_hint_display_seconds=number("FALL_FAST_HINT_DISPLAY_SECONDS", 1.2, 0.05),
        fast_hint_release_seconds=number("FALL_FAST_HINT_RELEASE_SECONDS", 0.4, 0.0),
        fast_hint_cooldown_seconds=number("FALL_FAST_HINT_COOLDOWN_SECONDS", 1.2, 0.0),
        fast_hint_max_history_seconds=number("FALL_FAST_HINT_MAX_HISTORY_SECONDS", 3.0, 0.1),
        motion_gate_enabled=boolean("FALL_MOTION_GATE_ENABLED", True),
        motion_min_frames=integer("FALL_MOTION_MIN_FRAMES", 3, 3),
        motion_com_drop_ratio=number("FALL_MOTION_COM_DROP_RATIO", 0.12, 0.01, 3.0),
        pending_model_ttl_seconds=number("FALL_PENDING_MODEL_TTL_SECONDS", 1.0, 0.05),
        pending_motion_ttl_seconds=number("FALL_PENDING_MOTION_TTL_SECONDS", 4.0, 0.05),
        pending_normal_release_seconds=number("FALL_PENDING_NORMAL_RELEASE_SECONDS", 0.25, 0.0),
        pending_normal_release_frames=integer("FALL_PENDING_NORMAL_RELEASE_FRAMES", 3, 1),
        pending_max_observation_gap_seconds=number("FALL_PENDING_MAX_OBSERVATION_GAP_SECONDS", 0.25, 0.05),
        pending_baseline_observations=integer("FALL_PENDING_BASELINE_OBSERVATIONS", 5, 1),
    )
    if settings.hud_mode not in {"off", "compact", "detail"}:
        logger.warning("Invalid FALL_HUD_MODE=%r. Using compact", settings.hud_mode)
        settings = AlgorithmSettings(**{**settings.__dict__, "hud_mode": "compact"})
    return settings
