import { expect, it } from 'vitest'
import { canPhotograph, validItem, validObservation, type Item } from './visit'
it('requires consent and an active time check-in', () => {
  const item = { canCapture: true } as Item
  for (const s of ['PLANNED', 'CHECKED_OUT', 'COMPLETED', 'CANCELLED'])
    expect(canPhotograph(s, item)).toBe(false)
  expect(canPhotograph('SERVING', item)).toBe(true)
  expect(canPhotograph('CHECKED_IN', { ...item, canCapture: false })).toBe(false)
})
it('requires explanations for incomplete service and abnormal observations', () => {
  expect(validItem({ status: 'REFUSED', note: '' } as Item)).toBe(false)
  expect(validItem({ status: 'REFUSED', note: '不愿进食' } as Item)).toBe(true)
  const o = {
    mental: '良好',
    food: '较少',
    sleep: '正常',
    mobility: '需要搀扶',
    mood: '平稳',
    medication: '已提醒',
    discomfort: '有',
    severity: 'IMPORTANT',
  }
  expect(validObservation(o)).toBe(false)
  expect(validObservation({ ...o, note: '活动下降' })).toBe(true)
  expect(validObservation({ ...o, food: '', note: '活动下降' })).toBe(false)
})
