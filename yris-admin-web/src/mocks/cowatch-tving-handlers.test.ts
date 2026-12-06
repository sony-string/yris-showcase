import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import {
  attachTvingTitles,
  clearTvingLink,
  detachTvingTitle,
  fetchCowatchHistoryPage,
  fetchCowatchTitle,
  fetchTvingConfig,
  previewTvingTitles,
  refreshTving,
  reportTvingRefreshFailure,
  setTvingLink,
} from '@/api/cowatch-titles'
import type { TvingTitleInput } from '@/api/cowatch-titles'
import { hasPlayableLink, linkOf } from '@/lib/cowatch-links'
import { ApiError } from '@/lib/fetch-client'
import {
  collectTvingTitle,
  fetchTvingBundle,
  probeNetflixExtension,
  resolveTvingVideo,
  searchTving,
  setNetflixExtensionConnect,
} from '@/lib/netflix-extension'
import {
  addTvingSceneMock,
  attachTvingMovieMock,
  attachTvingSceneMock,
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import {
  createFakeNetflixConnect,
  fakeTvingCollected,
} from '@/mocks/netflix-extension'
import { tvingConfigSchema } from '@/schemas/netflix-extension'

/**
 * TVING 목 경로 여덟·가짜 확장 (SPEC-FDH-409-admin W24, 서버 케이스 A3·A4·A8·A13·A17·A20·A21·A25·A33~A37
 * 흉내). 목은 서버 산식(§3.2~§3.5·§5.2)을 메모리로 흉내 내 dev 화면이 목만으로 끝까지 돈다.
 */

const VERSION = '0.4.0'

beforeEach(() => {
  resetCowatchTitleMocks()
  addTvingSceneMock()
})

afterEach(() => {
  setNetflixExtensionConnect(undefined)
})

function input(
  tvingTitleId: string,
  start: number | null,
  version: 'SUB' | 'DUB' = 'SUB',
): TvingTitleInput {
  return {
    collected: fakeTvingCollected(tvingTitleId),
    version,
    startCowatchEpisodeId: start,
  }
}

async function slugOf(promise: Promise<unknown>) {
  try {
    await promise
  } catch (error) {
    if (error instanceof ApiError) return { type: error.type, body: error.body }
    throw error
  }
  throw new Error('성공했다')
}

describe('W24 — /tving-* 목 여덟', () => {
  it('T1 설정은 규약 config 모양이다', async () => {
    const config = await fetchTvingConfig()
    expect(tvingConfigSchema.safeParse(config).success).toBe(true)
  })

  it('T2 미리보기(A3)는 회옥·옥절 4152~4156, 시부야 4157~4174, 빈 회차 47이고 쓰기가 없다', async () => {
    const preview = await previewTvingTitles(17, {
      titles: [input('P001733984', 4152), input('P001743574', null)],
      extensionVersion: VERSION,
    })
    expect(preview.emptyEpisodeCount).toBe(47)
    expect(
      preview.titles.map((row) => row.startCowatchEpisodeId),
    ).toStrictEqual([4152, 4157])
    expect(preview.titles[0].pairs.at(-1)).toStrictEqual({
      cowatchEpisodeId: 4156,
      videoId: 'E003951350',
    })
    expect(preview.titles[1].pairs).toHaveLength(18)
    expect(preview.titles[1].pairs.at(-1)?.cowatchEpisodeId).toBe(4174)
    expect(preview.titles.map((row) => row.leftoverCount)).toStrictEqual([0, 0])
    const title = await fetchCowatchTitle(17)
    expect(title.ottTitles.filter((row) => row.provider === 'TVING')).toEqual(
      [],
    )
  })

  it('T3 붙이기(A4)는 23칸 자동, 이력 tving_attach 두 줄(회옥·옥절 먼저), 길이는 링크 줄에 있다(A5)', async () => {
    const attached = await attachTvingTitles(17, {
      titles: [input('P001733984', 4152), input('P001743574', null)],
      extensionVersion: VERSION,
    })
    expect(attached.summary.linked).toBe(23)
    const tving = attached.result.ottTitles.filter(
      (row) => row.provider === 'TVING',
    )
    expect(
      tving.map((row) => [row.titleId, row.startCowatchEpisodeId]),
    ).toEqual([
      ['P001733984', 4152],
      ['P001743574', null],
    ])
    expect(tving[0]).toMatchObject({
      version: 'SUB',
      bundleCode: 'T100003269',
      foundBy: 'SEARCH',
    })
    const status = attached.result.ottStatus.find(
      (row) => row.provider === 'TVING',
    )
    expect(status).toMatchObject({
      titleCount: 2,
      linkCount: 23,
      missing: true,
    })
    const first = attached.result.episodes.find(
      (episode) => episode.cowatchEpisodeId === 4152,
    )
    expect(first && linkOf(first, 'TVING')).toMatchObject({
      videoId: 'E003937963',
      linkSource: 'AUTO',
      runtimeSec: 1436,
    })
    const history = await fetchCowatchHistoryPage({ titleId: 17, page: 1 })
    expect(
      history.items
        .filter((row) => row.action === 'cowatch_title.tving_attach')
        .map((row) => row.detail?.tvingTitleId),
    ).toStrictEqual(['P001743574', 'P001733984'])
  })

  it('T3 넘침(A8) — 1기를 4131부터 붙이면 회옥·옥절·시부야가 밀려 시부야 남는 회차 4다', async () => {
    const result = await attachTvingTitles(17, {
      titles: [
        input('P001336142', 4131),
        input('P001733984', 4152),
        input('P001743574', null),
      ],
      extensionVersion: VERSION,
    })
    expect(result.summary.leftover).toBe(4)
    const shibuya = result.result.ottTitles.find(
      (row) => row.titleId === 'P001743574',
    )
    expect(shibuya?.leftoverVideoIds).toHaveLength(4)
  })

  it('판·검사(A13·A14·A17·A20·A21) — 다른 판 409 version, 섞인 판·코드 형식 400, 영화 422 MOVIE, 이미 붙음 409', async () => {
    attachTvingSceneMock([['P001336142', 4127]])
    expect(
      await slugOf(
        previewTvingTitles(17, {
          titles: [input('P001733984', null, 'DUB')],
          extensionVersion: VERSION,
        }),
      ),
    ).toMatchObject({
      type: 'tving-version-conflict',
      body: { version: 'SUB' },
    })
    expect(
      (
        await slugOf(
          previewTvingTitles(17, {
            titles: [
              input('P001733984', null, 'SUB'),
              input('P001743574', null, 'DUB'),
            ],
            extensionVersion: VERSION,
          }),
        )
      ).type,
    ).toBe('invalid-request')
    const bad = input('P001733984', null)
    expect(
      (
        await slugOf(
          previewTvingTitles(17, {
            titles: [
              { ...bad, collected: { ...bad.collected, tvingTitleId: 'P1' } },
            ],
            extensionVersion: VERSION,
          }),
        )
      ).type,
    ).toBe('invalid-request')
    expect(
      await slugOf(
        attachTvingTitles(40, {
          titles: [input('P001733984', null)],
          extensionVersion: VERSION,
        }),
      ),
    ).toMatchObject({
      type: 'tving-input-rejected',
      body: { reason: 'MOVIE' },
    })
    expect(
      await slugOf(
        attachTvingTitles(17, {
          titles: [input('P001336142', null)],
          extensionVersion: VERSION,
        }),
      ),
    ).toMatchObject({
      type: 'tving-title-already-attached',
      body: { tvingTitleId: 'P001336142' },
    })
  })

  it('T4 다시 수집(A25) — 목록에서 빠지면 사라짐, 다시 오면 돌아옴이고 TVING 상태 행만 성공이다', async () => {
    attachTvingSceneMock()
    const lists = [
      fakeTvingCollected('P001336142'),
      fakeTvingCollected('P001733984'),
      fakeTvingCollected('P001743574'),
    ]
    const withoutLast = lists.map((one) =>
      one.tvingTitleId === 'P001743574'
        ? { ...one, episodes: one.episodes.slice(0, 17) }
        : one,
    )
    const gone = await refreshTving(17, {
      collected: withoutLast,
      extensionVersion: VERSION,
    })
    expect(gone.summary.gone).toStrictEqual([47])
    const last = gone.result.episodes.find(
      (episode) => episode.cowatchEpisodeId === 4174,
    )
    expect(last && linkOf(last, 'TVING')).toMatchObject({
      videoId: null,
      goneVideoId: 'E004200018',
      linkSource: null,
    })
    const back = await refreshTving(17, {
      collected: lists,
      extensionVersion: VERSION,
    })
    expect(back.summary.returned).toStrictEqual([47])
    expect(
      back.result.ottStatus.find((row) => row.provider === 'TVING'),
    ).toMatchObject({ linkCount: 47, missing: false, lastError: null })
  })

  it('T5 실패 보고(A33)는 TVING 상태 행에만 남고 넷플릭스·옛 lastError는 그대로이며, 안 붙은 작품은 400이다', async () => {
    attachTvingSceneMock()
    const reported = await reportTvingRefreshFailure(17, {
      code: 'tving-unavailable',
      reason: null,
      tvingTitleId: 'P001336142',
      extensionVersion: VERSION,
    })
    expect(reported.result.status).toBe('FAILED')
    expect(reported.result.lastError).toBeNull()
    expect(reported.result.ottStatus).toMatchObject([
      { provider: 'NETFLIX', lastError: null },
      {
        provider: 'TVING',
        lastError: { stage: 'TVING', code: 'tving-unavailable' },
      },
      // 쿠팡플레이 상태 행(cowatch-extension#66)은 붙은 작품이 없어 실패가 없다.
      { provider: 'COUPANG_PLAY', lastError: null },
    ])
    expect(
      (
        await slugOf(
          reportTvingRefreshFailure(17, {
            code: 'tving-input-rejected',
            reason: null,
            tvingTitleId: 'P001336142',
            extensionVersion: VERSION,
          }),
        )
      ).type,
    ).toBe('invalid-request')
    expect(
      (
        await slugOf(
          reportTvingRefreshFailure(17, {
            code: 'tving-unavailable',
            reason: null,
            tvingTitleId: 'P001781419',
            extensionVersion: VERSION,
          }),
        )
      ).type,
    ).toBe('invalid-request')
  })

  it('T6·T7 직접 넣기·떼기(A34~A36) — 빈 칸에 MANUAL, 다른 칸이 쓰면 409, 안 붙은 owner 422, 떼면 빈다', async () => {
    expect(
      await slugOf(
        setTvingLink(17, 4174, {
          videoId: 'E004200018',
          ownerTvingTitleId: 'P001743574',
          runtimeSec: 1440,
          openingSec: [0, 90],
          recapSec: null,
          extensionVersion: VERSION,
        }),
      ),
    ).toMatchObject({
      type: 'tving-input-rejected',
      body: { reason: 'NO_ATTACHED_TITLE' },
    })
    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      for (const episode of title.episodes) {
        if (episode.cowatchEpisodeId === 4174) episode.tving = null
      }
    })
    const set = await setTvingLink(17, 4174, {
      videoId: 'E004200018',
      ownerTvingTitleId: 'P001743574',
      runtimeSec: 1440,
      openingSec: [0, 90],
      recapSec: null,
      extensionVersion: VERSION,
    })
    const last = set.result.episodes.find(
      (episode) => episode.cowatchEpisodeId === 4174,
    )
    expect(last && hasPlayableLink(last, 'TVING')).toBe(true)
    expect(last && linkOf(last, 'TVING')).toMatchObject({
      linkSource: 'MANUAL',
      runtimeSec: 1440,
    })
    expect(
      (
        await slugOf(
          setTvingLink(17, 4173, {
            videoId: 'E004200018',
            ownerTvingTitleId: 'P001743574',
            runtimeSec: null,
            openingSec: null,
            recapSec: null,
            extensionVersion: VERSION,
          }),
        )
      ).type,
    ).toBe('tving-episode-in-use')
    const cleared = await clearTvingLink(17, 4174)
    const after = cleared.result.episodes.find(
      (episode) => episode.cowatchEpisodeId === 4174,
    )
    expect(after?.links.filter((row) => row.provider === 'TVING')).toEqual([])
    expect(
      await slugOf(
        setTvingLink(17, 4174, {
          videoId: 'E004300001',
          ownerTvingTitleId: 'P001781419',
          runtimeSec: null,
          openingSec: null,
          recapSec: null,
          extensionVersion: VERSION,
        }),
      ),
    ).toMatchObject({
      type: 'tving-input-rejected',
      body: { reason: 'OTHER_TITLE' },
    })
  })

  it('T8 작품 떼기(A37) — 출처 링크 줄을 지우고 이력 tving_detach, 안 붙은 작품 404, 코드 형식 400', async () => {
    attachTvingSceneMock()
    const detached = await detachTvingTitle(17, 'P001743574')
    expect(
      detached.result.ottStatus.find((row) => row.provider === 'TVING'),
    ).toMatchObject({ titleCount: 2, linkCount: 29 })
    const history = await fetchCowatchHistoryPage({ titleId: 17, page: 1 })
    expect(history.items[0]).toMatchObject({
      action: 'cowatch_title.tving_detach',
      detail: { tvingTitleId: 'P001743574', autoCount: 18, manualCount: 0 },
    })
    expect((await slugOf(detachTvingTitle(17, 'P001781419'))).type).toBe(
      'tving-title-not-attached',
    )
    expect((await slugOf(detachTvingTitle(17, 'P1'))).type).toBe(
      'invalid-request',
    )
  })
})

describe('W24 — 영화 목(서버 A54~A60 흉내, SD-40·SD-41)', () => {
  const PONYO = 40
  const EPISODE = 601

  function movieLink(
    videoId: string,
    extra: Partial<Parameters<typeof setTvingLink>[2]> = {},
  ) {
    return setTvingLink(PONYO, EPISODE, {
      videoId,
      ownerTvingTitleId: videoId,
      runtimeSec: 4334,
      openingSec: null,
      recapSec: null,
      version: 'SUB',
      extensionVersion: VERSION,
      ...extra,
    })
  }

  const tvingRows = (result: { ottTitles: { provider: string }[] }) =>
    result.ottTitles.filter((row) => row.provider === 'TVING')

  it('A54 — 영화 첫 직접 넣기는 영화 코드 행(MANUAL·판)과 직접 링크를 만들고 이력은 tving_attach → link_set이다', async () => {
    const { result } = await movieLink('M000369589')

    expect(tvingRows(result)).toStrictEqual([
      expect.objectContaining({
        titleId: 'M000369589',
        foundBy: 'MANUAL',
        version: 'SUB',
        bundleCode: null,
      }),
    ])
    expect(linkOf(result.episodes[0], 'TVING')).toMatchObject({
      videoId: 'M000369589',
      titleId: 'M000369589',
      linkSource: 'MANUAL',
      runtimeSec: 4334,
    })
    const history = await fetchCowatchHistoryPage({ titleId: PONYO, page: 1 })
    expect(history.items.slice(0, 2).map((row) => row.action)).toStrictEqual([
      'cowatch_title.link_set',
      'cowatch_title.tving_attach',
    ])
    expect(history.items[1].detail).toMatchObject({
      tvingTitleId: 'M000369589',
      version: 'SUB',
      bundleCode: null,
      startCowatchEpisodeId: null,
      linked: 0,
    })
  })

  it('A55·A56 — 영화는 M 코드·같은 owner·판 필수(옛 짧은 코드도 받음), TV 작품은 M 코드·판이면 400이다', async () => {
    for (const extra of [
      { videoId: 'E004200018', ownerTvingTitleId: 'E004200018' },
      { ownerTvingTitleId: 'M000369590' },
      { ownerTvingTitleId: null },
      { version: undefined },
      { videoId: 'M0000000001', ownerTvingTitleId: 'M0000000001' },
    ]) {
      expect((await slugOf(movieLink('M000369589', extra))).type).toBe(
        'invalid-request',
      )
    }
    const short = await movieLink('M38433')
    expect(linkOf(short.result.episodes[0], 'TVING')?.videoId).toBe('M38433')

    attachTvingSceneMock()
    patchCowatchTitleMock(17, (title) => {
      for (const episode of title.episodes) {
        if (episode.cowatchEpisodeId === 4174) episode.tving = null
      }
    })
    const tv = (extra: Partial<Parameters<typeof setTvingLink>[2]>) =>
      setTvingLink(17, 4174, {
        videoId: 'E004200018',
        ownerTvingTitleId: 'P001743574',
        runtimeSec: null,
        openingSec: null,
        recapSec: null,
        extensionVersion: VERSION,
        ...extra,
      })
    expect(
      (
        await slugOf(
          tv({ videoId: 'M000369589', ownerTvingTitleId: 'M000369589' }),
        )
      ).type,
    ).toBe('invalid-request')
    expect((await slugOf(tv({ version: 'SUB' }))).type).toBe('invalid-request')
  })

  it('A57 — 같은 영화를 다시 넣으면 링크만(판은 그대로), 다른 영화는 422 OTHER_TITLE이다', async () => {
    attachTvingMovieMock(PONYO, 'M000369589', 'SUB')
    patchCowatchTitleMock(PONYO, (title) => {
      title.episodes[0].tving = null
    })

    const again = await movieLink('M000369589', { version: 'DUB' })
    expect(tvingRows(again.result)).toStrictEqual([
      expect.objectContaining({ titleId: 'M000369589', version: 'SUB' }),
    ])
    expect(hasPlayableLink(again.result.episodes[0], 'TVING')).toBe(true)
    expect(await slugOf(movieLink('M000300001'))).toMatchObject({
      type: 'tving-input-rejected',
      body: { reason: 'OTHER_TITLE', tvingTitleId: null },
    })
  })

  it('A58 — 영화 링크 지우기(T7)는 붙은 영화 행도 떼고 이력은 link_clear → tving_detach다', async () => {
    attachTvingMovieMock(PONYO, 'M000369589')

    const { result } = await clearTvingLink(PONYO, EPISODE)

    expect(tvingRows(result)).toStrictEqual([])
    expect(linkOf(result.episodes[0], 'TVING')).toBeNull()
    expect(
      result.ottStatus.find((row) => row.provider === 'TVING'),
    ).toMatchObject({ titleCount: 0, linkCount: 0 })
    const history = await fetchCowatchHistoryPage({ titleId: PONYO, page: 1 })
    expect(history.items.slice(0, 2).map((row) => row.action)).toStrictEqual([
      'cowatch_title.tving_detach',
      'cowatch_title.link_clear',
    ])
  })

  it('A59·A60 — 영화의 T4·T5는 422 MOVIE, T8은 영화 작품에서만 M 경로를 받는다', async () => {
    attachTvingMovieMock(PONYO, 'M000369589')

    expect(
      await slugOf(
        refreshTving(PONYO, {
          collected: [fakeTvingCollected('P001336142')],
          extensionVersion: VERSION,
        }),
      ),
    ).toMatchObject({ type: 'tving-input-rejected', body: { reason: 'MOVIE' } })
    expect(
      await slugOf(
        reportTvingRefreshFailure(PONYO, {
          code: 'collect-timeout',
          reason: null,
          tvingTitleId: null,
          extensionVersion: VERSION,
        }),
      ),
    ).toMatchObject({ type: 'tving-input-rejected', body: { reason: 'MOVIE' } })

    attachTvingSceneMock()
    expect((await slugOf(detachTvingTitle(17, 'M000369589'))).type).toBe(
      'invalid-request',
    )
    const detached = await detachTvingTitle(PONYO, 'M000369589')
    expect(tvingRows(detached.result)).toStrictEqual([])
    expect(linkOf(detached.result.episodes[0], 'TVING')).toBeNull()
  })
})

describe('W24 — dev 가짜 확장의 TVING 세계', () => {
  it('포트 래퍼로 hello·tving-search·tving-bundle·tving-collect·tving-resolve가 한 바퀴 돈다', async () => {
    setNetflixExtensionConnect(createFakeNetflixConnect(0))
    const config = await fetchTvingConfig()

    await expect(probeNetflixExtension()).resolves.toStrictEqual({
      status: 'ready',
      version: '0.7.0',
    })
    const results = await searchTving('주술회전', config)
    expect(results.map((row) => row.tvingTitleId)).toStrictEqual([
      'P001336142',
      'P001733984',
      'P001743574',
      'P001781419',
    ])
    expect(await searchTving('원피스', config)).toStrictEqual([])
    const bundle = await fetchTvingBundle('P001336142', config)
    expect(bundle.bundleCode).toBe('T100003269')
    // 묶음 차례·이름은 실측(11-04) 그대로, 회차 수 칸은 없어 늘 null이다.
    expect(
      bundle.titles.map((row) => [row.tvingTitleId, row.seasonNo, row.title]),
    ).toStrictEqual([
      ['P001336142', 1, '주술회전'],
      ['P001733984', 2, '주술회전 2기 : 회옥 · 옥절'],
      ['P001743574', 2, '주술회전 2기 : 시부야 사변'],
      ['P001781419', 3, '주술회전 3기: 사멸회유 전편'],
    ])
    expect(bundle.titles.map((row) => row.episodeCount)).toStrictEqual([
      null,
      null,
      null,
      null,
    ])
    const collected = await collectTvingTitle('P001336142', config)
    expect(collected.episodes).toHaveLength(24)
    // 회차 목록에 구간 칸이 없다(작업 0 실측(11-04)) — 구간은 늘 null이다.
    expect(collected.episodes[0]).toMatchObject({
      videoId: 'E003278306',
      runtimeSec: 1446,
      openingSec: null,
      recapSec: null,
    })
    expect(
      collected.episodes.every(
        (episode) => episode.openingSec === null && episode.recapSec === null,
      ),
    ).toBe(true)
    const kaigyoku = await collectTvingTitle('P001733984', config)
    expect(
      kaigyoku.episodes.map((episode) => [episode.videoId, episode.runtimeSec]),
    ).toStrictEqual([
      ['E003937963', 1436],
      ['E003940997', 1436],
      ['E003944589', 1436],
      ['E003947784', 1436],
      ['E003951350', 1436],
    ])
    await expect(
      resolveTvingVideo('E004200018', config),
    ).resolves.toStrictEqual({
      tvingTitleId: 'P001743574',
      runtimeSec: 1440,
      openingSec: null,
      recapSec: null,
      version: null,
    })
    await expect(resolveTvingVideo('E999999999', config)).rejects.toMatchObject(
      { code: 'tving-input-rejected', reason: 'NOT_FOUND' },
    )
    // 영화(규약 4, X18) — 작품 코드가 곧 영화 코드이고 판이 있다. 옛 영화의 짧은 코드도 같다.
    await expect(
      resolveTvingVideo('M000369589', config),
    ).resolves.toStrictEqual({
      tvingTitleId: 'M000369589',
      runtimeSec: 4334,
      openingSec: null,
      recapSec: null,
      version: 'SUB',
    })
    await expect(resolveTvingVideo('M38433', config)).resolves.toMatchObject({
      tvingTitleId: 'M38433',
      version: 'SUB',
    })
    await expect(
      resolveTvingVideo('M000300002', config),
    ).resolves.toMatchObject({ tvingTitleId: 'M000300002', version: 'DUB' })
  })
})
