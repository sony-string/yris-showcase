import { beforeEach, describe, expect, it } from 'vitest'
import { ApiError } from '@/lib/fetch-client'
import { NetflixExtensionError } from '@/lib/netflix-extension'
import {
  cowatchTitleMockResponse,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import type {
  CowatchTitle,
  NetflixCollect,
  TmdbRefresh,
} from '@/schemas/cowatch-titles'
import {
  ReportedRefreshFailure,
  attachedCoupangPlayTitleIds,
  completedOutcome,
  formatElapsed,
  netflixFailedOutcome,
  outcomeLine,
  summarizeOutcomes,
  tmdbDoneOutcome,
  tmdbFailedOutcome,
} from './refresh-flow'

/**
 * 정기 갱신 결과 계산 (SPEC-FDH-230-web §4 케이스 176 · §5 정기 갱신 결과).
 *
 * #6·#11 응답과 두 `result`의 조합으로 칩·칩 수·「자세히」 행·링크 없는 회차 수를 셈한다.
 */

beforeEach(() => {
  resetCowatchTitleMocks()
})

/** 약사의 혼잣말(15)에 TMDB 49·50화가 새로 들어온 #6 응답. */
function tmdbWithNew(): TmdbRefresh {
  const base = cowatchTitleMockResponse(15)
  const extra = (number: number) => ({
    ...base.episodes[0],
    cowatchEpisodeId: 1000 + number,
    cumulativeNumber: number,
    episodeNumber: number,
    titleKo: `${number}화`,
  })
  return {
    result: { ...base, episodes: [...base.episodes, extra(49), extra(50)] },
    summary: { added: [49, 50], tmdbMissing: [], returned: [] },
  }
}

function linkEpisodes(
  title: CowatchTitle,
  links: Record<number, number>,
): CowatchTitle {
  return {
    ...title,
    episodes: title.episodes.map((episode) =>
      episode.cumulativeNumber in links
        ? {
            ...episode,
            netflixVideoId: links[episode.cumulativeNumber],
            netflixTitleId: 81735473,
            linkSource: 'AUTO',
            // 와이어 `links`의 NETFLIX 줄은 옛 칸과 같은 값이다(SPEC-FDH-409-admin §3.3).
            links: [
              {
                provider: 'NETFLIX',
                videoId: String(links[episode.cumulativeNumber]),
                titleId: '81735473',
                linkSource: 'AUTO',
                goneVideoId: null,
                runtimeSec: null,
              },
            ],
          }
        : episode,
    ),
  }
}

function netflixOf(result: CowatchTitle, linked: number): NetflixCollect {
  return {
    result,
    summary: { linked, gone: [], returned: [], leftover: 0, inUseSkipped: 0 },
    netflixEpisodeTitles: [{ netflixVideoId: 81736049, title: '넷플릭스 49' }],
  }
}

describe('케이스 176 — 정기 갱신 결과 계산', () => {
  it('늘어난 것이 있으면 완료 — 자세히 행은 이번 added ∪ 새로 링크 생긴 회차(통산 순), a·k를 센다', () => {
    const tmdb = tmdbWithNew()
    // 1화는 #6 뒤 비어 있다가 #11에서 링크가 생겼고, 49화는 새로 들어와 링크가 생겼다.
    const netflix = netflixOf(
      linkEpisodes(tmdb.result, { 1: 81736001, 49: 81736049 }),
      2,
    )
    const outcome = completedOutcome(tmdb, netflix)

    expect(outcome.kind).toBe('done')
    if (outcome.kind !== 'done') throw new Error('완료가 아니다')
    expect(outcome.added).toBe(2)
    expect(outcome.netflix).toStrictEqual({ kind: 'linked', newLinks: 2 })
    expect(outcome.tving).toBeNull()
    expect(outcome.details.map((row) => row.cumulativeNumber)).toStrictEqual([
      1, 49, 50,
    ])
    expect(outcome.details[1]).toStrictEqual({
      cumulativeNumber: 49,
      code: 'S1E49',
      tmdbTitle: '49화',
      netflixTitle: '넷플릭스 49',
      linkLabel: '자동',
      tvingTitle: null,
      tvingLinkLabel: null,
      coupangPlayTitle: null,
      coupangPlayLinkLabel: null,
    })
    expect(outcome.details[2]).toMatchObject({
      netflixTitle: null,
      linkLabel: null,
    })
    expect(outcome.detailLinked).toBe(2)
    expect(outcome.missingLinks).toBe(1)
    expect(outcome.result).toBe(netflix.result)
  })

  it('#6·#11 둘 다 늘지 않으면 변화 없음이다', () => {
    const base = cowatchTitleMockResponse(12)
    const outcome = completedOutcome(
      {
        result: base,
        summary: { added: [], tmdbMissing: [], returned: [] },
      },
      netflixOf(base, 0),
    )
    expect(outcome.kind).toBe('unchanged')
    expect(summarizeOutcomes([outcome])).toMatchObject({
      unchanged: 1,
      added: 0,
      netflixLinked: 0,
      tvingLinked: 0,
    })
  })

  it('붙은 넷플릭스 작품이 없으면 #6 결과만으로 — OTT 칩 없음, 링크 없는 회차는 #6 result로 센다', () => {
    const outcome = completedOutcome(tmdbWithNew(), null)
    expect(outcome).toMatchObject({
      kind: 'done',
      added: 2,
      netflix: null,
      tving: null,
      missingLinks: 2,
    })
  })

  it('#6 409 번호 겹침은 확인 필요, 그 밖 #6 실패는 실패와 TMDB 문구다', () => {
    const conflict = tmdbFailedOutcome(
      new ApiError(409, 'cowatch-episode-number-conflict', { conflicts: [] }),
    )
    expect(conflict).toStrictEqual({ kind: 'conflict' })
    expect(outcomeLine(conflict)).toBe(
      '번호가 겹쳐 아무것도 저장하지 않고 넷플릭스는 건너뛰었다',
    )

    const failed = tmdbFailedOutcome(new ApiError(502, 'tmdb-unavailable'))
    expect(outcomeLine(failed)).toBe(
      'TMDB 다시 받기 실패: TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다',
    )
  })

  it('넷플릭스 실패는 회차 +n · 넷플릭스 실패 — 보고한 실패는 짧은 사유와 보고 응답 result, 확장 실패는 확장 문구다', () => {
    const tmdb = tmdbWithNew()
    const reported = cowatchTitleMockResponse(15)
    const outcome = netflixFailedOutcome(
      tmdb,
      new ReportedRefreshFailure(
        new NetflixExtensionError('netflix-changed', null, 81735473),
        reported,
      ),
    )
    expect(outcome).toMatchObject({
      kind: 'ott-failed',
      added: 2,
      netflix: { kind: 'failed', reason: '페이지 구조 변경' },
      tving: null,
      result: reported,
    })
    expect(outcomeLine(outcome)).toBe(
      '넷플릭스 수집 실패: 페이지 구조 변경 · 기존 링크는 그대로',
    )
    expect(outcome).toMatchObject({ coupangPlay: null })

    const disabled = netflixFailedOutcome(
      tmdb,
      new NetflixExtensionError('extension-disabled'),
    )
    expect(outcomeLine(disabled)).toBe(
      '넷플릭스 수집 실패: 확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요 · 기존 링크는 그대로',
    )
    expect(disabled).toMatchObject({ result: tmdb.result })
  })

  it('요약은 칩별 수와 새 회차·OTT별 새 링크 합이다(실패 둘을 한 칩으로)', () => {
    const tmdb = tmdbWithNew()
    const done = completedOutcome(
      tmdb,
      netflixOf(linkEpisodes(tmdb.result, { 49: 81736049 }), 1),
    )
    const summary = summarizeOutcomes([
      done,
      { kind: 'conflict' },
      { kind: 'tmdb-failed', reason: 'x' },
      netflixFailedOutcome(tmdb, new NetflixExtensionError('disconnected')),
    ])
    expect(summary).toStrictEqual({
      done: 1,
      unchanged: 0,
      conflict: 1,
      failed: 2,
      added: 4,
      netflixLinked: 1,
      tvingLinked: 0,
      coupangPlayLinked: 0,
    })
  })

  it('쿠팡플레이 실패는 쿠팡플레이 칩·실패 줄이고 다른 OTT는 그대로다(cowatch-extension#66)', () => {
    const tmdb = tmdbWithNew()
    const reported = cowatchTitleMockResponse(15)
    const outcome = tmdbDoneOutcome(tmdb, null, null, {
      ok: false,
      error: new ReportedRefreshFailure(
        new NetflixExtensionError(
          'coupang-play-unavailable',
          null,
          null,
          null,
          '84b84af0-277f-4e7f-b936-11c5825c005d',
        ),
        reported,
      ),
    })
    expect(outcome).toMatchObject({
      kind: 'ott-failed',
      netflix: null,
      tving: null,
      coupangPlay: { kind: 'failed', reason: '쿠팡플레이 연결 실패' },
      result: reported,
    })
    expect(outcomeLine(outcome)).toBe(
      '쿠팡플레이 수집 실패: 쿠팡플레이 연결 실패 · 기존 링크는 그대로',
    )
  })

  it('걸린 시간은 「m분 s초」, 1분이 안 되면 「s초」다', () => {
    expect(formatElapsed(372_400)).toBe('6분 12초')
    expect(formatElapsed(12_900)).toBe('12초')
    expect(formatElapsed(-5)).toBe('0초')
  })
})

describe('쿠팡플레이 영화는 다시 수집 대상이 아니다 (계약서 §14)', () => {
  /** 붙은 쿠팡플레이 작품 하나를 얹은 응답 — 영화는 직접 넣기가 만든 행이다. */
  function withCoupangPlay(title: CowatchTitle, titleId: string): CowatchTitle {
    return {
      ...title,
      ottTitles: [
        ...title.ottTitles,
        {
          provider: 'COUPANG_PLAY',
          titleId,
          foundBy: 'MANUAL',
          version: null,
          bundleCode: null,
          startCowatchEpisodeId: null,
          titleMismatch: false,
          leftoverVideoIds: [],
        },
      ],
    }
  }

  it('쿠팡플레이 영화 링크가 있는 영화 작품의 다시 수집 대상은 비고, TV 작품은 붙은 작품 그대로다', () => {
    const movieId = 'f741cb7f-ad1a-4b25-94bb-f9d4eb7bd7a1'
    const showId = '84b84af0-277f-4e7f-b936-11c5825c005d'
    const movie = withCoupangPlay(cowatchTitleMockResponse(40), movieId)
    expect(movie.kind).toBe('MOVIE')
    expect(attachedCoupangPlayTitleIds(movie)).toStrictEqual([])

    const show = withCoupangPlay(cowatchTitleMockResponse(15), showId)
    expect(show.kind).toBe('TV')
    expect(attachedCoupangPlayTitleIds(show)).toStrictEqual([showId])
  })
})
