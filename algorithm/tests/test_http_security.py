import asyncio
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from fastapi import HTTPException, UploadFile
from fastapi import FastAPI
from fastapi.testclient import TestClient
from fastapi.responses import JSONResponse
from starlette.datastructures import Headers
from starlette.middleware.cors import CORSMiddleware
from starlette.requests import Request

import fall_detection_routes as routes
from main import ApiKeyAuthMiddleware, RequestMetricsMiddleware


class HttpSecurityTests(unittest.TestCase):
    def test_request_metrics_use_route_templates_and_aggregate_failures(self):
        app = FastAPI()
        app.state.request_metrics = __import__("collections").defaultdict(dict)
        app.add_middleware(RequestMetricsMiddleware)

        @app.get("/items/{item_id}")
        async def get_item(item_id: str):
            return {"id": item_id}

        with TestClient(app) as client:
            self.assertEqual(client.get("/items/secret-id?token=secret").status_code, 200)
            labels = list(app.state.request_metrics.keys())
        self.assertTrue(any("/items/{item_id}" in label for label in labels))
        self.assertFalse(any("secret-id" in label or "token" in label for label in labels))

    def test_sync_and_async_http_detection_return_same_event_fields(self):
        from test_async_detection import make_service

        with tempfile.TemporaryDirectory() as tmp:
            service = make_service(Path(tmp))
            result = {
                "events": [{"event_id": "e1", "person_id": 7, "start_time": "00:00:01", "end_time": "00:00:02", "confidence": 0.91}],
                "summary": {"total_falls": 1},
                "metadata": {"confidence_threshold": 0.4},
            }
            service.process_video_sync = lambda *args, **kwargs: result
            app = FastAPI()
            app.include_router(routes.router)
            with patch.object(routes, "get_service", return_value=service), patch.object(routes, "_ensure_model"):
                with TestClient(app) as client:
                    sync = client.post("/api/fall-detection/detect", files={"file": ("same.mp4", b"\x00\x00\x00\x18ftypisom", "video/mp4")})
                    self.assertEqual(sync.status_code, 200, sync.text)
                    asynchronous = client.post("/api/fall-detection/detect/async", files={"file": ("same.mp4", b"\x00\x00\x00\x18ftypisom", "video/mp4")})
                    self.assertEqual(asynchronous.status_code, 200, asynchronous.text)
                    task_id = asynchronous.json()["data"]["task_id"]
                    deadline = __import__("time").time() + 2
                    while __import__("time").time() < deadline:
                        task_response = client.get(f"/api/fall-detection/detect/task/{task_id}")
                        if task_response.json()["data"]["status"] in {"done", "failed", "timed_out"}:
                            break
                        __import__("time").sleep(0.01)
                    async_result = task_response.json()["data"]["result"]
                    self.assertEqual(async_result["events"], sync.json()["data"]["events"])
                    self.assertEqual(set(async_result["events"][0]), set(sync.json()["data"]["events"][0]))
            service.shutdown()

    def test_api_key_protects_root_and_docs_but_allows_health_probe(self):
        middleware = ApiKeyAuthMiddleware.__new__(ApiKeyAuthMiddleware)
        for path in ("/", "/docs", "/redoc", "/openapi.json", "/api/fall-detection/models/status"):
            scope = {"type": "http", "method": "GET", "path": path, "headers": [], "query_string": b"", "server": ("test", 80), "client": ("test", 1), "scheme": "http", "http_version": "1.1", "app": type("App", (), {"state": type("State", (), {"settings": type("Settings", (), {"api_key": "secret"})()})()})()}
            request = Request(scope)
            response = asyncio.run(middleware.dispatch(request, lambda request: None))
            self.assertEqual(response.status_code, 401, path)

        scope["path"] = "/api/fall-detection/health"
        request = Request(scope)
        passed = asyncio.run(middleware.dispatch(request, lambda request: asyncio.sleep(0, result=JSONResponse({"ok": True}))))
        self.assertEqual(passed.status_code, 200)

    def test_cors_allows_only_configured_origins(self):
        async def app(scope, receive, send):
            await JSONResponse({"ok": True})(scope, receive, send)

        cors = CORSMiddleware(app, allow_origins=["https://allowed.example"], allow_credentials=True, allow_methods=["*"], allow_headers=["*"])

        async def request(origin):
            messages = []
            async def receive():
                return {"type": "http.request", "body": b"", "more_body": False}
            async def send(message):
                messages.append(message)
            await cors({"type": "http", "method": "OPTIONS", "path": "/", "headers": [(b"origin", origin.encode()), (b"access-control-request-method", b"GET")]}, receive, send)
            return dict(messages[0]["headers"])

        allowed = asyncio.run(request("https://allowed.example"))
        denied = asyncio.run(request("https://other.example"))
        self.assertEqual(allowed.get(b"access-control-allow-origin"), b"https://allowed.example")
        self.assertNotIn(b"access-control-allow-origin", denied)

    def test_upload_rejects_wrong_magic_and_over_limit_and_removes_partial_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest = Path(tmp) / "input.mp4"
            bad_file = UploadFile(filename="input.mp4", file=__import__("io").BytesIO(b"not-video"))
            with self.assertRaises(HTTPException) as wrong_magic:
                asyncio.run(routes._validate_upload(bad_file, dest))
            self.assertEqual(wrong_magic.exception.status_code, 400)

            class OversizedUpload(UploadFile):
                async def read(self, size=-1):
                    if not hasattr(self, "sent_header"):
                        self.sent_header = True
                        return b"\x00\x00\x00ftypisom"
                    return b"x" * (1024 * 1024)

            large = OversizedUpload(filename="input.mp4", file=__import__("io").BytesIO())
            with patch.object(routes, "_max_upload_bytes", return_value=64):
                with self.assertRaises(HTTPException) as too_large:
                    asyncio.run(routes._validate_upload(large, dest))
            self.assertEqual(too_large.exception.status_code, 413)
            self.assertFalse(dest.exists())

    def test_cors_and_api_key_are_configured_from_shared_runtime_settings(self):
        with patch.dict(os.environ, {"FALL_CORS_ALLOWED_ORIGINS": "https://stage.example", "FALL_API_KEY": "stage-secret"}):
            import importlib
            import main
            main = importlib.reload(main)
        cors = next(middleware for middleware in main.app.user_middleware if middleware.cls is CORSMiddleware)
        self.assertEqual(cors.kwargs["allow_origins"], ["https://stage.example"])
        with patch.dict(os.environ, {"FALL_API_KEY": "stage-secret"}):
            middleware = main.ApiKeyAuthMiddleware.__new__(main.ApiKeyAuthMiddleware)
            app = type("App", (), {"state": type("State", (), {"settings": None})()})()
            scope = {"type": "http", "method": "GET", "path": "/api/fall-detection/models/status", "headers": [], "query_string": b"", "server": ("test", 80), "client": ("test", 1), "scheme": "http", "http_version": "1.1", "app": app}
            response = asyncio.run(middleware.dispatch(Request(scope), lambda request: asyncio.sleep(0, result=JSONResponse({"ok": True}))))
            self.assertEqual(response.status_code, 401)
            self.assertNotIn("stage-secret", repr(response.body))
        importlib.reload(main)

    def test_external_and_relative_paths_are_rejected_before_model_load(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            allowed = root / "uploads"
            output = root / "outputs"
            allowed.mkdir()
            output.mkdir()
            external = root / "outside.mp4"
            external.write_bytes(b"not-needed")
            allowed_video = allowed / "fake.mp4"
            allowed_video.write_bytes(b"not-needed")
            service = type("Service", (), {"upload_dir": allowed, "output_dir": output})()
            with patch.object(routes, "get_service", return_value=service), patch.object(routes, "_ensure_model"):
                with self.assertRaises(HTTPException) as denied:
                    asyncio.run(routes.detect_by_path(str(external), False))
                self.assertEqual(denied.exception.status_code, 400)
                with self.assertRaises(HTTPException) as missing:
                    asyncio.run(routes.detect_by_path(str(root / "missing.mp4"), False))
                self.assertEqual(missing.exception.status_code, 404)
                with self.assertRaises(HTTPException) as relative:
                    asyncio.run(routes.detect_by_path("outside.mp4", False))
                self.assertEqual(relative.exception.status_code, 400)
                with self.assertRaises(HTTPException) as bad_video:
                    asyncio.run(routes.detect_by_path(str(allowed_video), False))
                self.assertEqual(bad_video.exception.status_code, 400)


if __name__ == "__main__":
    unittest.main()
