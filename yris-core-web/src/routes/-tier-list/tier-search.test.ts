import { describe, expect, it } from 'vitest'
import { matchesTierQuery } from './tier-search'

describe('미선정 칸 검색 맞음 판정', () => {
  it('「진격의거인」 · 「re제로」 · 「ㅈㄱㅇㄱㅇ」은 각각 진격의 거인 · Re: 제로부터 시작하는 이세계 생활 · 진격의 거인에 맞는다', () => {
    expect(matchesTierQuery('진격의 거인', '진격의거인')).toBe(true)
    expect(
      matchesTierQuery('Re: 제로부터 시작하는 이세계 생활', 're제로'),
    ).toBe(true)
    expect(matchesTierQuery('진격의 거인', 'ㅈㄱㅇㄱㅇ')).toBe(true)
  })

  it('한글 조합 중인 「진겨」는 진격의 거인에 맞는다', () => {
    expect(matchesTierQuery('진격의 거인', '진겨')).toBe(true)
    expect(matchesTierQuery('주술회전', '진겨')).toBe(false)
  })

  it('초성만인 검색어는 제목 초성에 들어 있을 때만 맞는다', () => {
    expect(matchesTierQuery('주술회전', 'ㅎㅈ')).toBe(true)
    expect(matchesTierQuery('주술회전', 'ㅈㄱ')).toBe(false)
    expect(matchesTierQuery('5등분의 신부', 'ㄷㅂ')).toBe(true)
  })

  it('대소문자를 가리지 않고, 맞지 않으면 거른다', () => {
    expect(matchesTierQuery('BANANA FISH', 'banana')).toBe(true)
    expect(matchesTierQuery('던전밥', '프리렌')).toBe(false)
  })

  it('검색어가 글자·숫자 없이 문장부호·띄어쓰기뿐이면 거르지 않는다', () => {
    expect(matchesTierQuery('던전밥', '  !? ')).toBe(true)
  })
})
