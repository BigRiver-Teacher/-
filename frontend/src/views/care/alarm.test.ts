import { available, labels } from './alarm'
import { it, expect } from 'vitest'
it('only allows approval when the server permits review', () => {
  expect(available('WAIT')).toEqual(['ACCEPT'])
  expect(available('REVIEW', false)).toEqual([])
  expect(available('REVIEW', true)).toEqual(['APPROVE', 'RETURN'])
  expect(available('CLOSED', true)).toEqual([])
  expect(available('other', true)).toEqual([])
})
it('provides Chinese labels for each permitted transition', () => {
  for (const state of ['WAIT', 'VERIFY', 'HANDLE', 'REVIEW', 'FOLLOW'])
    for (const action of available(state, true)) expect(labels[action]).toMatch(/[一-龥]/)
})
