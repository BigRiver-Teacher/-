r"""Measure local camera and real model throughput, without saving camera images.

Run from algorithm: .venv\Scripts\python.exe tools/camera_baseline.py --camera 0
--probe only lists readable OpenCV indexes (CAMERA_NAME is not an index).
"""
import argparse
import json
import sys
import time
from pathlib import Path

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))


def open_camera(index, width, height):
    cap = cv2.VideoCapture(index, cv2.CAP_DSHOW if sys.platform == 'win32' else cv2.CAP_ANY)
    cap.set(cv2.CAP_PROP_FRAME_WIDTH, width)
    cap.set(cv2.CAP_PROP_FRAME_HEIGHT, height)
    cap.set(cv2.CAP_PROP_FPS, 30)
    return cap


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--camera', type=int, default=0)
    parser.add_argument('--probe', action='store_true')
    parser.add_argument('--seconds', type=float, default=5)
    parser.add_argument('--width', type=int, default=640)
    parser.add_argument('--height', type=int, default=480)
    parser.add_argument('--models', action='store_true')
    args = parser.parse_args()
    if args.probe:
        devices = []
        for index in range(6):
            cap = open_camera(index, args.width, args.height)
            try:
                if cap.isOpened():
                    ok, image = cap.read()
                    if ok:
                        devices.append({'camera_index': index, 'width': image.shape[1],
                                        'height': image.shape[0], 'reported_fps': cap.get(cv2.CAP_PROP_FPS)})
            finally:
                cap.release()
        print(json.dumps({'cameras': devices}, ensure_ascii=False))
        return
    cap = open_camera(args.camera, args.width, args.height)
    times, last = [], None
    try:
        if not cap.isOpened():
            raise RuntimeError('Configured camera cannot be opened')
        reported = cap.get(cv2.CAP_PROP_FPS)
        start = time.monotonic()
        while time.monotonic() - start < args.seconds:
            ok, last = cap.read()
            if not ok:
                raise RuntimeError('Camera read failed')
            times.append(time.monotonic())
    finally:
        cap.release()
    report = {'camera_index': args.camera, 'width': last.shape[1], 'height': last.shape[0],
        'reported_fps': reported, 'measured_fps': (len(times) - 1) / (times[-1] - times[0]),
        'capture_gap_p95_ms': float(np.percentile(np.diff(times) * 1000, 95)),
        'frames': len(times), 'image_saved': False}
    if args.models:
        from dotenv import load_dotenv
        load_dotenv(Path(__file__).resolve().parents[1] / '.env')
        from main import build_service
        service = build_service()
        try:
            service.warm_stream()
            pipeline = service.ensure_live_pipeline()
            costs, people = [], []
            pipeline.reset_runtime()
            # This measures only the actual scene at capture time. It is not a
            # recall test, nor a substitute for a real multi-person benchmark.
            for i in range(60):
                start = time.perf_counter()
                observation = pipeline.analyze_frame(last, session_id='baseline', frame_id=i,
                    source_pts_ns=int(i * 1e9 / 12), fps=12)
                costs.append((time.perf_counter() - start) * 1000)
                people.append(len(observation.persons))
            report.update({'device': pipeline.device, 'inference_mean_ms': float(np.mean(costs)),
                'inference_p95_ms': float(np.percentile(costs, 95)), 'persons': max(people),
                'scene_note': 'Repeated captured frame for throughput only; no accuracy claim'})
        finally:
            service.shutdown()
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
