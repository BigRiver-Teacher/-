"""Explainable HUD for fall-detection output videos.

This module is presentation-only. It reads the raw LSTM prediction, the
feature values that were already extracted for the model, the track buffer
progress and the confirmation-gate progress. It never mutates model inputs,
gate counters, confidence thresholds or incident association.

Video labels are English because OpenCV's Hershey fonts cannot render Chinese
without shipping an extra font file.
"""

from __future__ import annotations

import logging
import math
from dataclasses import dataclass
from typing import Any, Iterable, Sequence

logger = logging.getLogger(__name__)

HUD_MODES = ("off", "compact", "detail")

STATUS_WARMING_UP = "WARMING UP"
STATUS_MONITORING = "MONITORING"
STATUS_CHECKING = "CHECKING"
STATUS_QUICK_HINT = "MOTION WARNING"
STATUS_BELOW_THRESHOLD = "BELOW EVENT THRESHOLD"
STATUS_EVENT = "FALL EVENT"
STATUS_TARGET_UNCERTAIN = "TARGET UNCERTAIN"

FALL_STATES = {"falling", "fallen"}

# BGR colors. Kept local so the HUD has no dependency on the drawing helpers.
STATUS_COLORS: dict[str, tuple[int, int, int]] = {
    STATUS_WARMING_UP: (255, 128, 0),       # blue
    STATUS_MONITORING: (0, 200, 0),          # green
    STATUS_CHECKING: (0, 215, 255),          # yellow
    STATUS_QUICK_HINT: (0, 191, 255),        # amber/yellow
    STATUS_BELOW_THRESHOLD: (185, 185, 185), # neutral gray
    STATUS_EVENT: (0, 0, 255),              # red
    STATUS_TARGET_UNCERTAIN: (0, 165, 255),  # orange
}

STATUS_PRIORITY = {
    STATUS_EVENT: 0,
    STATUS_CHECKING: 1,
    STATUS_QUICK_HINT: 2,
    STATUS_BELOW_THRESHOLD: 3,
    STATUS_WARMING_UP: 4,
    STATUS_MONITORING: 5,
    STATUS_TARGET_UNCERTAIN: 6,
}

Rect = tuple[int, int, int, int]


@dataclass(frozen=True)
class HudFeatures:
    """Display-only view of the feature vector used by the current frame."""

    feature_version: str
    torso_angle_deg: float | None = None
    torso_valid: bool | None = None
    leg_angle_deg: float | None = None
    legs_valid: bool | None = None
    cog_height: float | None = None
    cog_delta: float | None = None
    bbox_aspect_ratio: float | None = None
    keypoint_confidence: float | None = None


@dataclass(frozen=True)
class HudObservation:
    """One visible logical person's HUD data for one frame.

    ``raw_state``/``raw_score`` are the model's own prediction. They are kept
    separate from the gate's display state and from the final event decision.
    """

    person_id: int
    bbox: tuple[float, float, float, float]
    raw_state: str | None
    raw_score: float | None
    window_fill: int
    window_capacity: int
    gate_count: int
    gate_required: int
    gate_confirmed: bool
    event_threshold: float
    formal_event: bool
    event_id: int | None
    features: HudFeatures
    quick_hint_active: bool = False
    quick_hint_reason: str | None = None
    quick_hint_start_frame: int | None = None

    @property
    def classification_available(self) -> bool:
        """Whether a full window was classified on this frame."""
        return self.raw_state is not None


@dataclass(frozen=True)
class HudCard:
    """A rendered card description, independent of OpenCV."""

    person_id: int
    status: str
    status_color: tuple[int, int, int]
    rows: tuple[tuple[str, str], ...]


def normalize_hud_mode(mode: str | None) -> str:
    """Return a valid HUD mode, falling back to compact on bad input."""
    value = (mode or "compact").strip().lower()
    if value in HUD_MODES:
        return value
    logger.warning("未知 HUD 模式 %r，回退为 compact", mode)
    return "compact"


def _finite(value: Any) -> float | None:
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    return number if math.isfinite(number) else None


def _to_degrees(normalized: float | None) -> float | None:
    """Convert a 0..1 normalized angle to degrees for display only."""
    if normalized is None:
        return None
    return max(0.0, min(180.0, normalized * 180.0))


def features_from_vector(vector: Any, feature_version: str) -> HudFeatures:
    """Adapt a v1/v2 feature vector into display data without mutating it."""
    version = (feature_version or "v1").strip().lower()
    if version == "v2":
        torso_raw = _finite(getattr(vector, "torso_angle", None))
        torso_flag = getattr(vector, "torso_visible", None)
        torso_valid = None if torso_flag is None else bool(torso_flag)
        leg_raw = _finite(getattr(vector, "leg_angle", None))
        leg_flag = getattr(vector, "legs_visible", None)
        legs_valid = None if leg_flag is None else bool(leg_flag)
        return HudFeatures(
            feature_version="v2",
            # An invalid v2 angle must be shown as N/A, never as "0 deg".
            torso_angle_deg=_to_degrees(torso_raw) if torso_valid is True else None,
            torso_valid=torso_valid,
            leg_angle_deg=_to_degrees(leg_raw) if legs_valid is True else None,
            legs_valid=legs_valid,
            cog_height=_finite(getattr(vector, "cog_height", None)),
            cog_delta=_finite(getattr(vector, "vertical_velocity", None)),
            bbox_aspect_ratio=_finite(getattr(vector, "bbox_aspect_ratio", None)),
            keypoint_confidence=_finite(getattr(vector, "keypoint_confidence", None)),
        )

    # v1 has a body angle but no torso/leg validity flags. Do not invent them.
    return HudFeatures(
        feature_version="v1",
        torso_angle_deg=_to_degrees(_finite(getattr(vector, "body_angle", None))),
        torso_valid=None,
        leg_angle_deg=None,
        legs_valid=None,
        cog_height=_finite(getattr(vector, "cog_height", None)),
        cog_delta=_finite(getattr(vector, "vertical_velocity", None)),
        bbox_aspect_ratio=_finite(getattr(vector, "bbox_aspect_ratio", None)),
        keypoint_confidence=_finite(getattr(vector, "keypoint_confidence", None)),
    )


def resolve_status(observation: HudObservation) -> str:
    """Map raw prediction, gate progress, fast hint and event state to a status.

    Model evidence outranks the fast hint: once LSTM predicts a fall, the HUD
    shows CHECKING/BELOW EVENT THRESHOLD rather than turning the hint into a
    model conclusion. A formal event always wins.
    """
    if observation.formal_event:
        return STATUS_EVENT

    raw_state = (observation.raw_state or "").strip().lower()
    if raw_state in FALL_STATES:
        if not observation.gate_confirmed:
            return STATUS_CHECKING
        if (
            observation.raw_score is not None
            and observation.raw_score < observation.event_threshold
        ):
            return STATUS_BELOW_THRESHOLD
        # Gate passed and score passed, but the current target is not the
        # confirmed target of an active event. Never attach another person's
        # event to this observation.
        return STATUS_TARGET_UNCERTAIN

    if observation.quick_hint_active:
        return STATUS_QUICK_HINT
    if not observation.classification_available:
        return STATUS_WARMING_UP
    return STATUS_MONITORING


def status_color(status: str, raw_state: str | None = None) -> tuple[int, int, int]:
    """Return the BGR color for a status (event color follows the class)."""
    if status == STATUS_EVENT:
        return (0, 0, 255) if (raw_state or "").lower() == "falling" else (0, 165, 255)
    return STATUS_COLORS.get(status, (200, 200, 200))


def _format_score(score: float | None) -> str:
    value = _finite(score)
    if value is None:
        return "--"
    return f"{max(0.0, min(1.0, value)) * 100:.0f}%"


def _format_angle(angle_deg: float | None) -> str:
    value = _finite(angle_deg)
    return "N/A" if value is None else f"{value:.0f} deg"


def _format_number(value: float | None) -> str:
    number = _finite(value)
    return "--" if number is None else f"{number:.2f}"


def _format_velocity(delta: float | None) -> str:
    """Describe normalized CoG displacement, never m/s or a physical speed."""
    value = _finite(delta)
    if value is None:
        return "--"
    if abs(value) < 0.0005:
        return "FLAT 0.000"
    direction = "DOWN" if value > 0 else "UP"
    return f"{direction} {abs(value):.3f}"


def _format_gate(count: int, required: int) -> str:
    """Clamp only the displayed counter; the gate's own state is untouched."""
    required_value = max(1, int(required))
    count_value = max(0, min(int(count), required_value))
    return f"{count_value} / {required_value}"


def _validity_text(valid: bool | None, detail: bool) -> str:
    if valid is None:
        return "UNSUPPORTED" if detail else "N/A"
    if valid:
        return "VALID" if detail else "OK"
    return "UNAVAILABLE" if detail else "N/A"


def _features_text(features: HudFeatures, detail: bool) -> str:
    if features.feature_version != "v2":
        return "V1 (NO VALIDITY)"
    torso = _validity_text(features.torso_valid, detail)
    legs = _validity_text(features.legs_valid, detail)
    return f"TORSO {torso} | LEGS {legs}"


def build_card(observation: HudObservation, detail: bool = False) -> HudCard:
    """Build the text rows for one compact or detailed card."""
    status = resolve_status(observation)
    rows: list[tuple[str, str]] = []
    raw_name = (observation.raw_state or "UNKNOWN").upper()

    if not observation.classification_available:
        rows.append(("WINDOW", f"{observation.window_fill} / {observation.window_capacity}"))
        rows.append(("LSTM", "--"))
    else:
        rows.append(("LSTM", f"{raw_name} {_format_score(observation.raw_score)}"))
        if status in (STATUS_CHECKING, STATUS_BELOW_THRESHOLD) or (
            status == STATUS_EVENT and detail
        ):
            rows.append(
                ("GATE", _format_gate(observation.gate_count, observation.gate_required))
            )

    features = observation.features
    if features.feature_version == "v2":
        rows.append(("TORSO", _format_angle(features.torso_angle_deg)))
    else:
        rows.append(("BODY", _format_angle(features.torso_angle_deg)))

    if detail:
        if features.feature_version == "v2":
            rows.append(("LEG", _format_angle(features.leg_angle_deg)))
        rows.append(
            (
                "COG dNorm",
                f"{_format_number(features.cog_height)} | "
                f"{_format_velocity(features.cog_delta)}",
            )
        )
        rows.append(("BBOX", _format_number(features.bbox_aspect_ratio)))
        rows.append(("KP", _format_score(features.keypoint_confidence)))

    rows.append(("FEATURES", _features_text(features, detail)))

    if (
        observation.quick_hint_active
        and status != STATUS_EVENT
        and (status == STATUS_QUICK_HINT or detail)
    ):
        rows.append(("REASON", observation.quick_hint_reason or "MOTION"))

    if detail:
        rows.append(("WINDOW", f"{observation.window_fill} / {observation.window_capacity}"))
        rows.append(("EVENT >=", _format_score(observation.event_threshold)))
        if status == STATUS_EVENT:
            rows.append(
                ("EVENT ID", f"#{observation.event_id}" if observation.event_id else "ACTIVE")
            )

    return HudCard(
        person_id=observation.person_id,
        status=status,
        status_color=status_color(status, observation.raw_state),
        rows=tuple(rows),
    )


def use_detail_view(
    mode: str,
    person_count: int,
    frame_width: int,
    frame_height: int,
    max_detail_cards: int = 3,
) -> bool:
    """Detail mode is only useful when there are few people and enough pixels."""
    return (
        mode == "detail"
        and person_count <= max_detail_cards
        and frame_width >= 640
        and frame_height >= 480
    )


def _as_rect(bbox: Sequence[float]) -> Rect:
    x1, y1, x2, y2 = [int(round(float(value))) for value in bbox]
    if x2 < x1:
        x1, x2 = x2, x1
    if y2 < y1:
        y1, y2 = y2, y1
    return x1, y1, x2, y2


def _overlap_area(first: Rect, second: Rect) -> int:
    left = max(first[0], second[0])
    top = max(first[1], second[1])
    right = min(first[2], second[2])
    bottom = min(first[3], second[3])
    if right <= left or bottom <= top:
        return 0
    return (right - left) * (bottom - top)


def place_card(
    card_width: int,
    card_height: int,
    bbox: Sequence[float],
    frame_width: int,
    frame_height: int,
    occupied: Iterable[Rect] = (),
    safe_top: int = 0,
    safe_bottom: int = 0,
    last_position: tuple[int, int] | None = None,
    gap: int = 8,
) -> tuple[int, int]:
    """Choose a stable, in-frame card position, preferring the bbox side.

    Candidates are tried in a deterministic order. A zero-overlap candidate
    wins immediately; otherwise the least-overlapping candidate is used.
    """
    x1, y1, x2, y2 = _as_rect(bbox)
    max_x = max(0, frame_width - card_width)
    bottom_limit = frame_height - max(0, safe_bottom)
    max_y = bottom_limit - card_height
    min_y = max(0, safe_top)
    if max_y < min_y:
        # The safe area is smaller than the card; fall back to the frame edge
        # rather than producing a negative coordinate.
        min_y = max(0, min(safe_top, frame_height - card_height))
        max_y = max(min_y, frame_height - card_height)

    candidates: list[tuple[int, int]] = []
    if last_position is not None:
        candidates.append((int(last_position[0]), int(last_position[1])))
    candidates.extend(
        [
            (x2 + gap, y1),
            (x1 - card_width - gap, y1),
            (x1, y1 - card_height - gap),
            (x1, y2 + gap),
            (gap, safe_top),
            (frame_width - card_width - gap, safe_top),
            (gap, bottom_limit - card_height),
            (frame_width - card_width - gap, bottom_limit - card_height),
        ]
    )

    occupied_rects = list(occupied)
    own_rect = (x1, y1, x2, y2)
    best: tuple[int, int] | None = None
    best_score: int | None = None
    for candidate_x, candidate_y in candidates:
        px = max(0, min(int(candidate_x), max_x))
        py = max(min_y, min(int(candidate_y), max_y))
        rect = (px, py, px + card_width, py + card_height)
        # Never cover the person the card describes, even when clamping a
        # candidate against the frame edge.
        score = _overlap_area(rect, own_rect)
        score += sum(_overlap_area(rect, other) for other in occupied_rects)
        if score == 0:
            return px, py
        if best_score is None or score < best_score:
            best = (px, py)
            best_score = score

    return best if best is not None else (0, min_y)


class HudRenderer:
    """Draw compact/detail HUD cards on annotated frames."""

    def __init__(
        self,
        mode: str = "compact",
        max_cards: int = 6,
        max_detail_cards: int = 3,
        gap: int = 8,
    ) -> None:
        self.mode = normalize_hud_mode(mode)
        self.max_cards = max(1, int(max_cards))
        self.max_detail_cards = max(1, int(max_detail_cards))
        self.gap = max(1, int(gap))
        self._last_positions: dict[int, tuple[int, int]] = {}

    def reset(self) -> None:
        """Forget stable positions between videos."""
        self._last_positions.clear()

    def draw(
        self,
        frame: Any,
        observations: Sequence[HudObservation],
        person_boxes: Iterable[Sequence[float]] = (),
        top_reserved: int = 0,
        bottom_reserved: int = 0,
    ) -> Any:
        """Draw cards and return the frame (modified in place)."""
        if self.mode == "off" or not observations:
            return frame

        try:
            import cv2
        except ImportError:  # pragma: no cover - the pipeline already needs cv2
            logger.warning("OpenCV 不可用，跳过 HUD 绘制")
            return frame

        height, width = frame.shape[:2]
        # 字号随帧高真实缩放。下限收到 0.5，避免 480x270 这类小画面被强制
        # 放大到 0.85 后，单张卡片就占掉半屏、把人物整个糊住。
        scale = min(max(height / 720.0, 0.5), 1.6)
        font_scale = 0.55 * scale
        line_height = max(int(round(26 * scale)), 16)
        padding = max(6, int(round(7 * scale)))
        accent = max(3, int(round(4 * scale)))
        gap = max(4, int(round(self.gap * scale)))
        thickness = max(1, int(round(scale * 1.2)))
        font = cv2.FONT_HERSHEY_SIMPLEX
        text_color = (245, 245, 245)
        key_color = (185, 185, 185)

        ordered = sorted(
            observations,
            key=lambda item: (
                STATUS_PRIORITY.get(resolve_status(item), 99),
                item.person_id,
            ),
        )[: self.max_cards]
        detail = use_detail_view(self.mode, len(ordered), width, height, self.max_detail_cards)

        # 画面不高或同屏不止一人时，卡片降级为单行标签：
        # 只保留 "PERSON n + 状态"，把画面让给人形与骨架。
        # 这是"检测看着劣质"的主因——原来每个目标铺 5 行面板，几个人就糊满屏。
        header_only = height < 600 or len(ordered) > 1

        def simplify(card: HudCard) -> HudCard:
            if not header_only:
                return card
            return HudCard(
                person_id=card.person_id,
                status=card.status,
                status_color=card.status_color,
                rows=(),
            )


        occupied: list[Rect] = []
        for box in person_boxes:
            try:
                occupied.append(_as_rect(box))
            except (TypeError, ValueError):
                continue

        current_ids = {item.person_id for item in ordered}
        self._last_positions = {
            person_id: position
            for person_id, position in self._last_positions.items()
            if person_id in current_ids
        }

        def measure(text: str) -> tuple[int, int, int]:
            (text_width, text_height), baseline = cv2.getTextSize(
                text, font, font_scale, thickness
            )
            return int(text_width), int(text_height), int(baseline)

        def metrics_for(card: HudCard):
            header_width, header_height, header_baseline = measure(
                f"PERSON {card.person_id}"
            )
            status_width, status_height, status_baseline = measure(card.status)
            key_width = max((measure(key)[0] for key, _ in card.rows), default=0)
            value_width = max((measure(value)[0] for _, value in card.rows), default=0)
            inner_width = max(
                header_width + gap + status_width,
                key_width + gap + value_width,
            )
            card_width = padding * 2 + accent + inner_width
            card_height = (
                padding * 2
                + max(header_height, status_height)
                + line_height * len(card.rows)
                + max(header_baseline, status_baseline)
            )
            return (
                card_width,
                card_height,
                key_width,
                header_height,
                header_baseline,
                status_width,
                status_height,
            )

        for observation in ordered:
            card = simplify(build_card(observation, detail=detail))
            (
                card_width,
                card_height,
                key_width,
                header_height,
                header_baseline,
                status_width,
                status_height,
            ) = metrics_for(card)

            # A detail card is allowed to fall back to compact when it cannot
            # fit the frame's safe area. This is what keeps small previews and
            # crowded scenes readable.
            if detail and (
                card_width > width - 2 * padding
                or card_height > height - top_reserved - bottom_reserved - 2 * padding
            ):
                card = simplify(build_card(observation, detail=False))
                (
                    card_width,
                    card_height,
                    key_width,
                    header_height,
                    header_baseline,
                    status_width,
                    status_height,
                ) = metrics_for(card)

            x, y = place_card(
                card_width,
                card_height,
                observation.bbox,
                width,
                height,
                occupied,
                safe_top=max(0, int(top_reserved)),
                safe_bottom=max(0, int(bottom_reserved)),
                last_position=self._last_positions.get(observation.person_id),
                gap=gap,
            )
            card_rect = (x, y, x + card_width, y + card_height)
            if detail and any(
                _overlap_area(card_rect, other) > 0 for other in occupied
            ):
                # If a detailed card cannot avoid other people/cards, reduce it
                # to the compact form and try the placement again.
                card = simplify(build_card(observation, detail=False))
                (
                    card_width,
                    card_height,
                    key_width,
                    header_height,
                    header_baseline,
                    status_width,
                    status_height,
                ) = metrics_for(card)
                x, y = place_card(
                    card_width,
                    card_height,
                    observation.bbox,
                    width,
                    height,
                    occupied,
                    safe_top=max(0, int(top_reserved)),
                    safe_bottom=max(0, int(bottom_reserved)),
                    last_position=None,
                    gap=gap,
                )
            self._last_positions[observation.person_id] = (x, y)

            # Dark translucent panel with a status-colored left edge.
            roi = frame[y : y + card_height, x : x + card_width].copy()
            cv2.rectangle(
                frame,
                (x, y),
                (x + card_width, y + card_height),
                (18, 18, 18),
                -1,
            )
            cv2.addWeighted(
                frame[y : y + card_height, x : x + card_width],
                0.78,
                roi,
                0.22,
                0,
                frame[y : y + card_height, x : x + card_width],
            )
            cv2.rectangle(
                frame,
                (x, y),
                (x + card_width - 1, y + card_height - 1),
                card.status_color,
                1,
            )
            cv2.rectangle(
                frame,
                (x, y),
                (x + accent, y + card_height),
                card.status_color,
                -1,
            )

            text_x = x + accent + padding
            header_y = y + padding + max(header_height, status_height)
            cv2.putText(
                frame,
                f"PERSON {card.person_id}",
                (text_x, header_y),
                font,
                font_scale,
                text_color,
                thickness,
                cv2.LINE_AA,
            )
            status_x = x + card_width - padding - status_width
            cv2.putText(
                frame,
                card.status,
                (status_x, header_y),
                font,
                font_scale,
                card.status_color,
                thickness,
                cv2.LINE_AA,
            )

            value_x = text_x + key_width + gap
            for row_index, (key, value) in enumerate(card.rows, start=1):
                row_y = header_y + line_height * row_index
                cv2.putText(
                    frame,
                    key,
                    (text_x, row_y),
                    font,
                    font_scale,
                    key_color,
                    thickness,
                    cv2.LINE_AA,
                )
                cv2.putText(
                    frame,
                    value,
                    (value_x, row_y),
                    font,
                    font_scale,
                    text_color,
                    thickness,
                    cv2.LINE_AA,
                )

            occupied.append((x, y, x + card_width, y + card_height))

        return frame
