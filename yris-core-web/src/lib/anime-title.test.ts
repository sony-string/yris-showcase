import { describe, expect, it } from 'vitest'
import { pickAnimeTitle } from '@/lib/anime-title'

describe('pickAnimeTitle', () => {
  it('표시 언어 값을 먼저 고른다', () => {
    const title = { ko: '진격의 거인', en: 'Attack on Titan' }

    expect(pickAnimeTitle(title, 'ko')).toBe('진격의 거인')
    expect(pickAnimeTitle(title, 'en')).toBe('Attack on Titan')
  })

  it('표시 언어 값이 없으면 다른 언어 값을 고른다', () => {
    expect(pickAnimeTitle({ ko: '예시 작품', en: null }, 'en')).toBe(
      '예시 작품',
    )
    expect(pickAnimeTitle({ ko: null, en: 'Example' }, 'ko')).toBe('Example')
  })

  it('빈 문자열은 없는 값으로 본다', () => {
    expect(pickAnimeTitle({ ko: '', en: 'Example' }, 'ko')).toBe('Example')
  })

  it('두 언어가 모두 없으면 null이다', () => {
    expect(pickAnimeTitle({ ko: null, en: '' }, 'ko')).toBeNull()
  })
})
