"""Live camera session service: one active session, ordered continuous segments.

Why this exists
---------------
The upload endpoint treats every request as an independent video and resets the
tracker, the LSTM window and the incident state each time. A camera relay
submits a new 3-second file every 3 seconds, so that reset threw away two things
that matter:

* the 30-frame LSTM window, forcing a warm-up on every slice, and
* the descent evidence of a fall that started in the previous slice.

This service keeps one session object holding a dedicated pipeline instance and
calls ``pipeline.process_segment()`` instead, which never resets cross-segment
state. Continuity is the caller's responsibility and is validated here: a source
time gap, an fps/resolution change or an explicit discontinuity increments the
epoch and resets the runtime, so frames from two unrelated moments are never
treated as adjacent observations.

Concurrency contract
--------------------
* At most one *active* session exists per process (the camera is a single
  device), enforced by an atomic slot reservation before the model is loaded.
* At most one segment executes per session; a second concurrent submit is
  rejected with ``SESSION_BUSY`` instead of being queued.
* Results are cached by ``segment_id`` so a network retry returns the original
  response without touching model state again.
"""

from __future__ import annotations

import logging
import math
import threading
import time
import uuid
import hashlib
import re
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Callable

logger = logging.getLogger(__name__)

MAX_CACHED_SEGMENTS = 32
CLOSED_HANDLE_TTL_SECONDS = 60.0
IDLE_TTL_SECONDS = 30.0
# 连续性容差：max(100ms, 2 帧)
CONTINUITY_TOLERANCE_FLOOR_MS = 100.0
# 预热窗口 + 确认门必须能在候选期限内完成，否则组合注定失效
PREWARM_MARGIN_SECONDS = 0.25


class LiveSessionError(Exception):
    """Service-level failure carrying the HTTP status the route should return."""

    def __init__(self, status_code: int, code: str, message: str):
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message


@dataclass
class LiveSession:
    id: str
    status: str
    fps: float
    width: int
    height: int
    confidence: float
    with_output: bool
    pipeline: Any
    created_at: float
    last_activity: float
    frame_offset: int = 0
    last_sequence: int = -1
    continuity_epoch: int = 0
    last_source_end_ms: float | None = None
    closed_at: float | None = None
    segment_lock: threading.Lock = field(default_factory=threading.Lock)
    cancel_event: threading.Event = field(default_factory=threading.Event)
    responses: dict[str, dict] = field(default_factory=dict)
    response_order: list[str] = field(default_factory=list)
    total_falls: int = 0
    coverage_complete: bool = True
    processed_segments: int = 0
    last_segment: dict | None = None
    fingerprints: dict[str, str] = field(default_factory=dict)
    last_queue_age_ms: float | None = None

    @property
    def window_size(self) -> int:
        return getattr(self.pipeline.track_manager, "window_size", 30)

    @property
    def confirmation_frames(self) -> int:
        return getattr(self.pipeline, "confirmation_frames", 3)

    def public_state(self) -> dict:
        return {
            "session_id": self.id,
            "status": self.status,
            "frame_offset": self.frame_offset,
            "last_sequence": self.last_sequence,
            "continuity_epoch": self.continuity_epoch,
            "processed_segments": self.processed_segments,
            "session_total_falls": self.total_falls,
            "coverage_complete": self.coverage_complete,
            "last_queue_age_ms": self.last_queue_age_ms,
            "last_segment": self.last_segment,
            "effective_config": {
                "window_size": self.window_size,
                "confirmation_frames": self.confirmation_frames,
                "confidence": self.confidence,
                "fps": self.fps,
                "resolution": f"{self.width}x{self.height}",
            },
        }


class LiveDetectionService:
    """Owns the single active live session and its segment ordering."""

    def __init__(
        self,
        ensure_pipeline: Callable[[], Any],
        *,
        output_dir: str | Path = "outputs",
        inference_lock: threading.Lock | None = None,
        idle_ttl_seconds: float = IDLE_TTL_SECONDS,
        closed_handle_ttl_seconds: float = CLOSED_HANDLE_TTL_SECONDS,
        max_queue_age_ms: float = 6000.0,
    ):
        self._ensure_pipeline = ensure_pipeline
        self._output_dir = Path(output_dir)
        self._inference_lock = inference_lock or threading.Lock()
        self._lock = threading.Lock()
        self._active: LiveSession | None = None
        self._creating = False
        self._closed: dict[str, LiveSession] = {}
        self._idle_ttl = float(idle_ttl_seconds)
        self._closed_ttl = float(closed_handle_ttl_seconds)
        self._max_queue_age_ms = float(max_queue_age_ms)

    # ------------------------------------------------------------------
    # Lifecycle
    # ------------------------------------------------------------------

    def create(
        self,
        *,
        fps: float,
        width: int,
        height: int,
        confidence: float,
        with_output: bool = False,
    ) -> dict:
        fps = float(fps)
        if not math.isfinite(fps) or fps <= 0:
            raise LiveSessionError(400, "INVALID_FPS", "fps 必须为有限正数")
        if int(width) <= 0 or int(height) <= 0:
            raise LiveSessionError(400, "INVALID_SIZE", "宽高必须为正整数")
        if not math.isfinite(float(confidence)) or not (0.0 < float(confidence) <= 1.0):
            raise LiveSessionError(400, "INVALID_CONFIDENCE", "confidence 必须位于 (0, 1]")

        # 先原子预留“正在创建”槽位，再加载模型：两个并发创建不能都通过检查，
        # 也不会出现“第一个还没加载完，第二个就开始覆盖”的隐式抢占。
        with self._lock:
            self._release_expired_locked()
            if self._active is not None or self._creating:
                raise LiveSessionError(
                    409, "SESSION_BUSY", "已有活动的摄像头会话，请先停止"
                )
            self._creating = True

        try:
            try:
                pipeline = self._ensure_pipeline()
            except Exception as exc:  # 模型缺失或加载失败：明确 503，不回退上传实例
                raise LiveSessionError(
                    503, "MODEL_UNAVAILABLE", f"实时模型不可用: {exc}"
                ) from exc

            # 期限与预热窗口必须自洽：候选要在窗口填满后才可能晋级。
            candidates = getattr(pipeline, "candidates", None)
            motion_ttl = float(
                getattr(getattr(candidates, "config", None), "motion_ttl_seconds", 4.0)
            )
            window = int(getattr(pipeline.track_manager, "window_size", 30))
            confirm = int(getattr(pipeline, "confirmation_frames", 3))
            required_ttl = (window + confirm) / fps + PREWARM_MARGIN_SECONDS
            if motion_ttl < required_ttl:
                raise LiveSessionError(
                    400,
                    "MOTION_TTL_TOO_SHORT",
                    f"motion_ttl={motion_ttl:.2f}s 不足以覆盖预热窗口，"
                    f"按当前 fps 至少需要 {required_ttl:.2f}s",
                )

            pipeline.reset_runtime(epoch=0)
            pipeline.confidence_threshold = float(confidence)
            pipeline.live_expected_fps = float(fps)
            session = LiveSession(
                id=str(uuid.uuid4()),
                status="running",
                fps=fps,
                width=int(width),
                height=int(height),
                confidence=float(confidence),
                with_output=bool(with_output),
                pipeline=pipeline,
                created_at=time.monotonic(),
                last_activity=time.monotonic(),
            )
            with self._lock:
                self._active = session
        finally:
            with self._lock:
                self._creating = False

        logger.info(
            "live 会话已创建: %s fps=%.1f %dx%d confidence=%.2f",
            session.id, fps, width, height, confidence,
        )
        return {
            "session_id": session.id,
            "status": session.status,
            "effective_config": {
                "window_size": window,
                "confirmation_frames": confirm,
                "confidence": session.confidence,
                "fps": fps,
            },
        }

    def get(self, session_id: str) -> dict:
        with self._lock:
            self._release_expired_locked()
            session = self._lookup_locked(session_id)
        return session.public_state()

    def close(self, session_id: str) -> dict:
        """Request close and only release the slot once inference actually stops.

        Releasing the slot on a wait timeout used to hand the *same* pipeline to
        the next session, whose ``reset_runtime()`` then wiped the tracker and
        candidate evidence of an inference that was still executing. So a
        timeout keeps the session ``closing`` and keeps the slot occupied; the
        in-flight segment finalizes it from ``_run_segment`` when it returns.
        """
        with self._lock:
            session = self._lookup_locked(session_id)
            if session.status == "closed":
                return {"session_id": session.id, "status": "closed"}
            if session.status != "closing":
                session.status = "closing"
                session.cancel_event.set()

        # 设置逐帧取消标志：正在处理的片段会在下一帧退出循环。
        try:
            session.pipeline._interrupted = True
        except Exception:  # pragma: no cover - 属性一定存在
            logger.warning("无法设置 live pipeline 取消标志", exc_info=True)

        acquired = session.segment_lock.acquire(timeout=3.0)
        if acquired:
            try:
                with self._lock:
                    self._finalize_closed_locked(session)
            finally:
                session.segment_lock.release()
            logger.info("live 会话已关闭: %s (片段执行已结束)", session.id)
            return {"session_id": session.id, "status": "closed"}

        logger.warning(
            "live 会话关闭等待超时，保持 closing（槽位不释放）: %s", session.id
        )
        return {"session_id": session.id, "status": "closing"}

    def _finalize_closed_locked(self, session: LiveSession) -> None:
        """Mark closed and release the active slot. Caller must hold ``_lock``."""
        session.status = "closed"
        session.closed_at = time.monotonic()
        session.cancel_event.set()
        if self._active is session:
            self._active = None
        self._closed[session.id] = session

    def _finalize_if_closing(self, session: LiveSession) -> None:
        """Finalize a cancelled session as soon as its segment really returned."""
        if not session.cancel_event.is_set():
            return
        with self._lock:
            if session.status == "closed":
                return
            self._finalize_closed_locked(session)
        logger.info("live 会话关闭完成（推理已退出）: %s", session.id)

    # ------------------------------------------------------------------
    # Segment submission
    # ------------------------------------------------------------------

    def submit(
        self,
        session_id: str,
        *,
        input_path: str | Path,
        sequence: int,
        segment_id: str,
        start_pts_ms: float,
        end_pts_ms: float,
        continuity_epoch: int | None = None,
        queue_age_ms: float | None = None,
    ) -> dict:
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,100}", segment_id):
            raise LiveSessionError(400, "INVALID_SEGMENT_ID", "片段标识格式非法")
        if sequence < 0 or not all(math.isfinite(float(v)) for v in (start_pts_ms, end_pts_ms)) or not (0 <= start_pts_ms < end_pts_ms):
            raise LiveSessionError(400, "INVALID_TIMELINE", "片段源时间或序号非法")
        if queue_age_ms is not None and (not math.isfinite(float(queue_age_ms)) or queue_age_ms < 0):
            raise LiveSessionError(400, "INVALID_QUEUE_AGE", "排队时间必须为有限非负数")
        # Hash bytes only when a real uploaded file is present (unit fakes may
        # supply no file). Retrying different video bytes must never reuse state.
        input_file = Path(input_path)
        digest = hashlib.sha256()
        if input_file.is_file():
            with input_file.open("rb") as stream:
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    digest.update(chunk)
        fingerprint = digest.hexdigest()
        with self._lock:
            session = self._lookup_locked(session_id)
            if session.status == "closing":
                raise LiveSessionError(409, "SESSION_CLOSING", "会话正在关闭")
            if session.status != "running":
                raise LiveSessionError(410, "SESSION_CLOSED", "会话已关闭")
            session.last_activity = time.monotonic()
            cached = session.responses.get(segment_id)
            if cached is not None:
                if (
                    float(cached["source_start_ms"]) == float(start_pts_ms)
                    and float(cached["source_end_ms"]) == float(end_pts_ms)
                    and int(cached["sequence"]) == int(sequence)
                    and session.fingerprints.get(segment_id) == fingerprint
                ):
                    return cached
                raise LiveSessionError(
                    409, "SEGMENT_CONFLICT", "同一 segment_id 的内容或元数据不一致"
                )
            if sequence <= session.last_sequence:
                raise LiveSessionError(
                    409, "OUT_OF_ORDER", "片段序号必须严格递增"
                )
            session.last_queue_age_ms = queue_age_ms
            # Reserve execution while still holding the lifecycle lock. Close
            # cannot release this pipeline between status check and reservation.
            if not session.segment_lock.acquire(blocking=False):
                raise LiveSessionError(409, "SESSION_BUSY", "上一段仍在推理")
            session.fingerprints[segment_id] = fingerprint

        try:
            if queue_age_ms is not None and float(queue_age_ms) > self._max_queue_age_ms:
                return self._skip_stale(
                    session, sequence=int(sequence), segment_id=segment_id,
                    start_pts_ms=float(start_pts_ms), end_pts_ms=float(end_pts_ms),
                    queue_age_ms=float(queue_age_ms),
                )
            return self._run_segment(
                session,
                input_path=Path(input_path),
                sequence=int(sequence),
                segment_id=segment_id,
                start_pts_ms=float(start_pts_ms),
                end_pts_ms=float(end_pts_ms),
                continuity_epoch=continuity_epoch,
                queue_age_ms=queue_age_ms,
            )
        finally:
            session.segment_lock.release()
            self._finalize_if_closing(session)
            with self._lock:
                if segment_id not in session.responses:
                    session.fingerprints.pop(segment_id, None)

    def _skip_stale(
        self,
        session: LiveSession,
        *,
        sequence: int,
        segment_id: str,
        start_pts_ms: float,
        end_pts_ms: float,
        queue_age_ms: float,
    ) -> dict:
        """Drop an over-age segment without inference and mark a coverage gap.

        Processing a stale slice cannot "catch up" — it only adds more delay to
        the slices behind it. The event is still reported (cached by segment id)
        so the caller can see an explicit gap instead of a silently smeared
        timeline.
        """
        with self._lock:
            session.continuity_epoch += 1
            session.coverage_complete = False
            session.last_source_end_ms = None
            session.last_sequence = sequence
            epoch = session.continuity_epoch
        logger.warning(
            "live 片段过期跳过（不推理）: session=%s seq=%d queue_age=%.0fms > %.0fms epoch=%d",
            session.id, sequence, queue_age_ms, self._max_queue_age_ms, epoch,
        )
        try:
            session.pipeline.reset_runtime(epoch=epoch)
        except Exception:  # pragma: no cover - 重置失败不应掩盖跳过本身
            logger.exception("过期片段重置 runtime 失败: %s", session.id)

        response = {
            "session_id": session.id,
            "segment_id": segment_id,
            "sequence": sequence,
            "continuity_epoch": epoch,
            "source_start_ms": start_pts_ms,
            "source_end_ms": end_pts_ms,
            "discontinuity": True,
            "discontinuity_reasons": ["QUEUE_AGE_EXCEEDED"],
            "coverage_complete": False,
            "frames_in_segment": 0,
            "processing_ms": 0.0,
            "queue_age_ms": queue_age_ms,
            "events": [],
            "new_events": [],
            "skipped": True,
            "skip_reason": "QUEUE_AGE_EXCEEDED",
            "summary": {
                "segment_new_falls": 0,
                "session_total_falls": session.total_falls,
                "persons_tracked": 0,
            },
            "output_url": None,
        }
        self._cache_response(session, segment_id, response)
        return response

    def _cache_response(
        self, session: LiveSession, segment_id: str, response: dict
    ) -> None:
        with self._lock:
            session.responses[segment_id] = response
            session.response_order.append(segment_id)
            while len(session.response_order) > MAX_CACHED_SEGMENTS:
                oldest = session.response_order.pop(0)
                session.responses.pop(oldest, None)
                session.fingerprints.pop(oldest, None)

    def _run_segment(
        self,
        session: LiveSession,
        *,
        input_path: Path,
        sequence: int,
        segment_id: str,
        start_pts_ms: float,
        end_pts_ms: float,
        continuity_epoch: int | None,
        queue_age_ms: float | None,
    ) -> dict:
        discontinuity = False
        reasons: list[str] = []

        if continuity_epoch is not None and int(continuity_epoch) != session.continuity_epoch:
            discontinuity = True
            reasons.append("CLIENT_EPOCH_CHANGED")

        if session.last_sequence >= 0 and sequence != session.last_sequence + 1:
            discontinuity = True
            reasons.append("SOURCE_SEQUENCE_GAP")

        if session.last_source_end_ms is not None:
            tolerance = max(
                CONTINUITY_TOLERANCE_FLOOR_MS, 2 * 1000.0 / session.fps
            )
            gap = start_pts_ms - session.last_source_end_ms
            if gap > tolerance or gap < -tolerance:
                discontinuity = True
                reasons.append("SOURCE_TIME_GAP")

        if session.last_source_end_ms is None and (sequence > 0 or start_pts_ms > 0):
            session.coverage_complete = False
        if discontinuity:
            session.continuity_epoch += 1
            session.coverage_complete = False
            session.pipeline.reset_runtime(epoch=session.continuity_epoch)
            session.last_sequence = -1
            session.last_source_end_ms = None
            logger.info(
                "live 会话连续性中断: %s reasons=%s epoch=%d",
                session.id, reasons, session.continuity_epoch,
            )

        output_path = None
        if session.with_output:
            self._output_dir.mkdir(parents=True, exist_ok=True)
            output_path = self._output_dir / f"live_{session.id}_{segment_id}.mp4"

        started = time.perf_counter()
        try:
            # Waiting for the shared GPU must remain cancellable and count
            # toward freshness. segment_lock remains held for the whole request.
            while not self._inference_lock.acquire(timeout=0.1):
                if session.cancel_event.is_set():
                    raise LiveSessionError(409, "SESSION_CLOSING", "会话正在关闭")
            try:
                if session.cancel_event.is_set():
                    raise LiveSessionError(409, "SESSION_CLOSING", "会话正在关闭")
                effective_age = (queue_age_ms or 0) + (time.perf_counter() - started) * 1000
                if effective_age > self._max_queue_age_ms:
                    return self._skip_stale(
                        session, sequence=sequence, segment_id=segment_id,
                        start_pts_ms=start_pts_ms, end_pts_ms=end_pts_ms,
                        queue_age_ms=effective_age,
                    )
                result = session.pipeline.process_segment(
                    input_path,
                    frame_offset=round(start_pts_ms * session.fps / 1000),
                    output_path=output_path,
                )
            finally:
                self._inference_lock.release()
        except Exception:
            # 已经处理过的帧无法回滚：tracker / LSTM 窗口 / 候选 / 事件都处于
            # 半应用状态。必须让当前连续区间失效并重新预热，否则下一段会追加
            # 到这段脏历史上，而重试还会被当成「未知结果的重复推理」。
            logger.exception(
                "live 片段推理失败，连续区间作废: session=%s seq=%s", session.id, sequence
            )
            self._invalidate_after_failure(session)
            raise
        processing_ms = (time.perf_counter() - started) * 1000.0

        frames = int(result["metadata"]["total_frames"])
        session.frame_offset = round(start_pts_ms * session.fps / 1000) + frames
        session.last_sequence = sequence
        session.last_source_end_ms = end_pts_ms
        session.processed_segments += 1
        session.total_falls += int(result["summary"]["segment_new_falls"])
        # Stable across runtime resets; local integer IDs alone are not unique.
        for collection in (result["events"], result["new_events"]):
            for event in collection:
                event["event_uid"] = f"{session.id}:{session.continuity_epoch}:{event['event_id']}"
                event["confirmed_pts_ms"] = event.get("confirmed_frame", event["end_frame"]) * 1000 / session.fps
                event["onset_pts_ms"] = event["start_frame"] * 1000 / session.fps
                event["end_pts_ms"] = event["end_frame"] * 1000 / session.fps

        response = {
            "session_id": session.id,
            "segment_id": segment_id,
            "sequence": sequence,
            "continuity_epoch": session.continuity_epoch,
            "source_start_ms": start_pts_ms,
            "source_end_ms": end_pts_ms,
            "discontinuity": discontinuity,
            "discontinuity_reasons": reasons,
            "coverage_complete": session.coverage_complete,
            "frames_in_segment": frames,
            "processing_ms": round(processing_ms, 1),
            "queue_age_ms": queue_age_ms,
            "events": result["events"],
            "new_events": result["new_events"],
            "summary": {
                "segment_new_falls": int(result["summary"]["segment_new_falls"]),
                "session_total_falls": session.total_falls,
                "persons_tracked": int(result["summary"]["persons_tracked"]),
            },
            "output_url": (
                f"/api/fall-detection/output/{output_path.name}" if output_path else None
            ),
        }
        session.last_segment = {
            "segment_id": segment_id,
            "sequence": sequence,
            "processing_ms": response["processing_ms"],
            "source_start_ms": start_pts_ms,
            "source_end_ms": end_pts_ms,
        }

        self._cache_response(session, segment_id, response)

        if discontinuity:
            logger.info(
                "live 片段 discontinuity=%s epoch=%d seq=%d",
                reasons, session.continuity_epoch, sequence,
            )
        # 关闭请求可能在等待锁时超时；这段推理退出后才真正释放槽位。
        return response

    def _invalidate_after_failure(self, session: LiveSession) -> None:
        """End the current continuity interval after a failed segment."""
        with self._lock:
            session.continuity_epoch += 1
            session.coverage_complete = False
            session.last_source_end_ms = None
        # last_sequence 保持不变：失败的那一段允许以更大序号重试，
        # 但重试会从重置后的 runtime 重新预热，不会追加到半应用的历史上。
        try:
            session.pipeline.reset_runtime(epoch=session.continuity_epoch)
            if session.cancel_event.is_set():
                session.pipeline._interrupted = True
        except Exception:  # pragma: no cover - 重置本身不应掩盖原始异常
            logger.exception("失败片段后重置 runtime 失败: %s", session.id)

    # ------------------------------------------------------------------
    # Internals
    # ------------------------------------------------------------------

    def _lookup_locked(self, session_id: str) -> LiveSession:
        if self._active is not None and self._active.id == session_id:
            return self._active
        closed = self._closed.get(session_id)
        if closed is not None:
            if closed.closed_at and time.monotonic() - closed.closed_at > self._closed_ttl:
                self._closed.pop(session_id, None)
                raise LiveSessionError(410, "SESSION_CLOSED", "会话句柄已过期")
            return closed
        raise LiveSessionError(404, "SESSION_NOT_FOUND", "会话不存在")

    def _release_expired_locked(self) -> None:
        now = time.monotonic()
        if self._active is not None:
            session = self._active
            if (
                not session.cancel_event.is_set()
                and now - session.last_activity > self._idle_ttl
                and not session.segment_lock.locked()
            ):
                logger.info("live 会话空闲超时释放: %s", session.id)
                session.status = "closed"
                session.closed_at = now
                session.pipeline._interrupted = True
                self._closed[session.id] = session
                self._active = None
        for key in [k for k, v in self._closed.items()
                    if v.closed_at and now - v.closed_at > self._closed_ttl]:
            self._closed.pop(key, None)
