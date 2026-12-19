"""Live session service tests (ordering, cache, continuity gap, lifecycle).

Uses a fake pipeline so no model or camera is required: these tests only cover
the service's own state machine, not detection quality.
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path
from types import SimpleNamespace

ALG_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ALG_ROOT))

from live_detection_service import (  # noqa: E402
    LiveDetectionService,
    LiveSessionError,
)


class _FakePipeline:
    def __init__(self, motion_ttl: float = 4.0):
        self.track_manager = SimpleNamespace(window_size=30)
        self.confirmation_frames = 3
        self.candidates = SimpleNamespace(
            config=SimpleNamespace(motion_ttl_seconds=motion_ttl)
        )
        self.reset_epochs: list[int] = []
        self.calls = 0
        self._interrupted = False

    def reset_runtime(self, *, epoch: int = 0) -> None:
        self.reset_epochs.append(epoch)

    def process_segment(self, path, *, frame_offset=0, output_path=None):
        self.calls += 1
        return {
            "metadata": {"total_frames": 36, "frame_offset": frame_offset},
            "events": [],
            "new_events": [],
            "summary": {
                "segment_new_falls": 0,
                "session_total_falls": 0,
                "persons_tracked": 1,
            },
        }


def _service(motion_ttl: float = 4.0) -> tuple[LiveDetectionService, list]:
    created: list[_FakePipeline] = []

    def ensure() -> _FakePipeline:
        pipeline = _FakePipeline(motion_ttl=motion_ttl)
        created.append(pipeline)
        return pipeline

    service = LiveDetectionService(ensure_pipeline=ensure, output_dir="outputs")
    return service, created


def _submit(service: LiveDetectionService, sid: str, **overrides):
    kwargs = dict(
        input_path="seg.mp4",
        sequence=0,
        segment_id="seg-0",
        start_pts_ms=0.0,
        end_pts_ms=3000.0,
    )
    kwargs.update(overrides)
    return service.submit(sid, **kwargs)


class TestCreate(unittest.TestCase):
    def test_creates_running_session(self):
        service, _ = _service()
        data = service.create(fps=12, width=640, height=480, confidence=0.4)
        self.assertEqual(data["status"], "running")
        self.assertTrue(data["session_id"])
        self.assertEqual(data["effective_config"]["window_size"], 30)

    def test_rejects_second_active_session(self):
        service, _ = _service()
        service.create(fps=12, width=640, height=480, confidence=0.4)
        with self.assertRaises(LiveSessionError) as ctx:
            service.create(fps=12, width=640, height=480, confidence=0.4)
        self.assertEqual(ctx.exception.status_code, 409)

    def test_rejects_invalid_fps(self):
        service, _ = _service()
        for bad in (0, -1, float("nan"), float("inf")):
            with self.assertRaises(LiveSessionError) as ctx:
                service.create(fps=bad, width=640, height=480, confidence=0.4)
            self.assertEqual(ctx.exception.status_code, 400)

    def test_rejects_motion_ttl_that_cannot_cover_prewarm(self):
        # 12fps + 30 帧窗口 + 3 帧确认 -> 需要 >= 3.0s
        service, _ = _service(motion_ttl=1.0)
        with self.assertRaises(LiveSessionError) as ctx:
            service.create(fps=12, width=640, height=480, confidence=0.4)
        self.assertEqual(ctx.exception.status_code, 400)
        self.assertIn("MOTION_TTL", ctx.exception.code)

    def test_model_failure_is_503(self):
        def boom():
            raise RuntimeError("权重缺失")

        service = LiveDetectionService(ensure_pipeline=boom, output_dir="outputs")
        with self.assertRaises(LiveSessionError) as ctx:
            service.create(fps=12, width=640, height=480, confidence=0.4)
        self.assertEqual(ctx.exception.status_code, 503)

    def test_slot_is_released_after_failed_create(self):
        """失败的创建不能永久占住槽位（第二次尝试必须能成功）。"""
        attempts = {"n": 0}

        def flaky():
            attempts["n"] += 1
            if attempts["n"] == 1:
                raise RuntimeError("第一次失败")
            return _FakePipeline()

        service = LiveDetectionService(ensure_pipeline=flaky, output_dir="outputs")
        with self.assertRaises(LiveSessionError):
            service.create(fps=12, width=640, height=480, confidence=0.4)
        data = service.create(fps=12, width=640, height=480, confidence=0.4)
        self.assertEqual(data["status"], "running")


class TestSegmentOrdering(unittest.TestCase):
    def setUp(self):
        self.service, self.pipelines = _service()
        self.sid = self.service.create(
            fps=12, width=640, height=480, confidence=0.4
        )["session_id"]
        self.pipeline = self.pipelines[0]

    def test_accepts_increasing_sequence(self):
        first = _submit(self.service, self.sid, sequence=0, segment_id="s0",
                        start_pts_ms=0, end_pts_ms=3000)
        second = _submit(self.service, self.sid, sequence=1, segment_id="s1",
                         start_pts_ms=3000, end_pts_ms=6000)
        self.assertEqual(first["sequence"], 0)
        self.assertEqual(second["sequence"], 1)
        self.assertFalse(second["discontinuity"])
        self.assertEqual(second["frames_in_segment"], 36)

    def test_frame_offset_accumulates(self):
        _submit(self.service, self.sid, sequence=0, segment_id="s0",
                start_pts_ms=0, end_pts_ms=3000)
        state = self.service.get(self.sid)
        self.assertEqual(state["frame_offset"], 36)

    def test_rejects_lower_sequence(self):
        _submit(self.service, self.sid, sequence=2, segment_id="s2",
                start_pts_ms=6000, end_pts_ms=9000)
        with self.assertRaises(LiveSessionError) as ctx:
            _submit(self.service, self.sid, sequence=1, segment_id="s1",
                    start_pts_ms=3000, end_pts_ms=6000)
        self.assertEqual(ctx.exception.status_code, 409)
        self.assertEqual(ctx.exception.code, "OUT_OF_ORDER")

    def test_duplicate_segment_id_returns_cache_without_reinference(self):
        _submit(self.service, self.sid, sequence=0, segment_id="s0",
                start_pts_ms=0, end_pts_ms=3000)
        calls_after_first = self.pipeline.calls
        again = _submit(self.service, self.sid, sequence=0, segment_id="s0",
                        start_pts_ms=0, end_pts_ms=3000)
        self.assertEqual(again["segment_id"], "s0")
        self.assertEqual(self.pipeline.calls, calls_after_first,
                         "缓存命中不得再次调用模型")

    def test_same_segment_id_different_metadata_conflicts(self):
        _submit(self.service, self.sid, sequence=0, segment_id="s0",
                start_pts_ms=0, end_pts_ms=3000)
        with self.assertRaises(LiveSessionError) as ctx:
            _submit(self.service, self.sid, sequence=0, segment_id="s0",
                    start_pts_ms=0, end_pts_ms=9999)
        self.assertEqual(ctx.exception.status_code, 409)
        self.assertEqual(ctx.exception.code, "SEGMENT_CONFLICT")

    def test_source_time_gap_triggers_reset_and_new_epoch(self):
        _submit(self.service, self.sid, sequence=0, segment_id="s0",
                start_pts_ms=0, end_pts_ms=3000)
        # 丢掉 2 段：源时间从 9000 开始，超出容差
        gap = _submit(self.service, self.sid, sequence=3, segment_id="s3",
                      start_pts_ms=9000, end_pts_ms=12000)
        self.assertTrue(gap["discontinuity"])
        self.assertIn("SOURCE_TIME_GAP", gap["discontinuity_reasons"])
        self.assertEqual(gap["continuity_epoch"], 1)
        self.assertFalse(gap["coverage_complete"])
        self.assertIn(1, self.pipeline.reset_epochs, "断片必须重置 runtime")

    def test_client_epoch_change_triggers_reset(self):
        _submit(self.service, self.sid, sequence=0, segment_id="s0",
                start_pts_ms=0, end_pts_ms=3000, continuity_epoch=0)
        changed = _submit(self.service, self.sid, sequence=1, segment_id="s1",
                          start_pts_ms=3000, end_pts_ms=6000, continuity_epoch=5)
        self.assertTrue(changed["discontinuity"])
        self.assertIn("CLIENT_EPOCH_CHANGED", changed["discontinuity_reasons"])

    def test_coverage_gap_is_sticky(self):
        _submit(self.service, self.sid, sequence=0, segment_id="s0",
                start_pts_ms=0, end_pts_ms=3000)
        _submit(self.service, self.sid, sequence=5, segment_id="s5",
                start_pts_ms=15000, end_pts_ms=18000)
        # 后续连续片段不能把历史缺口抹掉
        after = _submit(self.service, self.sid, sequence=6, segment_id="s6",
                        start_pts_ms=18000, end_pts_ms=21000)
        self.assertFalse(after["coverage_complete"])


class TestLifecycle(unittest.TestCase):
    def test_close_then_get_returns_closed_state(self):
        service, _ = _service()
        sid = service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        closed = service.close(sid)
        self.assertEqual(closed["status"], "closed")
        state = service.get(sid)
        self.assertEqual(state["status"], "closed")

    def test_close_is_idempotent(self):
        service, _ = _service()
        sid = service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        service.close(sid)
        again = service.close(sid)
        self.assertEqual(again["status"], "closed")

    def test_unknown_session_is_404(self):
        service, _ = _service()
        with self.assertRaises(LiveSessionError) as ctx:
            service.get("nope")
        self.assertEqual(ctx.exception.status_code, 404)

    def test_can_create_again_after_close(self):
        service, _ = _service()
        sid = service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        service.close(sid)
        data = service.create(fps=12, width=640, height=480, confidence=0.4)
        self.assertNotEqual(data["session_id"], sid)

    def test_submit_to_closed_session_is_410(self):
        service, _ = _service()
        sid = service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        service.close(sid)
        with self.assertRaises(LiveSessionError) as ctx:
            _submit(service, sid)
        self.assertEqual(ctx.exception.status_code, 410)


class _ExplodingPipeline(_FakePipeline):
    """Fails on the first segment, then behaves normally."""

    def __init__(self) -> None:
        super().__init__()
        self.fail_next = True

    def process_segment(self, path, *, frame_offset=0, output_path=None):
        if self.fail_next:
            self.fail_next = False
            raise RuntimeError("推理中断（模拟解码/模型异常）")
        return super().process_segment(
            path, frame_offset=frame_offset, output_path=output_path
        )


class TestCloseTimeoutAndFailure(unittest.TestCase):
    def test_close_timeout_keeps_slot_and_closing_status(self):
        service, _ = _service()
        sid = service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        session = service._active
        # 模拟「推理仍在执行」：占住片段锁，close 等 3s 会超时。
        session.segment_lock.acquire()
        try:
            result = service.close(sid)
            self.assertEqual(result["status"], "closing")
            # 槽位不能被释放，否则新会话会复用同一 pipeline 并 reset 在途推理。
            self.assertIs(service._active, session)
            self.assertEqual(service.get(sid)["status"], "closing")
            with self.assertRaises(LiveSessionError) as ctx:
                service.create(fps=12, width=640, height=480, confidence=0.4)
            self.assertEqual(ctx.exception.status_code, 409)
            self.assertEqual(ctx.exception.code, "SESSION_BUSY")
        finally:
            session.segment_lock.release()

        # 推理真正退出后再关一次，才允许释放槽位。
        self.assertEqual(service.close(sid)["status"], "closed")
        self.assertIsNone(service._active)
        self.assertIsNotNone(
            service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        )

    def test_failed_segment_invalidates_continuity_and_resets_runtime(self):
        created: list[_ExplodingPipeline] = []

        def ensure() -> _ExplodingPipeline:
            pipeline = _ExplodingPipeline()
            created.append(pipeline)
            return pipeline

        service = LiveDetectionService(ensure_pipeline=ensure, output_dir="outputs")
        sid = service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        pipeline = created[0]

        with self.assertRaises(RuntimeError):
            _submit(service, sid, sequence=0, segment_id="s0")

        state = service.get(sid)
        self.assertEqual(state["status"], "running", "失败不能顺手关掉会话")
        self.assertEqual(state["continuity_epoch"], 1)
        self.assertFalse(state["coverage_complete"])
        self.assertIn(1, pipeline.reset_epochs, "失败后必须重置 runtime 重新预热")
        self.assertEqual(state["frame_offset"], 0, "失败片段不能推进帧偏移")

        # 下一段必须重新预热：源时间不再与失败片段续接（last_source_end 被清空）。
        after = _submit(service, sid, sequence=1, segment_id="s1",
                        start_pts_ms=6000, end_pts_ms=9000)
        self.assertFalse(after["discontinuity"])
        self.assertEqual(after["continuity_epoch"], 1)
        self.assertEqual(after["frames_in_segment"], 36)

    def test_failed_segment_then_same_sequence_retry_is_clean(self):
        created: list[_ExplodingPipeline] = []

        def ensure() -> _ExplodingPipeline:
            pipeline = _ExplodingPipeline()
            created.append(pipeline)
            return pipeline

        service = LiveDetectionService(ensure_pipeline=ensure, output_dir="outputs")
        sid = service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        pipeline = created[0]

        with self.assertRaises(RuntimeError):
            _submit(service, sid, sequence=0, segment_id="s0")
        # 同序号重试：只在 runtime 已重置的前提下允许，不能追加到半应用历史。
        retry = _submit(service, sid, sequence=0, segment_id="s0")
        self.assertEqual(retry["frames_in_segment"], 36)
        self.assertIn(1, pipeline.reset_epochs)

    def test_over_age_segment_is_skipped_without_inference(self):
        created: list[_FakePipeline] = []

        def ensure() -> _FakePipeline:
            pipeline = _FakePipeline()
            created.append(pipeline)
            return pipeline

        service = LiveDetectionService(
            ensure_pipeline=ensure, output_dir="outputs", max_queue_age_ms=6000
        )
        sid = service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        pipeline = created[0]

        # 排队 9s > 上限 6s：不推理，直接判定覆盖缺口。
        stale = _submit(service, sid, sequence=0, segment_id="s0", queue_age_ms=9000)
        self.assertTrue(stale["skipped"])
        self.assertEqual(stale["skip_reason"], "QUEUE_AGE_EXCEEDED")
        self.assertEqual(stale["frames_in_segment"], 0)
        self.assertEqual(pipeline.calls, 0, "过期片段绝不能进入推理")
        self.assertFalse(stale["coverage_complete"])
        self.assertEqual(stale["continuity_epoch"], 1)
        self.assertIn(1, pipeline.reset_epochs, "过期片段必须作废当前连续区间")

        # 同参数重试命中缓存：不重复作废 epoch，也不重复推理。
        again = _submit(service, sid, sequence=0, segment_id="s0", queue_age_ms=9000)
        self.assertTrue(again["skipped"])
        self.assertEqual(again["continuity_epoch"], 1)
        self.assertEqual(pipeline.calls, 0)

        # 新片索引继续走正常推理。
        fresh = _submit(service, sid, sequence=1, segment_id="s1",
                        start_pts_ms=6000, end_pts_ms=9000, queue_age_ms=500)
        self.assertFalse(fresh.get("skipped", False))
        self.assertEqual(fresh["frames_in_segment"], 36)
        self.assertEqual(pipeline.calls, 1)

    def test_fresh_segment_is_not_skipped(self):
        service, created = _service()
        sid = service.create(fps=12, width=640, height=480, confidence=0.4)["session_id"]
        fresh = _submit(service, sid, sequence=0, segment_id="s0", queue_age_ms=800)
        self.assertFalse(fresh.get("skipped", False))
        self.assertEqual(created[0].calls, 1)
        self.assertEqual(service.get(sid)["last_queue_age_ms"], 800)


if __name__ == "__main__":
    unittest.main()
