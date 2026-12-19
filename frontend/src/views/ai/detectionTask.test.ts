import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { pollDetection, alertPayload } from './detectionTask'

beforeEach(() => { vi.useFakeTimers() })
afterEach(() => { vi.useRealTimers() })
it.each(['timed_out','failed'])('stops on %s and retries with a fresh id', async status => {
  const read = vi.fn().mockResolvedValueOnce({id:'old',status:'pending'}).mockResolvedValueOnce({id:'old',status:'running'}).mockResolvedValueOnce({id:'old',status})
  const run = () => pollDetection('old', new AbortController().signal, read, vi.fn())
  const check = expect(run()).rejects.toThrow(status === 'failed' ? '失败':'超时')
  await vi.advanceTimersByTimeAsync(1200000)
  await check
  expect(read).toHaveBeenCalledTimes(3)
  read.mockResolvedValue({id:'new',status:'done',result:{events:[]},output_url:'/output/new.mp4'})
  const next = pollDetection('new',new AbortController().signal,read,vi.fn())
  await vi.advanceTimersByTimeAsync(2000)
  const data = await next
  expect(data.output_file).toBe('new.mp4')
  expect(alertPayload('new',data,{event_id:2,confidence:.9} as any,{id:5,name:'甲'})).toMatchObject({level:'high',eventId:2,detectionTaskId:'new',elderId:5,videoId:'new.mp4'})
})
it('cancels scheduled polls on dispose', async () => {
  const control = new AbortController(), read = vi.fn()
  const result = pollDetection('id',control.signal,read,vi.fn())
  control.abort()
  await expect(result).rejects.toThrow()
  await vi.runAllTimersAsync()
  expect(read).not.toHaveBeenCalled()
})
