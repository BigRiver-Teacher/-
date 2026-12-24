import { it, expect } from 'vitest'
import { factors, scoreText, changeText, rulesText, type Factor } from './risk'
it('distinguishes a missing score from a known zero', () => {
  expect(scoreText({ grade: 'PENDING', score: null })).toBe('待评估')
  expect(scoreText({ grade: 'LOW', score: 0 })).toContain('0 分')
  expect(
    factors([
      { title: '步态', points: null },
      { title: '跌倒', points: 15 },
    ] as Factor[]),
  ).toBe('步态待补、跌倒 +15')
  expect(changeText(0)).toBe('持平')
  expect(changeText(null)).toBe('暂无对比')
  expect(changeText(-12)).toBe('↓ 12')
})
it('shows the configured weights and time windows', () => {
  const rule = rulesText({
    version: 'v2',
    shortDays: 21,
    longDays: 84,
    weights: [20, 35, 15, 15, 5, 10],
  })
  expect(rule[0].points).toBe('0 / 10 / 20')
  expect(rule[1].reason).toContain('21 天')
})
