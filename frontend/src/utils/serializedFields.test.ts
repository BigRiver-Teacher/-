import { describe, expect, it } from 'vitest'
import { formatDateTime, parseJsonArray } from './serializedFields'

describe('serialized field helpers', () => {
  it('parses JSON arrays and falls back to an empty array for invalid or non-array data', () => {
    expect(parseJsonArray('[1,2]')).toEqual([1, 2])
    expect(parseJsonArray([{ id: 3 }])).toEqual([{ id: 3 }])
    expect(parseJsonArray('{"id":3}')).toEqual([])
    expect(parseJsonArray('invalid')).toEqual([])
    expect(parseJsonArray(null)).toEqual([])
  })

  it('formats date-time values and preserves the existing empty fallback', () => {
    expect(formatDateTime('2026-12-18T09:30:00')).toBe('2026-12-18 09:30:00')
    expect(formatDateTime(null)).toBe('')
    expect(formatDateTime(0)).toBe('')
  })
})
