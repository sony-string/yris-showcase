import { describe, expect, it } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { ApiError } from '@/lib/fetch-client'
import {
  fetchAnimeHeader,
  fetchAnimeSearch,
  fetchAnimeWorkspacePage,
  fetchPlotBasis,
} from './anime'

describe('fetchAnimeWorkspacePage', () => {
  it('요청한 페이지와 크기를 그대로 실어 보낸다', async () => {
    const page = await fetchAnimeWorkspacePage(2)

    expect(page.page).toBe(2)
    expect(page.size).toBe(10)
  })

  it('서버 오류면 공용 래퍼의 ApiError로 throw 한다', async () => {
    server.use(
      http.get('*/v1/anime', () => new HttpResponse(null, { status: 500 })),
    )

    // 오류 종류를 못 박는 것은 이 조회가 공용 래퍼를 지난다는 증거다 — 직접 `fetch`로
    // 돌아가면 `credentials: 'include'`와 401 세션 종료가 함께 빠진다.
    await expect(fetchAnimeWorkspacePage(1)).rejects.toThrow(ApiError)
  })

  it('계약에 없는 모양의 응답이면 throw 한다', async () => {
    server.use(
      http.get('*/v1/anime', () => HttpResponse.json({ items: [{ id: 1 }] })),
    )

    await expect(fetchAnimeWorkspacePage(1)).rejects.toThrow()
  })
})

describe('fetchAnimeSearch', () => {
  it('제목 축에 걸린 작품을 제안 봉투에 담아 돌려준다', async () => {
    const result = await fetchAnimeSearch('spy')

    expect(result.items).toContainEqual({
      animeId: 23,
      displayTitle: '스파이 패밀리',
      isOpened: true,
      coverUrl: null,
    })
  })

  it('표지 URL을 그대로 읽고, 그 칸이 없는 응답이면 null로 읽는다', async () => {
    server.use(
      http.get('*/v1/anime/search', () =>
        HttpResponse.json({
          items: [
            {
              animeId: 3,
              displayTitle: '진격의 거인',
              isOpened: true,
              coverUrl: 'https://asset.test/cover/3/cover.a.img',
            },
            { animeId: 23, displayTitle: '스파이 패밀리', isOpened: true },
          ],
        }),
      ),
    )

    const result = await fetchAnimeSearch('a')

    expect(result.items.map((item) => item.coverUrl)).toStrictEqual([
      'https://asset.test/cover/3/cover.a.img',
      null,
    ])
  })

  it('봉투 없이 배열만 오는 응답이면 throw 한다', async () => {
    server.use(
      http.get('*/v1/anime/search', () =>
        HttpResponse.json([
          { animeId: 23, displayTitle: '스파이 패밀리', isOpened: true },
        ]),
      ),
    )

    await expect(fetchAnimeSearch('spy')).rejects.toThrow()
  })

  it('검증 오류 응답이면 슬러그를 실은 ApiError로 throw 한다', async () => {
    server.use(
      http.get('*/v1/anime/search', () =>
        HttpResponse.json(
          { type: 'invalid-query', title: 'Invalid query parameter' },
          { status: 400 },
        ),
      ),
    )

    await expect(fetchAnimeSearch('   ')).rejects.toMatchObject({
      name: 'ApiError',
      status: 400,
      type: 'invalid-query',
    })
  })
})

describe('fetchAnimeHeader', () => {
  it('대표 행의 제목 4축을 그대로 돌려준다', async () => {
    const header = await fetchAnimeHeader(21)

    expect(header.animeId).toBe(21)
    expect(header.titleKo).toBe('별빛 수집가')
  })

  it('대표 행이 없으면 슬러그를 실은 ApiError로 throw 한다', async () => {
    server.use(
      // 경로 변수로 걸면 `search`·`registered` 리터럴 핸들러까지 가린다(handlers.ts «자리가 계약»).
      http.get('*/v1/anime/34', () =>
        HttpResponse.json(
          { type: 'anime-not-found', title: 'Anime not found' },
          { status: 404 },
        ),
      ),
    )

    // 오류 종류를 못 박는 것은 이 조회가 공용 래퍼를 지난다는 증거다 — 직접 `fetch`로
    // 돌아가면 `credentials: 'include'`와 401 세션 종료가 함께 빠진다.
    await expect(fetchAnimeHeader(34)).rejects.toMatchObject({
      name: 'ApiError',
      status: 404,
      type: 'anime-not-found',
    })
  })

  it('계약에 없는 모양의 응답이면 throw 한다', async () => {
    server.use(
      http.get('*/v1/anime/21', () =>
        HttpResponse.json({ animeId: 21, titleKo: '별빛 수집가' }),
      ),
    )

    await expect(fetchAnimeHeader(21)).rejects.toThrow()
  })
})

/** 회차별 줄거리 원천(SPEC-FDH-135-plot-basis-ui §3) — 목 12번은 120화 · 94화까지 정해진 작품이다. */
describe('fetchPlotBasis', () => {
  it('회차 전량과 자막 지정을 그대로 읽는다', async () => {
    const result = await fetchPlotBasis(12)

    expect(result.useSubtitle).toBe(true)
    expect(result.subtitleBasis).toStrictEqual({
      ordinals: [101, 102, 103, 104, 105, 106],
      fromOrdinal: 121,
    })
    expect(result.episodes).toHaveLength(120)
    expect(result.episodes[52]).toStrictEqual({
      episodeOrdinal: 53,
      state: 'subtitle',
      reason: 'thin_wiki_plot',
      wikiEnglishChars: 112,
    })
    expect(result.episodes[94].state).toBe('pending')
  })

  it('계약에 없는 원천 상태면 throw 한다', async () => {
    server.use(
      http.get('*/v1/anime/:animeId/plot-basis', () =>
        HttpResponse.json({
          useSubtitle: true,
          subtitleBasis: { ordinals: [], fromOrdinal: null },
          episodes: [
            {
              episodeOrdinal: 1,
              state: 'unknown',
              reason: null,
              wikiEnglishChars: null,
            },
          ],
        }),
      ),
    )

    await expect(fetchPlotBasis(12)).rejects.toThrow()
  })
})
