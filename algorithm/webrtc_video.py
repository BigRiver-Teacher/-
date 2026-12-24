"""One continuous aiortc video track with an independent, bounded renderer."""
from __future__ import annotations

import asyncio
import ipaddress
import logging
import os
import time
from concurrent.futures import ThreadPoolExecutor
from fractions import Fraction

from aiortc import RTCConfiguration, RTCPeerConnection, RTCRtpSender, RTCSessionDescription, VideoStreamTrack
from aiortc.mediastreams import MediaStreamError
from aiortc.rtp import RtpPacket
from av.codec import Codec


def verify_runtime():
    Codec('libx264', 'w')


def configure_local_ice(pc, address=None):
    """Bind the local demo to loopback, avoiding VPN/VM adapter nomination.

    This per-connection aioice hook is version pinned; it does not change
    global adapter discovery or any other session. LAN use requires an explicit
    bind address and separate network validation.
    """
    address = address or os.getenv('FALL_STREAM_ICE_ADDRESS', '127.0.0.1')
    ipaddress.ip_address(address)
    for transceiver in pc.getTransceivers():
        connection = transceiver.sender.transport.transport.iceGatherer._connection
        original = connection.get_component_candidates
        async def candidates(component, addresses, gather=original):
            return await gather(component=component, addresses=[address])
        connection.get_component_candidates = candidates


class CameraVideoTrack(VideoStreamTrack):
    def __init__(self, session):
        super().__init__()
        self.session = session
        self.executor = ThreadPoolExecutor(max_workers=1, thread_name_prefix='camera-render')
        self.ready = None
        self.last_id = -1
        self.last_pts = -1
        self.producer = asyncio.create_task(self._produce())

    async def _produce(self):
        loop = asyncio.get_running_loop()
        deadline = loop.time()
        try:
            while not self.session.stop_event.is_set():
                deadline = max(deadline + 1 / self.session.config['output_fps'], loop.time())
                await asyncio.sleep(max(0, deadline - loop.time()))
                prepared = await loop.run_in_executor(self.executor,
                    self.session.prepare_video_frame, self.last_id)
                if prepared is not None:
                    self.last_id = prepared[0].frame_id
                    self.ready = prepared  # One latest slot, no playback backlog.
        except asyncio.CancelledError:
            pass
        except Exception:
            logging.getLogger(__name__).exception('Video rendering failed')
            self.session.error = '视频绘制失败，请检查算法日志'
            self.session.stop()
        finally:
            self.executor.shutdown(wait=False, cancel_futures=True)

    async def recv(self):
        while self.ready is None and not self.session.stop_event.is_set() and self.readyState == 'live':
            await asyncio.sleep(.003)
        if self.session.stop_event.is_set() or self.readyState != 'live':
            raise MediaStreamError
        source, video, analysis = self.ready
        self.ready = None
        video.pts = max(self.last_pts + 1, round(source.source_pts_ns * 90000 / 1e9))
        video.time_base = Fraction(1, 90000)
        self.last_pts = video.pts
        self.session.record_output(source, video.pts, analysis)
        return video

    def stop(self):
        super().stop()
        self.ready = None
        self.producer.cancel()


class StreamPeer:
    def __init__(self, session):
        self.session = session
        self.pc = RTCPeerConnection(RTCConfiguration(iceServers=[]))
        self.track = None
        self.negotiating = False
        self.closed = False
        self.created_at = time.monotonic()
        session.peer_closed.clear()
        self.monitor = asyncio.create_task(self._monitor())

        @self.pc.on('connectionstatechange')
        async def connection_changed():
            if self.pc.connectionState in ('failed', 'closed'):
                session.stop()

    async def answer(self, sdp, kind):
        if self.track is not None or self.negotiating:
            raise ValueError('会话已经协商，请停止后重新开始')
        self.negotiating = True
        try:
            await self.pc.setRemoteDescription(RTCSessionDescription(sdp=sdp, type=kind))
            configure_local_ice(self.pc)
            self.track = CameraVideoTrack(self.session)
            sender = self.pc.addTrack(self.track)
            transceiver = next(t for t in self.pc.getTransceivers() if t.sender is sender)
            codecs = RTCRtpSender.getCapabilities('video').codecs
            transceiver.setCodecPreferences(sorted(codecs, key=lambda c: c.mimeType != 'video/H264'))
            self._observe_rtp_origin(sender)
            answer = await self.pc.createAnswer()
            await asyncio.wait_for(self.pc.setLocalDescription(answer), timeout=4)
            return {'sdp': self.pc.localDescription.sdp, 'type': self.pc.localDescription.type}
        except BaseException:
            self.session.stop()
            await self.close()
            raise
        finally:
            self.negotiating = False

    def _observe_rtp_origin(self, sender):
        # aiortc 1.14 adds a random RTP origin after encoding. Observe its first
        # actual packet and encoder PTS so browser rtpTimestamp maps exactly to
        # source PTS. These two private hooks are pinned and integration tested.
        encoded = sender._next_encoded_frame
        send_rtp = sender.transport._send_rtp
        first_encoded = None

        async def observe_encoded(codec):
            nonlocal first_encoded
            frame = await encoded(codec)
            if first_encoded is None and frame is not None:
                first_encoded = frame.timestamp
            return frame

        async def observe_packet(data):
            if self.session.rtp_origin is None and first_encoded is not None:
                # RTCP has packet types 200..206; RTP payload types use 7 bits.
                if not 192 <= data[1] <= 223:
                    packet = RtpPacket.parse(data)
                    self.session.rtp_origin = (packet.timestamp - first_encoded) & 0xffffffff
            await send_rtp(data)

        sender._next_encoded_frame = observe_encoded
        sender.transport._send_rtp = observe_packet

    async def _monitor(self):
        try:
            while not self.session.stop_event.is_set():
                if self.pc.connectionState != 'connected' and time.monotonic() - self.created_at > 10:
                    self.session.error = '视频连接超时，请检查本机网络并重新开始'
                    self.session.stop()
                    break
                await asyncio.sleep(.2)
            await self.close()
        except asyncio.CancelledError:
            pass

    async def close(self):
        if self.closed:
            await self.pc.close()
            return
        self.closed = True
        self.session.stop()
        if self.track:
            self.track.stop()
        await self.pc.close()
        if self.track:
            await self.track.producer
            await asyncio.to_thread(self.track.executor.shutdown, wait=True, cancel_futures=True)
        self.session.peer_closed.set()
        if asyncio.current_task() is not self.monitor:
            self.monitor.cancel()
