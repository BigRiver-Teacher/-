"""Short-lived per-person motion hint.

This module is deliberately independent of the LSTM, the confirmation gate and
the incident manager. It consumes already-extracted v2 features and returns a
read-only hint state for the HUD. It never creates events, writes alerts, or
changes model input.

The first version only supports v2 features because v1 has no torso/legs
visibility flags. For v1 it reports no hint; the caller should keep the normal
HUD and the formal detection path unchanged.
"""

from __future__ import annotations

import logging
import math
import os
from collections import deque
from dataclasses import dataclass, field
from typing import Any

logger = logging.getLogger(__name__)

REASON_FAST_DROP = "FAST DROP + TORSO CHANGE"


@dataclass(frozen=True)
class QuickHintConfig:
    """Time-based, configurable thresholds for the fast presentation hint.

    Defaults are conservative placeholders, not calibrated results. They are
    exposed through ``FALL_FAST_HINT_*`` environment variables so calibration
    can be recorded and replayed without editing code.
    """

    enabled: bool = True
    lookback_seconds: float = 0.45
    min_history_seconds: float = 0.18
    descent_threshold: float = 0.20
    descent_support_threshold: float = 0.10
    torso_change_threshold_deg: float = 35.0
    torso_support_threshold_deg: float = 20.0
    display_seconds: float = 1.2
    release_seconds: float = 0.4
    cooldown_seconds: float = 1.2
    max_history_seconds: float = 3.0

    @classmethod
    def from_env(cls, enabled: bool | None = None, settings=None) -> "QuickHintConfig":
        """Build config from ``FALL_FAST_HINT_*``; invalid values are logged."""
        if settings is not None:
            return cls(
                enabled=settings.fast_hint_enabled if enabled is None else bool(enabled),
                lookback_seconds=settings.fast_hint_lookback_seconds,
                min_history_seconds=min(settings.fast_hint_min_history_seconds, settings.fast_hint_lookback_seconds),
                descent_threshold=settings.fast_hint_descent_threshold,
                descent_support_threshold=min(settings.fast_hint_descent_support_threshold, settings.fast_hint_descent_threshold),
                torso_change_threshold_deg=settings.fast_hint_torso_deg,
                torso_support_threshold_deg=min(settings.fast_hint_torso_support_deg, settings.fast_hint_torso_deg),
                display_seconds=settings.fast_hint_display_seconds,
                release_seconds=settings.fast_hint_release_seconds,
                cooldown_seconds=settings.fast_hint_cooldown_seconds,
                max_history_seconds=max(settings.fast_hint_max_history_seconds, settings.fast_hint_lookback_seconds),
            )
        env = os.environ
        default_enabled = True
        enabled_value = default_enabled if enabled is None else bool(enabled)

        if enabled is None and "FALL_FAST_HINT_ENABLED" in env:
            enabled_value = _env_bool("FALL_FAST_HINT_ENABLED", default_enabled)

        lookback = _env_float("FALL_FAST_HINT_LOOKBACK_SECONDS", 0.45, minimum=0.05)
        min_history = _env_float("FALL_FAST_HINT_MIN_HISTORY_SECONDS", 0.18, minimum=0.0)
        descent = _env_float("FALL_FAST_HINT_DESCENT_THRESHOLD", 0.20, minimum=0.001)
        descent_support = _env_float(
            "FALL_FAST_HINT_DESCENT_SUPPORT_THRESHOLD", 0.10, minimum=0.0
        )
        torso = _env_float("FALL_FAST_HINT_TORSO_DEG", 35.0, minimum=0.1)
        torso_support = _env_float("FALL_FAST_HINT_TORSO_SUPPORT_DEG", 20.0, minimum=0.0)
        display = _env_float("FALL_FAST_HINT_DISPLAY_SECONDS", 1.2, minimum=0.05)
        release = _env_float("FALL_FAST_HINT_RELEASE_SECONDS", 0.4, minimum=0.0)
        cooldown = _env_float("FALL_FAST_HINT_COOLDOWN_SECONDS", 1.2, minimum=0.0)
        max_history = _env_float("FALL_FAST_HINT_MAX_HISTORY_SECONDS", 3.0, minimum=0.1)

        # Keep the reference window inside retained history.
        max_history = max(max_history, lookback)
        min_history = min(min_history, lookback)

        return cls(
            enabled=enabled_value,
            lookback_seconds=lookback,
            min_history_seconds=min_history,
            descent_threshold=descent,
            descent_support_threshold=min(descent_support, descent),
            torso_change_threshold_deg=torso,
            torso_support_threshold_deg=min(torso_support, torso),
            display_seconds=display,
            release_seconds=release,
            cooldown_seconds=cooldown,
            max_history_seconds=max_history,
        )


@dataclass(frozen=True)
class QuickHintStatus:
    """Read-only hint state consumed by the HUD."""

    active: bool
    reason: str | None = None
    start_frame: int | None = None
    remaining_seconds: float = 0.0
    evidence_current: bool = False


INACTIVE = QuickHintStatus(active=False)


@dataclass
class _Sample:
    time_seconds: float
    cog_height: float
    torso_angle_deg: float | None


@dataclass
class _PersonState:
    history: deque[_Sample] = field(default_factory=lambda: deque(maxlen=600))
    active: bool = False
    start_frame: int | None = None
    start_time: float = 0.0
    last_evidence_time: float = -1.0
    last_trigger_time: float = -1.0e9
    last_seen_frame: int = 0
    armed: bool = True
    reason: str | None = None


def _finite(value: Any) -> float | None:
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    return number if math.isfinite(number) else None


def _env_bool(name: str, default: bool) -> bool:
    raw = os.environ.get(name)
    if raw is None or not raw.strip():
        return default
    value = raw.strip().lower()
    if value in {"1", "true", "yes", "on"}:
        return True
    if value in {"0", "false", "no", "off"}:
        return False
    logger.warning("%s=%r 非法，快提示将保持关闭（安全默认）", name, raw)
    return False


def _env_float(name: str, default: float, minimum: float) -> float:
    raw = os.environ.get(name)
    if raw is None or not raw.strip():
        return default
    try:
        value = float(raw)
    except ValueError:
        logger.warning("%s=%r 非法，使用默认值 %s", name, raw, default)
        return default
    if not math.isfinite(value) or value < minimum:
        logger.warning("%s=%r 超出范围，使用默认值 %s", name, raw, default)
        return default
    return value


class QuickHintProcessor:
    """Per-person, time-based fast hint state machine."""

    def __init__(self, config: QuickHintConfig | None = None) -> None:
        self.config = config or QuickHintConfig()
        self._states: dict[int, _PersonState] = {}

    def reset(self) -> None:
        """Clear all people between videos."""
        self._states.clear()

    def clear(self, person_id: int) -> None:
        """Drop one person's hint and history (formal event or identity change)."""
        self._states.pop(person_id, None)

    def retain(self, visible_person_ids: set[int]) -> None:
        """Drop stale person state; a returning person starts from scratch."""
        self._states = {
            person_id: state
            for person_id, state in self._states.items()
            if person_id in visible_person_ids
        }

    def update(
        self,
        person_id: int,
        features: Any,
        frame_num: int,
        fps: float,
        feature_version: str = "v2",
    ) -> QuickHintStatus:
        """Consume one frame's already-extracted features.

        The input feature object is only read. No model state, gate counter or
        incident object is touched.
        """
        if not self.config.enabled:
            return INACTIVE
        # v1 lacks torso/legs validity flags; do not invent zero-valued clues.
        if (feature_version or "v1").lower() != "v2":
            self.clear(person_id)
            return INACTIVE
        if fps <= 0 or not math.isfinite(float(fps)):
            return INACTIVE

        now = max(0.0, frame_num / float(fps))
        state = self._states.setdefault(person_id, _PersonState())
        state.last_seen_frame = frame_num

        cog = _finite(getattr(features, "cog_height", None))
        # ``cog_height`` is filled with a fallback value when both hips are
        # unavailable. That value remains valid model input, but it is not
        # motion evidence for the presentation-only hint.
        cog_valid = bool(getattr(features, "cog_valid", True))
        if not cog_valid:
            cog = None
        torso_raw = _finite(getattr(features, "torso_angle", None))
        torso_valid = bool(getattr(features, "torso_visible", 0.0))
        torso_deg = (
            max(0.0, min(180.0, torso_raw * 180.0))
            if torso_raw is not None and torso_valid
            else None
        )

        if cog is not None:
            state.history.append(_Sample(now, cog, torso_deg))
            self._trim(state, now)

        signal = self._detect(state, now, frames_per_second=float(fps))
        if signal is not None:
            state.last_evidence_time = now

        if state.active:
            expired = now - state.start_time >= self.config.display_seconds
            faded = now - state.last_evidence_time > self.config.release_seconds
            if expired or faded:
                state.active = False
                state.armed = False
                state.last_trigger_time = now
                return INACTIVE
            return QuickHintStatus(
                active=True,
                reason=state.reason,
                start_frame=state.start_frame,
                remaining_seconds=max(
                    0.0, self.config.display_seconds - (now - state.start_time)
                ),
                evidence_current=signal is not None and cog is not None and torso_deg is not None,
            )

        if not state.armed:
            # Re-arm only after the cue has cleared and the cooldown elapsed;
            # a sustained motion must not produce a new hint every frame.
            if signal is None and now - state.last_trigger_time >= self.config.cooldown_seconds:
                state.armed = True
            return INACTIVE

        if signal is not None:
            state.active = True
            state.start_frame = frame_num
            state.start_time = now
            state.last_evidence_time = now
            state.last_trigger_time = now
            state.reason = signal
            state.armed = False
            return QuickHintStatus(
                active=True,
                reason=state.reason,
                start_frame=state.start_frame,
                remaining_seconds=self.config.display_seconds,
                evidence_current=cog is not None and torso_deg is not None,
            )
        return INACTIVE

    def _trim(self, state: _PersonState, now: float) -> None:
        cutoff = now - self.config.max_history_seconds
        while state.history and state.history[0].time_seconds < cutoff:
            state.history.popleft()

    def _detect(
        self, state: _PersonState, now: float, frames_per_second: float
    ) -> str | None:
        if len(state.history) < 2:
            return None
        current = state.history[-1]
        reference = self._reference_sample(state, now, frames_per_second)
        if reference is None or current.cog_height <= reference.cog_height:
            return None

        drop = current.cog_height - reference.cog_height
        if current.torso_angle_deg is None or reference.torso_angle_deg is None:
            return None
        torso_change = abs(current.torso_angle_deg - reference.torso_angle_deg)

        strong_drop = drop >= self.config.descent_threshold
        support_drop = drop >= self.config.descent_support_threshold
        strong_torso = torso_change >= self.config.torso_change_threshold_deg
        support_torso = torso_change >= self.config.torso_support_threshold_deg

        # Require both a real downward displacement and a real torso change.
        # This rejects a low but static posture, a horizontal pose alone, and a
        # slow bend with no short-window movement.
        if strong_drop and support_torso:
            return REASON_FAST_DROP
        if strong_torso and support_drop:
            return REASON_FAST_DROP
        return None

    def _reference_sample(
        self, state: _PersonState, now: float, frames_per_second: float
    ) -> _Sample | None:
        target = now - self.config.lookback_seconds
        reference: _Sample | None = None
        for sample in reversed(state.history):
            if sample.time_seconds <= target:
                reference = sample
                break
        if reference is None:
            reference = state.history[0]
        age = now - reference.time_seconds
        if age < self.config.min_history_seconds:
            return None
        # Do not compare against a stale sample after a gap; the cue must
        # describe a short recent motion, not a slow change over several frames.
        max_age = self.config.lookback_seconds + max(0.1, 2.0 / max(frames_per_second, 1.0))
        if age > max_age:
            return None
        return reference
