"""Short actual camera/model/WebRTC loopback measurement. Saves metrics only."""
import argparse
import asyncio
import json
import sys
import time
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))


async def run(args):
    from dotenv import load_dotenv
    load_dotenv(Path(__file__).resolve().parents[1] / '.env')
    from aiortc import RTCConfiguration, RTCPeerConnection, RTCSessionDescription, RTCRtpReceiver
    from camera_stream_service import CameraStreamService
    from main import build_service
    from webrtc_video import StreamPeer, configure_local_ice
    service = build_service()
    service.warm_stream()
    manager = CameraStreamService(service)
    clicked = time.monotonic()
    session = manager.create(args.camera)
    sender = StreamPeer(session)
    client = RTCPeerConnection(RTCConfiguration(iceServers=[]))
    transceiver = client.addTransceiver('video', direction='recvonly')
    codecs = RTCRtpReceiver.getCapabilities('video').codecs
    transceiver.setCodecPreferences(sorted(codecs, key=lambda c: c.mimeType != 'video/H264'))
    configure_local_ice(client)
    arrivals, delays, sources = [], [], []
    first_pts = None
    task = None

    @client.on('track')
    def ontrack(track):
        nonlocal task
        async def consume():
            nonlocal first_pts
            while True:
                frame = await track.recv()
                now_ns = time.monotonic_ns()
                arrivals.append(now_ns)
                # aiortc receiver normalizes PTS to its first delivered frame.
                # Derive that one origin from the first source actually sent;
                # subsequent decoded PTS must map to strictly increasing IDs.
                if first_pts is None:
                    first_pts = session.sent_mapping[0]['rtp_pts'] - frame.pts
                source_pts = frame.pts + first_pts
                source = next((m for m in session.sent_mapping if m['rtp_pts'] == source_pts), None)
                if source:
                    delays.append((now_ns - source['capture_monotonic_ns']) / 1e6)
                    sources.append(source['frame_id'])
                session.heartbeat()
        task = asyncio.create_task(consume())

    try:
        await client.setLocalDescription(await client.createOffer())
        answer = await sender.answer(client.localDescription.sdp, 'offer')
        await client.setRemoteDescription(RTCSessionDescription(**answer))
        await asyncio.sleep(args.seconds)
        snapshot = session.snapshot()
        snapshot.pop('events')
        snapshot.pop('frame_mappings')
        snapshot.update({'received_frames': len(arrivals),
            'received_fps': (len(arrivals) - 1) * 1e9 / (arrivals[-1] - arrivals[0]) if len(arrivals) > 1 else 0,
            'first_decoded_frame_ms': (arrivals[0] / 1e9 - clicked) * 1000 if arrivals else None,
            'decode_latency_p95_ms': float(np.percentile(delays, 95)) if delays else None,
            'mapped_decoded_frames': len(sources),
            'source_ids_strictly_increasing': bool(sources) and all(b > a for a, b in zip(sources, sources[1:])),
            'saved_images': False, 'scope': 'Python decoder loopback; browser presentation requires separate validation'})
        print(json.dumps(snapshot, ensure_ascii=False, indent=2))
        if not arrivals or not snapshot['source_ids_strictly_increasing']:
            raise RuntimeError('No continuous mapped video received')
    finally:
        await sender.close()
        await client.close()
        if task:
            task.cancel()
            await asyncio.gather(task, return_exceptions=True)
        deadline = time.monotonic() + 5
        while session.status != 'stopped' and time.monotonic() < deadline:
            await asyncio.sleep(.05)
        service.shutdown()
        print(json.dumps({'cleanup_status': session.status,
                          'workers_alive': sum(t.is_alive() for t in session.threads)}))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--camera', type=int, default=0)
    parser.add_argument('--seconds', type=float, default=10)
    asyncio.run(run(parser.parse_args()))
