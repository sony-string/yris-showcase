import { describe, expect, it } from 'vitest'
import {
  gaLinkProvider,
  hasLink,
  OTT_PROVIDERS,
  ottContext,
  ottFromSearchParam,
  ottSearchParam,
  ottsWithLinks,
  roomOtt,
  runtimeOf,
} from '@/lib/cowatch-ott'
import {
  cowatchEpisodeSchema,
  cowatchTitleDetailSchema,
} from '@/schemas/cowatch'
import {
  titleA1N,
  titleJ,
  titleJ2,
  titleJLegacy,
  titleN0,
} from '@/test/cowatch/tving-fixtures'
import { titleJC, titleJC2 } from '@/test/cowatch/coupang-play-fixtures'

/**
 * 같이보기 OTT 도우미와 회차 링크 받기(SPEC-FDH-409-web §3.2·§3.3, §4 케이스 1~4).
 */

function parsedJ() {
  return cowatchTitleDetailSchema.parse(titleJ())
}

function firstEpisodeOf(detail: ReturnType<typeof parsedJ>, season = 0) {
  const episode = detail.seasons[season]?.episodes[0]
  if (episode === undefined) throw new Error('회차가 없다')
  return episode
}

describe('회차 links 받기', () => {
  // 케이스 1
  it('J 시즌 1 1화 상세의 links는 NETFLIX(1,560)·TVING(1,446) 두 개이고 videoId·url은 출력에 없다', () => {
    const episode = firstEpisodeOf(parsedJ())

    expect(episode.links).toStrictEqual([
      { provider: 'NETFLIX', runtimeSec: 1_560 },
      { provider: 'TVING', runtimeSec: 1_446 },
    ])
    expect(JSON.stringify(episode.links)).not.toMatch(/videoId|url/)
  })

  // 케이스 2
  it('작품 조회 회차에 links가 없으면 urlStatus가 OK인 회차에 넷플릭스 링크 하나를 만들어 씀 — JL 1화 / 2화', () => {
    const detail = cowatchTitleDetailSchema.parse(titleJLegacy())
    const [first, second] = detail.seasons[0]?.episodes ?? []

    expect(first?.links).toStrictEqual([
      { provider: 'NETFLIX', runtimeSec: 1_560 },
    ])
    expect(second?.links).toStrictEqual([])
  })

  // 케이스 3
  it('옛 칸(netflixVideoId 등)이 없으면 parse를 통과시키고 회차를 고를 수 있다', () => {
    const episode = cowatchEpisodeSchema.parse({
      cowatchEpisodeId: 5101,
      episodeId: null,
      number: 1,
      links: [
        {
          provider: 'TVING',
          videoId: 'E003275101',
          url: 'https://www.tving.com/player/E003275101',
          runtimeSec: 1_436,
          openingSec: [0, 11],
          recapSec: null,
        },
      ],
    })

    expect(episode.links).toStrictEqual([
      { provider: 'TVING', runtimeSec: 1_436 },
    ])
    expect(episode.runtimeSec).toBeNull()
    expect(hasLink(episode, 'TVING')).toBe(true)
    expect(runtimeOf(episode, 'TVING')).toBe(1_436)
  })

  it('링크 길이가 null이면 회차 runtimeSec로, 둘 다 없으면 null이다', () => {
    const episode = cowatchEpisodeSchema.parse({
      cowatchEpisodeId: 2303,
      episodeId: null,
      number: 3,
      runtimeSec: 1_440,
      links: [{ provider: 'NETFLIX', videoId: '82000103', url: 'x' }],
    })
    expect(runtimeOf(episode, 'NETFLIX')).toBe(1_440)
    expect(runtimeOf({ links: [], runtimeSec: null }, 'NETFLIX')).toBeNull()
  })

  it('links에 모르는 OTT가 있으면 카드·거르기에서 셈하지 않는다', () => {
    const episode = cowatchEpisodeSchema.parse({
      cowatchEpisodeId: 1,
      episodeId: null,
      number: 1,
      runtimeSec: null,
      links: [{ provider: 'WAVVE', runtimeSec: 1_400 }],
    })
    expect(hasLink(episode, 'NETFLIX')).toBe(false)
    expect(hasLink(episode, 'TVING')).toBe(false)
  })
})

describe('ottsWithLinks', () => {
  it('링크 있는 회차가 하나라도 있는 OTT를 넷플릭스 → TVING 순서로 준다', () => {
    expect(ottsWithLinks(parsedJ())).toStrictEqual(['NETFLIX', 'TVING'])
    expect(
      ottsWithLinks(cowatchTitleDetailSchema.parse(titleA1N())),
    ).toStrictEqual(['NETFLIX'])
    expect(
      ottsWithLinks(cowatchTitleDetailSchema.parse(titleJ2())),
    ).toStrictEqual(['TVING'])
    expect(
      ottsWithLinks(cowatchTitleDetailSchema.parse(titleN0())),
    ).toStrictEqual([])
  })

  it('쿠팡플레이 링크가 있으면 넷플릭스 → TVING → 쿠팡플레이 순서로 준다(cowatch-extension#66)', () => {
    expect(OTT_PROVIDERS).toStrictEqual(['NETFLIX', 'TVING', 'COUPANG_PLAY'])
    expect(
      ottsWithLinks(cowatchTitleDetailSchema.parse(titleJC())),
    ).toStrictEqual(['NETFLIX', 'TVING', 'COUPANG_PLAY'])
    expect(
      ottsWithLinks(cowatchTitleDetailSchema.parse(titleJC2())),
    ).toStrictEqual(['COUPANG_PLAY'])
  })

  it('쿠팡플레이 회차 links는 provider·길이만 남고 videoId·url은 출력에 없다', () => {
    const detail = cowatchTitleDetailSchema.parse(titleJC2())
    const episode = detail.seasons[0]?.episodes[0]

    expect(episode?.links).toStrictEqual([
      { provider: 'COUPANG_PLAY', runtimeSec: 1_440 },
    ])
    expect(JSON.stringify(episode?.links)).not.toMatch(/videoId|url/)
  })
})

describe('roomOtt', () => {
  // 케이스 4
  it.each([
    ['키 없음', undefined, 'NETFLIX'],
    ['null', null, 'NETFLIX'],
    ['"TVING"', 'TVING', 'TVING'],
    ['"COUPANG_PLAY"', 'COUPANG_PLAY', 'COUPANG_PLAY'],
    ['"WAVVE"', 'WAVVE', null],
  ] as const)(
    '방·편성의 provider가 %s이면 %s로 본다',
    (_label, raw, expected) => {
      expect(roomOtt(raw)).toBe(expected)
    },
  )
})

describe('문구 context·방문 분석 값', () => {
  it('OTT가 든 문장은 OTT context로, 모르는 OTT면 기본(두 이름) 문장이다', () => {
    expect(ottContext('NETFLIX')).toBe('NETFLIX')
    expect(ottContext('TVING')).toBe('TVING')
    expect(ottContext('COUPANG_PLAY')).toBe('COUPANG_PLAY')
    expect(ottContext(null)).toBeUndefined()
  })

  it('link_provider는 netflix·tving·coupang_play이고 모르는 OTT면 칸을 뺀다', () => {
    expect(gaLinkProvider('NETFLIX')).toBe('netflix')
    expect(gaLinkProvider('TVING')).toBe('tving')
    expect(gaLinkProvider('COUPANG_PLAY')).toBe('coupang_play')
    expect(gaLinkProvider(null)).toBeUndefined()
  })

  it('설치 안내 ott 인자는 TVING이면 tving, 쿠팡플레이면 coupang-play이고 넷플릭스·모름은 싣지 않으며 거꾸로도 읽힌다', () => {
    expect(ottSearchParam('TVING')).toBe('tving')
    expect(ottSearchParam('COUPANG_PLAY')).toBe('coupang-play')
    expect(ottSearchParam('NETFLIX')).toBeUndefined()
    expect(ottSearchParam(null)).toBeUndefined()
    expect(ottFromSearchParam('tving')).toBe('TVING')
    expect(ottFromSearchParam('coupang-play')).toBe('COUPANG_PLAY')
    expect(ottFromSearchParam(undefined)).toBeNull()
  })
})
