"""Regression: upload detection must write every frame of the annotated video.

``process_video`` 的逐帧循环曾经只调用 ``_process_frame`` 而没有
``writer.write(frame)``，上传检测返回的标注视频是 0 帧、浏览器无法播放。
这里用两层验证盯住这个出口：

1. 假 reader/writer —— 断言写出帧数 == 读入帧数，且顺序/META 一致；
2. 真实 cv2 编解码 —— 60 帧输入经 process_video 后重新解码，帧数必须是 60。

第二个用例不依赖模型：``_process_frame`` 被替换成只记录帧号的桩，
验证的重点是「读多少写多少」这条链路，而不是检测逻辑。
"""

from __future__ import annotations

import sys
import tempfile
import subprocess
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

MODEL_ROOT = Path(__file__).resolve().parents[1] / "models"
sys.path.insert(0, str(MODEL_ROOT))

_IMPORT_ERROR: Exception | None = None
try:
    import cv2
    import imageio_ffmpeg
    import numpy as np

    from src.pipeline import FallDetectionPipeline
except ImportError as exc:  # pragma: no cover - depends on local env
    _IMPORT_ERROR = exc


def _stub_pipeline(processed: list[int]):
    """Only the attributes ``process_video`` touches; no models are loaded."""

    def process_frame(frame, frame_num, ctx):
        processed.append(frame_num)

    return SimpleNamespace(
        _interrupted=False,
        hud_mode="compact",
        quick_hint_config=SimpleNamespace(enabled=False),
        motion_gate_config=SimpleNamespace(
            enabled=True, min_frames=3, com_drop_ratio=0.12
        ),
        confidence_threshold=0.4,
        incident_manager=SimpleNamespace(all_incidents=[]),
        track_manager=SimpleNamespace(cleanup=lambda frame_num: None),
        _process_frame=process_frame,
        reset_runtime=lambda **kwargs: None,
        _handle_interrupt=lambda signum, frame: None,
    )


class _FakeReader:
    def __init__(self, total: int = 40):
        self.total = total
        self._next = 0
        self.metadata = SimpleNamespace(
            width=64,
            height=48,
            fps=12.0,
            total_frames=total,
            duration_seconds=total / 12.0,
        )

    def __enter__(self):
        return self

    def __exit__(self, *exc_info):
        return False

    def __iter__(self):
        return self

    def __next__(self):
        if self._next >= self.total:
            raise StopIteration
        frame = np.zeros((48, 64, 3), dtype=np.uint8)
        index = self._next
        self._next += 1
        return index, frame


class _FakeWriter:
    instances: list["_FakeWriter"] = []

    def __init__(self, path, width, height, fps):
        self.path = Path(path)
        self.width = width
        self.height = height
        self.fps = fps
        self.frames: list[np.ndarray] = []
        _FakeWriter.instances.append(self)

    def __enter__(self):
        return self

    def __exit__(self, *exc_info):
        return False

    def write(self, frame):
        self.frames.append(frame)


@unittest.skipIf(_IMPORT_ERROR is not None, f"依赖缺失: {_IMPORT_ERROR}")
class ProcessVideoWritesFramesTest(unittest.TestCase):
    def setUp(self):
        _FakeWriter.instances.clear()

    def test_every_read_frame_is_written(self):
        processed: list[int] = []
        pipeline = _stub_pipeline(processed)
        with patch("src.pipeline.VideoReader", return_value=_FakeReader(40)), patch(
            "src.pipeline.VideoWriter", _FakeWriter
        ):
            result = FallDetectionPipeline.process_video(
                pipeline, "input.mp4", "out.mp4"
            )

        self.assertEqual(len(_FakeWriter.instances), 1)
        writer = _FakeWriter.instances[0]
        # 核心断言：读入 40 帧必须写出 40 帧。0 帧即为上传视频不可播放的回归。
        self.assertEqual(len(writer.frames), 40)
        self.assertEqual(processed, list(range(40)))
        self.assertEqual(writer.width, 64)
        self.assertEqual(writer.height, 48)
        self.assertEqual(result["metadata"]["total_frames"], 40)

    def test_no_output_path_skips_writer(self):
        processed: list[int] = []
        pipeline = _stub_pipeline(processed)
        with patch("src.pipeline.VideoReader", return_value=_FakeReader(5)), patch(
            "src.pipeline.VideoWriter", _FakeWriter
        ):
            FallDetectionPipeline.process_video(pipeline, "input.mp4", None)

        self.assertEqual(_FakeWriter.instances, [])
        self.assertEqual(processed, list(range(5)))

    def test_interrupted_run_writes_only_processed_frames(self):
        processed: list[int] = []
        pipeline = _stub_pipeline(processed)

        def eject_on_fourth(frame, frame_num, ctx):
            processed.append(frame_num)
            if frame_num == 3:
                pipeline._interrupted = True

        pipeline._process_frame = eject_on_fourth
        with patch("src.pipeline.VideoReader", return_value=_FakeReader(40)), patch(
            "src.pipeline.VideoWriter", _FakeWriter
        ):
            FallDetectionPipeline.process_video(pipeline, "input.mp4", "out.mp4")

        writer = _FakeWriter.instances[0]
        # 中断后不再写帧：输出帧数必须等于实际处理帧数，不能多写出空帧。
        self.assertEqual(len(writer.frames), len(processed))
        self.assertEqual(len(writer.frames), 4)

    def test_worker_thread_never_registers_process_signal_handlers(self):
        import threading

        processed: list[int] = []
        pipeline = _stub_pipeline(processed)
        errors = []

        def run():
            try:
                with patch("src.pipeline.signal.signal", side_effect=AssertionError("signal handler called")):
                    with patch("src.pipeline.VideoReader", return_value=_FakeReader(5)):
                        FallDetectionPipeline.process_video(pipeline, "input.mp4", None)
            except Exception as exc:
                errors.append(exc)

        worker = threading.Thread(target=run)
        worker.start()
        worker.join(timeout=2)
        self.assertFalse(worker.is_alive())
        self.assertEqual(errors, [])


@unittest.skipIf(_IMPORT_ERROR is not None, f"依赖缺失: {_IMPORT_ERROR}")
class ProcessVideoRealEncodeTest(unittest.TestCase):
    def test_output_video_decodes_with_same_frame_count(self):
        total, fps, width, height = 60, 12.0, 64, 48
        with tempfile.TemporaryDirectory() as tmpdir:
            tmp_path = Path(tmpdir)
            src_path = tmp_path / "in.mp4"
            out_path = tmp_path / "out.mp4"
            frames_path = tmp_path / "frames.bgr"
            frames = np.stack([np.full((height, width, 3), i % 255, dtype=np.uint8) for i in range(total)])
            frames_path.write_bytes(frames.tobytes())
            subprocess.run(
                [imageio_ffmpeg.get_ffmpeg_exe(), "-y", "-f", "rawvideo", "-pix_fmt", "bgr24",
                 "-s", f"{width}x{height}", "-r", str(fps), "-i", str(frames_path),
                 "-an", "-c:v", "libx264", "-pix_fmt", "yuv420p", str(src_path)],
                capture_output=True, check=True,
            )
            self.assertTrue(src_path.exists())

            processed: list[int] = []
            pipeline = _stub_pipeline(processed)
            FallDetectionPipeline.process_video(pipeline, src_path, out_path)

            self.assertTrue(out_path.exists(), "没有生成标注视频")
            self.assertGreater(
                out_path.stat().st_size, 1000, "标注视频体积异常，疑似 0 帧"
            )

            cap = cv2.VideoCapture(str(out_path))
            self.assertTrue(cap.isOpened(), "标注视频无法打开")
            decoded = 0
            while True:
                ok, _ = cap.read()
                if not ok:
                    break
                decoded += 1
            cap.release()

            self.assertEqual(processed, list(range(total)))
            self.assertEqual(decoded, total)
            for path in (out_path, src_path, frames_path):
                path.unlink(missing_ok=True)


if __name__ == "__main__":
    unittest.main()
