import { describe, expect, it } from 'vitest'
import {
  NetflixInputError,
  parseNetflixInput,
  requireNetflixId,
} from '@/lib/netflix-input'

/** 넷플릭스 입력 읽기 (SPEC-FDH-230-web §4 케이스 63b). */

describe('parseNetflixInput', () => {
  it.each([
    ['81726714', 81726714],
    [' https://www.netflix.com/kr/title/81726714?s=a ', 81726714],
    ['https://m.netflix.com/watch/81700026', 81700026],
    ['https://www.netflix.com/browse?jbv=81726714', 81726714],
    // 서버가 읽던 때의 입력(케이스 51)도 그대로 읽는다.
    [' 81726714 ', 81726714],
    ['https://www.netflix.com/watch/81700026?trackId=1', 81700026],
    ['netflix.com/title/81726714', 81726714],
    ['https://www.netflix.com/browse?foo=1&jbv=81726714', 81726714],
  ])('케이스 63b — 「%s」는 %d다', (input, id) => {
    expect(parseNetflixInput(input)).toBe(id)
  })

  it.each([
    'abc',
    'https://example.com/title/81726714',
    'https://notnetflix.com/title/81726714',
    '1234',
    '99999999999',
    'https://www.netflix.com/title/99999999999',
    'https://www.netflix.com/title/1234',
    '',
  ])('케이스 63b — 「%s」는 못 읽는다', (input) => {
    expect(parseNetflixInput(input)).toBeNull()
  })

  it('못 읽으면 requireNetflixId가 넷플릭스 입력 오류를 던진다', () => {
    expect(requireNetflixId('81726714')).toBe(81726714)
    expect(() => requireNetflixId('abc')).toThrow(NetflixInputError)
  })
})
