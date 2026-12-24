import { it, expect, vi } from 'vitest'
vi.mock('@/utils/request', () => ({ default: {} }))
import { countdown, epoch } from './api'
it('uses Shanghai time and the final fifth of the response window', () => {
  const r = { created: '2026-12-19 09:00:00', due: '2026-12-19 09:03:00' }
  const start = Date.parse('2026-12-19T01:00:00Z')
  expect(epoch(r.created)).toBe(start)
  expect(countdown(r, start + 144000).tone).toBe('')
  expect(countdown(r, start + 145000).tone).toBe('soon')
  expect(countdown(r, start + 180000).tone).toBe('late')
  expect(countdown({ created: r.created }, start).label).toContain('到达')
})
