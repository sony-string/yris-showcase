import { describe, expect, it } from 'vitest'
import {
  CoupangPlayInputError,
  parseCoupangPlayEpisodeInput,
  parseCoupangPlayMovieInput,
  parseCoupangPlayTitleInput,
  requireCoupangPlayTitleId,
  requireCoupangPlayVideoId,
} from './coupang-play-input'

/** 쿠팡플레이 입력 읽기 (cowatch-extension#66 계약서 §2). */

const TITLE = '84b84af0-277f-4e7f-b936-11c5825c005d'
const EPISODE = '21d1ec6a-7c50-402e-acda-8bf722bf65af'

describe('작품 입력', () => {
  it.each([
    [TITLE, TITLE],
    [`  ${TITLE.toUpperCase()} `, TITLE],
    [`https://www.coupangplay.com/titles?titleId=${TITLE}`, TITLE],
    [`https://www.coupangplay.com/titles?titleId=${TITLE}&type=TVSHOW`, TITLE],
    [`coupangplay.com/titles?titleId=${TITLE}`, TITLE],
    [
      `https://www.coupangplay.com/play/${EPISODE}/episode?titleId=${EPISODE}&parentId=${TITLE}`,
      TITLE,
    ],
  ])('%s → 작품 ID', (raw, expected) => {
    expect(parseCoupangPlayTitleInput(raw)).toBe(expected)
  })

  it.each([
    '',
    'P001336142',
    `https://www.coupangplay.com/content/${TITLE}`,
    `https://www.coupangplay.com/play/${EPISODE}/episode`,
    `https://evil.example/titles?titleId=${TITLE}`,
    `https://www.coupangplay.com/titles?titleId=not-a-uuid`,
  ])('%s는 못 읽는다', (raw) => {
    expect(parseCoupangPlayTitleInput(raw)).toBeNull()
  })

  it('못 읽으면 CoupangPlayInputError(title)', () => {
    expect(() => requireCoupangPlayTitleId('x')).toThrow(CoupangPlayInputError)
    try {
      requireCoupangPlayTitleId('x')
    } catch (error) {
      expect((error as CoupangPlayInputError).target).toBe('title')
    }
  })
})

describe('회차 입력', () => {
  it.each([
    [EPISODE, EPISODE],
    [EPISODE.toUpperCase(), EPISODE],
    [`https://www.coupangplay.com/play/${EPISODE}/episode`, EPISODE],
    [`https://www.coupangplay.com/play/${EPISODE}`, EPISODE],
    [
      `www.coupangplay.com/play/${EPISODE}/episode?titleId=${EPISODE}&parentId=${TITLE}`,
      EPISODE,
    ],
  ])('%s → 회차 ID', (raw, expected) => {
    expect(parseCoupangPlayEpisodeInput(raw)).toBe(expected)
  })

  it.each([
    '',
    'E003278306',
    `https://www.coupangplay.com/titles?titleId=${TITLE}`,
    `https://www.tving.com/player/${EPISODE}`,
  ])('%s는 못 읽는다', (raw) => {
    expect(parseCoupangPlayEpisodeInput(raw)).toBeNull()
  })

  it('못 읽으면 CoupangPlayInputError(episode)', () => {
    expect(() => requireCoupangPlayVideoId('x')).toThrow(CoupangPlayInputError)
  })
})

describe('영화 입력 (계약서 §14)', () => {
  const MOVIE = 'f741cb7f-ad1a-4b25-94bb-f9d4eb7bd7a1'

  it.each([
    [MOVIE, MOVIE],
    [` ${MOVIE.toUpperCase()} `, MOVIE],
    [`https://www.coupangplay.com/titles?titleId=${MOVIE}&type=MOVIE`, MOVIE],
    [`coupangplay.com/titles/?titleId=${MOVIE}`, MOVIE],
    [`https://www.coupangplay.com/play/${MOVIE}/movie?order=0`, MOVIE],
    [`https://www.coupangplay.com/play/${MOVIE}/episode`, MOVIE],
  ])('%s → 영화 ID', (raw, expected) => {
    expect(parseCoupangPlayMovieInput(raw)).toBe(expected)
  })

  it.each([
    '',
    'M000369589',
    `https://www.coupangplay.com/titles?type=MOVIE`,
    `https://www.tving.com/contents/${MOVIE}`,
  ])('%s는 못 읽는다', (raw) => {
    expect(parseCoupangPlayMovieInput(raw)).toBeNull()
  })

  it('영화 작품은 작품 주소도 받고, TV 작품(회차)은 작품 주소를 막는다 — 못 읽으면 CoupangPlayInputError(movie)', () => {
    const titleUrl = `https://www.coupangplay.com/titles?titleId=${MOVIE}&type=MOVIE`
    expect(requireCoupangPlayVideoId(titleUrl, 'movie')).toBe(MOVIE)
    expect(() => requireCoupangPlayVideoId(titleUrl)).toThrow(
      CoupangPlayInputError,
    )
    try {
      requireCoupangPlayVideoId('x', 'movie')
    } catch (error) {
      expect((error as CoupangPlayInputError).target).toBe('movie')
    }
  })
})
