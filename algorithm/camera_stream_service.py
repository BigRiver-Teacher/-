"""Continuous local camera capture. No files, encoders or network work here."""
from __future__ import annotations

import logging
import math
import os
import threading
import time
import uuid
from collections import deque
from dataclasses import dataclass, replace

import cv2
import numpy as np

from live_warning import LiveWarningEpisodes

log = logging.getLogger(__name__)


class StreamError(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status


@dataclass(frozen=True)
class SourceFrame:
    session_id: str
    frame_id: int
    capture_monotonic_ns: int
    source_pts_ns: int
    image: np.ndarray


class FrameRing:
    def __init__(self, retention_ms=2500, max_bytes=80 * 1024 * 1024):
        self.frames = deque()
        self.retention_ns = int(retention_ms * 1e6)
        self.max_bytes = max_bytes
        self.bytes = 0

    def append(self, frame):
        self.frames.append(frame)
        self.bytes += frame.image.nbytes
        while self.frames and (self.bytes > self.max_bytes or
                frame.source_pts_ns - self.frames[0].source_pts_ns > self.retention_ns):
            self.bytes -= self.frames.popleft().image.nbytes

    def select(self, capture_target_ns, last_id):
        # Never select a future capture or send an already presented source.
        return next((f for f in reversed(self.frames)
                     if f.capture_monotonic_ns <= capture_target_ns and f.frame_id > last_id), None)

    def clear(self):
        self.frames.clear()
        self.bytes = 0


def aligned_analysis(results, source_pts_ns, max_age_ms=150):
    """Interpolate geometry only; all labels come from the preceding snapshot."""
    before = next((r for r in reversed(results) if r.capture_pts_ns <= source_pts_ns), None)
    if before is None or source_pts_ns - before.capture_pts_ns > max_age_ms * 1e6:
        return None
    after = next((r for r in results if r.capture_pts_ns > source_pts_ns), None)
    if after is None or after.epoch != before.epoch:
        return before
    span = after.capture_pts_ns - before.capture_pts_ns
    if span > max_age_ms * 1e6:
        return before
    following = {p.logical_person_id: p for p in after.persons}
    ratio = (source_pts_ns - before.capture_pts_ns) / span
    persons = []
    for p in before.persons:
        q = following.get(p.logical_person_id)
        if q is not None and p.raw_track_id == q.raw_track_id:
            keys = p.keypoints.copy()
            # Confidence is not interpolated; uncertain joints remain hidden.
            visible = (p.keypoints[:, 2] >= .5) & (q.keypoints[:, 2] >= .5)
            keys[visible, :2] += (q.keypoints[visible, :2] - keys[visible, :2]) * ratio
            keys[~visible, 2] = 0
            bbox = tuple(a + (b - a) * ratio for a, b in zip(p.bbox, q.bbox))
            p = replace(p, bbox=bbox, keypoints=keys)
        persons.append(p)
    return replace(before, persons=tuple(persons))


class CameraSession:
    def __init__(self, pipeline, config, release, capture_factory=None):
        self.id = str(uuid.uuid4())
        self.pipeline, self.config, self.release = pipeline, config, release
        self.capture_factory = capture_factory or self._open_camera
        self.status = 'starting'
        self.error = ''
        self.stop_event = threading.Event()
        self.first_frame = threading.Event()
        self.condition = threading.Condition()
        self.ring = FrameRing(max_bytes=min(128 * 1024 * 1024,
            int(config['width'] * config['height'] * 3 * ((config['capture_fps'] or config['output_fps']) * 2.5 + 2))))
        self.results = deque(maxlen=160)
        self.pending = None
        self.threads = []
        self.origin_ns = None
        self.created_ns = time.monotonic_ns()
        self.last_activity = time.monotonic()
        self.capture_times = deque(maxlen=180)
        self.capture_quality = deque(maxlen=180)
        self.output_times = deque(maxlen=180)
        self.inference_ms = deque(maxlen=240)
        self.sent_mapping = deque(maxlen=120)
        self.events = deque(maxlen=100)
        self.suspected_events = deque(maxlen=100)
        self.warning_episodes = LiveWarningEpisodes(config['analysis_fps'])
        self.total_falls = 0
        self.epoch = 0
        self.analyzed = self.skipped = self.captured = self.output = 0
        self.overlay_stale = True
        self.analysis_state = 'warming'
        self.display_analysis_state = 'warming'
        self.analysis_times = deque(maxlen=180)
        self.first_frame_wait_ms = None
        self.device_fps = None
        self.rtp_origin = None
        self.output_gap_ms = 0
        self.peer_closed = threading.Event()
        self.peer_closed.set()
        self.peer_claimed = False

    def _open_camera(self):
        return cv2.VideoCapture(self.config['camera_index'],
            cv2.CAP_DSHOW if os.name == 'nt' else cv2.CAP_ANY)

    def start(self):
        self.pipeline.reset_runtime(epoch=0)
        for name, worker in [('capture', self._capture), ('analysis', self._analyze)]:
            thread = threading.Thread(target=self._guard, args=(worker,),
                                      name=f'camera-{name}-{self.id[:8]}', daemon=True)
            self.threads.append(thread)
            thread.start()
        threading.Thread(target=self._finalize, name='camera-cleanup', daemon=True).start()

    def _guard(self, worker):
        try:
            worker()
        except Exception:
            log.exception('Camera stream worker failed')
            self.error = '摄像头采集或分析失败，请检查设备和算法日志'
            self.stop()

    def _capture(self):
        cap = self.capture_factory()
        try:
            if not cap.isOpened():
                raise RuntimeError('Cannot open configured camera')
            native = self.config.get('native_camera_format', False)
            max_width, max_height = self.config['width'], self.config['height']
            if not native:
                cap.set(cv2.CAP_PROP_FRAME_WIDTH, max_width)
                cap.set(cv2.CAP_PROP_FRAME_HEIGHT, max_height)
                cap.set(cv2.CAP_PROP_FPS, self.config['capture_fps'])
            reported = cap.get(cv2.CAP_PROP_FPS)
            if reported is not None and math.isfinite(reported) and reported > 0:
                self.device_fps = reported
            grid = -1
            while not self.stop_event.is_set():
                ok, pixels = cap.read()
                now = time.monotonic_ns()
                if self.stop_event.is_set():
                    break
                if not ok or pixels is None:
                    raise RuntimeError('Camera read failed')
                # Inspect a sparse grid before rendering adds HUD pixels. Keep only counters.
                stride = max(1, min(pixels.shape[:2]) // 32)
                sample = pixels[::stride, ::stride]
                spread = np.ptp(sample, axis=(0, 1))
                uniform = bool(np.all(spread <= 4))
                dark = uniform and float(sample.mean()) <= 16
                if native:
                    height, width = pixels.shape[:2]
                    self.config['source_width'], self.config['source_height'] = width, height
                    scale = min(max_width / width, max_height / height)
                    # Keep large native frames from exhausting the delayed playback buffer.
                    if scale < 1:
                        pixels = cv2.resize(pixels, (max(1, round(width * scale)), max(1, round(height * scale))),
                                            interpolation=cv2.INTER_AREA)
                if self.origin_ns is None:
                    self.origin_ns = now
                    self.config['height'], self.config['width'] = pixels.shape[:2]
                    self.ring.max_bytes = min(128 * 1024 * 1024, pixels.nbytes * 77)
                    self.first_frame_wait_ms = (now - self.created_ns) / 1e6
                pts = now - self.origin_ns
                frame = SourceFrame(self.id, self.captured, now, pts, pixels)
                slot = int(pts * self.config['analysis_fps'] / 1e9)
                with self.condition:
                    self.captured += 1
                    self.capture_times.append(now)
                    self.capture_quality.append((now, uniform, dark))
                    self.ring.append(frame)
                    if slot > grid:
                        self.skipped += max(0, slot - grid - 1)
                        if self.pending is not None:
                            self.skipped += 1
                        self.pending = frame
                        grid = slot
                    self.condition.notify_all()
                self.first_frame.set()
        finally:
            cap.release()

    def _analyze(self):
        previous = None
        while not self.stop_event.is_set():
            with self.condition:
                self.condition.wait_for(lambda: self.pending is not None or self.stop_event.is_set(), .2)
                frame, self.pending = self.pending, None
            if self.stop_event.is_set():
                break
            if frame is None:
                continue
            if previous is not None and frame.source_pts_ns - previous > 2.5e9 / self.config['analysis_fps']:
                self.epoch += 1
                self.pipeline.reset_runtime(epoch=self.epoch)
            previous = frame.source_pts_ns
            started = time.monotonic_ns()
            result = self.pipeline.analyze_frame(frame.image, session_id=self.id,
                frame_id=frame.frame_id, source_pts_ns=frame.source_pts_ns,
                fps=self.config['analysis_fps'])
            if self.stop_event.is_set():
                break
            with self.condition:
                self.results.append(result)
                while self.results and frame.source_pts_ns - self.results[0].capture_pts_ns > 2.5e9:
                    self.results.popleft()
                self.inference_ms.append((time.monotonic_ns() - started) / 1e6)
                self.analyzed += 1
                self.analysis_times.append(time.monotonic_ns())
                self.analysis_state = result.continuity_state
                self._record_detection_events(result)

    def _record_detection_events(self, result):
        ts = time.time_ns() // 1_000_000
        suspected, confirmed = self.warning_episodes.observe(result, ts)
        self.suspected_events.extendleft(suspected)
        for event in confirmed:
            self.total_falls += 1
            self.events.appendleft({**event, 'epoch': self.epoch,
                'key': f'{self.epoch}:{event["event_id"]}', 'ts': ts,
                'confirmation_delay_ms': (event['confirmed_frame'] - event['start_frame'])
                    * 1000 / self.config['analysis_fps']})

    def prepare_video_frame(self, last_id):
        """Called by the single bounded rendering worker, never the event loop."""
        from av import VideoFrame
        now = time.monotonic_ns()
        with self.condition:
            frame = self.ring.select(now - int(self.config['display_delay_ms'] * 1e6), last_id)
            if frame is None or self.stop_event.is_set():
                return None
            if now - frame.capture_monotonic_ns > (self.config['display_delay_ms'] + 200) * 1e6:
                return None
            analysis = aligned_analysis(tuple(self.results), frame.source_pts_ns)
        image = frame.image.copy()
        self.pipeline.render_frame(image, analysis)
        if analysis is None:
            label = 'ANALYSIS GAP'
        elif not analysis.persons:
            label = 'NO TRACK'
        else:
            ready = sum(person.model_state is not None for person in analysis.persons)
            label = f'READY {ready}/{len(analysis.persons)}'
        cv2.putText(image, f'#{frame.frame_id} {label}', (10, image.shape[0] - 12),
                    cv2.FONT_HERSHEY_SIMPLEX, .5, (0, 220, 255), 1)
        video = VideoFrame.from_ndarray(image, format='bgr24')
        return frame, video, analysis

    def record_output(self, frame, rtp_pts, analysis):
        now = time.monotonic_ns()
        with self.condition:
            if self.stop_event.is_set():
                return
            if self.output_times:
                self.output_gap_ms = max(self.output_gap_ms, (now - self.output_times[-1]) / 1e6)
            self.output_times.append(now)
            self.output += 1
            self.status = 'running'
            self.overlay_stale = analysis is None
            self.display_analysis_state = analysis.continuity_state if analysis else 'delayed'
            self.sent_mapping.append({'frame_id': frame.frame_id, 'rtp_pts': rtp_pts,
                'source_pts_ns': frame.source_pts_ns,
                'capture_monotonic_ns': frame.capture_monotonic_ns})
            self.display_persons = len(analysis.persons) if analysis else None
            self.display_ready = sum(person.model_state is not None for person in analysis.persons) if analysis else None

    @staticmethod
    def _fps(times):
        return round((len(times) - 1) * 1e9 / (times[-1] - times[0]), 2) if len(times) > 1 else 0

    def snapshot(self):
        with self.condition:
            now = time.monotonic_ns()
            recent = [entry for entry in self.capture_quality if now - entry[0] <= 3_000_000_000]
            input_quality = 'checking'
            if len(recent) >= 3 and recent[-1][0] - recent[0][0] >= 750_000_000:
                count = len(recent)
                if sum(entry[2] for entry in recent) * 2 >= count:
                    input_quality = 'black'
                elif sum(entry[1] for entry in recent) * 2 >= count:
                    input_quality = 'uniform'
                else:
                    input_quality = 'usable'
            return {'session_id': self.id, 'status': self.status, 'error': self.error,
                'effective_config': dict(self.config), 'reported_camera_fps': self.device_fps,
                'capture_input_quality': input_quality,
                'capture_fps': self._fps(self.capture_times), 'output_fps': self._fps(self.output_times),
                'analysis_fps': round(1000 / np.mean(self.inference_ms), 2) if self.inference_ms else 0,
                'observed_analysis_fps': self._fps(self.analysis_times),
                'analyzed_frames': self.analyzed, 'captured_frames': self.captured,
                'output_frames': self.output, 'skipped_samples': self.skipped,
                'buffer_frames': len(self.ring.frames), 'buffer_bytes': self.ring.bytes,
                'result_count': len(self.results), 'continuity_epoch': self.epoch,
                'inference_p95_ms': float(np.percentile(self.inference_ms, 95)) if self.inference_ms else 0,
                'analysis_state': self.display_analysis_state,
                'latest_analysis_state': self.analysis_state, 'overlay_stale': self.overlay_stale,
                'persons': getattr(self, 'display_persons', None),
                'persons_ready': getattr(self, 'display_ready', None), 'total_falls': self.total_falls,
                'display_frame_id': self.sent_mapping[-1]['frame_id'] if self.sent_mapping else None,
                'display_source_pts_ns': self.sent_mapping[-1]['source_pts_ns'] if self.sent_mapping else None,
                'events': list(self.events), 'suspected_events': list(self.suspected_events),
                'first_capture_wait_ms': self.first_frame_wait_ms,
                'max_output_gap_ms': self.output_gap_ms,
                'source_origin_monotonic_ns': self.origin_ns,
                'server_monotonic_ns': time.monotonic_ns(),
                'rtp_clock_rate': 90000, 'rtp_origin': self.rtp_origin,
                'frame_mappings': list(self.sent_mapping)}

    def heartbeat(self):
        self.last_activity = time.monotonic()

    def stop(self):
        if self.status != 'stopped':
            self.status = 'stopping'
        self.stop_event.set()
        with self.condition:
            self.pending = None
            self.condition.notify_all()

    def _finalize(self):
        while not self.stop_event.wait(.5):
            if time.monotonic() - self.last_activity > 20:
                self.stop()
            if self.capture_times and time.monotonic_ns() - self.capture_times[-1] > 1e9:
                self.error = '摄像头连续一秒未返回新画面，正在释放设备'
                self.stop()
        for thread in self.threads:
            thread.join()  # Keep reservation until camera and GPU have actually returned.
        self.peer_closed.wait()
        with self.condition:
            self.ring.clear()
            self.results.clear()
            self.status = 'stopped'
        self.release()


class CameraStreamService:
    def __init__(self, service, settings=None):
        self.service = service
        self.settings = settings or service.settings
        self.lock = service._camera_control_lock
        self.session = None
        self.closed = {}

    def create(self, camera_index=None):
        with self.lock:
            if self.session and self.session.status != 'stopped':
                raise StreamError(409, '已有摄像头会话正在运行或停止中')
            if self.service._legacy_camera_active():
                raise StreamError(409, '旧摄像头会话尚未停止，请先结束')
            if self.session:
                self.closed[self.session.id] = (time.monotonic(), self.session.snapshot())
            self.closed = {sid: item for sid, item in self.closed.items()
                           if time.monotonic() - item[0] < 60}
            while len(self.closed) > 32:
                self.closed.pop(next(iter(self.closed)))
            if not self.service._inference_lock.acquire(blocking=False):
                raise StreamError(409, '文件检测正在执行，请等待完成后再开始')
            try:
                from webrtc_video import verify_runtime
                verify_runtime()
                pipeline = self.service.ensure_live_pipeline()
                if not self.service.stream_warmed:
                    self.service.warm_stream()
                index = int(self.settings.camera_index if camera_index is None else camera_index)
                native = index in self.settings.stream_native_camera_indexes
                config = {'camera_index': index, 'native_camera_format': native,
                    'width': self.settings.stream_width,
                    'height': self.settings.stream_height,
                    'capture_fps': None if native else 30, 'output_fps': 30,
                    'analysis_fps': self.settings.stream_analysis_fps,
                    'display_delay_ms': self.settings.stream_delay_ms}
                if not (0 <= config['camera_index'] <= 20 and 160 <= config['width'] <= 1920
                        and 120 <= config['height'] <= 1080
                        and math.isfinite(config['analysis_fps']) and 8 <= config['analysis_fps'] <= 30
                        and 1000 <= config['display_delay_ms'] <= 1800):
                    raise StreamError(400, '摄像头或实时性能配置超出支持范围')
                required_ttl = (pipeline.track_manager.window_size + pipeline.confirmation_frames) / config['analysis_fps'] + .25
                if pipeline.candidates.config.motion_ttl_seconds < required_ttl:
                    raise StreamError(400, '当前分析频率的候选有效期不足以覆盖预热与确认窗口')
                self.service._stream_reserved = True
                def release():
                    with self.lock:
                        self.service._stream_reserved = False
                        self.service._inference_lock.release()
                self.session = CameraSession(pipeline, config, release)
                self.session.start()
                return self.session
            except Exception:
                self.service._stream_reserved = False
                self.service._inference_lock.release()
                raise

    def get(self, session_id):
        if self.session is None or self.session.id != session_id:
            raise StreamError(404, '摄像头会话不存在')
        return self.session

    def closed_state(self, session_id):
        item = self.closed.get(session_id)
        return item[1] if item and time.monotonic() - item[0] < 60 else None

    def shutdown(self):
        if self.session:
            self.session.stop()
