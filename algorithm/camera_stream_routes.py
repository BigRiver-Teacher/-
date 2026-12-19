"""Internal stream control endpoints; protected by the application's API key."""
import asyncio
import json
import threading

from fastapi import APIRouter, HTTPException, Request
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field
from starlette.concurrency import run_in_threadpool

from camera_stream_service import CameraStreamService, StreamError

router = APIRouter(prefix='/api/fall-detection/stream', tags=['连续摄像头'])


def manager(request: Request) -> CameraStreamService:
    service = getattr(request.app.state, 'camera_stream_service', None)
    if service is None:
        raise HTTPException(503, '实时摄像头服务尚未初始化')
    return service


def lookup(service: CameraStreamService, session_id: str):
    try:
        return service.get(session_id)
    except StreamError as exc:
        raise HTTPException(exc.status, str(exc)) from exc


def ok(data):
    return {'code': 200, 'message': '操作成功', 'data': data}


class CreateBody(BaseModel):
    camera_index: int | None = Field(default=None, ge=0, le=20)


class OfferBody(BaseModel):
    sdp: str = Field(min_length=10, max_length=65536)
    type: str = Field(pattern='^offer$')


@router.post('/sessions')
async def create(body: CreateBody, request: Request):
    try:
        session = await run_in_threadpool(manager(request).create, body.camera_index)
    except StreamError as exc:
        raise HTTPException(exc.status, str(exc)) from exc
    except ImportError as exc:
        raise HTTPException(503, '缺少实时视频依赖，请安装 algorithm/requirements.txt') from exc
    try:
        ready = await run_in_threadpool(session.first_frame.wait, 5)
        if await request.is_disconnected():
            session.stop()
            raise HTTPException(499, '客户端已经离开，正在释放摄像头')
    except asyncio.CancelledError:
        session.stop()
        raise
    if not ready or session.stop_event.is_set():
        session.stop()
        raise HTTPException(503, session.error or '摄像头启动超时，正在释放设备')
    return ok(session.snapshot())


@router.post('/sessions/{session_id}/offer')
async def offer(session_id: str, body: OfferBody, request: Request):
    from webrtc_video import StreamPeer
    service = manager(request)
    peers = request.app.state.stream_peers
    peers_lock = request.app.state.stream_peers_lock
    session = lookup(service, session_id)
    if session.status not in ('starting', 'running'):
        raise HTTPException(409, '会话正在停止或已停止')
    if session.peer_claimed:
        raise HTTPException(409, '会话已建立连接，请重新开始')
    session.peer_claimed = True
    peer = StreamPeer(session)
    with peers_lock:
        peers[session_id] = peer
        for old_id, old_peer in list(peers.items()):
            if old_id != session_id and old_peer.session.status == 'stopped':
                peers.pop(old_id, None)
    try:
        return ok(await peer.answer(body.sdp, body.type))
    except (ValueError, asyncio.TimeoutError) as exc:
        raise HTTPException(400, '视频协商失败或超时，请重新开始') from exc


@router.get('/sessions/{session_id}')
async def status(session_id: str, request: Request):
    service = manager(request)
    closed = service.closed_state(session_id)
    if closed:
        return ok(closed)
    session = lookup(service, session_id)
    session.heartbeat()
    return ok(session.snapshot())


@router.delete('/sessions/{session_id}')
async def stop(session_id: str, request: Request):
    service = manager(request)
    closed = service.closed_state(session_id)
    if closed:
        return ok(closed)
    session = lookup(service, session_id)
    session.stop()
    with request.app.state.stream_peers_lock:
        peer = request.app.state.stream_peers.pop(session_id, None)
    if peer:
        await peer.close()
    return ok(session.snapshot())


@router.get('/sessions/{session_id}/events')
async def events(session_id: str, request: Request):
    session = lookup(manager(request), session_id)

    async def stream():
        while not await request.is_disconnected():
            session.heartbeat()
            yield 'data: ' + json.dumps({'type': 'stats', **session.snapshot()}, ensure_ascii=False) + '\n\n'
            if session.status == 'stopped':
                break
            await asyncio.sleep(.25)

    return StreamingResponse(stream(), media_type='text/event-stream',
        headers={'Cache-Control': 'no-cache, no-transform', 'X-Accel-Buffering': 'no'})


async def shutdown(app):
    service = getattr(app.state, 'camera_stream_service', None)
    if service:
        service.shutdown()
    peers = getattr(app.state, 'stream_peers', {})
    with getattr(app.state, 'stream_peers_lock', threading.Lock()):
        active_peers = list(peers.values())
        peers.clear()
    for peer in active_peers:
        await peer.close()
