"""Bounded memory, causal overlays and lifecycle regressions for streaming."""
import asyncio
import os
import sys
import threading
import time
import unittest
from dataclasses import replace
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'models'))
from camera_stream_service import CameraSession, FrameRing, SourceFrame, aligned_analysis
from src.pipeline import FrameAnalysis, PersonAnalysis
from fall_detection_service import FallDetectionService, InferenceBusyError


def person(raw=1, x=0, state='normal', event=None):
    keys = np.ones((17, 3), dtype=np.float32)
    keys[:, 0] = x
    return PersonAnalysis(1, raw, (x, 0, x + 10, 20), keys,
                          state, .9, event, state, (30, 30))


def result(pts, people=(), epoch=0):
    return FrameAnalysis('test', 1, int(pts * 1e6), 0, epoch, tuple(people), (), (), 30, 'ready')


class RingAndAlignmentTest(unittest.TestCase):
    def test_ambiguous_occlusion_does_not_transfer_person_history(self):
        from src.person_identity import LogicalPersonResolver, PersonObservation
        resolver = LogicalPersonResolver()
        keys = np.zeros((17, 3), dtype=np.float32)

        def observation(raw, x):
            return PersonObservation(raw, (x, 0, x + 30, 90), keys)

        start = resolver.resolve_frame([observation(1, 0), observation(2, 40)], 0)
        self.assertEqual(resolver.resolve_frame([observation(3, 20)], 1), {})
        self.assertEqual(resolver.ambiguous_raw_ids, {3})
        clear = resolver.resolve_frame([observation(2, 0), observation(1, 40)], 2)
        self.assertEqual(clear, {2: start[1], 1: start[2]})

    def test_long_run_memory_and_no_replay(self):
        pixels = np.zeros((12, 16, 3), np.uint8)
        ring = FrameRing(max_bytes=pixels.nbytes * 76)
        last = -1
        # Thirty minutes of source timestamps, without waiting thirty minutes.
        for i in range(30 * 60 * 30):
            ns = round(i * 1e9 / 30)
            ring.append(SourceFrame('s', i, ns, ns, pixels))
            self.assertLessEqual(len(ring.frames), 76)
            self.assertLessEqual(ring.bytes, ring.max_bytes)
            selected = ring.select(ns - 1200000000, last)
            if selected:
                self.assertGreater(selected.frame_id, last)
                last = selected.frame_id
                self.assertIsNone(ring.select(ns - 1200000000, last))

    def test_geometry_interpolates_without_future_alarm(self):
        before = result(0, [person(x=0)])
        after = result(100, [person(x=10, state='fallen', event=2)])
        rendered = aligned_analysis([before, after], 50000000)
        self.assertEqual(rendered.persons[0].bbox[0], 5)
        self.assertEqual(rendered.persons[0].display_state, 'normal')
        self.assertIsNone(rendered.persons[0].confirmed_event_id)
        self.assertEqual(aligned_analysis([before, after], 100000000).persons[0].confirmed_event_id, 2)
        self.assertEqual(before.persons[0].keypoints[0, 0], 0)

    def test_identity_epoch_missing_and_stale_do_not_interpolate(self):
        before = result(0, [person()])
        for after in [result(100, [person(raw=2, x=10)]), result(100, []),
                      result(100, [person(x=10)], epoch=1), result(500, [person(x=10)])]:
            self.assertEqual(aligned_analysis([before, after], 50000000).persons[0].bbox[0], 0)
        self.assertIsNone(aligned_analysis([before], 151000000))
        self.assertIsNone(aligned_analysis([result(100)], 50000000))


class FakeCamera:
    def __init__(self):
        self.released = False
        self.settings_written = []
    def isOpened(self): return True
    def set(self, *args):
        self.settings_written.append(args)
        return True
    def get(self, *args): return 30
    def read(self):
        time.sleep(1 / 30)
        return True, np.zeros((120, 160, 3), np.uint8)
    def release(self): self.released = True


class FakePipeline:
    def __init__(self, gate=None):
        self.gate = gate
        self.started = threading.Event()
        self.epoch = 0
    def reset_runtime(self, *, epoch=0): self.epoch = epoch
    def analyze_frame(self, image, **kwargs):
        self.started.set()
        if self.gate: self.gate.wait(5)
        return result(kwargs['source_pts_ns'] / 1e6, epoch=self.epoch)
    def render_frame(self, image, analysis): return image


def config():
    return dict(camera_index=0, width=160, height=120, capture_fps=30,
                output_fps=30, analysis_fps=12, display_delay_ms=1000)


class LifecycleTest(unittest.TestCase):
    def test_display_counts_distinguish_missing_analysis_from_zero_and_mixed_readiness(self):
        session = CameraSession(FakePipeline(), config(), lambda: None)
        image = np.zeros((120, 160, 3), np.uint8)
        frame = SourceFrame(session.id, 1, time.monotonic_ns(), 0, image)
        session.record_output(frame, 0, None)
        self.assertIsNone(session.snapshot()['persons'])
        session.record_output(frame, 1, result(0))
        self.assertEqual(session.snapshot()['persons'], 0)
        warming = replace(person(), logical_person_id=2, model_state=None)
        session.record_output(frame, 2, result(0, [person(), warming]))
        stats = session.snapshot()
        self.assertEqual((stats['persons'], stats['persons_ready']), (2, 1))
        self.assertEqual(stats['total_falls'], 0)

    def test_warning_and_confirmation_share_an_episode_without_counting_warning_as_fall(self):
        session = CameraSession(FakePipeline(), config(), lambda: None)
        warning = replace(person(state=None), confidence=None, motion_warning=True,
                          motion_warning_evidence=True)
        for pts in (0, 83, 167, 250):
            session._record_detection_events(result(pts, [warning]))
        self.assertEqual(session.snapshot()['suspected_events'], [])
        session._record_detection_events(result(334, [warning]))
        before = session.snapshot()
        suspected, = before['suspected_events']
        self.assertEqual(before['total_falls'], 0)
        self.assertEqual(before['events'], [])
        self.assertEqual((suspected['type'], suspected['epoch'], suspected['person_id']),
                         ('suspected_fall', 0, 1))
        self.assertEqual((suspected['start_frame'], suspected['warning_frame']), (0, 4))
        self.assertNotIn('confidence', suspected)
        self.assertGreater(suspected['ts'], 0)

        # Lost briefly, then another warning from the same logical person.
        session._record_detection_events(result(417, []))
        for pts in (500, 584, 667, 750, 834):
            session._record_detection_events(result(pts, [warning]))
        confirmed = {'event_id': 1, 'type': 'fall', 'logical_person_id': 1,
                     'start_frame': 1, 'confirmed_frame': 11, 'confidence': .96}
        session._record_detection_events(replace(result(917, [person(state='fallen', event=1)]),
                                                 new_events=(confirmed,)))
        after = session.snapshot()
        self.assertEqual(after['suspected_events'], [suspected])
        self.assertEqual(after['total_falls'], 1)
        event, = after['events']
        self.assertEqual(event['episode_id'], suspected['episode_id'])
        self.assertEqual((event['start_frame'], event['confirmed_frame']), (1, 11))
        self.assertEqual(event['key'], '0:1')

        from fastapi import FastAPI
        from fastapi.testclient import TestClient
        from camera_stream_routes import router

        api = FastAPI()
        api.include_router(router)
        api.state.camera_stream_service = SimpleNamespace(
            get=lambda session_id: session, closed_state=lambda session_id: None)
        path = f'/api/fall-detection/stream/sessions/{session.id}'
        with TestClient(api) as client:
            response = client.get(path)
            self.assertEqual(response.status_code, 200)
            self.assertEqual(response.json()['data']['suspected_events'], [suspected])
            session.status = 'stopped'
            events = client.get(path + '/events')
            self.assertEqual(events.status_code, 200)
            self.assertIn(suspected['episode_id'], events.text)

    def test_short_latched_cue_warming_and_ambiguous_frames_do_not_emit(self):
        session = CameraSession(FakePipeline(), config(), lambda: None)
        apparent_warning = replace(person(state=None), motion_warning=True, confidence=None)
        session._record_detection_events(result(0, [replace(apparent_warning, motion_warning_evidence=True)]))
        for pts in (83, 167, 250, 334):
            session._record_detection_events(result(pts, [apparent_warning]))
        for pts in (417, 500, 584, 667, 750):
            session._record_detection_events(result(pts, [person(state=None)]))
        evidence = replace(apparent_warning, motion_warning_evidence=True)
        for pts, people in ((834, [evidence]), (917, [evidence]), (1000, []),
                            (1084, [replace(evidence, logical_person_id=2)]),
                            (1167, [replace(evidence, logical_person_id=2)])):
            session._record_detection_events(result(pts, people))
        self.assertEqual(session.snapshot()['suspected_events'], [])

    def test_stable_observed_normal_allows_a_new_warning_but_unknown_pose_does_not(self):
        session = CameraSession(FakePipeline(), config(), lambda: None)
        warning = replace(person(state='falling'), motion_warning=True, motion_warning_evidence=True)

        def warn_from(start):
            for elapsed in (0, 83, 167, 250, 334):
                session._record_detection_events(result(start + elapsed, [warning]))

        warn_from(0)
        for pts in range(417, 1585, 84):
            session._record_detection_events(result(pts, [person(state=None)]))
        warn_from(1600)
        self.assertEqual(len(session.snapshot()['suspected_events']), 1)
        for pts in range(2000, 3100, 84):
            session._record_detection_events(result(pts, [replace(person(), observed_normal=True)]))
        warn_from(3120)
        new, first = session.snapshot()['suspected_events']
        self.assertNotEqual(new['episode_id'], first['episode_id'])
        self.assertEqual(new['confidence'], .9)

    def test_epoch_reused_person_id_does_not_inherit_prior_warning(self):
        session = CameraSession(FakePipeline(), config(), lambda: None)
        warning = replace(person(), motion_warning=True, motion_warning_evidence=True)
        for pts in (0, 83, 167, 250, 334):
            session._record_detection_events(result(pts, [warning]))
        session.epoch = 1
        confirmed = {'event_id': 1, 'type': 'fall', 'logical_person_id': 1,
                     'start_frame': 7, 'confirmed_frame': 8, 'confidence': .94}
        session._record_detection_events(replace(result(667, [person(state='fallen', event=1)], epoch=1),
                                                 new_events=(confirmed,)))
        snapshot = session.snapshot()
        self.assertNotEqual(snapshot['events'][0]['episode_id'], snapshot['suspected_events'][0]['episode_id'])
        self.assertEqual(snapshot['events'][0]['epoch'], 1)

    def test_capture_quality_reports_black_or_uniform_and_recovers(self):
        session = CameraSession(FakePipeline(), config(), lambda: None)
        now = time.monotonic_ns()
        for kind, uniform, dark in [('black', True, True), ('uniform', True, False), ('usable', False, False)]:
            session.capture_quality.clear()
            session.capture_quality.extend(
                (now - delay * 1_000_000, uniform, dark) for delay in (1000, 500, 0)
            )
            with patch('camera_stream_service.time.monotonic_ns', return_value=now):
                self.assertEqual(session.snapshot()['capture_input_quality'], kind)
            with patch('camera_stream_service.time.monotonic_ns', return_value=now + 4_000_000_000):
                self.assertEqual(session.snapshot()['capture_input_quality'], 'checking')

    def test_native_capture_uses_negotiated_format_and_unknown_reported_fps(self):
        class NativeCamera(FakeCamera):
            def get(self, *args): return -1
            def read(self):
                time.sleep(.02)
                return True, np.full((180, 320, 3), 137, dtype=np.uint8)

        camera = NativeCamera()
        released = threading.Event()
        session = CameraSession(FakePipeline(), dict(config(), native_camera_format=True, capture_fps=None),
                                released.set, lambda: camera)
        session.start()
        try:
            self.assertTrue(session.first_frame.wait(2))
            stats = session.snapshot()
            self.assertIsNone(stats['reported_camera_fps'])
            self.assertEqual(stats['effective_config']['source_width'], 320)
            self.assertEqual(stats['effective_config']['source_height'], 180)
            with session.condition:
                frame = session.ring.frames[0]
                self.assertEqual(frame.image.shape, (90, 160, 3))
                self.assertTrue(np.all(frame.image == 137))
                self.assertEqual(frame.capture_monotonic_ns - session.origin_ns, frame.source_pts_ns)
                self.assertLessEqual(session.ring.bytes, session.ring.max_bytes)
        finally:
            session.stop()
            self.assertTrue(released.wait(2))
        self.assertEqual(camera.settings_written, [])
        self.assertTrue(camera.released)

    def test_default_camera_factory_uses_platform_capture_backend(self):
        session = CameraSession(FakePipeline(), config(), lambda: None)
        capture = SimpleNamespace()
        with patch('camera_stream_service.cv2.VideoCapture', return_value=capture) as open_camera:
            self.assertIs(session._open_camera(), capture)
        from camera_stream_service import cv2
        backend = cv2.CAP_DSHOW if os.name == 'nt' else cv2.CAP_ANY
        open_camera.assert_called_once_with(0, backend)

    def test_file_inference_returns_busy_without_waiting_for_camera(self):
        service = object.__new__(FallDetectionService)
        service._inference_lock = threading.Lock()
        service._inference_lock.acquire()
        service._stream_reserved = True
        started = time.monotonic()
        with self.assertRaises(InferenceBusyError):
            with service.file_inference():
                self.fail('Must not enter file execution')
        self.assertLess(time.monotonic() - started, .1)
        service._inference_lock.release()
        service._stream_reserved = False
        with service.file_inference():
            self.assertTrue(service._inference_lock.locked())
        self.assertFalse(service._inference_lock.locked())

    def test_real_pipeline_analysis_preserves_source_and_full_window(self):
        from test_pipeline_hud_regression import _build_pipeline
        pipeline = _build_pipeline('compact', window_size=30)
        pipeline.reset_runtime()
        pixels = np.zeros((240, 320, 3), np.uint8)
        observations = []
        for i in range(30):
            observations.append(pipeline.analyze_frame(pixels, session_id='test',
                frame_id=i, source_pts_ns=int(i * 1e9 / 12), fps=12))
        self.assertFalse(np.any(pixels))
        self.assertTrue(all(p.model_state is None for r in observations[:29] for p in r.persons))
        self.assertTrue(all(p.model_state is not None for p in observations[-1].persons))
        self.assertEqual(observations[-1].persons[0].window_progress, (30, 30))
        # A gap in one person's observations must not reuse a pre-gap window.
        later = pipeline.analyze_frame(pixels, session_id='test', frame_id=40,
            source_pts_ns=int(33 * 1e9 / 12), fps=12)
        self.assertEqual(later.persons[0].window_progress, (1, 30))

    def test_stop_keeps_reservation_until_inference_returns(self):
        gate = threading.Event()
        released = threading.Event()
        camera = FakeCamera()
        pipeline = FakePipeline(gate)
        session = CameraSession(pipeline, config(), released.set, lambda: camera)
        session.start()
        self.assertTrue(pipeline.started.wait(1))
        session.stop()
        self.assertFalse(released.wait(.1))
        self.assertEqual(session.status, 'stopping')
        gate.set()
        self.assertTrue(released.wait(1))
        self.assertTrue(camera.released)
        from camera_stream_service import cv2
        self.assertEqual(camera.settings_written, [(cv2.CAP_PROP_FRAME_WIDTH, 160),
            (cv2.CAP_PROP_FRAME_HEIGHT, 120), (cv2.CAP_PROP_FPS, 30)])
        self.assertEqual(session.snapshot()['reported_camera_fps'], 30)
        self.assertEqual(session.status, 'stopped')
        self.assertEqual(session.analyzed, 0)  # Late result discarded.
        self.assertEqual(session.ring.bytes, 0)

    def test_twenty_start_stop_cycles_release_every_worker(self):
        for _ in range(20):
            released = threading.Event()
            camera = FakeCamera()
            session = CameraSession(FakePipeline(), config(), released.set, lambda: camera)
            session.start()
            self.assertTrue(session.first_frame.wait(1))
            session.stop()
            session.stop()
            self.assertTrue(released.wait(1))
            self.assertTrue(camera.released)
            self.assertTrue(all(not worker.is_alive() for worker in session.threads))


class WebRTCIntegrationTest(unittest.IsolatedAsyncioTestCase):
    async def test_loopback_video_rtp_mapping_and_slow_analysis(self):
        try:
            from aiortc import RTCConfiguration, RTCPeerConnection, RTCSessionDescription, RTCRtpReceiver
            from webrtc_video import StreamPeer, configure_local_ice
        except ImportError:
            self.skipTest('WebRTC dependencies not installed')
        gate = threading.Event()
        released = threading.Event()
        session = CameraSession(FakePipeline(gate), config(), released.set, FakeCamera)
        session.start()
        sender = StreamPeer(session)
        client = RTCPeerConnection(RTCConfiguration(iceServers=[]))
        received = []
        consumer = None

        @client.on('track')
        def ontrack(track):
            nonlocal consumer
            async def consume():
                while len(received) < 20:
                    frame = await track.recv()
                    received.append(frame.pts)
            consumer = asyncio.create_task(consume())

        try:
            transceiver = client.addTransceiver('video', direction='recvonly')
            codecs = RTCRtpReceiver.getCapabilities('video').codecs
            transceiver.setCodecPreferences(sorted(codecs, key=lambda c: c.mimeType != 'video/H264'))
            configure_local_ice(client)
            await client.setLocalDescription(await client.createOffer())
            answer = await sender.answer(client.localDescription.sdp, 'offer')
            await client.setRemoteDescription(RTCSessionDescription(**answer))
            await asyncio.wait_for(consumer, 8)
            self.assertEqual(len(received), 20)
            self.assertTrue(all(b > a for a, b in zip(received, received[1:])))
            self.assertIsNotNone(session.rtp_origin)
            self.assertTrue(session.overlay_stale)
            self.assertLessEqual(session.analyzed, 1)
            self.assertLessEqual(len(session.ring.frames), 76)
            self.assertEqual(len(set(m['frame_id'] for m in session.sent_mapping)), len(session.sent_mapping))
            codec = next(t for t in sender.pc.getTransceivers() if t.kind == 'video').sender._RTCRtpSender__encoder
            self.assertEqual(codec.codec.name, 'libx264')
            self.assertEqual(codec.codec.max_b_frames, 0)
        finally:
            gate.set()
            await sender.close()
            await client.close()
            if consumer and not consumer.done():
                consumer.cancel()
            await asyncio.to_thread(released.wait, 2)
        self.assertEqual(session.status, 'stopped')


if __name__ == '__main__':
    unittest.main()
