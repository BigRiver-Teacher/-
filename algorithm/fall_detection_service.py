# -*- coding: utf-8 -*-
"""摔倒检测服务类 —— 封装 FallDetectionPipeline，提供单例、预加载、同步/异步检测能力。

设计要点：
1. 单例模式：整个进程共享一个 FallDetectionPipeline 实例，避免重复加载 YOLO + LSTM 模型；
2. 启动预加载：应用启动时调用 load()，模型加载失败会抛出 FallModelNotFoundError；
3. 同步/异步双接口：同步接口直接返回结果，异步接口返回 task_id 供轮询；
4. 模型文件校验：加载前检查 YOLO 权重与 LSTM 检查点是否存在；
5. 线程安全：YOLO 检测 + LSTM 推理为计算密集型，通过全局锁串行执行，避免并发冲突。
"""

from __future__ import annotations

import logging
import os
import sys
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, Optional

from settings import AlgorithmSettings, load_settings

logger = logging.getLogger(__name__)

# 标注视频使用的后缀；保留期清理只针对这些文件，避免误删 outputs 下的事件 JSON / 日志
_ANNOTATED_VIDEO_SUFFIXES = {".mp4", ".avi", ".mov", ".mkv", ".webm", ".flv", ".m4v"}


class FallModelNotFoundError(FileNotFoundError):
    """模型文件不存在时抛出，用于向上层返回明确的错误信息。"""

    def __init__(self, path: str) -> None:
        self.missing_path = path
        super().__init__("模型文件不存在: " + path)


class InferenceBusyError(RuntimeError):
    pass


class FallDetectionService:
    """摔倒检测服务（单例）。

    封装 src.pipeline.FallDetectionPipeline，对外提供统一的检测接口。
    """

    _instance: Optional["FallDetectionService"] = None
    _instance_lock = threading.Lock()

    # 姿态模型权重（v1 原版 / v2 改进版：躺地-跌倒人体微调，COCO 17 关键点布局不变）
    YOLO_V1 = "yolo11n-pose.pt"
    YOLO_V2 = "yolo11n-pose-fallen.pt"

    def __init__(
        self,
        model_dir: str = "models",
        yolo_model: Optional[str] = None,
        lstm_checkpoint: str = "models/checkpoints/best.pth",
        device: Optional[str] = None,
        confidence_threshold: float = 0.40,
        cooldown_frames: int = 90,
        tracker_config: str = "configs/botsort.yaml",
        upload_dir: str = "uploads",
        output_dir: str = "outputs",
        max_workers: int = 1,
        hud_mode: str = "compact",
        fast_hint_enabled: Optional[bool] = None,
        settings: AlgorithmSettings | None = None,
    ) -> None:
        """初始化服务配置（不加载模型，模型在 load() 时预加载）。

        Args:
            model_dir: 摔倒检测模型项目根目录。
            yolo_model: YOLO 姿态估计模型文件名（相对 model_dir）。
            lstm_checkpoint: LSTM 跌倒分类检查点路径（相对 model_dir）。
            device: 推理设备，cuda / cpu / None(自动选择)。
            confidence_threshold: 跌倒置信度阈值，默认 0.40。
            cooldown_frames: 两次告警之间的冷却帧数，默认 90。
            tracker_config: 跟踪器配置文件（相对 model_dir）。
            upload_dir: 上传视频保存目录。
            output_dir: 标注视频输出目录。
            max_workers: 异步任务线程数（检测为计算密集型，默认 1 串行）。
            hud_mode: 标注视频 HUD 模式（off / compact / detail），默认 compact。
            fast_hint_enabled: 是否启用动作异常快提示（None 表示读 FALL_FAST_HINT_ENABLED）。
        """
        # 解析为绝对路径：load() 会临时切换工作目录，相对路径会被二次解析而定位失败
        settings = settings or load_settings()
        self.settings = settings
        self.model_dir = Path(model_dir).resolve()
        # 请求的 YOLO 权重：显式传入 > 环境变量 > 目录内 v2/v1 自动择优
        if not yolo_model:
            yolo_model = settings.yolo_model or self._default_yolo_name()
        self.yolo_model = yolo_model
        self.lstm_checkpoint = lstm_checkpoint
        # 实际生效的 YOLO 权重（可能因缺失自动回退到另一版本）
        self._active_yolo_name: Optional[str] = None
        self._active_yolo_path: Optional[Path] = None
        self.device = device
        self.confidence_threshold = confidence_threshold
        self.cooldown_frames = cooldown_frames
        self.tracker_config = tracker_config
        self.upload_dir = Path(upload_dir)
        self.output_dir = Path(output_dir)
        # 标注视频保留天数：超过即清理（<=0 表示不清理），默认 3 天
        self.output_retention_days = settings.output_retention_days

        self.hud_mode = self._normalize_hud_mode(hud_mode)
        self.fast_hint_enabled = (
            settings.fast_hint_enabled
            if fast_hint_enabled is None
            else bool(fast_hint_enabled)
        )

        # 模型对象（延迟加载）
        self._pipeline: Any = None
        # 摄像头实时链路专用实例：与上传实例隔离，首次创建 live 会话时加载
        self._live_pipeline: Any = None
        self._load_lock = threading.Lock()
        self._inference_lock = threading.Lock()
        self._camera_control_lock = threading.Lock()
        self._stream_reserved = False
        self._legacy_camera_active = lambda: False
        self.stream_warmed = False

        # 异步任务执行器与状态表
        self._executor = ThreadPoolExecutor(max_workers=max_workers, thread_name_prefix="fall-detect")
        self._tasks: Dict[str, Dict[str, Any]] = {}
        self._tasks_lock = threading.Lock()
        # 已结束任务的保留时间（秒），<=0 表示不清理；默认 1 小时
        self.task_ttl_seconds = settings.task_ttl_seconds
        self.task_timeout_seconds = settings.task_timeout_seconds

        # 目录准备
        self.upload_dir.mkdir(parents=True, exist_ok=True)
        self.output_dir.mkdir(parents=True, exist_ok=True)

    # ------------------------------------------------------------------
    # 单例
    # ------------------------------------------------------------------
    @classmethod
    def get_instance(cls, **kwargs: Any) -> "FallDetectionService":
        """获取全局单例实例（线程安全）。"""
        with cls._instance_lock:
            if cls._instance is None:
                cls._instance = cls(**kwargs)
        return cls._instance

    # ------------------------------------------------------------------
    # 异步任务状态表（线程安全 + TTL 清理）
    # ------------------------------------------------------------------
    def _set_task_fields(self, task_id: str, **fields: Any) -> bool:
        """线程安全地更新任务字段；任务已被清理时静默跳过。"""
        with self._tasks_lock:
            task = self._tasks.get(task_id)
            if task is None or task.get("status") in {"failed", "timed_out", "done"}:
                return False
            task.update(fields)
            return True

    def _finish_task(self, task_id: str, *, status: str, error: str | None = None, result=None) -> bool:
        """Publish one terminal state exactly once, regardless of timeout races."""
        now = time.time()
        with self._tasks_lock:
            task = self._tasks.get(task_id)
            if task is None or task.get("status") in {"failed", "timed_out", "done"}:
                return False
            task.update(
                status=status,
                error=error,
                result=result,
                finished_at=datetime.now().isoformat(),
                finished_ts=now,
            )
            return True

    def _prune_tasks_locked(self) -> None:
        """清理已结束且超过 TTL 的任务（调用方须持有 _tasks_lock）。"""
        if self.task_ttl_seconds <= 0:
            return
        cutoff = time.time() - self.task_ttl_seconds
        now = time.time()
        for task in self._tasks.values():
            created_ts = task.get("created_ts", now)
            if task.get("status") in {"pending", "running"} and now - created_ts > self.task_timeout_seconds:
                task.update(
                    status="timed_out",
                    error="视频检测超过允许时长",
                    finished_at=datetime.now().isoformat(),
                    finished_ts=now,
                )
        expired = [
            task_id
            for task_id, task in self._tasks.items()
            if task.get("finished_ts") is not None and task["finished_ts"] < cutoff
        ]
        for task_id in expired:
            del self._tasks[task_id]
        if expired:
            logger.info("已清理 %d 个过期检测任务", len(expired))

    def _prune_tasks(self) -> None:
        with self._tasks_lock:
            self._prune_tasks_locked()

    # ------------------------------------------------------------------
    # 模型加载
    # ------------------------------------------------------------------
    @staticmethod
    def _normalize_hud_mode(value: Optional[str]) -> str:
        """校验 HUD 模式；非法值回退 compact，避免服务因配置笔误无法启动。"""
        mode = (value or "compact").strip().lower()
        if mode in {"off", "compact", "detail"}:
            return mode
        logger.warning("FALL_HUD_MODE=%r 非法，回退为 compact", value)
        return "compact"

    @staticmethod
    def _env_bool(name: str, default: bool) -> bool:
        """布尔环境变量解析；非法值回退为关闭（快提示的安全默认）。"""
        return default

    def _default_yolo_name(self) -> str:
        """目录内自动择优：优先原版 v1（通用人形），缺失才退回 v2。

        v2 微调版是在「躺地人体」合成集上训练的单类模型，只认躺姿，
        对坐姿/站姿真人几乎 0 检出，因此不能作为默认权重。
        """
        if (self.model_dir / self.YOLO_V1).exists():
            return self.YOLO_V1
        return self.YOLO_V2

    def _pick_yolo(self) -> Path:
        """按“请求权重优先、缺失自动回退”策略选择实际使用的 YOLO 权重。

        候选顺序：请求的权重 → 另一版本权重（v2/v1 互补）→ 抛错。
        回退发生时记录日志并在 model_status 中暴露，便于核对版本。
        """
        candidates: "list[str]" = [self.yolo_model]
        for name in (self.YOLO_V2, self.YOLO_V1):
            if name not in candidates:
                candidates.append(name)
        for name in candidates:
            candidate = self.model_dir / name
            if candidate.exists():
                if name != self.yolo_model:
                    logger.warning(
                        "YOLO 权重 %s 不存在，已自动回退使用 %s", self.yolo_model, name
                    )
                self._active_yolo_name = name
                self._active_yolo_path = candidate
                return candidate
        raise FallModelNotFoundError(str(self.model_dir / self.yolo_model))

    def _resolve_model_paths(self) -> "tuple[Path, Path]":
        """解析并校验模型文件路径，返回 (yolo_path, lstm_path)。

        Raises:
            FallModelNotFoundError: 任一模型文件不存在。
        """
        yolo_path = self._pick_yolo()
        lstm_path = self.model_dir / self.lstm_checkpoint
        if not lstm_path.exists():
            raise FallModelNotFoundError(str(lstm_path))
        return yolo_path, lstm_path

    def load(self) -> None:
        """预加载摔倒检测模型（幂等，可重复调用）。"""
        if self._pipeline is not None:
            return
        with self._load_lock:
            if self._pipeline is not None:
                return
            self._pipeline = self._build_pipeline(label="上传检测")
            logger.info("摔倒检测模型加载完成")
            self.cleanup_old_outputs()

    def _build_pipeline(self, *, label: str):
        """构造一个独立的 pipeline 实例（模型权重各自加载，推理锁共用）。"""
        yolo_path, lstm_path = self._resolve_model_paths()
        logger.info(
            "开始加载摔倒检测模型[%s]: yolo=%s (active=%s), lstm=%s, device=%s",
            label, yolo_path, self._active_yolo_name, lstm_path, self.device or "auto",
        )
        # 将模型项目目录加入模块搜索路径，保证可导入其 src 包（src.pipeline 等）
        model_dir_str = str(self.model_dir)
        if model_dir_str not in sys.path:
            sys.path.insert(0, model_dir_str)

        # 延迟导入：仅在实际运行时依赖 torch / ultralytics，避免影响无模型的启动
        from src.pipeline import FallDetectionPipeline
        from src.quick_hint import QuickHintConfig
        from src.fall_candidate import FallCandidateConfig
        from src.fall_motion_gate import FallMotionGateConfig

        old_cwd = os.getcwd()
        os.chdir(self.model_dir)  # 切换工作目录，保证模型内部相对路径（缓存/配置）可用
        try:
            pipeline = FallDetectionPipeline(
                yolo_model=str(yolo_path),
                lstm_checkpoint=str(lstm_path),
                device=self.device,
                confidence_threshold=self.confidence_threshold,
                cooldown_frames=self.cooldown_frames,
                tracker_config=str(self.model_dir / self.tracker_config),
                hud_mode=self.hud_mode,
                quick_hint_config=QuickHintConfig.from_env(
                    enabled=self.fast_hint_enabled, settings=self.settings
                ),
                motion_gate_config=FallMotionGateConfig.from_settings(self.settings),
                candidate_config=FallCandidateConfig.from_settings(
                    self.settings,
                    descent_threshold=self.settings.fast_hint_descent_threshold,
                    torso_threshold_deg=self.settings.fast_hint_torso_deg,
                    motion_lookback_seconds=self.settings.fast_hint_lookback_seconds,
                    motion_min_history_seconds=self.settings.fast_hint_min_history_seconds,
                ),
            )
        finally:
            os.chdir(old_cwd)
        return pipeline

    def ensure_live_pipeline(self):
        """按需构建摄像头实时链路专用的 pipeline（与上传实例隔离）。

        为什么必须独立实例：Ultralytics 的 BoT-SORT tracker 挂在 predictor 内部，
        上传检测每次 ``reset_tracker()`` 会清空 live 会话的人体历史。两个实例各自
        持有 tracker/LSTM 窗口，同时通过 ``self._inference_lock`` 串行推理。

        模型缺失时抛 ``FallModelNotFoundError``；调用方应转成 503 而不是悄悄
        回退到上传实例。
        """
        if self._live_pipeline is not None:
            return self._live_pipeline
        with self._load_lock:
            if self._live_pipeline is not None:
                return self._live_pipeline
            self._live_pipeline = self._build_pipeline(label="摄像头实时")
            logger.info("摄像头实时 pipeline 加载完成")
        return self._live_pipeline

    def warm_stream(self):
        """Run both models once without inventing temporal observations."""
        import numpy as np
        pipeline = self.ensure_live_pipeline()
        pipeline.detector.detect_frame(np.zeros((480, 640, 3), dtype=np.uint8), 0)
        pipeline._classify(np.zeros((30, pipeline.lstm.lstm.input_size), dtype=np.float32))
        pipeline.reset_runtime()
        self.stream_warmed = True

    @contextmanager
    def file_inference(self):
        while True:
            if self._stream_reserved:
                raise InferenceBusyError('实时检测运行中，请停止后再提交文件检测')
            if self._inference_lock.acquire(timeout=.1):
                break
        try:
            if self._stream_reserved:
                raise InferenceBusyError('实时检测运行中，请停止后再提交文件检测')
            yield
        finally:
            self._inference_lock.release()

    @property
    def has_live_pipeline(self) -> bool:
        return self._live_pipeline is not None

    def release_live_pipeline(self) -> None:
        """释放 live pipeline（服务关闭或需要回收内存时调用）。"""
        with self._load_lock:
            self._live_pipeline = None
            self.stream_warmed = False

    def cleanup_old_outputs(self) -> int:
        """清理超过保留期的标注视频，返回删除数量。

        标注视频只增不删会让 outputs 无限增长，这里按文件的修改时间做保留期清理。
        仅处理视频后缀文件：事件 JSON、日志等其他产物不在清理范围内。
        单次检测前与模型加载后各触发一次，成本是一次目录扫描。
        """
        days = self.output_retention_days
        if days <= 0 or not self.output_dir.exists():
            return 0
        cutoff = time.time() - days * 86400
        removed = 0
        for path in self.output_dir.iterdir():
            if not path.is_file() or path.suffix.lower() not in _ANNOTATED_VIDEO_SUFFIXES:
                continue
            try:
                if path.stat().st_mtime < cutoff:
                    path.unlink()
                    removed += 1
            except OSError:
                logger.warning("清理标注视频失败，跳过: %s", path)
        if removed:
            logger.info("已清理 %d 个超过 %d 天的标注视频", removed, days)
        return removed

    @property
    def is_loaded(self) -> bool:
        """模型是否已加载。"""
        return self._pipeline is not None

    def model_status(self, public: bool = False) -> Dict[str, Any]:
        """返回模型加载状态信息（供健康检查使用）。

        public=True 时权重路径只返回相对 model_dir 的相对路径，避免匿名的 /health
        暴露服务器绝对路径；带鉴权的 /models/status 与本地日志仍返回完整路径。
        """
        requested_path = self.model_dir / self.yolo_model
        lstm_path = self.model_dir / self.lstm_checkpoint
        active = self._active_yolo_name or (
            self.YOLO_V2 if (self.model_dir / self.YOLO_V2).exists() else self.YOLO_V1
        )

        def display_path(path: Path) -> str:
            if not public:
                return str(path)
            try:
                return str(path.resolve().relative_to(self.model_dir))
            except (ValueError, OSError):
                return path.name

        return {
            "loaded": self.is_loaded,
            "stream_warmed": self.stream_warmed,
            "yolo_requested": display_path(requested_path),
            "yolo_requested_exists": requested_path.exists(),
            "yolo_model": display_path(self.model_dir / active),
            "yolo_active_name": active,
            "yolo_exists": (self.model_dir / active).exists(),
            "yolo_fallback": active != self.yolo_model,
            "lstm_checkpoint": display_path(lstm_path),
            "lstm_exists": lstm_path.exists(),
            "device": getattr(self._pipeline, "device", None) if self._pipeline else self.device,
            "confidence_threshold": self.confidence_threshold,
            "cooldown_frames": self.cooldown_frames,
            "hud_mode": self.hud_mode,
            "fast_hint_enabled": self.fast_hint_enabled,
        }

    # ------------------------------------------------------------------
    # 同步检测
    # ------------------------------------------------------------------
    def process_video_sync(
        self,
        input_path: "str | Path",
        output_path: "str | Path | None" = None,
        json_path: "str | Path | None" = None,
        confidence_threshold: "float | None" = None,
        cooldown_frames: "int | None" = None,
    ) -> Dict[str, Any]:
        """同步检测视频中的摔倒事件。

        Args:
            input_path: 输入视频路径。
            output_path: 标注视频输出路径（None 表示不输出）。
            json_path: 事件日志 JSON 输出路径（None 表示不输出）。
            confidence_threshold: 本次推理的跌倒置信度阈值（None 表示用服务默认值）。
            cooldown_frames: 本次推理的告警冷却帧数（None 表示用服务默认值）。
        """
        if self._pipeline is None:
            self.load()
        # 每次检测前顺带清理过期输出，避免 outputs 无限增长
        self.cleanup_old_outputs()
        with self.file_inference():
            # 阶段3：按请求覆盖参数，推理结束后恢复默认值；锁内执行避免并发串扰。
            old_conf = self.confidence_threshold
            old_cooldown = self.cooldown_frames
            try:
                if confidence_threshold is not None:
                    self.confidence_threshold = confidence_threshold
                    self._pipeline.confidence_threshold = confidence_threshold
                if cooldown_frames is not None:
                    self.cooldown_frames = cooldown_frames
                    self._pipeline.cooldown_frames = cooldown_frames
                return self._pipeline.process_video(
                    input_path=input_path,
                    output_path=output_path,
                    json_path=json_path,
                )
            finally:
                self.confidence_threshold = old_conf
                self.cooldown_frames = old_cooldown
                if hasattr(self._pipeline, "confidence_threshold"):
                    self._pipeline.confidence_threshold = old_conf
                if hasattr(self._pipeline, "cooldown_frames"):
                    self._pipeline.cooldown_frames = old_cooldown

    # ------------------------------------------------------------------
    # 异步检测
    # ------------------------------------------------------------------
    def process_video_async(
        self,
        input_path: "str | Path",
        output_path: "str | Path | None" = None,
        json_path: "str | Path | None" = None,
        confidence_threshold: "float | None" = None,
        cooldown_frames: "int | None" = None,
    ) -> str:
        """异步提交视频检测任务，立即返回 task_id。

        Args:
            input_path: 输入视频路径。
            output_path: 标注视频输出路径。
            json_path: 事件日志 JSON 输出路径。

        Returns:
            str: 任务 ID，可用 get_task_status 查询结果。
        """
        if self._stream_reserved:
            raise InferenceBusyError('实时检测运行中，请停止后再提交文件检测')
        self._prune_tasks()
        task_id = uuid.uuid4().hex
        with self._tasks_lock:
            self._tasks[task_id] = {
                "id": task_id,
                "status": "pending",  # pending / running / done / failed
                "created_at": datetime.now().isoformat(),
                "created_ts": time.time(),
                "finished_at": None,
                "finished_ts": None,  # 仅供 TTL 清理使用，不对外暴露
                "started_at": None,
                # 不保存输入绝对路径，避免任务查询接口泄露服务器目录结构
                "output": Path(output_path).name if output_path else None,
                "confidence_threshold": confidence_threshold,
                "cooldown_frames": cooldown_frames,
                "result": None,
                "error": None,
            }

        def _run() -> None:
            """后台执行检测并更新任务状态。"""
            if not self._set_task_fields(task_id, status="running", started_at=datetime.now().isoformat()):
                self._remove_task_outputs(task_id, input_path=input_path)
                return
            try:
                result = self.process_video_sync(
                    input_path, output_path, json_path,
                    confidence_threshold=confidence_threshold,
                    cooldown_frames=cooldown_frames,
                )
                if isinstance(result, dict):
                    result = dict(result)
                    metadata = result.get("metadata")
                    if isinstance(metadata, dict) and metadata.get("input_file"):
                        result["metadata"] = dict(metadata)
                        result["metadata"]["input_file"] = Path(metadata["input_file"]).name
                completed = self._finish_task(task_id, status="done", result=result)
                if not completed:
                    self._remove_task_outputs(task_id, output_path=output_path, json_path=json_path)
            except Exception as exc:  # noqa: BLE001 需捕获所有异常写入任务状态
                logger.exception("异步检测任务 %s 失败", task_id)
                # 原始异常可能包含服务器绝对路径，只写日志，不回传给客户端
                self._finish_task(
                    task_id,
                    status="failed",
                    error="视频检测失败，请检查文件是否可正常解码",
                )
                self._remove_task_outputs(task_id, output_path=output_path, json_path=json_path)
            finally:
                # 异步路径不会像同步接口那样自动删除上传的临时视频，这里补上
                try:
                    upload_path = Path(input_path)
                    if upload_path.exists():
                        upload_path.unlink()
                except OSError:
                    logger.warning("清理临时上传视频失败: %s", input_path)

        try:
            self._executor.submit(_run)
        except Exception:
            with self._tasks_lock:
                self._tasks.pop(task_id, None)
            raise
        return task_id

    def _remove_task_outputs(self, task_id: str, input_path=None, output_path=None, json_path=None) -> None:
        managed_paths = (
            (input_path, self.upload_dir),
            (output_path, self.output_dir),
            (json_path, self.output_dir),
        )
        for path, root in managed_paths:
            if path is None:
                continue
            try:
                candidate = Path(path)
                if candidate.resolve().is_relative_to(root.resolve()):
                    candidate.unlink(missing_ok=True)
            except OSError:
                logger.warning("异步任务 %s 的输出文件清理失败", task_id)

    def get_task_status(self, task_id: str) -> Optional[Dict[str, Any]]:
        """查询异步任务状态。

        Args:
            task_id: 任务 ID。

        Returns:
            dict | None: 任务信息；不存在时返回 None。
        """
        self._prune_tasks()
        with self._tasks_lock:
            task = self._tasks.get(task_id)
            if task is None:
                return None
            data = dict(task)
        # 内部 TTL 字段不对外暴露
        data.pop("finished_ts", None)
        data.pop("created_ts", None)
        return data

    def shutdown(self) -> None:
        """等待正在运行的任务完成，退出前保持任务输出的一致性。"""
        self._executor.shutdown(wait=True, cancel_futures=False)


# 模块级单例访问入口
_service: Optional[FallDetectionService] = None


def get_service() -> FallDetectionService:
    """获取全局摔倒检测服务实例（懒加载）。"""
    global _service
    if _service is None:
        _service = FallDetectionService.get_instance()
    return _service
