import { beforeEach, describe, expect, it } from 'vitest'
import { fetchAnimeHeader, fetchAnimeSearch } from '@/api/anime'
import {
  addEpisode,
  attachNetflixTitle,
  clearNetflixLink,
  createCowatchTitle,
  deleteEpisode,
  fetchTmdbEpisodeGroups,
  setTmdbEpisodeGroup,
  updateEpisodeNumber,
  deleteCowatchBanner,
  deleteCowatchCover,
  deleteCowatchTitle,
  detachNetflixTitle,
  fetchCowatchHistoryPage,
  fetchCowatchTitle,
  fetchCowatchTitlePage,
  fetchLinkSuggestions,
  fetchNetflixCandidates,
  fetchNetflixConfig,
  fetchRefreshTargets,
  fetchTmdbBackdrops,
  fetchTmdbCandidates,
  fetchTmdbPreview,
  previewNetflixTitle,
  refreshNetflix,
  refreshTmdb,
  reportNetflixRefreshFailure,
  saveEpisodeLinks,
  setAutoRefresh,
  setNetflixLink,
  setPublication,
  updateRuntime,
  uploadCowatchBanner,
  uploadCowatchCover,
} from '@/api/cowatch-titles'
import { ApiError } from '@/lib/fetch-client'
import {
  patchCowatchTitleMock,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { fakeCollectedTitle } from '@/mocks/netflix-extension'
import { fetchTmdbImage } from '@/components/poster/tmdb-image'

const VERSION = '0.1.0'

/**
 * 목과 스키마 (SPEC-FDH-230-web §4 케이스 118).
 *
 * `fetch*`·쓰기 함수가 `schema.parse`를 거치므로 32개 경로의 목 응답이 여기서 전부 계약을 지난다.
 * 작품 조회 한 칸이 스키마와 어긋나면 작품 화면 전체가 영역 오류가 된다(web §8) — 그 그물이 이
 * 파일이다. 픽스처 숫자(프리렌 36 / 38 등)도 SPEC-265 예시와 같은지 함께 본다.
 */

beforeEach(() => {
  resetCowatchTitleMocks()
})

describe('조회 목', () => {
  it('목록은 최근 추가 순 여섯 작품이고 프리렌은 36 / 38 · 38 / 38 · 연결 38이다', async () => {
    const page = await fetchCowatchTitlePage({ page: 1 })

    expect(page.totalCount).toBe(6)
    expect(page.items.map((row) => row.titleKo)).toStrictEqual([
      '약사의 혼잣말',
      '전생 귀족, 감정 스킬로 성공하다',
      '리틀 위치 아카데미아',
      '코타로는 1인 가구',
      '장송의 프리렌',
      '벼랑 위의 포뇨',
    ])
    const frieren = page.items.find((row) => row.cowatchTitleId === 12)
    expect(frieren).toMatchObject({
      tmdbId: 209867,
      kind: 'TV',
      status: 'INCOMPLETE',
      published: true,
      episodeCount: 38,
      linkCount: 36,
      runtimeCount: 38,
      animeLink: { animeId: 3, linkedCount: 38 },
      netflixFoundBy: ['WIKIDATA'],
    })
  })

  it('작품 조회는 25화 사라짐·26화 빈 칸이고 회차 번호가 501~538이다', async () => {
    const title = await fetchCowatchTitle(12)

    expect(title.episodes.map((row) => row.cowatchEpisodeId)).toStrictEqual(
      Array.from({ length: 38 }, (_, index) => 501 + index),
    )
    expect(title.episodes[0]).toMatchObject({
      netflixVideoId: 81700001,
      runtimeSec: 1680,
      runtimeSource: 'TMDB',
      episodeId: 4103,
    })
    expect(title.episodes[24]).toMatchObject({
      netflixVideoId: null,
      goneVideoId: 81700025,
      netflixTitleId: 81726714,
      linkSource: null,
    })
    expect(title.episodes[25]).toMatchObject({
      netflixVideoId: null,
      goneVideoId: null,
      netflixTitleId: null,
    })
  })

  it('리터럴 경로가 작품 번호 경로보다 먼저 일치한다', async () => {
    await expect(fetchCowatchHistoryPage({ page: 1 })).resolves.toMatchObject({
      page: 1,
    })
    await expect(fetchNetflixConfig()).resolves.toStrictEqual({
      videosQueryId: '11111111-2222-3333-4444-555555555555',
      videosQueryVersion: 1,
    })
    await expect(fetchTmdbCandidates('프리렌')).resolves.toMatchObject({
      items: [{ tmdbId: 209867, savedCowatchTitleId: 12 }],
    })
    await expect(fetchTmdbPreview(209867, 'TV')).resolves.toMatchObject({
      specialsSkipped: 26,
    })
  })

  it('영화 작품 40은 포뇨 한 회차(601 · 6,120초)이고 짝은 70106454다', async () => {
    const title = await fetchCowatchTitle(40)

    expect(title).toMatchObject({
      tmdbId: 12429,
      kind: 'MOVIE',
      titleKo: '벼랑 위의 포뇨',
      netflixTitles: [],
    })
    expect(title.episodes).toHaveLength(1)
    expect(title.episodes[0]).toMatchObject({
      cowatchEpisodeId: 601,
      cumulativeNumber: 1,
      seasonNumber: 1,
      episodeNumber: 1,
      tmdbRuntimeMin: 100,
      runtimeSec: 6120,
    })
    await expect(fetchNetflixCandidates(40)).resolves.toStrictEqual({
      netflixTitleIds: [70106454],
      wikidataStatus: 'OK',
    })
  })

  it('후보 「포뇨」는 영화·TV를 섞어 주고 저장 여부는 종류별이다', async () => {
    const { items } = await fetchTmdbCandidates('포뇨')

    expect(items.map((item) => [item.kind, item.tmdbId])).toStrictEqual([
      ['MOVIE', 12429],
      ['TV', 12429],
    ])
    expect(items[0]).toMatchObject({
      firstAirDate: '2008-07-19',
      netflixTitleIds: [70106454],
      savedCowatchTitleId: 40,
    })
    expect(items[1].savedCowatchTitleId).toBeNull()
    await expect(
      fetchTmdbCandidates('https://www.themoviedb.org/movie/12429-ponyo'),
    ).resolves.toMatchObject({ items: [{ kind: 'MOVIE', tmdbId: 12429 }] })
    await expect(fetchTmdbPreview(12429, 'MOVIE')).resolves.toMatchObject({
      episodes: [{ cumulativeNumber: 1, runtimeSec: 6120 }],
      specialsSkipped: 0,
    })
  })

  it('TMDB 배경(#27)은 셋이고 첫 장이 3840×2160, 이미지 CDN은 JPEG를 준다', async () => {
    const { backdrops } = await fetchTmdbBackdrops(12)

    expect(backdrops).toHaveLength(3)
    expect(backdrops[0]).toStrictEqual({
      filePath: '/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg',
      width: 3840,
      height: 2160,
      imageUrl:
        'https://image.tmdb.org/t/p/original/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg',
      thumbnailUrl:
        'https://image.tmdb.org/t/p/w300/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg',
    })
    const file = await fetchTmdbImage(backdrops[0])
    expect(file.name).toBe('rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg')
    expect(file.type).toBe('image/jpeg')
    expect(file.size).toBeGreaterThan(0)
    await expect(fetchTmdbBackdrops(999)).rejects.toMatchObject({
      status: 404,
      type: 'cowatch-title-not-found',
    })
  })

  it('Wikidata·연결안 조회가 계약을 지난다', async () => {
    await expect(fetchNetflixCandidates(12)).resolves.toStrictEqual({
      netflixTitleIds: [81726714],
      wikidataStatus: 'OK',
    })
    const suggestions = await fetchLinkSuggestions(12, 3)
    expect(suggestions.rows).toHaveLength(38)
    expect(suggestions.rows[0]).toMatchObject({
      episodeId: 4103,
      suggestedCowatchEpisodeId: 501,
      currentCowatchEpisodeId: 501,
    })
  })
})

describe('쓰기 목', () => {
  it('작품 추가·다시 받기·러닝타임 쓰기가 계약을 지나고 상태를 실제로 고친다', async () => {
    const created = await createCowatchTitle(229110, 'TV')
    expect(created.result.episodes).toHaveLength(12)
    const id = created.result.cowatchTitleId

    await expect(refreshTmdb(id)).resolves.toMatchObject({
      summary: { added: [], tmdbMissing: [], returned: [] },
    })
    const updated = await updateRuntime(
      id,
      created.result.episodes[0].cowatchEpisodeId,
      1700,
    )
    expect(updated.result.episodes[0]).toMatchObject({
      runtimeSec: 1700,
      runtimeSource: 'MANUAL',
    })
    await expect(createCowatchTitle(209867, 'TV')).rejects.toMatchObject({
      status: 409,
      type: 'cowatch-title-exists',
      body: { cowatchTitleId: 12 },
    })
  })

  it('작품 추가는 종류별 — 영화 12429는 이미 있고 같은 번호의 TV는 새로 저장된다', async () => {
    await expect(createCowatchTitle(12429, 'MOVIE')).rejects.toMatchObject({
      status: 409,
      body: { cowatchTitleId: 40 },
    })
    const tv = await createCowatchTitle(12429, 'TV')
    expect(tv.result).toMatchObject({ tmdbId: 12429, kind: 'TV' })
    expect(tv.result.episodes).toHaveLength(6)
  })

  it('작품 종류와 맞지 않는 모양을 올리면 400 invalid-request이고 영화 모양은 영화 작품에만 끼워진다', async () => {
    const movie = fakeCollectedTitle(70106454)
    await expect(
      previewNetflixTitle(12, { collected: movie, extensionVersion: VERSION }),
    ).rejects.toMatchObject({ status: 400, type: 'invalid-request' })
    await expect(
      previewNetflixTitle(40, {
        collected: fakeCollectedTitle(81275353),
        extensionVersion: VERSION,
      }),
    ).rejects.toMatchObject({ status: 400, type: 'invalid-request' })

    const preview = await previewNetflixTitle(40, {
      collected: movie,
      extensionVersion: VERSION,
    })
    expect(preview).toMatchObject({ emptyEpisodeCount: 1, leftoverCount: 0 })
    const attached = await attachNetflixTitle(40, {
      collected: movie,
      foundBy: 'WIKIDATA',
      extensionVersion: VERSION,
    })
    expect(attached.summary.linked).toBe(1)
    expect(attached.result.episodes[0]).toMatchObject({
      netflixVideoId: 70106454,
      netflixTitleId: 70106454,
      linkSource: 'AUTO',
    })
  })

  it('미리 모으기·끼우기·직접 넣기·떼기·다시 수집·실패 보고가 계약을 지난다', async () => {
    patchCowatchTitleMock(14, (title) => {
      title.netflixTitles = []
      for (const row of title.episodes) {
        row.netflixVideoId = null
        row.netflixTitleId = null
        row.linkSource = null
      }
    })
    const collected = fakeCollectedTitle(81769856)

    const preview = await previewNetflixTitle(14, {
      collected,
      extensionVersion: VERSION,
    })
    expect(preview).toMatchObject({
      emptyEpisodeCount: 24,
      leftoverCount: 0,
      titleMismatch: false,
    })
    const attached = await attachNetflixTitle(14, {
      collected,
      foundBy: 'MANUAL',
      extensionVersion: VERSION,
    })
    expect(attached.summary.linked).toBe(24)
    expect(attached.netflixEpisodeTitles).toHaveLength(24)

    const firstEpisode = attached.result.episodes[0]
    const firstVideoId = firstEpisode.netflixVideoId ?? 0
    const cleared = await clearNetflixLink(14, firstEpisode.cowatchEpisodeId)
    expect(cleared.result.episodes[0].netflixVideoId).toBeNull()
    const set = await setNetflixLink(14, firstEpisode.cowatchEpisodeId, {
      netflixVideoId: firstVideoId,
      ownerNetflixTitleId: 81769856,
      extensionVersion: VERSION,
    })
    expect(set.result.episodes[0].linkSource).toBe('MANUAL')

    await expect(
      refreshNetflix(14, {
        collected: [collected],
        manualChecks: [],
        extensionVersion: VERSION,
      }),
    ).resolves.toMatchObject({ summary: { linked: 0 } })
    const reported = await reportNetflixRefreshFailure(14, {
      code: 'netflix-changed',
      reason: null,
      netflixTitleId: 81769856,
      extensionVersion: VERSION,
    })
    // 넷플릭스 실패는 옛 `lastError`(TMDB만)가 아니라 넷플릭스 상태 행에 남는다(SPEC-FDH-409-admin §3.3).
    expect(reported.result).toMatchObject({
      status: 'FAILED',
      lastError: null,
    })
    expect(reported.result.ottStatus[0]).toMatchObject({
      provider: 'NETFLIX',
      lastError: { stage: 'NETFLIX', code: 'netflix-changed' },
    })
    const detached = await detachNetflixTitle(14, 81769856)
    expect(detached.result.netflixTitles).toStrictEqual([])
  })

  it('연결 저장·목록 포스터·공개·삭제가 계약을 지나고 공개 중 삭제는 409다', async () => {
    const saved = await saveEpisodeLinks(13, {
      animeId: 23,
      links: [{ cowatchEpisodeId: 701, episodeId: 23001 }],
    })
    expect(saved.result.anime).toStrictEqual({
      animeId: 23,
      registrationTmdbId: null,
    })

    const file = new File([new Uint8Array([1, 2, 3])], 'cover.png', {
      type: 'image/png',
    })
    const uploaded = await uploadCowatchCover(13, file)
    expect(uploaded.result.coverAssetUrl).toMatch(/cowatch-cover\/13\/cover\./)
    const removed = await deleteCowatchCover(13)
    expect(removed.result.coverAssetUrl).toBeNull()

    const published = await setPublication(12, true)
    expect(published.unselectableEpisodes).toStrictEqual([
      {
        cowatchEpisodeId: 525,
        cumulativeNumber: 25,
        seasonNumber: 1,
        episodeNumber: 25,
        reason: 'GONE',
      },
      {
        cowatchEpisodeId: 526,
        cumulativeNumber: 26,
        seasonNumber: 1,
        episodeNumber: 26,
        reason: 'NO_LINK',
      },
    ])
    await expect(deleteCowatchTitle(12)).rejects.toBeInstanceOf(ApiError)
    await setPublication(12, false)
    await expect(deleteCowatchTitle(12)).resolves.toBeUndefined()
    await expect(fetchCowatchTitle(12)).rejects.toMatchObject({
      status: 404,
      type: 'cowatch-title-not-found',
    })
  })

  it('배너 올리기·지우기는 배너 칸만 바꾸고 각각 이력을 남긴다', async () => {
    const cover = await uploadCowatchCover(
      13,
      new File([new Uint8Array([1, 2, 3])], 'list.webp', {
        type: 'image/webp',
      }),
    )
    const coverUrl = cover.result.coverAssetUrl

    const uploaded = await uploadCowatchBanner(
      13,
      new File([new Uint8Array([4, 5, 6])], 'banner.webp', {
        type: 'image/webp',
      }),
    )
    expect(uploaded.result.bannerAssetUrl).toMatch(
      /cowatch-cover\/13\/banner\./,
    )
    expect(uploaded.result.coverAssetUrl).toBe(coverUrl)

    const removed = await deleteCowatchBanner(13)
    expect(removed.result.bannerAssetUrl).toBeNull()
    expect(removed.result.coverAssetUrl).toBe(coverUrl)

    const history = await fetchCowatchHistoryPage({ page: 1, titleId: 13 })
    expect(history.items.slice(0, 2).map((row) => row.action)).toStrictEqual([
      'cowatch_title.banner_delete',
      'cowatch_title.banner_upload',
    ])
    expect(history.items[1].detail).toStrictEqual({
      bannerAssetKey: {
        from: null,
        to: expect.stringMatching(/^cowatch-cover\/13\/banner\./),
      },
    })
  })

  it('배너 올리기도 JPEG·PNG·WebP 밖이면 400 invalid-cover-file이고 배너는 그대로다', async () => {
    await expect(
      uploadCowatchBanner(
        13,
        new File([new Uint8Array([1, 2, 3])], 'banner.gif', {
          type: 'image/gif',
        }),
      ),
    ).rejects.toMatchObject({ status: 400, type: 'invalid-cover-file' })
    expect((await fetchCowatchTitle(13)).bannerAssetUrl).toBeNull()
  })

  it('쓰기마다 이력이 한 줄씩 쌓인다', async () => {
    const before = (await fetchCowatchHistoryPage({ page: 1 })).totalCount
    await setPublication(12, false)
    const after = await fetchCowatchHistoryPage({ page: 1, titleId: 12 })

    expect(after.items[0].action).toBe('cowatch_title.unpublish')
    expect((await fetchCowatchHistoryPage({ page: 1 })).totalCount).toBe(
      before + 1,
    )
  })
})

/**
 * 목의 산식이 admin-api(`feat/fdh-265-cowatch-collect-api`)와 같은가 — 화면 테스트가 목을 믿고
 * 짜이므로 목이 서버와 갈리면 화면이 실서버에서 처음 틀린다.
 */
describe('서버와 같은 산식', () => {
  it('사라진 칸은 빈 칸이 아니고, 이름이 다른 넷플릭스 작품은 제목 다름이다', async () => {
    // 프리렌: 25화 사라짐 · 26화 빔 — 끼울 수 있는 칸은 26화 하나다(서버 `fillableCount`).
    const preview = await previewNetflixTitle(12, {
      collected: fakeCollectedTitle(81726799),
      extensionVersion: VERSION,
    })

    expect(preview).toMatchObject({
      emptyEpisodeCount: 1,
      leftoverCount: 9,
      titleMismatch: true,
    })
  })

  it('작품명 없이 올리면 미리 모으기 이름은 「넷플릭스 {ID}」이고 제목 다름이 아니다', async () => {
    const preview = await previewNetflixTitle(12, {
      collected: { ...fakeCollectedTitle(81726799), title: null },
      extensionVersion: VERSION,
    })

    expect(preview).toMatchObject({
      netflixTitle: '넷플릭스 81726799',
      titleMismatch: false,
    })
  })

  it('다시 수집은 목록에 다시 있는 25화를 되돌리고 올린 회차 전부의 제목을 준다', async () => {
    const refreshed = await refreshNetflix(12, {
      collected: [fakeCollectedTitle(81726714)],
      manualChecks: [],
      extensionVersion: VERSION,
    })

    expect(refreshed.summary).toMatchObject({ linked: 1, returned: [25] })
    expect(refreshed.netflixEpisodeTitles).toHaveLength(38)
    expect(refreshed.result.episodes[24]).toMatchObject({
      netflixVideoId: 81700025,
      goneVideoId: null,
      linkSource: 'AUTO',
    })
  })

  it('다시 수집은 목록에 없는 자동 링크를 사라짐으로, 직접 링크는 확인 답대로 둔다', async () => {
    patchCowatchTitleMock(12, (title) => {
      // 1화·2화를 직접 링크로 — 1화는 확인 답 null(사라짐), 2화는 답 없음(그대로).
      title.episodes[0].linkSource = 'MANUAL'
      title.episodes[1].linkSource = 'MANUAL'
    })
    const collected = fakeCollectedTitle(81726714)
    collected.episodes = collected.episodes.filter(
      (episode) => ![81700001, 81700002, 81700003].includes(episode.videoId),
    )

    const refreshed = await refreshNetflix(12, {
      collected: [collected],
      manualChecks: [{ videoId: 81700001, parentShowId: null, type: null }],
      extensionVersion: VERSION,
    })

    expect(refreshed.summary.gone).toStrictEqual([1, 3])
    expect(refreshed.result.episodes[0]).toMatchObject({
      netflixVideoId: null,
      goneVideoId: 81700001,
      linkSource: null,
    })
    expect(refreshed.result.episodes[1]).toMatchObject({
      netflixVideoId: 81700002,
      linkSource: 'MANUAL',
    })
  })

  it('다시 수집에 붙은 작품이 빠지거나 같은 작품이 둘이면 400이다', async () => {
    await expect(
      refreshNetflix(12, {
        collected: [],
        manualChecks: [],
        extensionVersion: VERSION,
      }),
    ).rejects.toMatchObject({ status: 400, type: 'invalid-request' })
    await expect(
      refreshNetflix(12, {
        collected: [fakeCollectedTitle(81726714), fakeCollectedTitle(81726714)],
        manualChecks: [],
        extensionVersion: VERSION,
      }),
    ).rejects.toMatchObject({ status: 400, type: 'invalid-request' })
  })

  it('직접 넣기는 그 칸의 사라진 ID면 owner 없이 출처 그대로, 아니면 owner가 붙은 작품이어야 한다', async () => {
    const restored = await setNetflixLink(12, 525, {
      netflixVideoId: 81700025,
      ownerNetflixTitleId: null,
      extensionVersion: VERSION,
    })
    expect(restored.result.episodes[24]).toMatchObject({
      netflixVideoId: 81700025,
      netflixTitleId: 81726714,
      linkSource: 'MANUAL',
      goneVideoId: null,
    })
    await expect(
      setNetflixLink(12, 526, {
        netflixVideoId: 81700026,
        ownerNetflixTitleId: null,
        extensionVersion: VERSION,
      }),
    ).rejects.toMatchObject({ status: 400, type: 'invalid-request' })
    await expect(
      setNetflixLink(12, 526, {
        netflixVideoId: 81736001,
        ownerNetflixTitleId: 81735473,
        extensionVersion: VERSION,
      }),
    ).rejects.toMatchObject({
      status: 422,
      type: 'netflix-input-rejected',
      body: { reason: 'OTHER_TITLE' },
    })
  })

  it('실패 보고는 코드·사유 짝이 어긋나거나 붙지 않은 작품이면 400이고 실패 줄을 남긴다', async () => {
    const bad = [
      {
        code: 'netflix-input-rejected',
        reason: null,
        netflixTitleId: 81726714,
      },
      { code: 'netflix-changed', reason: 'MOVIE', netflixTitleId: 81726714 },
      { code: 'netflix-changed', reason: null, netflixTitleId: 81275353 },
      { code: 'invalid-request', reason: null, netflixTitleId: 81726714 },
    ]
    for (const body of bad) {
      await expect(
        reportNetflixRefreshFailure(12, { ...body, extensionVersion: VERSION }),
        JSON.stringify(body),
      ).rejects.toMatchObject({ status: 400, type: 'invalid-request' })
    }
    await reportNetflixRefreshFailure(12, {
      code: 'collect-timeout',
      reason: null,
      netflixTitleId: null,
      extensionVersion: VERSION,
    })
    const history = await fetchCowatchHistoryPage({ page: 1, titleId: 12 })
    expect(history.items[0]).toMatchObject({
      action: 'cowatch_title.netflix_refresh',
      detail: {
        outcome: 'FAILED',
        stage: 'NETFLIX',
        code: 'collect-timeout',
        collector: 'EXTENSION',
        extensionVersion: '0.1.0',
      },
    })
  })

  it('연결 저장이 바꾸는 것이 없으면 이력을 남기지 않는다', async () => {
    const title = await fetchCowatchTitle(12)
    const links = title.episodes.flatMap((episode) =>
      episode.episodeId === null
        ? []
        : [
            {
              cowatchEpisodeId: episode.cowatchEpisodeId,
              episodeId: episode.episodeId,
            },
          ],
    )
    const before = (await fetchCowatchHistoryPage({ page: 1 })).totalCount

    await saveEpisodeLinks(12, { animeId: 3, links })

    expect((await fetchCowatchHistoryPage({ page: 1 })).totalCount).toBe(before)
  })

  it('본문 검사(400)가 작품 조회(404)보다 먼저다', async () => {
    await expect(
      previewNetflixTitle(999, {
        collected: fakeCollectedTitle(81726714),
        extensionVersion: 'v0.1',
      }),
    ).rejects.toMatchObject({
      status: 400,
      type: 'invalid-request',
    })
    await expect(setPublication(999, true)).rejects.toMatchObject({
      status: 404,
      type: 'cowatch-title-not-found',
    })
  })

  it('③ 우리 작품 검색·머리 조회가 픽스처의 우리 작품 3을 안다', async () => {
    await expect(fetchAnimeSearch('프리렌')).resolves.toStrictEqual({
      items: [
        {
          animeId: 3,
          displayTitle: '장송의 프리렌',
          isOpened: true,
          coverUrl: null,
        },
      ],
    })
    await expect(fetchAnimeHeader(3)).resolves.toMatchObject({
      titleKo: '장송의 프리렌',
    })
    // 그 밖의 검색은 대시보드 목으로 흘린다.
    const others = await fetchAnimeSearch('하이큐')
    expect(others.items.map((item) => item.animeId)).toStrictEqual([99])
  })
})

describe('시즌·화 번호 목 (케이스 135, SD-35~SD-38)', () => {
  const APOTHECARY = 15
  const SEASONS = '65f2c1a0b3e4d5f6a7b8c901'
  const COURS = '65f2c1a0b3e4d5f6a7b8c902'
  const MIXED = '65f2c1a0b3e4d5f6a7b8c903'

  const at = <T extends { cumulativeNumber: number }>(
    episodes: T[],
    cumulativeNumber: number,
  ) => episodes.find((row) => row.cumulativeNumber === cumulativeNumber)

  it('약사의 혼잣말은 TMDB 1시즌 48화이고 새 칸은 자동·TMDB 번호가 같다', async () => {
    const title = await fetchCowatchTitle(APOTHECARY)
    expect(title.tmdbEpisodeGroup).toBeNull()
    expect(title.episodes).toHaveLength(48)
    expect(at(title.episodes, 30)).toMatchObject({
      seasonNumber: 1,
      episodeNumber: 30,
      numberSource: 'TMDB',
      autoSeasonNumber: 1,
      autoEpisodeNumber: 30,
      tmdbSeasonNumber: 1,
      tmdbEpisodeNumber: 30,
      manuallyAdded: false,
    })
  })

  it('#28은 그룹 셋(Seasons 24·24 · Cours 12×4 · 못 쓰는 그룹)이고 영화는 409다', async () => {
    const groups = await fetchTmdbEpisodeGroups(APOTHECARY)
    expect(groups.selectedGroupId).toBeNull()
    expect(groups.groups.map((group) => group.name)).toStrictEqual([
      'Seasons',
      'Cours',
      'Specials + Episodes',
    ])
    expect(groups.groups[0].seasons).toStrictEqual([
      { seasonNumber: 1, episodeCount: 24 },
      { seasonNumber: 2, episodeCount: 24 },
    ])
    expect(groups.groups[2]).toMatchObject({
      usable: false,
      unusableReason: 'MIXED_SPECIALS',
      seasons: [],
    })
    await expect(fetchTmdbEpisodeGroups(40)).rejects.toMatchObject({
      status: 409,
      type: 'cowatch-title-is-movie',
    })
  })

  it('#29로 Seasons를 고르면 TMDB 1x25~48이 2시즌 1~24화가 되고 회차 ID·통산은 그대로, 풀면 돌아온다', async () => {
    const before = await fetchCowatchTitle(APOTHECARY)
    const set = await setTmdbEpisodeGroup(APOTHECARY, SEASONS)
    expect(set.result.tmdbEpisodeGroup).toStrictEqual({
      groupId: SEASONS,
      name: 'Seasons',
    })
    expect(at(set.result.episodes, 25)).toMatchObject({
      cowatchEpisodeId: at(before.episodes, 25)?.cowatchEpisodeId as number,
      seasonNumber: 2,
      episodeNumber: 1,
      autoSeasonNumber: 2,
      autoEpisodeNumber: 1,
      tmdbSeasonNumber: 1,
      tmdbEpisodeNumber: 25,
    })
    expect(set.summary).toStrictEqual({
      added: [],
      tmdbMissing: [],
      returned: [],
    })
    // 다시 받기는 TMDB 원래 번호로 대조한다 — 번호를 바꾼 회차를 새로 더하지 않는다.
    const refreshed = await refreshTmdb(APOTHECARY)
    expect(refreshed.summary.added).toStrictEqual([])
    expect(refreshed.result.episodes).toHaveLength(48)
    expect(at(refreshed.result.episodes, 48)).toMatchObject({
      seasonNumber: 2,
      episodeNumber: 24,
    })

    const cleared = await setTmdbEpisodeGroup(APOTHECARY, null)
    expect(cleared.result.tmdbEpisodeGroup).toBeNull()
    expect(at(cleared.result.episodes, 25)).toMatchObject({
      seasonNumber: 1,
      episodeNumber: 25,
    })
  })

  it('#29는 없는 그룹 404·못 쓰는 그룹 422(reason)·영화 409다', async () => {
    await expect(
      setTmdbEpisodeGroup(APOTHECARY, '000000000000000000000000'),
    ).rejects.toMatchObject({
      status: 404,
      type: 'tmdb-episode-group-not-found',
    })
    await expect(setTmdbEpisodeGroup(APOTHECARY, MIXED)).rejects.toMatchObject({
      status: 422,
      type: 'tmdb-episode-group-unusable',
      body: { reason: 'MIXED_SPECIALS' },
    })
    await expect(setTmdbEpisodeGroup(40, null)).rejects.toMatchObject({
      status: 409,
      type: 'cowatch-title-is-movie',
    })
  })

  it('#30 직접 번호는 그룹이 덮지 않고, 자동 번호와 겹치면 그룹 고르기가 409로 아무것도 안 바꾼다', async () => {
    const title = await fetchCowatchTitle(APOTHECARY)
    const ep30 = at(title.episodes, 30)?.cowatchEpisodeId as number
    const ep25 = at(title.episodes, 25)?.cowatchEpisodeId as number
    const edited = await updateEpisodeNumber(APOTHECARY, ep30, {
      seasonNumber: 2,
      episodeNumber: 1,
    })
    const moved = edited.result.episodes.find(
      (row) => row.cowatchEpisodeId === ep30,
    )
    expect(moved).toMatchObject({
      seasonNumber: 2,
      episodeNumber: 1,
      numberSource: 'MANUAL',
      cumulativeNumber: 48,
    })

    const error = await setTmdbEpisodeGroup(APOTHECARY, SEASONS).catch(
      (caught: unknown) => caught,
    )
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({
      status: 409,
      type: 'cowatch-episode-number-conflict',
      body: {
        conflicts: [
          {
            seasonNumber: 2,
            episodeNumber: 1,
            episodes: [
              {
                cowatchEpisodeId: ep30,
                tmdbSeasonNumber: 1,
                tmdbEpisodeNumber: 30,
              },
              {
                cowatchEpisodeId: ep25,
                tmdbSeasonNumber: 1,
                tmdbEpisodeNumber: 25,
              },
            ],
          },
        ],
      },
    })
    expect((await fetchCowatchTitle(APOTHECARY)).tmdbEpisodeGroup).toBeNull()

    // 되돌리면 자동 번호(TMDB 1x30)로, 직접 추가하지 않은 회차라 null이 받아진다.
    const reverted = await updateEpisodeNumber(APOTHECARY, ep30, {
      seasonNumber: null,
      episodeNumber: null,
    })
    expect(
      reverted.result.episodes.find((row) => row.cowatchEpisodeId === ep30),
    ).toMatchObject({
      seasonNumber: 1,
      episodeNumber: 30,
      numberSource: 'TMDB',
    })
    // 그룹 「Cours」는 그 뒤 고를 수 있다.
    await expect(setTmdbEpisodeGroup(APOTHECARY, COURS)).resolves.toMatchObject(
      {
        result: { tmdbEpisodeGroup: { name: 'Cours' } },
      },
    )
  })

  it('#30은 쓰는 번호·한쪽만 null·0이면 거부한다', async () => {
    const title = await fetchCowatchTitle(APOTHECARY)
    const ep2 = at(title.episodes, 2)?.cowatchEpisodeId as number
    await expect(
      updateEpisodeNumber(APOTHECARY, ep2, {
        seasonNumber: 1,
        episodeNumber: 1,
      }),
    ).rejects.toMatchObject({
      status: 409,
      type: 'cowatch-episode-number-conflict',
    })
    await expect(
      updateEpisodeNumber(APOTHECARY, ep2, {
        seasonNumber: 1,
        episodeNumber: null,
      }),
    ).rejects.toMatchObject({ status: 400, type: 'invalid-request' })
    await expect(
      updateEpisodeNumber(APOTHECARY, ep2, {
        seasonNumber: 0,
        episodeNumber: 2,
      }),
    ).rejects.toMatchObject({ status: 400, type: 'invalid-request' })
  })

  it('#31 직접 추가는 새 회차 ID를 주고, 쓰는 번호는 409, 그 회차만 #32로 지운다', async () => {
    const added = await addEpisode(APOTHECARY, {
      seasonNumber: 1,
      episodeNumber: 49,
      runtimeSec: 1500,
      titleKo: '특별편',
      titleEn: null,
      airDate: null,
    })
    const row = added.result.episodes.find(
      (episode) => episode.cowatchEpisodeId === added.cowatchEpisodeId,
    )
    expect(row).toMatchObject({
      cumulativeNumber: 49,
      seasonNumber: 1,
      episodeNumber: 49,
      numberSource: 'MANUAL',
      autoSeasonNumber: null,
      tmdbSeasonNumber: null,
      manuallyAdded: true,
      runtimeSec: 1500,
      runtimeSource: 'MANUAL',
      tmdbRuntimeMin: null,
      tmdbMissing: false,
    })
    await expect(
      addEpisode(APOTHECARY, {
        seasonNumber: 1,
        episodeNumber: 5,
        runtimeSec: 1500,
        titleKo: null,
        titleEn: null,
        airDate: null,
      }),
    ).rejects.toMatchObject({
      status: 409,
      type: 'cowatch-episode-number-conflict',
      body: { conflicts: [{ seasonNumber: 1, episodeNumber: 5 }] },
    })
    // 직접 추가한 회차는 자동 번호가 없어 되돌릴 수 없다.
    await expect(
      updateEpisodeNumber(APOTHECARY, added.cowatchEpisodeId, {
        seasonNumber: null,
        episodeNumber: null,
      }),
    ).rejects.toMatchObject({ status: 400, type: 'invalid-request' })
    // 다시 받기는 직접 추가한 회차를 대조하지 않는다.
    const refreshed = await refreshTmdb(APOTHECARY)
    expect(refreshed.result.episodes).toHaveLength(49)

    const first = refreshed.result.episodes[0].cowatchEpisodeId
    await expect(deleteEpisode(APOTHECARY, first)).rejects.toMatchObject({
      status: 409,
      type: 'cowatch-episode-not-deletable',
    })
    const deleted = await deleteEpisode(APOTHECARY, added.cowatchEpisodeId)
    expect(deleted.result.episodes).toHaveLength(48)
  })

  it('번호 쓰기마다 새 한 일로 이력이 한 줄씩 쌓인다', async () => {
    const title = await fetchCowatchTitle(APOTHECARY)
    const ep48 = at(title.episodes, 48)?.cowatchEpisodeId as number
    await setTmdbEpisodeGroup(APOTHECARY, COURS)
    await updateEpisodeNumber(APOTHECARY, ep48, {
      seasonNumber: 5,
      episodeNumber: 1,
    })
    const added = await addEpisode(APOTHECARY, {
      seasonNumber: 5,
      episodeNumber: 2,
      runtimeSec: 1440,
      titleKo: null,
      titleEn: null,
      airDate: '2026-10-12',
    })
    await deleteEpisode(APOTHECARY, added.cowatchEpisodeId)
    const page = await fetchCowatchHistoryPage({ titleId: APOTHECARY, page: 1 })
    expect(page.items.slice(0, 4).map((row) => row.action)).toStrictEqual([
      'cowatch_title.episode_delete',
      'cowatch_title.episode_add',
      'cowatch_title.episode_number_update',
      'cowatch_title.episode_group_update',
    ])
    // 이력 detail 모양은 api와 같다 — 그룹은 ID·이름 한 벌씩, 번호가 바뀐 회차 수 `renumbered`.
    expect(page.items[3].detail).toMatchObject({
      from: { groupId: null, groupName: null },
      to: { groupId: COURS, groupName: 'Cours' },
      added: [],
      renumbered: 36,
    })
    expect(page.items[2].detail).toMatchObject({
      cowatchEpisodeId: ep48,
      from: { seasonNumber: 4, episodeNumber: 12, numberSource: 'TMDB' },
      to: { seasonNumber: 5, episodeNumber: 1, numberSource: 'MANUAL' },
    })
  })
})

describe('정기 갱신 목 (케이스 177, SD-40)', () => {
  it('대상 조회는 켠 작품(약사의 혼잣말·프리렌)만 최근 추가 순으로 주고 칸 autoRefresh·netflixTitleCount가 계약을 지난다', async () => {
    const targets = await fetchRefreshTargets()
    expect(targets.map((row) => row.cowatchTitleId)).toStrictEqual([15, 12])
    expect(targets.every((row) => row.autoRefresh)).toBe(true)
    expect(targets.map((row) => row.netflixTitleCount)).toStrictEqual([0, 1])

    const off = await fetchCowatchTitlePage({ page: 1 })
    expect(off.items.filter((row) => !row.autoRefresh)).toHaveLength(4)
  })

  it('#33은 켜고 끈 값을 남기고 바뀔 때만 이력을 한 줄 쌓으며, 작품 조회 autoRefresh도 따라간다', async () => {
    const before = (await fetchCowatchHistoryPage({ page: 1 })).totalCount

    const on = await setAutoRefresh(13, true)
    expect(on.result.autoRefresh).toBe(true)
    expect((await fetchCowatchTitle(13)).autoRefresh).toBe(true)
    // 같은 값은 아무것도 바꾸지 않는다 — 이력도 없다.
    await setAutoRefresh(13, true)
    const off = await setAutoRefresh(12, false)
    expect(off.result.autoRefresh).toBe(false)

    const history = await fetchCowatchHistoryPage({ page: 1 })
    expect(history.totalCount).toBe(before + 2)
    expect(history.items.slice(0, 2).map((row) => row.action)).toStrictEqual([
      'cowatch_title.auto_refresh_off',
      'cowatch_title.auto_refresh_on',
    ])
    expect(history.items[0].detail).toBeNull()
    expect(
      (await fetchRefreshTargets()).map((row) => row.cowatchTitleId),
    ).toStrictEqual([15, 13])
  })

  it('거르기 값이 true·false 밖이면 400 invalid-query, #33 본문이 불리언이 아니면 400 invalid-request다', async () => {
    const response = await fetch(
      'http://localhost:3000/v1/cowatch-titles?autoRefresh=yes',
    )
    expect(response.status).toBe(400)
    expect(((await response.json()) as { type: string }).type).toBe(
      'invalid-query',
    )

    const write = await fetch(
      'http://localhost:3000/v1/cowatch-titles/12/auto-refresh',
      {
        method: 'PUT',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ autoRefresh: 'true' }),
      },
    )
    expect(write.status).toBe(400)
    expect(((await write.json()) as { type: string }).type).toBe(
      'invalid-request',
    )
  })
})
