import type { DetectTaskStatus, FallDetectResult } from '@/api/fallDetection'
import type { AlertCreatePayload } from '@/api/alert'
import type { FallEvent } from '@/api/fallDetection'

export function alertPayload(taskId: string, data: FallDetectResult, event: FallEvent, elder: {id: number; name: string; phone?: string}): AlertCreatePayload {
  return {
    elderId: elder.id, elderName: elder.name, contactPhone: elder.phone,
    alertType: 'FALL', level: 'high', detectionTaskId: taskId, eventId: event.event_id,
    startFrame: event.start_frame, endFrame: event.end_frame, confidence: event.confidence,
    modelVersion: data.metadata?.model_version, videoId: data.output_file,
    description: 'AI 视频检测：' + event.timestamp_start + ' – ' + event.timestamp_end + ' 疑似跌倒',
    location: '视频检测 · 跟踪ID ' + event.track_id,
    suggestedAction: '立即核实老人状态，必要时联系家属或拨打 120',
  }
}

function delay(signal: AbortSignal) {
  return new Promise<void>((resolve, reject) => {
    signal.throwIfAborted()
    const timer = setTimeout(() => { signal.removeEventListener('abort', stop); resolve() }, 2000)
    function stop() { clearTimeout(timer); reject(signal.reason) }
    signal.addEventListener('abort', stop, { once: true })
  })
}

export async function pollDetection(id: string, signal: AbortSignal,
  read: () => Promise<DetectTaskStatus>, progress: (message: string) => void): Promise<FallDetectResult> {
  const start = Date.now()
  for (let count = 0; count < 600; count++) {
    await delay(signal)
    signal.throwIfAborted()
    if (Date.now() - start > 1200000) break
    const task = await read()
    signal.throwIfAborted()
    if (task?.id !== id) throw new Error('任务已失效或编号不一致')
    switch (task.status) {
      case 'done': {
        if (!task.result) throw new Error('任务没有返回结果')
        const output_url = task.result.output_url || task.output_url
        return { ...task.result, output_url, output_file: task.result.output_file || task.output || output_url?.split('/').pop() }
      }
      case 'failed': throw new Error(task.error || '检测任务执行失败')
      case 'timed_out': throw new Error('算法任务已超时，请重新检测或缩短视频')
      case 'pending': case 'running':
        progress((task.status === 'pending' ? '排队中' : '模型推理中') + ' · 已等待 ' + Math.round((Date.now()-start)/1000) + ' 秒')
        break
      default: throw new Error('未知任务状态')
    }
  }
  throw new Error('等待超时（20 分钟）')
}
