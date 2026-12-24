import { expect, it } from 'vitest'
import { statusText, statusTagType } from './statusText'

it.each(['urgent','HIGH','CrItIcAl'])('keeps %s urgent', value => {
  expect(statusText(value, 'alertLevel')).toBe('紧急')
  expect(statusTagType(value, 'alertLevel')).toBe('danger')
})
it('keeps other alert levels distinct from task priority', () => {
  expect(['medium','Important','low','normal','unknown'].map(v => statusText(v,'alertLevel')))
    .toEqual(['重要','重要','普通','普通','等级未知'])
})
