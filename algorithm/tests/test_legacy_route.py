import asyncio
import tempfile
import threading
import unittest
from types import SimpleNamespace
from unittest.mock import patch, Mock

import fall_detection_routes as routes
from settings import load_settings


class LegacyRouteTest(unittest.TestCase):
    def test_queue_age(self):
        for value in (None, "bad", "0", "-1", "NaN", "inf", "1234.5"):
            with self.subTest(value=value):
                env = {} if value is None else {"DEMO_MAX_QUEUE_AGE_MS": value}
                settings = load_settings(env=env, config_file="absent.settings")
                self.assertEqual(settings.live_max_queue_age_ms, 1234.5 if value == "1234.5" else 6000)

    def test_create_uses_validated_queue_age(self):
        with tempfile.TemporaryDirectory() as output, patch.object(routes, "_live_service", None):
            pipeline = SimpleNamespace(track_manager=SimpleNamespace(window_size=30), reset_runtime=Mock())
            service = SimpleNamespace(settings=load_settings(env={"DEMO_MAX_QUEUE_AGE_MS": "1234"}),
                                      _inference_lock=threading.Lock(), _camera_control_lock=threading.Lock(),
                                      _stream_reserved=False, output_dir=output, ensure_live_pipeline=lambda: pipeline)
            with patch.object(routes, "get_service", return_value=service):
                response = asyncio.run(routes.create_live_session(routes.LiveSessionCreateBody()))
                self.assertTrue(response["data"]["session_id"])
                self.assertEqual(routes.get_live_service()._max_queue_age_ms, 1234)
                self.assertTrue(service._legacy_camera_active())
