import { describe, expect, it } from 'vitest'
import { songLinkListSchema, songRowSchema } from './song-links'

/**
 * 스키마 체크포인트 (SPEC-FDH-141-web §7) — 전 필드 · 미지 열거값 · `songKey` 두 시점.
 */

const linkRow = {
  linkId: '1a4aeace-ada6-5f50-bd18-86724e24a0d2',
  platform: 'youtube',
  url: 'https://www.youtube.com/watch?v=4Vk0LItAhwI',
  matchScore: 7.5,
  status: 'candidate',
  lastVerifiedAt: '2026-08-30T17:35:45Z',
  verifyDueAt: '2026-09-20T17:35:45Z',
  verifyState: 'ok',
  platformDegraded: false,
}

const songRow = {
  animeId: 23,
  title: 'Memories',
  kind: 'ED',
  artist: 'Maki Otsuki',
  startOrdinal: 1,
  endOrdinal: 30,
  episodeRange: '1-30',
  provenance: 'collected',
  issue: null,
  actorName: null,
  songKey: '23:music-releases:memories',
  slots: {
    youtube: {
      links: [linkRow],
      pending: { commandType: 'song_link_confirm', url: null },
    },
    spotify: { links: [], pending: null },
  },
}

describe('songRowSchema', () => {
  it('곡 행·자리·링크 행의 전 필드를 받는다', () => {
    const parsed = songRowSchema.parse(songRow)
    expect(parsed.slots?.youtube.links[0].matchScore).toBe(7.5)
    expect(parsed.slots?.youtube.pending?.commandType).toBe('song_link_confirm')
    expect(parsed.slots?.spotify.links).toEqual([])
  })

  it('등록 실패 항목은 자리 없이 사유만 싣는다', () => {
    const parsed = songRowSchema.parse({
      ...songRow,
      title: 'Sailing Day',
      issue: 'music_range_unparsed',
      startOrdinal: null,
      endOrdinal: null,
      songKey: null,
      slots: null,
    })
    expect(parsed.issue).toBe('music_range_unparsed')
    expect(parsed.slots).toBeNull()
  })

  /** 어휘의 소유자는 계약이다 — 값이 하나 늘어도 목록이 파싱에서 죽지 않는다(ARCH §5). */
  it('미지 종류·상태·사유·재검증 상태값을 원값 그대로 통과시킨다', () => {
    const parsed = songRowSchema.parse({
      ...songRow,
      kind: 'character-song',
      issue: 'future-issue',
      slots: {
        youtube: {
          links: [{ ...linkRow, status: 'future-status', verifyState: '??' }],
          pending: null,
        },
        spotify: { links: [], pending: null },
      },
    })
    expect(parsed.kind).toBe('character-song')
    expect(parsed.slots?.youtube.links[0].status).toBe('future-status')
  })

  /** SD-8 반영 전·후 두 시점 — 반영 확인 후 필수로 조인다(§5 동결). */
  it('songKey는 값과 null 두 시점을 다 받는다', () => {
    expect(songRowSchema.parse(songRow).songKey).toBe(
      '23:music-releases:memories',
    )
    expect(
      songRowSchema.parse({ ...songRow, songKey: null }).songKey,
    ).toBeNull()
  })
})

describe('songLinkListSchema', () => {
  it('목록은 items 배열 한 겹이고 빈 목록도 선다', () => {
    expect(songLinkListSchema.parse({ items: [] }).items).toEqual([])
    expect(songLinkListSchema.parse({ items: [songRow] }).items).toHaveLength(1)
  })
})
