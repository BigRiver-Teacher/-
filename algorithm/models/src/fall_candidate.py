"""Fall evidence candidates: fixed lifetime, normal release, current-geometry promotion.

Background
----------
The pre-refactor pipeline kept one tuple per person::

    self._pending_fall[person_id] = (frame_num, state, conf)

That tuple had three defects which this module closes without changing any model
input:

1. No fixed lifetime. A candidate created during one gesture could stay alive
   for the rest of the clip and later be "confirmed" by an unrelated motion.
2. No release condition. A person who visibly returned to normal still carried
   the old candidate, so a later geometry change could fabricate an event whose
   start time pointed back at the old gesture.
3. No geometric evidence. Promotion only asked "did the motion gate pass now",
   never "was there a real descent baseline before the gesture started".

Design boundaries
-----------------
* Read-only with respect to detection: this module never creates incidents and
  never mutates the feature vector, the LSTM window, the tracking state or the
  HUD. It only records evidence and reports a verdict.
* No new per-person history: the reference window is the existing 30-frame
  ``TrackManager`` sequence, so memory stays bounded by the track window.
* Conservative by default: missing or non-finite geometry never creates a
  promotable candidate, and a missing hip key point (which makes the extractor
  fall back to ``0.5``) is not accepted as descent evidence.
* No new thresholds: the motion-onset trigger reuses the values the
  presentation-only quick hint already uses.
"""

from __future__ import annotations

import logging
import math
import os
from dataclasses import dataclass

logger = logging.getLogger(__name__)

SOURCE_MOTION_ONSET = "MOTION_ONSET"
SOURCE_MODEL_FALL = "MODEL_FALL"

# Verdict kinds returned by ``FallCandidateManager.observe``.
VERDICT_NONE = "NONE"
VERDICT_CREATED = "CREATED"
VERDICT_UPDATED = "UPDATED"
VERDICT_RELEASED = "RELEASED"
VERDICT_EXPIRED = "EXPIRED"
VERDICT_ELIGIBLE = "ELIGIBLE"

# Release reasons, logged once per transition.
RELEASE_NORMAL = "NORMAL_RESTORED"
RELEASE_TIMEOUT = "EXPIRED"
RELEASE_OBSERVATION_GAP = "OBSERVATION_GAP"
RELEASE_LOST = "TARGET_LOST"
RELEASE_IDENTITY = "IDENTITY_CHANGED"
RELEASE_NEVER_VALID = "BASELINE_UNUSABLE"

FALL_STATES = {"falling", "fallen"}

# cog_height (feature index 1) is normalised so 1.0 is the frame bottom.
COG_FEATURE_INDEX = 1


def _finite(value: object) -> float | None:
    try:
        number = float(value)  # type: ignore[arg-type]
    except (TypeError, ValueError):
        return None
    return number if math.isfinite(number) else None


def _env_float(name: str, default: float, minimum: float = 0.0) -> float:
    raw = os.environ.get(name)
    if raw is None or not raw.strip():
        return default
    try:
        value = float(raw.strip())
    except ValueError:
        logger.warning("%s=%r 非法，使用默认值 %s", name, raw, default)
        return default
    if not math.isfinite(value) or value < minimum:
        logger.warning("%s=%r 超出范围，使用默认值 %s", name, raw, default)
        return default
    return value


def _env_int(name: str, default: int, minimum: int = 1) -> int:
    raw = os.environ.get(name)
    if raw is None or not raw.strip():
        return default
    try:
        value = int(raw.strip())
    except ValueError:
        logger.warning("%s=%r 非法，使用默认值 %s", name, raw, default)
        return default
    if value < minimum:
        logger.warning("%s=%r 低于下限，已提升为 %s", name, raw, minimum)
        return minimum
    return value


@dataclass(frozen=True)
class FallCandidateConfig:
    """Lifetimes and evidence thresholds for candidates.

    All durations are seconds and get converted with the clip/session fps, so a
    segment boundary can never stretch or shrink them.
    """

    model_ttl_seconds: float = 1.0
    motion_ttl_seconds: float = 4.0
    normal_release_seconds: float = 0.25
    normal_release_min_frames: int = 3
    max_observation_gap_seconds: float = 0.25
    baseline_observations: int = 5
    motion_lookback_seconds: float = 0.45
    motion_min_history_seconds: float = 0.18
    descent_threshold: float = 0.20
    torso_threshold_deg: float = 35.0

    @classmethod
    def from_env(
        cls,
        *,
        descent_threshold: float = 0.20,
        torso_threshold_deg: float = 35.0,
        motion_lookback_seconds: float = 0.45,
        motion_min_history_seconds: float = 0.18,
    ) -> "FallCandidateConfig":
        """Read timing from the environment; reuse caller-supplied thresholds.

        ``descent_threshold`` / ``torso_threshold_deg`` / lookback values are
        passed in from the existing quick-hint configuration so this module
        introduces no new numeric constants of its own.
        """
        return cls(
            model_ttl_seconds=_env_float("FALL_PENDING_MODEL_TTL_SECONDS", 1.0, 0.05),
            motion_ttl_seconds=_env_float("FALL_PENDING_MOTION_TTL_SECONDS", 4.0, 0.05),
            normal_release_seconds=_env_float(
                "FALL_PENDING_NORMAL_RELEASE_SECONDS", 0.25, 0.0
            ),
            normal_release_min_frames=_env_int(
                "FALL_PENDING_NORMAL_RELEASE_FRAMES", 3, 1
            ),
            max_observation_gap_seconds=_env_float(
                "FALL_PENDING_MAX_OBSERVATION_GAP_SECONDS", 0.25, 0.05
            ),
            baseline_observations=_env_int("FALL_PENDING_BASELINE_OBSERVATIONS", 5, 1),
            motion_lookback_seconds=motion_lookback_seconds,
            motion_min_history_seconds=motion_min_history_seconds,
            descent_threshold=descent_threshold,
            torso_threshold_deg=torso_threshold_deg,
        )

    @classmethod
    def from_settings(
        cls,
        settings,
        *,
        descent_threshold: float,
        torso_threshold_deg: float,
        motion_lookback_seconds: float,
        motion_min_history_seconds: float,
    ) -> "FallCandidateConfig":
        return cls(
            model_ttl_seconds=settings.pending_model_ttl_seconds,
            motion_ttl_seconds=settings.pending_motion_ttl_seconds,
            normal_release_seconds=settings.pending_normal_release_seconds,
            normal_release_min_frames=settings.pending_normal_release_frames,
            max_observation_gap_seconds=settings.pending_max_observation_gap_seconds,
            baseline_observations=settings.pending_baseline_observations,
            motion_lookback_seconds=motion_lookback_seconds,
            motion_min_history_seconds=motion_min_history_seconds,
            descent_threshold=descent_threshold,
            torso_threshold_deg=torso_threshold_deg,
        )


@dataclass
class PendingFallCandidate:
    """One person's frozen descent evidence and its promotion deadline."""

    person_id: int
    source: str
    onset_frame: int
    created_frame: int
    expires_frame: int
    baseline_cog: float
    baseline_frame: int
    baseline_valid_observations: int
    last_seen_frame: int
    qualifying_fall_count: int = 0
    peak_fall_score: float = 0.0
    normal_since_frame: int | None = None
    normal_frames: int = 0
    last_support_frame: int | None = None
    # 首次同时满足“高置信跌倒 + 连续确认帧数”的时刻；MODEL_FALL 的事件起点取它，
    # 而不是更早的候选创建帧——创建帧只代表第一次看到跌倒类输出。
    confirmed_frame: int | None = None
    promoted: bool = False

    @property
    def event_start_frame(self) -> int:
        """事件起点：动作起点优先，其次模型首次确认时刻。"""
        if self.source == SOURCE_MOTION_ONSET:
            return self.onset_frame
        if self.confirmed_frame is not None:
            return self.confirmed_frame
        return self.created_frame

    @property
    def age_frames(self) -> int:
        return self.last_seen_frame - self.created_frame


@dataclass(frozen=True)
class CandidateVerdict:
    """Read-only outcome of one frame for one person."""

    kind: str
    candidate: PendingFallCandidate | None = None
    reason: str = ""
    baseline_cog: float | None = None


class FallCandidateManager:
    """Per-person evidence manager shared by files and live sessions."""

    def __init__(self, config: FallCandidateConfig | None = None):
        self.config = config or FallCandidateConfig()
        self._candidates: dict[int, PendingFallCandidate] = {}
        self._release_log: dict[int, str] = {}
        self._promoted_count = 0

    # ------------------------------------------------------------------
    # Queries
    # ------------------------------------------------------------------

    def has_candidate(self, person_id: int) -> bool:
        return person_id in self._candidates

    def get(self, person_id: int) -> PendingFallCandidate | None:
        return self._candidates.get(person_id)

    def active_person_ids(self) -> set[int]:
        return set(self._candidates)

    @property
    def promoted_count(self) -> int:
        return self._promoted_count

    def reset(self) -> None:
        self._candidates.clear()
        self._release_log.clear()
        self._promoted_count = 0

    def discard_missing(self, visible_person_ids: set[int], frame_num: int) -> list[tuple[int, str]]:
        """Release candidates whose person disappeared from the frame."""
        released: list[tuple[int, str]] = []
        for person_id in list(self._candidates):
            if person_id in visible_person_ids:
                continue
            released.append((person_id, self._release(person_id, RELEASE_LOST, frame_num)))
        return released

    # ------------------------------------------------------------------
    # Per-frame update
    # ------------------------------------------------------------------

    def observe(
        self,
        *,
        person_id: int,
        frame_num: int,
        fps: float,
        sequence,
        bbox,
        frame_height: float,
        features,
        cog_valid: bool,
        sequence_cog_validity=None,
        raw_state: str | None,
        raw_score: float | None,
        confidence_threshold: float,
        confirmation_count: int,
        confirmation_required: int,
        has_incident: bool,
        feature_version: str = "v2",
    ) -> CandidateVerdict:
        """Update evidence for one person on one frame.

        The order below is intentional and must not be swapped:

        1. identity / continuity guard (an existing incident ends candidacy),
        2. normal-restored release (so a recovered person drops the old gesture),
        3. expiry by lifetime and observation gap,
        4. evidence accumulation (high-confidence fall frames only),
        5. motion-onset creation and promotion eligibility.
        """
        fps = float(fps) if fps and math.isfinite(float(fps)) else 0.0
        if fps <= 0.0:
            return CandidateVerdict(VERDICT_NONE, reason="NO_FPS")

        existing = self._candidates.get(person_id)

        # 1. An incident that already exists owns this person; candidacy is over.
        if has_incident:
            if existing is not None:
                self._release(person_id, RELEASE_IDENTITY, frame_num)
            return CandidateVerdict(VERDICT_NONE, reason="HAS_INCIDENT")

        is_fall_state = bool(raw_state) and raw_state in FALL_STATES
        score = _finite(raw_score)
        is_high_conf_fall = (
            is_fall_state
            and score is not None
            and score >= float(confidence_threshold)
        )
        is_high_conf_normal = (
            raw_state == "normal" and score is not None and score >= float(confidence_threshold)
        )

        # 2. A person who is observably normal again must not keep old evidence.
        if existing is not None and is_high_conf_normal:
            existing.normal_frames += 1
            if existing.normal_since_frame is None:
                existing.normal_since_frame = frame_num
                existing.normal_frames = 1
            normal_span_seconds = (frame_num - existing.normal_since_frame) / fps
            if (
                existing.normal_frames >= self.config.normal_release_min_frames
                and normal_span_seconds >= self.config.normal_release_seconds
            ):
                self._release(person_id, RELEASE_NORMAL, frame_num)
                return CandidateVerdict(VERDICT_RELEASED, reason=RELEASE_NORMAL)
        elif existing is not None and not is_high_conf_normal:
            # Any interruption restarts the normal streak; short抖动 stays tolerated.
            existing.normal_since_frame = None
            existing.normal_frames = 0

        # 3. Lifetime and observation gap.
        if existing is not None:
            gap_frames = max(1, int(round(self.config.max_observation_gap_seconds * fps)))
            if frame_num - existing.last_seen_frame > gap_frames:
                self._release(person_id, RELEASE_OBSERVATION_GAP, frame_num)
                return CandidateVerdict(VERDICT_EXPIRED, reason=RELEASE_OBSERVATION_GAP)
            if frame_num >= existing.expires_frame:
                self._release(person_id, RELEASE_TIMEOUT, frame_num)
                return CandidateVerdict(VERDICT_EXPIRED, reason=RELEASE_TIMEOUT)
            existing.last_seen_frame = frame_num

        # 4. Evidence accumulation on the raw prediction only.
        if existing is not None:
            if is_high_conf_fall:
                existing.qualifying_fall_count += 1
                existing.peak_fall_score = max(existing.peak_fall_score, score or 0.0)
                existing.last_support_frame = frame_num
            else:
                existing.qualifying_fall_count = 0
                existing.last_support_frame = None

        # 5a. Motion onset before the LSTM window is ready (fast fall at start).
        created = False
        if existing is None and not is_high_conf_fall:
            baseline = self._motion_onset_baseline(
                sequence=sequence,
                fps=fps,
                bbox=bbox,
                frame_height=frame_height,
                features=features,
                cog_valid=cog_valid,
                feature_version=feature_version,
                cog_validity=sequence_cog_validity,
            )
            if baseline is not None:
                baseline_cog, baseline_frame, observations = baseline
                existing = PendingFallCandidate(
                    person_id=person_id,
                    source=SOURCE_MOTION_ONSET,
                    onset_frame=frame_num,
                    created_frame=frame_num,
                    expires_frame=frame_num
                    + max(1, int(round(self.config.motion_ttl_seconds * fps))),
                    baseline_cog=baseline_cog,
                    # 偏移量换算成绝对帧号，便于日志/验收对照真实画面。
                    baseline_frame=frame_num + baseline_frame,
                    baseline_valid_observations=observations,
                    last_seen_frame=frame_num,
                )
                self._candidates[person_id] = existing
                self._release_log.pop(person_id, None)
                created = True

        # 5b. Model-triggered candidacy once the LSTM already confirms a fall but
        # the motion gate rejected it for lack of observable displacement.
        # The frozen baseline is the highest standing position still inside the
        # window, so later frames can still prove the descent even after the
        # original standing frames scroll out of the 30-frame window.
        if existing is None and is_high_conf_fall and cog_valid:
            current_cog = _cog_at(sequence, -1)
            reference = _window_min_cog(sequence, sequence_cog_validity)
            bbox_height = _bbox_height(bbox)
            if current_cog is not None and bbox_height and bbox_height > 0 and frame_height > 0:
                baseline = reference if reference is not None else current_cog
                existing = PendingFallCandidate(
                    person_id=person_id,
                    source=SOURCE_MODEL_FALL,
                    onset_frame=frame_num,
                    created_frame=frame_num,
                    expires_frame=frame_num
                    + max(1, int(round(self.config.model_ttl_seconds * fps))),
                    baseline_cog=baseline,
                    baseline_frame=frame_num,
                    baseline_valid_observations=len(sequence) if reference is not None else 1,
                    last_seen_frame=frame_num,
                    qualifying_fall_count=1,
                    peak_fall_score=score or 0.0,
                    last_support_frame=frame_num,
                )
                self._candidates[person_id] = existing
                self._release_log.pop(person_id, None)
                created = True

        if existing is None:
            return CandidateVerdict(VERDICT_NONE)

        # 6. Promotion requires current high-confidence evidence and the
        #    confirmation gate; the caller still has to pass the motion gate
        #    against the frozen baseline.
        if (
            is_high_conf_fall
            and confirmation_count >= max(1, confirmation_required)
            and cog_valid
        ):
            if existing.confirmed_frame is None:
                existing.confirmed_frame = frame_num
            return CandidateVerdict(
                VERDICT_ELIGIBLE,
                candidate=existing,
                baseline_cog=existing.baseline_cog,
            )

        return CandidateVerdict(
            VERDICT_CREATED if created else VERDICT_UPDATED,
            candidate=existing,
        )

    def take(self, person_id: int) -> PendingFallCandidate | None:
        """Remove and return a candidate that has just been promoted."""
        candidate = self._candidates.pop(person_id, None)
        if candidate is not None:
            candidate.promoted = True
            self._promoted_count += 1
            self._release_log.pop(person_id, None)
        return candidate

    # ------------------------------------------------------------------
    # Internals
    # ------------------------------------------------------------------

    def _release(self, person_id: int, reason: str, frame_num: int) -> str:
        self._candidates.pop(person_id, None)
        if self._release_log.get(person_id) != reason:
            self._release_log[person_id] = reason
            logger.info(
                "跌倒候选取消: Person %s frame %s reason=%s", person_id, frame_num, reason
            )
        return reason

    def _motion_onset_baseline(
        self,
        *,
        sequence,
        fps: float,
        bbox,
        frame_height: float,
        features,
        cog_valid: bool,
        feature_version: str,
        cog_validity=None,
    ) -> tuple[float, int, int] | None:
        """Detect 'descent + tilt' and freeze the pre-gesture CoG baseline.

        Returns ``(baseline_cog, baseline_index_offset, observations)`` where the
        offset is negative (frames back from the current frame). Returns ``None``
        unless there is a real observed descent baseline to freeze.
        """
        if not cog_valid:
            return None
        bbox_height = _bbox_height(bbox)
        frame_h = _finite(frame_height)
        if not bbox_height or bbox_height <= 0 or not frame_h or frame_h <= 0:
            return None

        torso = _torso_deviation_deg(features, feature_version)
        if torso is None or torso < self.config.torso_threshold_deg:
            return None

        try:
            rows = list(sequence)
        except TypeError:
            return None
        if not rows:
            return None

        lookback = max(1, int(round(self.config.motion_lookback_seconds * fps)))
        min_history = max(1, int(round(self.config.motion_min_history_seconds * fps)))
        window = rows[-lookback:]
        if len(window) < min_history:
            return None

        current = _cog_at(window, -1)
        if current is None:
            return None

        # Baseline is the highest standing position (smallest normalised 1.0=bottom).
        usable = [
            (offset, cog)
            for offset, row in enumerate(window)
            if (
                (cog_validity is None or bool(cog_validity[-len(window) + offset]))
                and (cog := _finite(row[COG_FEATURE_INDEX])) is not None
            )
        ]
        if not usable:
            return None
        ref_offset, reference = min(usable, key=lambda item: item[1])

        descent = (current - reference) * frame_h / bbox_height
        if descent < self.config.descent_threshold:
            return None

        # Freeze the median of the last few valid observations before this frame
        # so a single noisy frame cannot become the reference.
        pre_gesture = [cog for _, cog in usable if cog <= reference + 1e-9]
        tail = pre_gesture[-self.config.baseline_observations :]
        if not tail:
            return None
        tail.sort()
        median = tail[len(tail) // 2]
        # The frozen baseline is stored as a normalised CoG value; the frame
        # offset is informational only and never used for arithmetic. It is
        # relative to the current frame (<= -1) so the caller can record the
        # absolute frame the standing reference came from.
        return float(median), ref_offset - (len(window) - 1), len(tail)


def _bbox_height(bbox) -> float | None:
    try:
        height = float(bbox[3]) - float(bbox[1])
    except (TypeError, ValueError, IndexError):
        return None
    return height if math.isfinite(height) and height > 0 else None


def _cog_at(sequence, index: int) -> float | None:
    try:
        row = sequence[index]
        return _finite(row[COG_FEATURE_INDEX])
    except (TypeError, ValueError, IndexError, KeyError):
        return None


def _window_min_cog(sequence, validity=None) -> float | None:
    """Highest standing position inside the current feature window (smallest CoG)."""
    values: list[float] = []
    try:
        rows = list(sequence)
    except TypeError:
        return None
    for index, row in enumerate(rows):
        if validity is not None and index < len(validity) and not validity[index]:
            continue
        cog = _finite(row[COG_FEATURE_INDEX])
        if cog is not None:
            values.append(cog)
    return min(values) if values else None


def _torso_deviation_deg(features, feature_version: str) -> float | None:
    """Mirror the motion gate's angle convention without adding new values."""
    if features is None:
        return None
    if (feature_version or "v1").lower() == "v2":
        raw = _finite(getattr(features, "torso_angle", None))
        if raw is None or not bool(getattr(features, "torso_visible", 0.0)):
            return None
        return max(0.0, min(180.0, raw * 180.0))
    raw = _finite(getattr(features, "body_angle", None))
    if raw is None:
        return None
    return max(0.0, min(180.0, raw * 180.0))
