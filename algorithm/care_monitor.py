"""Run the live pipeline for supervised capture and isolated file replay."""
import hashlib
import json
import time
import uuid
from pathlib import Path

import cv2


def version(service):
    return '+'.join(f'{p.name}:{hashlib.sha256(p.read_bytes()).hexdigest()[:12]}'
                    for p in service._resolve_model_paths())


def analyze(service, source, emit, heartbeat=lambda *_: True, capture=cv2.VideoCapture):
    live = isinstance(source, int)
    pipeline = service.ensure_live_pipeline()
    rate = service.settings.stream_analysis_fps
    session = uuid.uuid4().hex
    pipeline.reset_runtime(epoch=0)
    cap = capture(source)
    count = frames = analyzed = epoch = 0
    slot = -1
    origin = time.monotonic_ns()
    try:
        if not cap.isOpened():
            raise RuntimeError('输入无法打开')
        if live:
            cap.set(cv2.CAP_PROP_FRAME_WIDTH, service.settings.stream_width)
            cap.set(cv2.CAP_PROP_FRAME_HEIGHT, service.settings.stream_height)
            cap.set(cv2.CAP_PROP_FPS, 30)
        fps = cap.get(cv2.CAP_PROP_FPS)
        if not live and not 0 < fps <= 1000:
            raise RuntimeError('样例帧率无效')
        previous = None
        while heartbeat(frames, analyzed):
            ok, image = cap.read()
            if not ok:
                if live or not analyzed or frames + 1 < cap.get(cv2.CAP_PROP_FRAME_COUNT):
                    raise RuntimeError('采集或解码中断')
                break
            pts = time.monotonic_ns() - origin if live else round(frames * 1e9 / fps)
            frame_id = frames
            frames += 1
            current = int(pts * rate / 1e9)
            if current <= slot:
                continue
            slot = current
            if previous is not None and pts - previous > 2.5e9 / rate:
                epoch += 1
                pipeline.reset_runtime(epoch=epoch)
            previous = pts
            captured = time.time_ns() // 1_000_000
            result = pipeline.analyze_frame(image, session_id=session, frame_id=frame_id,
                                            source_pts_ns=pts, fps=rate)
            analyzed += 1
            for event in result.new_events:
                delay = round((event['confirmed_frame'] - event['start_frame']) * 1000 / rate)
                emit(dict(session=session, eventId=f"{epoch}:{event['event_id']}",
                          occurredMs=captured - delay if live else captured,
                          delayMs=delay, frame=frame_id))
                count += 1
    finally:
        cap.release()
    return dict(frames=frames, analyzed=analyzed, events=count, fps=rate, resets=epoch)


def offline(path):
    from main import build_service
    service = build_service()
    print(version(service), 'threshold', service.confidence_threshold, flush=True)
    print(json.dumps(analyze(service, str(Path(path).resolve(strict=True)), print)))


class Monitor:
    """One collector per installation. SQLite is the durable, local event outbox."""

    def __init__(self, service, endpoint, key, queue, sample=None):
        import sqlite3
        import urllib.parse
        url = urllib.parse.urlsplit(endpoint)
        if url.scheme != 'https' and not (url.scheme == 'http' and url.hostname in ('127.0.0.1', 'localhost', '::1')):
            raise ValueError('远程监测须使用 HTTPS')
        if len(key) < 32:
            raise ValueError('请配置采集凭据')
        self.service, self.endpoint, self.key = service, endpoint.rstrip('/'), key
        self.sample = Path(sample).resolve(strict=True) if sample else None
        self.db = sqlite3.connect(queue)
        self.db.execute('CREATE TABLE IF NOT EXISTS collector (id TEXT PRIMARY KEY)')
        self.db.execute('CREATE TABLE IF NOT EXISTS pending (id INTEGER PRIMARY KEY, body TEXT NOT NULL)')
        row = self.db.execute('SELECT id FROM collector').fetchone()
        self.worker = row[0] if row else uuid.uuid4().hex
        self.db.execute('INSERT OR IGNORE INTO collector VALUES (?)', (self.worker,))
        self.db.commit()
        self.model = version(service)

    def post(self, route, body):
        from urllib.request import Request, build_opener, ProxyHandler, HTTPRedirectHandler

        class NoRedirect(HTTPRedirectHandler):
            def redirect_request(self, *args):
                return None

        request = Request(self.endpoint + '/internal/care/' + route,
                          data=json.dumps(dict(body, worker=self.worker)).encode(),
                          headers={'Content-Type': 'application/json', 'X-Care-Monitor': self.key})
        with build_opener(ProxyHandler({}), NoRedirect()).open(request, timeout=3) as response:
            result = json.load(response)
        if result.get('code') != 200:
            raise OSError('监测上报失败')
        return result.get('data')

    def enqueue(self, body):
        with self.db:
            self.db.execute('INSERT INTO pending(body) VALUES (?)', (json.dumps(body),))

    def flush(self):
        for key, body in self.db.execute('SELECT id,body FROM pending ORDER BY id LIMIT 20').fetchall():
            result = self.post('camera-events', json.loads(body))
            if not (result and (result.get('alertId') or result.get('issue'))):
                raise OSError('缺少上报回执')
            with self.db:
                self.db.execute('DELETE FROM pending WHERE id=?', (key,))
            print('监测回执', result, flush=True)

    def poll(self):
        self.flush()
        task = self.post('heartbeat', {})
        if not task:
            return False
        pulse = dict(taskId=task['taskId'], model=self.model)
        last = 0

        def heartbeat(frames, analyzed):
            nonlocal last
            if time.monotonic() - last < 2:
                return True
            last = time.monotonic()
            try:
                self.flush()
                return bool(self.post('heartbeat', dict(pulse, frames=frames, analyzed=analyzed)))
            except OSError:
                return True  # An outage must not discard new detections.

        def emit(event):
            self.enqueue(dict(task, **event, model=self.model))
            try:
                self.flush()
            except OSError:
                pass

        try:
            source = task.pop('cameraIndex')
            if task['source'] == 'SAMPLE':
                if not self.sample:
                    raise ValueError('未配置样例')
                source = str(self.sample)
            elif self.sample or task['source'] != 'CAMERA':
                raise ValueError('样例采集端禁止打开摄像头')
            if not self.post('heartbeat', pulse):
                return False
            result = analyze(self.service, source, emit, heartbeat)
        except Exception:
            self.post('heartbeat', dict(pulse, fault='输入、推理或事件持久化失败，请检查采集端'))
            raise
        self.post('heartbeat', dict(pulse, **result, finished=True))
        self.flush()
        print('监测结束', result, flush=True)
        return True


if __name__ == '__main__':
    import argparse
    import logging
    import os
    from main import build_service
    parser = argparse.ArgumentParser()
    parser.add_argument('--backend', default='http://127.0.0.1:8080')
    parser.add_argument('--queue', type=Path, required=True)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--sample', type=Path)
    mode.add_argument('--live', action='store_true')
    parser.add_argument('--once', action='store_true')
    args = parser.parse_args()
    monitor = Monitor(build_service(), args.backend, os.environ['CARE_MONITOR_KEY'], args.queue, args.sample)
    while True:
        try:
            monitor.poll()
        except Exception:
            if args.once:
                raise
            logging.exception('监测服务异常，将重试')
        if args.once:
            break
        time.sleep(2)
