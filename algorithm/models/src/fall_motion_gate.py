"""报警前的“时序动作 + 位置变化”校验门（跌倒误检抑制）。

背景：LSTM 在抬手、摆臂、坐下、弯腰等日常动作上会偶发输出跌倒类；原有的
``FallStateGate`` 只保证“连续若干帧”，无法区分“姿态变了”和“人真的倒下去了”。
本门在创建/推进 alarm 事件之前追加两条时序证据：

1. 位置变化：该 track 已有的重心高度特征（``cog_height``，按画面高度归一化）
   在确认窗口内向下位移，且位移按该 track 当前人体框高度归一化后不小于
   ``FALL_MOTION_COM_DROP_RATIO``（默认 0.12）；
2. 躯干姿态：若特征版本提供躯干/身体角（v2 ``torso_angle``、v1 ``body_angle``），
   则要求其偏离竖直的角度不小于现有阈值——直接复用 ``QuickHintConfig``
   的躯干阈值（即 ``FALL_FAST_HINT_TORSO_DEG``，默认 35°），不新造数值。

设计约束：
- 门是只读判断：不新增每人历史缓存（复用 ``TrackManager`` 的 30 帧窗口），
  不修改特征向量、确认门计数、HUD 数据或事件对象；
- ``FALL_MOTION_GATE_ENABLED=false`` 时恒返回 allowed=True，行为与改造前一致；
- 发生任何几何/特征异常时一律拒绝（安全默认：宁可不报警）。
"""

from __future__ import annotations

import logging
import math
import os
from dataclasses import dataclass
from typing import Any

logger = logging.getLogger(__name__)

# 确认门的历史默认帧数：任何配置都不得低于它（硬约束）
MIN_CONFIRMATION_FRAMES = 3
DEFAULT_COM_DROP_RATIO = 0.12
# v1 与 v2 特征向量的第 2 位（下标 1）都是按画面高度归一化的重心高度
COG_FEATURE_INDEX = 1
# 位移基准的回溯窗口，与 TrackManager 的特征窗口一致
LOOKBACK_FRAMES = 30

REASON_DISABLED = "GATE_DISABLED"
REASON_ALLOWED = "MOTION_CONFIRMED"
REASON_FRAMES = "CONFIRMATION_PENDING"
REASON_NO_HISTORY = "NO_WINDOW_HISTORY"
REASON_GEOMETRY = "INVALID_GEOMETRY"
REASON_COM = "COM_DROP_TOO_SMALL"
REASON_TORSO = "TORSO_TOO_VERTICAL"
REASON_RISING = "COM_RISING_DURING_CONFIRMATION"


@dataclass(frozen=True)
class FallMotionGateConfig:
    """门配置；默认值即安全默认（开启 + 3 帧 + 0.12 重心下降比例）。

    阈值来自环境变量，便于不改代码完成标定与回滚对照。
    """

    enabled: bool = True
    min_frames: int = MIN_CONFIRMATION_FRAMES
    com_drop_ratio: float = DEFAULT_COM_DROP_RATIO
    torso_threshold_deg: float = 35.0

    @classmethod
    def from_env(cls, torso_threshold_deg: float = 35.0) -> "FallMotionGateConfig":
        """从 ``FALL_MOTION_*`` 读取配置；非法值回退安全默认并写日志。

        ``torso_threshold_deg`` 由调用方传入已有的躯干阈值
        （``QuickHintConfig.torso_change_threshold_deg``），避免新造数值。
        """
        return cls(
            enabled=_env_bool("FALL_MOTION_GATE_ENABLED", True),
            min_frames=_env_int(
                "FALL_MOTION_MIN_FRAMES",
                MIN_CONFIRMATION_FRAMES,
                minimum=MIN_CONFIRMATION_FRAMES,
            ),
            com_drop_ratio=_env_float(
                "FALL_MOTION_COM_DROP_RATIO",
                DEFAULT_COM_DROP_RATIO,
                minimum=0.01,
                maximum=3.0,
            ),
            torso_threshold_deg=float(torso_threshold_deg),
        )

    @classmethod
    def from_settings(cls, settings) -> "FallMotionGateConfig":
        return cls(
            enabled=settings.motion_gate_enabled,
            min_frames=settings.motion_min_frames,
            com_drop_ratio=settings.motion_com_drop_ratio,
            torso_threshold_deg=settings.fast_hint_torso_deg,
        )


@dataclass(frozen=True)
class FallMotionDecision:
    """一次门判断的只读结果，仅用于日志/诊断，不写回事件对象。"""

    allowed: bool
    reason: str
    enabled: bool = True
    com_drop_ratio: float = 0.0
    com_drop_required: float = DEFAULT_COM_DROP_RATIO
    torso_deviation_deg: float | None = None
    torso_required_deg: float = 0.0
    confirmation_count: int = 0
    confirmation_required: int = MIN_CONFIRMATION_FRAMES
    window_frames: int = 0
    # 基准来源：WINDOW = 当前特征窗口最小值；FROZEN = 候选冻结的动作前基准；
    # NULL = 无法确定基准。仅供日志/诊断，不参与判定。
    baseline_source: str = "WINDOW"
    com_rise_ratio: float = 0.0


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
    logger.warning("%s=%r 非法，保持默认 %s（门默认开启以抑制误报）", name, raw, default)
    return default


def _env_int(name: str, default: int, minimum: int) -> int:
    raw = os.environ.get(name)
    if raw is None or not raw.strip():
        return default
    try:
        value = int(raw.strip())
    except ValueError:
        logger.warning("%s=%r 非法，使用默认值 %s", name, raw, default)
        return default
    if value < minimum:
        logger.warning("%s=%r 低于下限，已提升为 %s（不低于确认门历史默认）", name, minimum, minimum)
        return minimum
    return value


def _env_float(name: str, default: float, minimum: float, maximum: float) -> float:
    raw = os.environ.get(name)
    if raw is None or not raw.strip():
        return default
    try:
        value = float(raw)
    except ValueError:
        logger.warning("%s=%r 非法，使用默认值 %s", name, raw, default)
        return default
    if not math.isfinite(value) or not (minimum <= value <= maximum):
        logger.warning(
            "%s=%r 超出范围 [%s, %s]，使用默认值 %s", name, raw, minimum, maximum, default
        )
        return default
    return value


class FallMotionGate:
    """在 alarm 事件创建之前校验“位移 + 姿态”两项时序证据。"""

    def __init__(self, config: FallMotionGateConfig | None = None) -> None:
        self.config = config or FallMotionGateConfig()

    @property
    def confirmation_frames(self) -> int:
        """确认门帧数：门关闭时回到改造前的默认 3 帧。"""
        return self.config.min_frames if self.config.enabled else MIN_CONFIRMATION_FRAMES

    def evaluate(
        self,
        features: Any,
        sequence: Any,
        bbox: Any,
        frame_height: float,
        confirmation_count: int | None = None,
        feature_version: str = "v2",
        frozen_baseline_cog: float | None = None,
    ) -> FallMotionDecision:
        """判断当前帧是否允许形成/推进 alarm 事件。

        ``confirmation_count`` 传 ``None`` 时跳过“连续帧数”检查，只校验位移与
        姿态——用于候选事件的事后补证（连续帧证据在触发那一刻已经成立）。

        ``frozen_baseline_cog`` 传入候选在动作起点之前冻结的有效重心时，用它作为
        下降基准，而不是当前窗口内的最小值。这样“快速跌倒在 LSTM 窗口填满之前就
        已经倒下去”的位移证据不会因为窗口滚动而丢失；此时也不再因为基准不在当前
        窗口内而返回 ``NO_WINDOW_HISTORY``。基准必须由调用方保证来自真实观测
        （缺失关键点回填的 0.5 不得传入），当前帧重心与 bbox 仍按原规则校验。

        Args:
            features: 当前帧已提取的特征向量（v1 ``body_angle`` / v2 ``torso_angle``）。
            sequence: 该 track 在 ``TrackManager`` 里的特征窗口（含当前帧）。
            bbox: 当前人体框 (x1, y1, x2, y2)，仅用于取框高做归一化。
            frame_height: 画面高度（像素），用于把重心归一化位移还原为像素位移。
            confirmation_count: 确认门已累计的连续跌倒帧数。
            feature_version: ``v1`` / ``v2``，决定读取哪个姿态角字段。
        """
        config = self.config
        required = config.min_frames
        skip_count_check = confirmation_count is None
        confirmation_count = int(confirmation_count or 0)
        if not config.enabled:
            return FallMotionDecision(
                allowed=True,
                reason=REASON_DISABLED,
                enabled=False,
                com_drop_required=config.com_drop_ratio,
                torso_required_deg=config.torso_threshold_deg,
                confirmation_count=confirmation_count,
                confirmation_required=required,
            )

        if not skip_count_check and confirmation_count < required:
            return FallMotionDecision(
                allowed=False,
                reason=REASON_FRAMES,
                com_drop_required=config.com_drop_ratio,
                torso_deviation_deg=_torso_deviation_deg(features, feature_version),
                torso_required_deg=config.torso_threshold_deg,
                confirmation_count=confirmation_count,
                confirmation_required=required,
            )

        bbox_height = _bbox_height(bbox)
        frame_h = _finite(frame_height)
        if bbox_height is None or bbox_height <= 0.0 or frame_h is None or frame_h <= 0.0:
            return FallMotionDecision(
                allowed=False,
                reason=REASON_GEOMETRY,
                com_drop_required=config.com_drop_ratio,
                torso_deviation_deg=_torso_deviation_deg(features, feature_version),
                torso_required_deg=config.torso_threshold_deg,
                confirmation_count=confirmation_count,
                confirmation_required=required,
            )

        window_frames = _window_frames(sequence, max(required, confirmation_count, LOOKBACK_FRAMES))
        frozen_baseline = _finite(frozen_baseline_cog)
        # 有候选冻结基准时，历史窗口不足不再是否决理由：基准本身来自动作前真实观测。
        if window_frames < max(2, required) and frozen_baseline is None:
            return FallMotionDecision(
                allowed=False,
                reason=REASON_NO_HISTORY,
                com_drop_required=config.com_drop_ratio,
                torso_deviation_deg=_torso_deviation_deg(features, feature_version),
                torso_required_deg=config.torso_threshold_deg,
                confirmation_count=confirmation_count,
                confirmation_required=required,
                window_frames=window_frames,
            )

        # 基准取「窗口内重心的最高位置」（cog_height 向下增大，故取最小值为站立基准），
        # 而不是固定回溯 N 帧：LSTM 往往在人体真正下坠前就已输出跌倒类，
        # 用“与几帧前相比”会把正在倒下的人判成位移不足，导致真实跌倒漏报。
        if frozen_baseline is not None:
            reference = frozen_baseline
            baseline_source = "FROZEN"
        else:
            reference = _min_cog(_window_slice(sequence, window_frames))
            baseline_source = "WINDOW"
        current = _cog_at(sequence, -1)
        if reference is None or current is None:
            return FallMotionDecision(
                allowed=False,
                reason=REASON_NO_HISTORY,
                com_drop_required=config.com_drop_ratio,
                torso_deviation_deg=_torso_deviation_deg(features, feature_version),
                torso_required_deg=config.torso_threshold_deg,
                confirmation_count=confirmation_count,
                confirmation_required=required,
                window_frames=window_frames,
                baseline_source="NULL",
            )

        # cog_height 按画面高度归一化且 1.0 表示画面底部，故正值 = 向下位移。
        # 再除以框高（同样是画面高度的归一化量）即得“按人体框高度归一化的下降比例”。
        drop_ratio = (current - reference) * frame_h / bbox_height
        torso_deg = _torso_deviation_deg(features, feature_version)
        # A trailing LSTM window can still predict FALL during recovery.
        # The original standing baseline proves an earlier descent, but the
        # most recent observations must not show a substantial rise from the floor.
        recent_cog = _window_slice(sequence, required + 1)
        rise_ratio = (max(recent_cog, default=current) - current) * frame_h / bbox_height

        common = dict(
            com_drop_ratio=drop_ratio,
            com_rise_ratio=rise_ratio,
            com_drop_required=config.com_drop_ratio,
            torso_deviation_deg=torso_deg,
            torso_required_deg=config.torso_threshold_deg,
            confirmation_count=confirmation_count,
            confirmation_required=required,
            window_frames=window_frames,
            baseline_source=baseline_source,
        )
        if drop_ratio < config.com_drop_ratio:
            return FallMotionDecision(allowed=False, reason=REASON_COM, **common)
        if torso_deg is None or torso_deg < config.torso_threshold_deg:
            # 姿态角不可用时不放行：无法证明“人已偏离竖直”，宁可暂不报警。
            return FallMotionDecision(allowed=False, reason=REASON_TORSO, **common)
        if rise_ratio >= config.com_drop_ratio:
            return FallMotionDecision(allowed=False, reason=REASON_RISING, **common)
        return FallMotionDecision(allowed=True, reason=REASON_ALLOWED, **common)


def _bbox_height(bbox: Any) -> float | None:
    try:
        height = float(bbox[3]) - float(bbox[1])
    except (TypeError, ValueError, IndexError):
        return None
    return height if math.isfinite(height) else None


def _window_frames(sequence: Any, requested: int) -> int:
    """确认窗口长度：受该 track 已有窗口长度限制，至少 2 帧才有位移可算。"""
    try:
        available = len(sequence)
    except TypeError:
        return 0
    if available < 2:
        return available if available > 0 else 0
    return int(min(available, max(2, requested)))


def _window_slice(sequence: Any, window_frames: int) -> list[float]:
    """取出窗口内所有可用的重心高度，忽略非法值。"""
    values: list[float] = []
    try:
        rows = sequence[-window_frames:]
    except (TypeError, ValueError):
        return values
    for row in rows:
        try:
            value = _finite(row[COG_FEATURE_INDEX])
        except (TypeError, ValueError, IndexError, KeyError):
            continue
        if value is not None:
            values.append(value)
    return values


def _min_cog(values: list[float]) -> float | None:
    return min(values) if values else None


def _cog_at(sequence: Any, index: int) -> float | None:
    try:
        row = sequence[index]
        return _finite(row[COG_FEATURE_INDEX])
    except (TypeError, ValueError, IndexError, KeyError):
        return None


def _torso_deviation_deg(features: Any, feature_version: str) -> float | None:
    """把已有姿态角换算为“偏离竖直的度数”；不可用时返回 None。"""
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
