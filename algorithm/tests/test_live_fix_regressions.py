"""Regressions for concurrency, source time and the real per-frame control flow."""
import threading
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
from unittest.mock import patch

import test_live_service as live
import test_pipeline_hud_regression as pipeline_tests
from live_detection_service import LiveDetectionService, LiveSessionError
from src.fall_motion_gate import FallMotionGateConfig
from src.pipeline import FrameContext


class LiveFixTests(unittest.TestCase):
    def test_sequence_gap_is_detected_even_with_misreported_contiguous_pts(self):
        service, created = live._service()
        sid = service.create(fps=12, width=640, height=480, confidence=.4)['session_id']
        live._submit(service, sid)
        result = live._submit(service, sid, sequence=3, segment_id='s3', start_pts_ms=3000, end_pts_ms=6000)
        self.assertIn('SOURCE_SEQUENCE_GAP', result['discontinuity_reasons'])
        self.assertEqual(created[0].reset_epochs, [0, 1])

    def test_skipped_segment_cannot_be_replayed_with_another_id(self):
        service, _ = live._service()
        sid = service.create(fps=12, width=640, height=480, confidence=.4)['session_id']
        live._submit(service, sid, queue_age_ms=9000)
        with self.assertRaises(LiveSessionError) as error:
            live._submit(service, sid, segment_id='another-id')
        self.assertEqual(error.exception.code, 'OUT_OF_ORDER')

    def test_invalid_timestamps_are_rejected_without_mutation(self):
        service, created = live._service()
        sid = service.create(fps=12, width=640, height=480, confidence=.4)['session_id']
        for start, end in [(float('nan'), 3000), (3000, 1000), (-1, 2000)]:
            with self.assertRaises(LiveSessionError):
                live._submit(service, sid, start_pts_ms=start, end_pts_ms=end)
        self.assertEqual(created[0].calls, 0)

    def test_stale_request_cannot_reset_busy_pipeline(self):
        entered, release = threading.Event(), threading.Event()

        class Busy(live._FakePipeline):
            def process_segment(self, *args, **kwargs):
                entered.set()
                if not release.wait(5):
                    raise RuntimeError('test worker timed out')
                return super().process_segment(*args, **kwargs)

        p = Busy()
        service = LiveDetectionService(ensure_pipeline=lambda: p)
        sid = service.create(fps=12, width=640, height=480, confidence=.95)['session_id']
        errors = []

        def submit():
            try:
                live._submit(service, sid)
            except Exception as exc:
                errors.append(exc)

        worker = threading.Thread(target=submit)
        worker.start()
        try:
            self.assertTrue(entered.wait(2))
            with self.assertRaises(LiveSessionError) as error:
                live._submit(service, sid, sequence=1, segment_id='stale', queue_age_ms=9000)
            self.assertEqual(error.exception.code, 'SESSION_BUSY')
            self.assertEqual(p.reset_epochs, [0])
            self.assertEqual(p.confidence_threshold, .95)
        finally:
            release.set()
            worker.join(3)
        self.assertEqual(errors, [])

    def test_counts_survive_gap_and_event_time_uses_source_pts(self):
        class Counts(live._FakePipeline):
            def process_segment(self, *args, **kwargs):
                result = super().process_segment(*args, **kwargs)
                result['summary']['segment_new_falls'] = 1
                return result

        p = Counts()
        service = LiveDetectionService(ensure_pipeline=lambda: p)
        sid = service.create(fps=12, width=640, height=480, confidence=.4)['session_id']
        first = live._submit(service, sid)
        second = live._submit(service, sid, sequence=3, segment_id='s3', start_pts_ms=9000, end_pts_ms=12000)
        self.assertEqual(first['summary']['session_total_falls'], 1)
        self.assertEqual(second['summary']['session_total_falls'], 2)
        self.assertEqual(service.get(sid)['frame_offset'], 144)
        self.assertTrue(second['discontinuity'])

    def test_duplicate_id_with_different_video_is_rejected(self):
        service, created = live._service()
        sid = service.create(fps=12, width=640, height=480, confidence=.4)['session_id']
        with TemporaryDirectory() as directory:
            video = Path(directory) / 'video.mp4'
            video.write_bytes(b'video one')
            live._submit(service, sid, input_path=video)
            video.write_bytes(b'video two')
            with self.assertRaises(LiveSessionError) as error:
                live._submit(service, sid, input_path=video)
            self.assertEqual(error.exception.code, 'SEGMENT_CONFLICT')
        self.assertEqual(created[0].calls, 1)


class PipelineFixTests(unittest.TestCase):
    def build(self, window=30, confidence=.4):
        t = pipeline_tests
        p = t._build_pipeline('off', window_size=window, motion_gate_config=FallMotionGateConfig(enabled=True))
        p.confidence_threshold = confidence

        class Detector:
            def reset_tracker(self):
                pass

            def detect_frame(self, frame, number):
                p.lstm.frame_num = number
                return SimpleNamespace(persons=[t._person(1, (20, 20, 100, 220))])

        p.detector = Detector()
        p.feature_extractor = t._FakeExtractor(lambda: t.FeatureVectorV2(
            (5 if p.lstm.frame_num == 0 else 70) / 180,
            .2 if p.lstm.frame_num == 0 else .7, 0, .5, .9, 0, 1, 1,
        ))
        p.reset_runtime()
        return p

    def test_low_confidence_frames_do_not_confirm_fall(self):
        p = self.build(window=3, confidence=.95)
        p._classify = lambda seq: ('fallen', .99 if p.lstm.frame_num >= 4 else .51)
        ctx = FrameContext(fps=12, width=320, height=240, total_frames=7, draw_enabled=False)
        for number in range(5):
            p._process_frame(pipeline_tests.np.zeros((240, 320, 3), dtype='uint8'), number, ctx)
        self.assertEqual(p.incident_manager.all_incidents, [])
        for number in range(5, 7):
            p._process_frame(pipeline_tests.np.zeros((240, 320, 3), dtype='uint8'), number, ctx)
        self.assertEqual(len(p.incident_manager.all_incidents), 1)

    def test_cross_segment_confirmation_is_visible_in_events_and_new_events(self):
        p = self.build()
        p._classify = lambda seq: ('normal', .1) if p.lstm.frame_num < 35 else ('fallen', .99)

        class Reader:
            def __init__(self, path):
                self.count = 36 if str(path) == 'first.mp4' else 2
                self.metadata = SimpleNamespace(fps=12, width=320, height=240, total_frames=self.count)

            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

            def __iter__(self):
                for number in range(self.count):
                    yield number, pipeline_tests.np.zeros((240, 320, 3), dtype='uint8')

        with patch('src.pipeline.VideoReader', Reader):
            p.process_segment('first.mp4', frame_offset=0)
            result = p.process_segment('second.mp4', frame_offset=36)
        self.assertEqual(len(result['events']), 1)
        self.assertEqual(len(result['new_events']), 1)
        event = result['events'][0]
        self.assertEqual(event['start_frame'], 1)
        self.assertEqual(event['confirmed_frame'], 37)
        self.assertGreaterEqual(event['end_frame'], event['confirmed_frame'])

    def test_missing_history_never_becomes_a_descent_baseline(self):
        p = self.build()
        for number in range(7):
            feature = pipeline_tests.FeatureVectorV2(70 / 180, .75 if number == 6 else .5, 0, .5, .9, 0, 1, 1)
            feature.cog_valid = number == 6
            p.track_manager.update(1, feature, number)
        sequence, validity = p.track_manager.get_partial_sequence_with_validity(1)
        verdict = p.candidates.observe(
            person_id=1, frame_num=6, fps=12, sequence=sequence,
            sequence_cog_validity=validity, bbox=(20, 20, 100, 220), frame_height=240,
            features=feature, cog_valid=True, raw_state=None, raw_score=None,
            confidence_threshold=.4, confirmation_count=0, confirmation_required=3,
            has_incident=False,
        )
        self.assertIsNone(verdict.candidate)
        self.assertEqual(sequence.shape, (7, 8))


if __name__ == '__main__':
    unittest.main()
