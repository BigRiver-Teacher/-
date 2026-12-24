import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from settings import load_settings


class AlgorithmSettingsTests(unittest.TestCase):
    def test_defaults_preserve_existing_runtime_values(self):
        with patch.dict(os.environ, {}, clear=True), tempfile.TemporaryDirectory() as tmp:
            settings = load_settings(env={}, config_file=Path(tmp) / "missing.env")

        self.assertEqual(settings.confidence_threshold, 0.40)
        self.assertEqual(settings.cooldown_frames, 90)
        self.assertEqual(settings.port, 8001)
        self.assertEqual(settings.max_upload_mb, 500)
        self.assertEqual(settings.task_timeout_seconds, 600)
        self.assertEqual(settings.yolo_model, "yolo11n-pose.pt")
        self.assertTrue(settings.stream_preload)
        self.assertEqual(settings.stream_native_camera_indexes, ())
        self.assertTrue(settings.fast_hint_enabled)
        self.assertIn("http://localhost:5173", settings.cors_origins)

    def test_environment_overrides_file_and_default(self):
        with tempfile.TemporaryDirectory() as tmp:
            config = Path(tmp) / ".env"
            config.write_text("FALL_MODEL_DIR=models-from-file\nFALL_PORT=8123\nFALL_CONFIDENCE_THRESHOLD=0.55\nFALL_API_KEY=file-key\n", encoding="utf-8")
            settings = load_settings(env={"FALL_PORT": "8124", "FALL_API_KEY": " process-key "}, config_file=config)
            expected_model_dir = str(Path(tmp) / "models-from-file")

        self.assertEqual(Path(settings.model_dir), Path(expected_model_dir))
        self.assertEqual(settings.port, 8124)
        self.assertEqual(settings.confidence_threshold, 0.55)
        self.assertEqual(settings.api_key, "process-key")

    def test_native_camera_indexes_are_explicit_and_bounded(self):
        missing = Path("missing.env")
        settings = load_settings(env={"FALL_STREAM_NATIVE_CAMERA_INDEXES": "1, 2,1"}, config_file=missing)
        self.assertEqual(settings.stream_native_camera_indexes, (1, 2))
        for value in ("21", "-1", "one"):
            with self.subTest(value=value):
                settings = load_settings(env={"FALL_STREAM_NATIVE_CAMERA_INDEXES": value}, config_file=missing)
                self.assertEqual(settings.stream_native_camera_indexes, ())

    def test_invalid_numeric_values_fall_back_to_documented_defaults(self):
        settings = load_settings(env={
            "FALL_PORT": "not-a-port",
            "FALL_MAX_UPLOAD_MB": "0",
            "FALL_CONFIDENCE_THRESHOLD": "1.5",
            "FALL_STREAM_ANALYSIS_FPS": "nan",
            "FALL_MOTION_MIN_FRAMES": "1",
        }, config_file=Path("missing.env"))

        self.assertEqual(settings.port, 8001)
        self.assertEqual(settings.max_upload_mb, 500)
        self.assertEqual(settings.confidence_threshold, 0.40)
        self.assertEqual(settings.stream_analysis_fps, 12.0)
        self.assertEqual(settings.motion_min_frames, 3)

        high_port = load_settings(env={"FALL_PORT": "70000"}, config_file=Path("missing.env"))
        self.assertEqual(high_port.port, 8001)

    def test_sensitive_values_are_not_in_startup_summary(self):
        settings = load_settings(env={"FALL_API_KEY": "sensitive-test-value"}, config_file=Path("missing.env"))
        summary = repr(settings.public_summary())

        self.assertNotIn("sensitive-test-value", summary)
        self.assertNotIn(str(Path.cwd()), summary)

    def test_relative_model_paths_are_based_on_algorithm_directory(self):
        algorithm_dir = Path(__file__).resolve().parents[1]
        settings = load_settings(env={}, config_file=algorithm_dir / "missing.env")

        self.assertEqual(settings.model_dir, str(algorithm_dir / "models"))
        self.assertEqual(settings.upload_dir, str(algorithm_dir / "uploads"))
        self.assertEqual(settings.output_dir, str(algorithm_dir / "outputs"))

    def test_startup_validates_weights_and_writable_directories(self):
        settings = load_settings(env={"FALL_MODEL_DIR": "missing-model-directory"}, config_file=Path(__file__).resolve().parents[1] / "missing.env")
        with self.assertRaisesRegex(FileNotFoundError, "Required algorithm asset"):
            settings.validate_runtime()


if __name__ == "__main__":
    unittest.main()
