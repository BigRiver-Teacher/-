import { expect, it, vi } from 'vitest'
import request from '@/utils/request'
import { addInspection } from './space'
vi.mock('@/utils/request',()=>({ default:{post:vi.fn()} }))
const record = { spaceId: 1, inspector:'测试', result:'FAIL', type:'DAILY', requestId:'inspect-1' }
it('keeps JSON without files and transmits both photo groups atomically',async ()=>{
  await addInspection(record)
  expect(request.post).toHaveBeenCalledWith('/space/inspection',record)
  const image = new File(['test'],'test.png')
  await addInspection(record,[image,image],[image])
  const form = vi.mocked(request.post).mock.lastCall![1] as FormData
  expect(form.getAll('before')).toHaveLength(2)
  expect(form.getAll('after')).toHaveLength(1)
  expect(JSON.parse(await (form.get('record') as Blob).text())).toEqual(record)
})
it('propagates failed writes and reuses the request id for retry',async()=>{
  vi.mocked(request.post).mockRejectedValueOnce(new Error('failed'))
  await expect(addInspection(record,[new File(['f'],'a.png')])).rejects.toThrow('failed')
  await addInspection(record)
  expect(request.post).toHaveBeenLastCalledWith('/space/inspection',record)
})
