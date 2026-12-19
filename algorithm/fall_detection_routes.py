# -*- coding: utf-8 -*-
"""摔倒检测 FastAPI 路由 —— 提供健康检查、同步检测、异步检测、任务查询等接口。"""

from __future__ import annotations

import logging
import tempfile
import threading
import time
import uuid
from pathlib import Path
from typing import Any, Dict, Optional

from fastapi import APIRouter, File, Form, HTTPException, UploadFile
from fastapi.responses import FileResponse, JSONResponse
from pydantic import BaseModel
from starlette.concurrency import run_in_threadpool

from fall_detection_service import FallModelNotFoundError, InferenceBusyError, get_service
from live_detection_service import LiveDetectionService, LiveSessionError

logger = logging.getLogger(__name__)

router = APIRouter(prefix="/api/fall-detection", tags=["摔倒检测"])

# 允许上传的视频扩展名
ALLOWED_EXTENSIONS = {".mp4", ".avi", ".mov", ".mkv", ".webm", ".flv"}

def _max_upload_bytes() -> int:
    return get_service().settings.max_upload_mb * 1024 * 1024

# 常见视频文件头（用于识别伪造扩展名）
_VIDEO_MAGIC = (
    b"ftyp",            # MP4 / MOV
    b"RIFF",            # AVI / WebM(EBML 另列)
    b"\x1aE\xdf\xa3",   # Matroska / WebM
    b"FLV\x01",         # FLV
)

# 简单的响应包装：{code, message, data}
def _is_under(path: Path, root: Path) -> bool:
    """判断 path 是否位于 root 目录内（含自身）。"""
    try:
        path.relative_to(root)
        return True
    except ValueError:
        return False


def _validate_infer_params(
    confidence: Optional[float], cooldown: Optional[int]
) -> "tuple[float | None, int | None]":
    """阶段3：校验并转换本次推理覆盖参数。"""
    if confidence is not None and not (0.0 < confidence <= 1.0):
        raise HTTPException(status_code=400, detail="confidence 必须在 (0, 1] 范围内")
    if cooldown is not None and not (0 <= cooldown <= 100000):
        raise HTTPException(status_code=400, detail="cooldown 必须在 0~100000 范围内")
    return confidence, cooldown


async def _validate_upload(file: UploadFile, dest: Path) -> None:
    """校验扩展名 + 文件头 + 大小，并流式写入 dest。

    不再把整个文件读入内存（原先 500MB 上限下会同时占两份内存），
    而是按 1MB 分块落盘，超限或失败时删除已写入的部分文件。
    """
    _validate_extension(file.filename or "")
    header = await file.read(32)
    if not any(header.startswith(magic) or magic in header[:32] for magic in _VIDEO_MAGIC):
        raise HTTPException(status_code=400, detail="文件内容不是可识别的视频格式")

    max_bytes = _max_upload_bytes()
    written = 0
    dest.parent.mkdir(parents=True, exist_ok=True)
    try:
        with dest.open("wb") as fh:
            fh.write(header)
            written += len(header)
            while True:
                chunk = await file.read(1024 * 1024)
                if not chunk:
                    break
                written += len(chunk)
                if written > max_bytes:
                    raise HTTPException(status_code=413, detail="上传文件超过大小限制")
                fh.write(chunk)
    except Exception:
        dest.unlink(missing_ok=True)
        raise


def _ok(data: Any = None, message: str = "操作成功") -> Dict[str, Any]:
    return {"code": 200, "message": message, "data": data}


def _fail(code: int, message: str) -> Dict[str, Any]:
    return {"code": code, "message": message, "data": None}


def _ensure_model() -> None:
    """确保模型已加载，模型缺失时抛出 503 错误。"""
    service = get_service()
    try:
        service.load()
    except FallModelNotFoundError as exc:
        # 503 Service Unavailable：权重缺失属于“服务当前不可用”，
        # 与 500（服务内部错误）区分开，便于前端/运维判断。
        raise HTTPException(status_code=503, detail="模型文件缺失，请联系管理员") from exc
    except Exception as exc:  # noqa: BLE001 —— 模型加载失败统一返回 503
        logger.exception("模型加载失败")
        raise HTTPException(status_code=503, detail="模型加载失败，请联系管理员") from exc


def _validate_extension(filename: str) -> None:
    """校验上传文件扩展名是否允许。"""
    ext = Path(filename).suffix.lower()
    if ext not in ALLOWED_EXTENSIONS:
        raise HTTPException(
            status_code=400,
            detail="不支持的文件类型: " + ext + "，仅支持 " + ", ".join(sorted(ALLOWED_EXTENSIONS)),
        )


@router.get("/health", summary="健康检查")
async def health() -> Dict[str, Any]:
    """返回服务与模型加载状态，用于探活（匿名接口，不暴露服务器绝对路径）。"""
    service = get_service()
    return _ok(service.model_status(public=True))


@router.post("/detect", summary="同步检测视频摔倒")
async def detect_sync(
    file: UploadFile = File(..., description="待检测的视频文件"),
    confidence: Optional[float] = Form(None, description="跌倒置信度阈值，覆盖默认值"),
    cooldown: Optional[int] = Form(None, description="告警冷却帧数，覆盖默认值"),
    with_output: bool = Form(False, description="是否返回标注后的视频文件"),
) -> Any:
    """同步接口：上传视频并等待检测完成，返回检测事件与摘要。

    说明：
    - 视频在服务端保存到临时目录后交给模型检测；
    - with_output=True 时额外返回标注视频（通过 /api/fall-detection/output/{file} 下载）。
    """
    conf, cooldown = _validate_infer_params(confidence, cooldown)
    if get_service()._stream_reserved:
        await file.close()
        raise HTTPException(409, '实时检测运行中，请停止后再提交文件检测')
    _ensure_model()

    service = get_service()
    run_id = uuid.uuid4().hex
    input_path = service.upload_dir / (run_id + Path(file.filename or "video.mp4").suffix)

    try:
        # 校验并流式落盘，不在内存里保存整段视频
        await _validate_upload(file, input_path)
    finally:
        await file.close()

    output_path: Optional[Path] = None
    if with_output:
        output_path = service.output_dir / (run_id + "_annotated.mp4")

    try:
        # 推理是 CPU/GPU 密集型阻塞操作，必须放到线程池执行，
        # 否则 async 接口会占住事件循环，导致 /health 与任务轮询全部卡住。
        result = await run_in_threadpool(
            service.process_video_sync,
            input_path, output_path,
            confidence_threshold=conf, cooldown_frames=cooldown,
        )
    except InferenceBusyError as exc:
        raise HTTPException(409, str(exc)) from exc
    except Exception as exc:  # noqa: BLE001
        logger.exception("同步检测失败")
        if output_path is not None:
            output_path.unlink(missing_ok=True)
        raise HTTPException(status_code=500, detail="视频检测失败，请检查文件是否可正常解码") from exc
    finally:
        # 清理上传的原始视频（保留标注视频供下载）
        if input_path.exists():
            input_path.unlink(missing_ok=True)

    data = dict(result)
    metadata = data.get("metadata")
    if isinstance(metadata, dict) and metadata.get("input_file"):
        data["metadata"] = dict(metadata)
        data["metadata"]["input_file"] = Path(metadata["input_file"]).name
    if output_path and output_path.exists():
        data["output_file"] = output_path.name
        data["output_url"] = "/api/fall-detection/output/" + output_path.name
    return _ok(data, "检测完成")


@router.post("/detect/async", summary="异步提交检测任务")
async def detect_async(
    file: UploadFile = File(..., description="待检测的视频文件"),
    confidence: Optional[float] = Form(None, description="跌倒置信度阈值"),
    cooldown: Optional[int] = Form(None, description="告警冷却帧数"),
    with_output: bool = Form(False, description="是否生成标注视频"),
) -> Dict[str, Any]:
    """异步接口：提交任务后立即返回 task_id，结果通过任务查询接口获取。"""
    conf, cooldown = _validate_infer_params(confidence, cooldown)
    if get_service()._stream_reserved:
        await file.close()
        raise HTTPException(409, '实时检测运行中，请停止后再提交文件检测')
    _ensure_model()

    service = get_service()
    run_id = uuid.uuid4().hex
    input_path = service.upload_dir / (run_id + Path(file.filename or "video.mp4").suffix)

    try:
        await _validate_upload(file, input_path)
    finally:
        await file.close()

    output_path: Optional[Path] = None
    if with_output:
        output_path = service.output_dir / (run_id + "_annotated.mp4")

    try:
        task_id = service.process_video_async(
            input_path, output_path,
            confidence_threshold=conf, cooldown_frames=cooldown,
        )
    except InferenceBusyError as exc:
        input_path.unlink(missing_ok=True)
        raise HTTPException(409, str(exc)) from exc
    except Exception as exc:
        input_path.unlink(missing_ok=True)
        logger.exception("异步检测任务提交失败")
        raise HTTPException(status_code=503, detail="检测任务暂时无法提交") from exc
    return _ok({"task_id": task_id, "status": "pending"}, "任务已提交")


@router.get("/detect/task/{task_id}", summary="查询异步任务状态")
async def get_task(task_id: str) -> Dict[str, Any]:
    """查询异步检测任务状态与结果。

    状态取值：pending / running / done / failed / timed_out。
    """
    service = get_service()
    task = service.get_task_status(task_id)
    if task is None:
        raise HTTPException(status_code=404, detail="任务不存在")
    data = dict(task)
    # 任务表只保存输出文件名，避免把服务器绝对路径回传给客户端
    output_name = task.get("output")
    if output_name:
        output_file = service.output_dir / Path(output_name).name
        if output_file.exists():
            data["output_url"] = "/api/fall-detection/output/" + output_file.name
    return _ok(data)


@router.get("/output/{file_name}", summary="下载标注视频")
async def download_output(file_name: str) -> FileResponse:
    """下载检测生成的标注视频文件。"""
    service = get_service()
    # 防止路径穿越
    safe_name = Path(file_name).name
    file_path = service.output_dir / safe_name
    if not file_path.exists():
        raise HTTPException(status_code=404, detail="文件不存在")
    return FileResponse(file_path, media_type="video/mp4", filename=safe_name)


@router.get("/models/status", summary="模型状态")
async def models_status() -> Dict[str, Any]:
    """返回模型加载状态与配置信息。"""
    return _ok(get_service().model_status())


@router.post("/detect/file", summary="按路径检测视频（服务器本地文件）")
async def detect_by_path(
    input_path: str = Form(..., description="服务器上的视频绝对路径"),
    with_output: bool = Form(False, description="是否生成标注视频"),
) -> Dict[str, Any]:
    """按服务器本地路径直接检测视频（无需上传），便于与现有后端联动。"""
    path = Path(input_path)
    service = get_service()
    # 阶段3：仅允许服务自身 uploads/ 与 outputs/ 目录内的视频，防止任意路径探测
    allowed_roots = (service.upload_dir.resolve(), service.output_dir.resolve())
    if not path.is_absolute():
        raise HTTPException(status_code=400, detail="input_path 必须为绝对路径")
    try:
        resolved = path.resolve(strict=True)
        if not any(_is_under(resolved, root) for root in allowed_roots):
            raise HTTPException(status_code=400, detail="仅支持检测服务 uploads/ 与 outputs/ 目录内的视频")
    except FileNotFoundError:
        raise HTTPException(status_code=404, detail="文件不存在")
    if resolved.suffix.lower() not in ALLOWED_EXTENSIONS:
        raise HTTPException(status_code=400, detail="文件类型不是受支持的视频")
    try:
        with resolved.open("rb") as video_file:
            header = video_file.read(32)
    except OSError as exc:
        raise HTTPException(status_code=400, detail="无法读取视频文件") from exc
    if not any(header.startswith(magic) or magic in header[:32] for magic in _VIDEO_MAGIC):
        raise HTTPException(status_code=400, detail="文件内容不是可识别的视频格式")
    _ensure_model()
    output_path: Optional[Path] = None
    if with_output:
        output_path = service.output_dir / (path.stem + "_annotated" + path.suffix)
    try:
        result = await run_in_threadpool(service.process_video_sync, path, output_path)
    except Exception as exc:  # noqa: BLE001
        logger.exception("按路径检测失败")
        raise HTTPException(status_code=500, detail="视频检测失败，请检查文件是否可正常解码") from exc
    data = dict(result)
    if output_path and output_path.exists():
        data["output_url"] = "/api/fall-detection/output/" + output_path.name
    return _ok(data, "检测完成")


# ======================================================================
# 摄像头实时会话（连续切片，不重复预热、不丢跨片证据）
# ======================================================================

class LiveSessionCreateBody(BaseModel):
    """创建 live 会话的请求体。"""

    fps: float = 12.0
    width: int = 640
    height: int = 480
    confidence: float = 0.4
    with_output: bool = False

    model_config = {"extra": "forbid"}


_live_service: Optional[LiveDetectionService] = None
_live_service_lock = threading.Lock()


def get_live_service() -> LiveDetectionService:
    """进程内单例：摄像头是独占设备，只允许一个活动会话。"""
    global _live_service
    if _live_service is None:
        with _live_service_lock:
            if _live_service is None:
                service = get_service()

                settings = service.settings
                _live_service = LiveDetectionService(
                    ensure_pipeline=service.ensure_live_pipeline,
                    output_dir=service.output_dir,
                    inference_lock=service._inference_lock,
                    idle_ttl_seconds=settings.stream_idle_ttl_seconds,
                    closed_handle_ttl_seconds=settings.stream_closed_handle_ttl_seconds,
                    max_queue_age_ms=_env_float("DEMO_MAX_QUEUE_AGE_MS", 6000.0),
                )
                service._legacy_camera_active = lambda: (
                    _live_service._active is not None or _live_service._creating)
    return _live_service


def _live_error(exc: LiveSessionError) -> HTTPException:
    """把服务层错误翻成 HTTP 状态；message 保留中文原因与错误码。"""
    return HTTPException(
        status_code=exc.status_code,
        detail=f"{exc.message}（{exc.code}）",
    )


@router.post("/live/sessions", summary="创建摄像头实时会话")
async def create_live_session(body: LiveSessionCreateBody) -> Any:
    """创建一个活动 live 会话并加载独立 pipeline。

    已存在活动会话返回 409；模型不可用返回 503；fps / 尺寸 / 置信度非法或被
    ``motion_ttl`` 判定为注定预热超期时返回 400。
    """
    try:
        def create_reserved():
            service = get_service()
            with service._camera_control_lock:
                if service._stream_reserved:
                    raise LiveSessionError(409, 'STREAM_BUSY', '连续视频会话运行中')
                return get_live_service().create(fps=body.fps, width=body.width,
                    height=body.height, confidence=body.confidence, with_output=body.with_output)
        data = await run_in_threadpool(create_reserved)
    except LiveSessionError as exc:
        raise _live_error(exc) from exc
    return _ok(data, "会话已创建")


@router.post("/live/sessions/{session_id}/segments", summary="提交实时片段")
async def submit_live_segment(
    session_id: str,
    file: UploadFile = File(..., description="本段视频文件"),
    sequence: int = Form(..., description="会话内严格递增的片段序号"),
    segment_id: str = Form(..., description="片段稳定标识，用于幂等重试"),
    start_pts_ms: float = Form(..., description="本段源起点（毫秒）"),
    end_pts_ms: float = Form(..., description="本段源终点（毫秒）"),
    continuity_epoch: Optional[int] = Form(None, description="客户端掌握的连续性编号"),
    queue_age_ms: Optional[float] = Form(None, description="排队时长，仅用于统计"),
) -> Any:
    """提交一段摄像头切片，等待推理完成后返回本段结果。

    同一 ``segment_id`` 的重复提交返回缓存响应，不会二次推理；序号必须严格递增。
    """
    service = get_service()
    filename = file.filename or "segment.mp4"
    _validate_extension(filename)
    temp_path = service.upload_dir / f"live_{uuid.uuid4().hex}{Path(filename).suffix}"
    try:
        await _validate_upload(file, temp_path)
    finally:
        await file.close()

    try:
        data = await run_in_threadpool(
            get_live_service().submit,
            session_id,
            input_path=temp_path,
            sequence=sequence,
            segment_id=segment_id,
            start_pts_ms=start_pts_ms,
            end_pts_ms=end_pts_ms,
            continuity_epoch=continuity_epoch,
            queue_age_ms=queue_age_ms,
        )
    except LiveSessionError as exc:
        raise _live_error(exc) from exc
    except Exception as exc:  # noqa: BLE001
        logger.exception("live 片段处理失败")
        raise HTTPException(
            status_code=500, detail="片段处理失败，请检查文件是否可正常解码"
        ) from exc
    finally:
        temp_path.unlink(missing_ok=True)
    return _ok(data, "片段处理完成")


@router.get("/live/sessions/{session_id}", summary="查询实时会话状态")
async def get_live_session(session_id: str) -> Any:
    try:
        data = await run_in_threadpool(get_live_service().get, session_id)
    except LiveSessionError as exc:
        raise _live_error(exc) from exc
    return _ok(data)


@router.delete("/live/sessions/{session_id}", summary="关闭实时会话")
async def close_live_session(session_id: str) -> Any:
    """设置取消标志并等待执行中的片段退出，幂等。"""
    try:
        data = await run_in_threadpool(get_live_service().close, session_id)
    except LiveSessionError as exc:
        raise _live_error(exc) from exc
    if data["status"] == "closing":
        return JSONResponse(status_code=202, content=_ok(data, "会话正在关闭"))
    return _ok(data, "会话已关闭")
