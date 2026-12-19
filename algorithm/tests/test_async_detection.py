import sys
import tempfile
import time
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from fall_detection_service import FallDetectionService
from settings import load_settings


def make_service(root: Path) -> FallDetectionService:
    settings = load_settings(env={
        "FALL_MODEL_DIR": str(root / "models"),
        "FALL_UPLOAD_DIR": str(root / "uploads"),
        "FALL_OUTPUT_DIR": str(root / "outputs"),
        "FALL_TASK_TIMEOUT_SECONDS": "1",
        "FALL_TASK_TTL_SECONDS": "3600",
    }, config_file=root / "missing.env")
    service = FallDetectionService.__new__(FallDetectionService)
    service.settings = settings
    service._stream_reserved = False
    service._tasks = {}
    service._tasks_lock = __import__("threading").Lock()
    service.task_timeout_seconds = 1
    service.task_ttl_seconds = 3600
    service._executor = __import__("concurrent.futures").futures.ThreadPoolExecutor(max_workers=1)
    service.upload_dir = root / "uploads"
    service.output_dir = root / "outputs"
    service.upload_dir.mkdir()
    service.output_dir.mkdir()
    return service


class AsyncDetectionTests(unittest.TestCase):
    def test_success_records_result_and_removes_upload(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            service = make_service(root)
            upload = service.upload_dir / "input.mp4"
            output = service.output_dir / "annotated.mp4"
            upload.write_bytes(b"video")
            output.write_bytes(b"annotated")
            service.process_video_sync = lambda *args, **kwargs: {"events": [{"id": 1}], "summary": {"total_falls": 1}, "metadata": {"input_file": str(upload)}}
            try:
                task_id = service.process_video_async(upload, output)
                deadline = time.time() + 2
                while time.time() < deadline and service.get_task_status(task_id)["status"] not in {"done", "failed"}:
                    time.sleep(0.01)
                while time.time() < deadline and upload.exists():
                    time.sleep(0.01)
                task = service.get_task_status(task_id)
                self.assertEqual(task["status"], "done")
                self.assertEqual(task["result"]["events"], [{"id": 1}])
                self.assertNotIn("finished_ts", task)
                self.assertNotIn("created_ts", task)
                self.assertEqual(task["result"]["metadata"]["input_file"], "input.mp4")
                self.assertFalse(upload.exists())
                self.assertTrue(output.exists())
            finally:
                service.shutdown()

    def test_failure_redacts_error_and_removes_partial_outputs(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            service = make_service(root)
            upload = service.upload_dir / "bad.mp4"
            output = service.output_dir / "partial.mp4"
            upload.write_bytes(b"video")
            output.write_bytes(b"partial")
            private_path = str(root / "private-video.mp4")
            def fail(*args, **kwargs):
                raise RuntimeError(private_path)
            service.process_video_sync = fail
            try:
                task_id = service.process_video_async(upload, output)
                deadline = time.time() + 2
                while time.time() < deadline and service.get_task_status(task_id)["status"] not in {"done", "failed"}:
                    time.sleep(0.01)
                task = service.get_task_status(task_id)
                self.assertEqual(task["status"], "failed")
                self.assertNotIn(private_path, repr(task))
                self.assertFalse(upload.exists())
                self.assertFalse(output.exists())
            finally:
                service.shutdown()

    def test_timeout_is_terminal_and_late_worker_cannot_overwrite_it(self):
        with tempfile.TemporaryDirectory() as tmp:
            service = make_service(Path(tmp))
            service._tasks["timeout-task"] = {"status": "running", "created_ts": time.time() - 2}
            try:
                task = service.get_task_status("timeout-task")
                self.assertEqual(task["status"], "timed_out")
                completed = service._finish_task("timeout-task", status="done", result={"late": True})
                self.assertFalse(completed)
                self.assertEqual(service.get_task_status("timeout-task")["status"], "timed_out")
            finally:
                service.shutdown()

    def test_expired_terminal_tasks_are_pruned(self):
        with tempfile.TemporaryDirectory() as tmp:
            service = make_service(Path(tmp))
            service.task_ttl_seconds = 1
            service._tasks["old-task"] = {"status": "failed", "finished_ts": time.time() - 2}
            try:
                self.assertIsNone(service.get_task_status("old-task"))
            finally:
                service.shutdown()


if __name__ == "__main__":
    unittest.main()
