import { beforeEach, describe, expect, it } from 'vitest'
import {
  attachCoupangPlayTitles,
  clearCoupangPlayLink,
  detachCoupangPlayTitle,
  previewCoupangPlayTitles,
  refreshCoupangPlay,
  reportCoupangPlayRefreshFailure,
  setCoupangPlayLink,
} from '@/api/cowatch-titles'
import { ApiError } from '@/lib/fetch-client'
import {
  addTvingSceneMock,
  attachCoupangPlaySceneMock,
  resetCowatchTitleMocks,
} from './cowatch-title-handlers'
import { COUPANG_PLAY_JJK, fakeCoupangPlayCollected } from './netflix-extension'

/**
 * `/coupang-play-*` 목 일곱(cowatch-extension#66 계약서 §5.3) — dev·화면 테스트가 기대는 서버 흉내.
 * 시험 장면은 같이보기 작품 17 「주술회전」(1기 24화 4127~4150·2기 23화 4152~4174).
 */

const VERSION = '0.7.0'
const EP1 = '21d1ec6a-7c50-402e-acda-8bf722bf65af'

beforeEach(() => {
  resetCowatchTitleMocks()
  addTvingSceneMock()
})

async function slugOf(promise: Promise<unknown>) {
  try {
    await promise
  } catch (error) {
    if (error instanceof ApiError) return error.type
    throw error
  }
  return null
}

describe('/coupang-play-* 목', () => {
  it('미리보기는 쓰기 없이 2기 23화에 짝을 주고, 붙이기는 같은 짝을 쓰며 상태 행·링크·붙은 작품을 만든다', async () => {
    const titles = [
      {
        collected: fakeCoupangPlayCollected(COUPANG_PLAY_JJK),
        startCowatchEpisodeId: 4152,
      },
    ]
    const preview = await previewCoupangPlayTitles(17, {
      titles,
      extensionVersion: VERSION,
    })
    expect(preview.titles[0]).toMatchObject({
      coupangPlayTitleId: COUPANG_PLAY_JJK,
      title: '주술회전',
      titleMismatch: false,
      startCowatchEpisodeId: 4152,
      leftoverCount: 0,
      inUseSkipped: 0,
    })
    expect(preview.titles[0].pairs).toHaveLength(23)
    expect(preview.titles[0].pairs[0]).toStrictEqual({
      cowatchEpisodeId: 4152,
      videoId: EP1,
    })

    const attached = await attachCoupangPlayTitles(17, {
      titles,
      extensionVersion: VERSION,
    })
    expect(attached.summary.linked).toBe(23)
    expect(attached.coupangPlayEpisodeTitles[0]).toStrictEqual({
      videoId: EP1,
      title: '1. 회옥',
    })
    expect(
      attached.result.ottStatus.find((row) => row.provider === 'COUPANG_PLAY'),
    ).toMatchObject({ titleCount: 1, linkCount: 23, missing: true })
    expect(
      attached.result.ottTitles.find((row) => row.provider === 'COUPANG_PLAY'),
    ).toMatchObject({
      titleId: COUPANG_PLAY_JJK,
      foundBy: 'MANUAL',
      version: null,
      startCowatchEpisodeId: 4152,
    })
    const first = attached.result.episodes.find(
      (episode) => episode.cowatchEpisodeId === 4152,
    )
    expect(first?.links.at(-1)).toStrictEqual({
      provider: 'COUPANG_PLAY',
      videoId: EP1,
      titleId: COUPANG_PLAY_JJK,
      linkSource: 'AUTO',
      goneVideoId: null,
      runtimeSec: 1440,
    })

    expect(
      await slugOf(
        attachCoupangPlayTitles(17, { titles, extensionVersion: VERSION }),
      ),
    ).toBe('coupang-play-title-already-attached')
  })

  it('다시 수집은 목록에 없는 링크를 사라짐으로, 실패 보고는 쿠팡플레이 상태 행에만 남긴다', async () => {
    attachCoupangPlaySceneMock()
    const collected = fakeCoupangPlayCollected(COUPANG_PLAY_JJK)
    collected.episodes = collected.episodes.filter(
      (episode) => episode.videoId !== EP1,
    )
    const refreshed = await refreshCoupangPlay(17, {
      collected: [collected],
      extensionVersion: VERSION,
    })
    expect(refreshed.summary.gone).toStrictEqual([25])

    const reported = await reportCoupangPlayRefreshFailure(17, {
      code: 'coupang-play-unavailable',
      reason: null,
      coupangPlayTitleId: COUPANG_PLAY_JJK,
      extensionVersion: VERSION,
    })
    expect(reported.result.status).toBe('FAILED')
    expect(reported.result.ottStatus).toMatchObject([
      { provider: 'NETFLIX', lastError: null },
      { provider: 'TVING', lastError: null },
      {
        provider: 'COUPANG_PLAY',
        lastError: { stage: 'COUPANG_PLAY', code: 'coupang-play-unavailable' },
      },
    ])
    expect(
      await slugOf(
        reportCoupangPlayRefreshFailure(17, {
          code: 'coupang-play-input-rejected',
          reason: 'MOVIE',
          coupangPlayTitleId: COUPANG_PLAY_JJK,
          extensionVersion: VERSION,
        }),
      ),
    ).toBe('invalid-request')
  })

  it('직접 넣기·떼기와 작품 떼기', async () => {
    attachCoupangPlaySceneMock()
    await clearCoupangPlayLink(17, 4152)
    expect(
      await slugOf(
        setCoupangPlayLink(17, 4152, {
          videoId: EP1,
          ownerCoupangPlayTitleId: '00000000-0000-4000-8000-000000000999',
          runtimeSec: null,
          extensionVersion: VERSION,
        }),
      ),
    ).toBe('coupang-play-input-rejected')
    const set = await setCoupangPlayLink(17, 4152, {
      videoId: EP1,
      ownerCoupangPlayTitleId: COUPANG_PLAY_JJK,
      runtimeSec: null,
      extensionVersion: VERSION,
    })
    expect(
      set.result.episodes
        .find((episode) => episode.cowatchEpisodeId === 4152)
        ?.links.find((link) => link.provider === 'COUPANG_PLAY'),
    ).toMatchObject({ videoId: EP1, linkSource: 'MANUAL' })

    const detached = await detachCoupangPlayTitle(17, COUPANG_PLAY_JJK)
    expect(
      detached.result.ottStatus.find((row) => row.provider === 'COUPANG_PLAY'),
    ).toMatchObject({ titleCount: 0, linkCount: 0 })
    expect(await slugOf(detachCoupangPlayTitle(17, COUPANG_PLAY_JJK))).toBe(
      'coupang-play-title-not-attached',
    )
  })
})
