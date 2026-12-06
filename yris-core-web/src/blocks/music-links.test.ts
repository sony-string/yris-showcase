import { describe, expect, it } from 'vitest'
import { linkKindOf } from '@/blocks/music-links'

/** SPEC-FDH-149-web §4 케이스 23~26 — 입력은 계약 description의 예시 URL과 같은 형태다. */
describe('삽입곡 링크 종류 판별 (SPEC-FDH-149-web §4)', () => {
  it('케이스 23 — YouTube 검색 URL은 search다', () => {
    expect(
      linkKindOf(
        'youtube',
        'https://www.youtube.com/results?search_query=YOASOBI+勇者',
      ),
    ).toBe('search')
  })

  it('케이스 24 — YouTube 승인 링크는 approved다', () => {
    expect(linkKindOf('youtube', 'https://youtu.be/9uS2m9v7bHk')).toBe(
      'approved',
    )
    expect(
      linkKindOf('youtube', 'https://www.youtube.com/watch?v=9uS2m9v7bHk'),
    ).toBe('approved')
  })

  it('케이스 25 — Spotify 검색 URL은 search다', () => {
    expect(
      linkKindOf('spotify', 'https://open.spotify.com/search/YOASOBI%20勇者'),
    ).toBe('search')
  })

  it('케이스 26 — Spotify 승인 링크는 approved다', () => {
    expect(
      linkKindOf(
        'spotify',
        'https://open.spotify.com/track/5ImLPnQ6q8CqKfQ3q9v6Yv',
      ),
    ).toBe('approved')
  })
})
