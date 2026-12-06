import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse, delay } from 'msw'
import { server } from '@/mocks/server'
import {
  cowatchTitleMockResponse,
  resetCowatchTitleMocks,
} from '@/mocks/cowatch-title-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 작품 추가 (SPEC-FDH-230-web §4 케이스 17~29 · 영화 121~123).
 *
 * 목의 프리렌은 이미 저장된 작품(12)이라 고르기가 막혀 있다 — 고르기·저장을 보는 케이스는 후보를
 * 「저장 안 됨」으로 덮는다.
 */

interface Recorded {
  method: string
  url: URL
  body?: unknown
}

const requests: Recorded[] = []

server.events.on('request:start', async ({ request }) => {
  if (!request.url.includes('/v1/cowatch-titles')) return
  requests.push({
    method: request.method,
    url: new URL(request.url),
    body:
      request.method === 'POST'
        ? await request
            .clone()
            .json()
            .catch(() => undefined)
        : undefined,
  })
})

beforeEach(() => {
  requests.length = 0
  resetCowatchTitleMocks()
})

function requestsTo(path: string, method = 'GET') {
  return requests.filter(
    (request) =>
      request.method === method && request.url.pathname.endsWith(path),
  )
}

function problem(status: number, type: string, extra: object = {}) {
  return HttpResponse.json(
    { type, title: type, status, detail: 'mock', ...extra },
    { status },
  )
}

const FRIEREN_CANDIDATE = {
  tmdbId: 209867,
  kind: 'TV',
  title: '장송의 프리렌',
  originalTitle: '葬送のフリーレン',
  firstAirDate: '2023-09-29',
  netflixTitleIds: [81726714],
  savedCowatchTitleId: null,
}

function candidatesWith(items: object[], wikidataStatus = 'OK') {
  return http.get('*/v1/cowatch-titles/tmdb-candidates', () =>
    HttpResponse.json({ items, wikidataStatus }),
  )
}

async function renderNew(path = '/cowatch/titles/new') {
  const rendered = await renderAppWithSession({ initialPath: path })
  await screen.findByRole('heading', {
    level: 1,
    name: '같이보기 회차 수집',
  })
  return rendered
}

async function search(user: ReturnType<typeof userEvent.setup>, query: string) {
  await user.type(screen.getByLabelText('TMDB 검색'), `${query}{Enter}`)
}

function saveButton() {
  return screen.getByRole('button', { name: '저장하고 ②단계로' })
}

describe('검색', () => {
  it('케이스 17 — 입력 중에는 부르지 않고 Enter를 누를 때 한 번 부른다', async () => {
    const user = userEvent.setup()
    await renderNew()

    await user.type(screen.getByLabelText('TMDB 검색'), '프리렌')
    expect(requestsTo('/tmdb-candidates')).toHaveLength(0)

    await user.keyboard('{Enter}')
    await waitFor(() => expect(requestsTo('/tmdb-candidates')).toHaveLength(1))
    expect(
      requestsTo('/tmdb-candidates')[0].url.searchParams.get('query'),
    ).toBe('프리렌')
  })

  it('케이스 18 — 후보 칸은 종류·이름·원제·연도·TMDB 번호·넷플릭스 짝을 보인다', async () => {
    const user = userEvent.setup()
    await renderNew()
    await search(user, '프리렌')

    const list = await screen.findByRole('list', { name: 'TMDB 후보' })
    expect(within(list).getByText('TV')).toBeInTheDocument()
    expect(within(list).getByText('장송의 프리렌')).toBeInTheDocument()
    expect(
      within(list).getByText('2023 · 葬送のフリーレン'),
    ).toBeInTheDocument()
    expect(within(list).getByText('TMDB 209867')).toBeInTheDocument()
    expect(
      within(list).getByText('넷플릭스 81726714 · Wikidata에서 찾음(참고)'),
    ).toBeInTheDocument()
  })

  it('케이스 19 — 짝이 없으면 못 찾음, Wikidata가 실패하면 응답 없음이고 TMDB 결과는 그대로다', async () => {
    server.use(candidatesWith([{ ...FRIEREN_CANDIDATE, netflixTitleIds: [] }]))
    const user = userEvent.setup()
    await renderNew()
    await search(user, '프리렌')
    expect(
      await screen.findByText('넷플릭스 못 찾음 — ②에서 주소 입력'),
    ).toBeInTheDocument()

    server.use(
      candidatesWith([{ ...FRIEREN_CANDIDATE, netflixTitleIds: [] }], 'FAILED'),
    )
    await user.clear(screen.getByLabelText('TMDB 검색'))
    await search(user, '장송')
    expect(
      await screen.findByText('Wikidata 응답 없음 — ②에서 주소 입력'),
    ).toBeInTheDocument()
    expect(screen.getByText('장송의 프리렌')).toBeInTheDocument()
  })

  it('케이스 20 — 이미 저장된 작품은 고르기를 끄고 그 작품 ① 링크를 단다', async () => {
    const user = userEvent.setup()
    await renderNew()
    await search(user, '프리렌')

    expect(
      await screen.findByRole('button', { name: '장송의 프리렌 선택' }),
    ).toBeDisabled()
    expect(
      screen.getByRole('link', { name: '저장된 작품 화면' }),
    ).toHaveAttribute('href', '/cowatch/titles/12?step=1')
  })

  it('케이스 21 — TMDB에 없으면 그것만 알린다', async () => {
    server.use(candidatesWith([]))
    const user = userEvent.setup()
    await renderNew()
    await search(user, '없는작품')

    expect(await screen.findByText('TMDB에 없다')).toBeInTheDocument()
    expect(
      screen.queryByRole('list', { name: 'TMDB 후보' }),
    ).not.toBeInTheDocument()
  })

  it('케이스 22 — 검색이 502 tmdb-unavailable이면 사유만 보이고 결과가 없다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles/tmdb-candidates', () =>
        problem(502, 'tmdb-unavailable'),
      ),
    )
    const user = userEvent.setup()
    await renderNew()
    await search(user, '프리렌')

    expect(
      await screen.findByText(
        'TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다',
      ),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('list', { name: 'TMDB 후보' }),
    ).not.toBeInTheDocument()
  })
})

describe('저장 전 표', () => {
  it('케이스 23 — 고르면 주소에 kind·tmdbId를 넣고 38화 표·특별편 뺀 수·TMDB +2분 러닝타임을 보인다', async () => {
    server.use(candidatesWith([FRIEREN_CANDIDATE]))
    const user = userEvent.setup()
    const { router } = await renderNew()
    await search(user, '프리렌')

    await user.click(
      await screen.findByRole('button', { name: '장송의 프리렌 선택' }),
    )

    await waitFor(() =>
      expect(router.state.location.search).toMatchObject({
        kind: 'TV',
        tmdbId: 209867,
      }),
    )
    await waitFor(() => expect(requestsTo('/tmdb-preview')).toHaveLength(1))
    const previewQuery = requestsTo('/tmdb-preview')[0].url.searchParams
    expect(previewQuery.get('tmdbId')).toBe('209867')
    expect(previewQuery.get('kind')).toBe('TV')
    const table = await screen.findByRole('table', { name: '저장 전 회차 표' })
    expect(screen.getByText('① 저장 전')).toBeInTheDocument()
    expect(
      within(screen.getByRole('navigation', { name: '빵부스러기' })).getByText(
        '장송의 프리렌',
      ),
    ).toBeInTheDocument()
    expect(screen.getByText('특별편 26편 뺌')).toBeInTheDocument()
    expect(screen.getByText('38화')).toBeInTheDocument()
    const first = within(table).getAllByRole('row')[1]
    expect(within(first).getByText('1,680')).toBeInTheDocument()
    expect(within(first).getByText('TMDB +2분')).toBeInTheDocument()
  })

  it('케이스 24 — 방영 전 회차를 뺀 수와 방영 뒤 안내를 보인다', async () => {
    await renderNew('/cowatch/titles/new?query=전생&tmdbId=237150')

    expect(await screen.findByText('방영 전 1화 뺌')).toBeInTheDocument()
    expect(screen.getByText('24화')).toBeInTheDocument()
    expect(screen.getByText(/방영 전 1화는 넣지 않는다/)).toBeInTheDocument()
  })

  it('케이스 25 — TMDB 분이 없는 회차는 분·저장값이 없음이고 빈 회차 수를 칩으로 보인다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles/tmdb-preview', () =>
        HttpResponse.json({
          episodes: [
            {
              cumulativeNumber: 1,
              seasonNumber: 1,
              episodeNumber: 1,
              titleKo: '첫 화',
              titleEn: null,
              airDate: '2023-09-29',
              tmdbRuntimeMin: null,
              runtimeSec: null,
            },
          ],
          specialsSkipped: 0,
          upcomingSkipped: 0,
        }),
      ),
    )
    await renderNew('/cowatch/titles/new?query=프리렌&tmdbId=209867')

    expect(await screen.findByText('러닝타임 빈 회차 1')).toBeInTheDocument()
    const row = within(
      screen.getByRole('table', { name: '저장 전 회차 표' }),
    ).getAllByRole('row')[1]
    expect(within(row).getAllByText('없음')).toHaveLength(3)
  })

  it('케이스 29 — 방영된 회차가 0개면 그 사실을 보이고 저장은 된다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles/tmdb-preview', () =>
        HttpResponse.json({
          episodes: [],
          specialsSkipped: 0,
          upcomingSkipped: 3,
        }),
      ),
    )
    await renderNew('/cowatch/titles/new?query=귀환자&tmdbId=229110')

    expect(await screen.findByText('방영된 회차가 없다')).toBeInTheDocument()
    expect(saveButton()).toBeEnabled()
  })
})

describe('저장', () => {
  it('케이스 26 — 저장하면 tmdbId·kind를 보내고 작품 조회 없이 ② 단계로 기록 없이 옮기며 기본 포스터 표시를 넘긴다', async () => {
    server.use(
      http.post('*/v1/cowatch-titles', () =>
        HttpResponse.json({ result: cowatchTitleMockResponse(12) }),
      ),
    )
    const user = userEvent.setup()
    const { router } = await renderNew(
      '/cowatch/titles/new?query=프리렌&tmdbId=209867',
    )
    await screen.findByRole('table', { name: '저장 전 회차 표' })

    await user.click(saveButton())

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/titles/12'),
    )
    expect(router.state.location.search).toEqual({ step: 2 })
    expect(router.state.location.state.cowatchAutoPoster).toBe(true)
    expect(requestsTo('/v1/cowatch-titles', 'POST')[0].body).toStrictEqual({
      tmdbId: 209867,
      kind: 'TV',
    })
    expect(requestsTo('/v1/cowatch-titles/12')).toHaveLength(0)
    expect(router.history.canGoBack()).toBe(false)
  })

  it('케이스 27 — 이미 있으면 문구와 그 작품 화면 링크를 보이고 옮기지 않는다', async () => {
    const user = userEvent.setup()
    const { router } = await renderNew(
      '/cowatch/titles/new?query=프리렌&tmdbId=209867',
    )
    await screen.findByRole('table', { name: '저장 전 회차 표' })

    await user.click(saveButton())

    expect(
      await screen.findByText(/이미 저장된 TMDB 작품이다/),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: '그 작품 화면으로' }),
    ).toHaveAttribute('href', '/cowatch/titles/12?step=1')
    expect(router.state.location.pathname).toBe('/cowatch/titles/new')
  })

  it.each([
    [
      502,
      'tmdb-unavailable',
      'TMDB가 응답하지 않거나 TMDB에서 작품이 없어졌다',
    ],
    [504, 'collect-timeout', '제한 시간 안에 끝내지 못해 저장하지 않았다'],
    [404, 'not-found', 'TMDB에서 이 작품을 찾을 수 없다'],
  ])(
    '케이스 28 — 저장이 %s %s면 문구를 보이고 작품 없이 버튼을 다시 켠다',
    async (status, slug, message) => {
      server.use(
        http.post('*/v1/cowatch-titles', async () => {
          await delay(30)
          return problem(status, slug)
        }),
      )
      const user = userEvent.setup()
      const { router } = await renderNew(
        '/cowatch/titles/new?query=귀환자&tmdbId=229110',
      )
      await screen.findByRole('table', { name: '저장 전 회차 표' })

      await user.click(saveButton())
      expect(await screen.findByText('최대 45초')).toBeInTheDocument()

      expect(await screen.findByText(message)).toBeInTheDocument()
      expect(saveButton()).toBeEnabled()
      expect(router.state.location.pathname).toBe('/cowatch/titles/new')
    },
  )
})

describe('영화 (SD-32·SD-33)', () => {
  it('케이스 121 — 「포뇨」 후보는 서버 순서대로 영화·TV를 섞고 행마다 종류를 붙이며 영화 연도는 개봉 해다', async () => {
    const user = userEvent.setup()
    await renderNew()
    await search(user, '포뇨')

    const list = await screen.findByRole('list', { name: 'TMDB 후보' })
    const rows = within(list).getAllByRole('listitem')
    expect(rows).toHaveLength(2)
    expect(within(rows[0]).getByText('영화')).toBeInTheDocument()
    expect(within(rows[0]).getByText('벼랑 위의 포뇨')).toBeInTheDocument()
    expect(
      within(rows[0]).getByText('2008 · 崖の上のポニョ'),
    ).toBeInTheDocument()
    expect(within(rows[1]).getByText('TV')).toBeInTheDocument()
    expect(within(rows[1]).getByText('포뇨와 바다 친구들')).toBeInTheDocument()
    // 같은 TMDB 번호라도 저장 여부는 종류별이다 — 영화는 작품 40이고 TV는 고를 수 있다.
    expect(
      within(rows[0]).getByRole('button', { name: '벼랑 위의 포뇨 선택' }),
    ).toBeDisabled()
    expect(
      within(rows[1]).getByRole('button', { name: '포뇨와 바다 친구들 선택' }),
    ).toBeEnabled()
  })

  it('케이스 122 — 영화를 고르면 kind=MOVIE로 미리 보고 회차 자리 「영화」·6,120초를 보이며 그대로 저장한다', async () => {
    server.use(
      candidatesWith([
        {
          tmdbId: 12429,
          kind: 'MOVIE',
          title: '벼랑 위의 포뇨',
          originalTitle: '崖の上のポニョ',
          firstAirDate: '2008-07-19',
          netflixTitleIds: [70106454],
          savedCowatchTitleId: null,
        },
      ]),
      http.post('*/v1/cowatch-titles', () =>
        HttpResponse.json({ result: cowatchTitleMockResponse(40) }),
      ),
    )
    const user = userEvent.setup()
    const { router } = await renderNew()
    await search(user, '포뇨')
    await user.click(
      await screen.findByRole('button', { name: '벼랑 위의 포뇨 선택' }),
    )

    await waitFor(() =>
      expect(router.state.location.search).toMatchObject({
        kind: 'MOVIE',
        tmdbId: 12429,
      }),
    )
    const table = await screen.findByRole('table', { name: '저장 전 회차 표' })
    const previewQuery = requestsTo('/tmdb-preview')[0].url.searchParams
    expect(previewQuery.get('tmdbId')).toBe('12429')
    expect(previewQuery.get('kind')).toBe('MOVIE')
    const rows = within(table).getAllByRole('row').slice(1)
    expect(rows).toHaveLength(1)
    expect(within(rows[0]).getByText('영화')).toBeInTheDocument()
    expect(within(rows[0]).getByText('6,120')).toBeInTheDocument()
    expect(screen.getByText('1화 · 영화')).toBeInTheDocument()
    expect(screen.queryByText(/^회차 \d+화$/)).not.toBeInTheDocument()
    expect(screen.queryByText(/^TMDB 시즌/)).not.toBeInTheDocument()

    await user.click(saveButton())

    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/cowatch/titles/40'),
    )
    expect(router.state.location.search).toEqual({ step: 2 })
    expect(requestsTo('/v1/cowatch-titles', 'POST')[0].body).toStrictEqual({
      tmdbId: 12429,
      kind: 'MOVIE',
    })
  })

  it('케이스 122 — 개봉 전 영화는 「개봉 전이라 회차가 없다」이고 저장은 된다', async () => {
    server.use(
      http.get('*/v1/cowatch-titles/tmdb-preview', () =>
        HttpResponse.json({
          episodes: [],
          specialsSkipped: 0,
          upcomingSkipped: 1,
        }),
      ),
    )
    await renderNew('/cowatch/titles/new?kind=MOVIE&tmdbId=12429')

    expect(
      await screen.findByText('개봉 전이라 회차가 없다'),
    ).toBeInTheDocument()
    expect(screen.queryByText(/방영 전 1화/)).not.toBeInTheDocument()
    expect(saveButton()).toBeEnabled()
  })

  it.each([
    ['/cowatch/titles/new?kind=ANIME&tmdbId=12429'],
    ['/cowatch/titles/new?tmdbId=12429'],
  ])('케이스 123 — 주소 %s 는 TV로 미리 본다', async (path) => {
    await renderNew(path)

    await screen.findByRole('table', { name: '저장 전 회차 표' })
    const previewQuery = requestsTo('/tmdb-preview')[0].url.searchParams
    expect(previewQuery.get('tmdbId')).toBe('12429')
    expect(previewQuery.get('kind')).toBe('TV')
    expect(screen.getByText('회차 6화')).toBeInTheDocument()
  })
})
