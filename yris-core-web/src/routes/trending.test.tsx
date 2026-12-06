import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderApp } from '@/test/test-utils'
import { setMatchingMediaQueries } from '@/test/match-media'
import { givenAnonymous, openPanel, renderGuide } from '@/test/chat-page'
import {
  setEpisodePicker,
  type EpisodePickerRequest,
} from '@/lib/episode-picker'
import { i18n } from '@/lib/i18n'
import { TRENDING_WIDE_QUERY } from '@/components/trending/TrendingRanking'
import { BANNER_WIDE_QUERY } from './-MainBanner/MainBannerCarousel'
import ko from '@/locales/ko.json'

/**
 * 지금 많이 보는 가이드 (SPEC-FDH-401 §7 · §11 케이스 19~26).
 *
 * 폭은 `matchMedia` 스텁으로 가른다 — `(min-width: 1280px)`을 맞추면 순위가 서고, 아니면 마운트도 조회도 없다.
 * 기본 목은 1~10위이고 가이드 목 작품(501)이 7위다. 줄은 버튼이고 이름은 「제목 + 변화 문장」이다.
 */

const trendingRequests: URL[] = []

beforeEach(() => {
  trendingRequests.length = 0
  server.events.on('request:start', ({ request }) => {
    if (request.url.includes('/v1/anime/trending')) {
      trendingRequests.push(new URL(request.url))
    }
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  setEpisodePicker(null)
})

function givenWide() {
  setMatchingMediaQueries([TRENDING_WIDE_QUERY, BANNER_WIDE_QUERY])
}

function findRanking() {
  return screen.findByRole('complementary', { name: ko['trending.title'] })
}

function queryRanking() {
  return screen.queryByRole('complementary', { name: ko['trending.title'] })
}

describe('지금 많이 보는 가이드 — 메인', () => {
  it('케이스 19 — 폭 1440 · 10개면 1위 + 2~5위 · 마우스 올리면 10위까지 · 펼치기 버튼 aria-expanded', async () => {
    const user = userEvent.setup()
    givenWide()
    givenAnonymous()
    await renderApp({ initialPath: '/' })
    const ranking = await findRanking()

    expect(within(ranking).getAllByRole('listitem')).toHaveLength(5)
    const expand = within(ranking).getByRole('button', {
      name: ko['trending.expand'],
    })
    expect(expand).toHaveAttribute('aria-expanded', 'false')

    await user.hover(ranking)
    expect(within(ranking).getAllByRole('listitem')).toHaveLength(10)
    expect(expand).toHaveAttribute('aria-expanded', 'true')

    await user.unhover(ranking)
    expect(within(ranking).getAllByRole('listitem')).toHaveLength(5)

    // 마우스가 없는 기기 — 펼치기 버튼으로 연다.
    expand.click()
    await waitFor(() =>
      expect(within(ranking).getAllByRole('listitem')).toHaveLength(10),
    )
    expect(expand).toHaveAttribute('aria-expanded', 'true')
  })

  it('케이스 20 — 폭 1279면 순위 없음(조회도 없음) · 1280이면 있음', async () => {
    setMatchingMediaQueries([BANNER_WIDE_QUERY])
    givenAnonymous()
    const { unmount } = await renderApp({ initialPath: '/' })
    await screen.findByRole('region', { name: ko['curation.regionLabel'] })

    expect(queryRanking()).not.toBeInTheDocument()
    expect(trendingRequests).toHaveLength(0)
    unmount()

    givenWide()
    await renderApp({ initialPath: '/' })
    expect(await findRanking()).toBeInTheDocument()
    expect(trendingRequests).toHaveLength(1)
    expect(trendingRequests[0]?.searchParams.get('lang')).toBe('ko')
  })
})

describe('지금 많이 보는 가이드 — 오른쪽 열', () => {
  it('케이스 21 — 가이드 목록 1440이면 1~10위 전부 · 펼치기 버튼 없음', async () => {
    givenWide()
    givenAnonymous()
    await renderApp({ initialPath: '/anime' })
    const ranking = await findRanking()

    expect(within(ranking).getAllByRole('listitem')).toHaveLength(10)
    expect(
      within(ranking).queryByRole('button', { name: ko['trending.expand'] }),
    ).not.toBeInTheDocument()
  })

  it('케이스 21 — 가이드 목록에서 줄에 마우스를 올리면 그 줄만 포스터와 함께 커지고, 벗어나면 돌아온다', async () => {
    const user = userEvent.setup()
    givenWide()
    givenAnonymous()
    await renderApp({ initialPath: '/anime' })
    const ranking = await findRanking()
    const rows = within(ranking).getAllByRole('listitem')
    // 1위는 늘 포스터가 있다 — 2위부터 센다.
    const postersBelowTop = () =>
      rows.slice(1).filter((row) => row.querySelector('img') !== null)

    expect(postersBelowTop()).toHaveLength(0)
    await user.hover(rows[3] as HTMLElement)
    expect(postersBelowTop()).toEqual([rows[3]])

    await user.unhover(ranking)
    expect(postersBelowTop()).toHaveLength(0)
  })

  it('케이스 22 — 가이드 페이지에서 지금 작품이 7위면 7위 줄이 aria-current="page"', async () => {
    givenWide()
    givenAnonymous()
    await renderGuide()
    const rows = within(await findRanking()).getAllByRole('listitem')

    expect(within(rows[6]).getByRole('button')).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(within(rows[6]).getByText(ko['trending.current'])).toBeVisible()
    for (const row of rows.filter((_, index) => index !== 6)) {
      expect(within(row).getByRole('button')).not.toHaveAttribute(
        'aria-current',
      )
    }
  })

  it('케이스 23 — 가이드 페이지에서 챗봇 패널을 열면 순위 열이 사라진다', async () => {
    const user = userEvent.setup()
    givenWide()
    givenAnonymous()
    await renderGuide()
    await findRanking()

    await openPanel(user)

    expect(queryRanking()).not.toBeInTheDocument()
  })

  it('케이스 24 — 3위 줄을 누르면 회차 고르기 창이 trending_list로 열리고, 고르면 그 회차 가이드로', async () => {
    const user = userEvent.setup()
    givenWide()
    givenAnonymous()
    const { router } = await renderApp({ initialPath: '/anime' })
    const rows = within(await findRanking()).getAllByRole('listitem')
    const requests: EpisodePickerRequest[] = []
    setEpisodePicker({
      open: (request) => {
        requests.push(request)
        return Promise.resolve({ season: 1, episode: 2, method: 'list' })
      },
    })

    await user.click(within(rows[2]).getByRole('button'))

    expect(requests).toHaveLength(1)
    expect(requests[0]).toMatchObject({
      animeId: 14,
      openFrom: 'trending_list',
      current: { season: 1, episode: 1 },
    })
    await waitFor(() =>
      expect(router.state.location.pathname).toBe('/anime/14/guide/1/2'),
    )
  })

  it('케이스 25 — 조회 500이면 순위 모듈 없음 · 나머지 정상', async () => {
    server.use(
      http.get(
        '*/v1/anime/trending',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )
    givenWide()
    givenAnonymous()
    await renderApp({ initialPath: '/anime' })

    await screen.findAllByRole('button', { name: ko['anime.card.viewGuide'] })
    await waitFor(() => expect(trendingRequests).toHaveLength(1))
    await waitFor(() => expect(queryRanking()).not.toBeInTheDocument())
    expect(
      screen.queryByRole('status', { name: ko['common.loading'] }),
    ).not.toBeInTheDocument()
  })

  it('케이스 25 — items: []면 순위 모듈 없음 · 나머지 정상', async () => {
    server.use(
      http.get('*/v1/anime/trending', () =>
        HttpResponse.json({ takenAt: null, items: [] }),
      ),
    )
    givenWide()
    givenAnonymous()
    await renderApp({ initialPath: '/anime' })

    await screen.findAllByRole('button', { name: ko['anime.card.viewGuide'] })
    await waitFor(() => expect(trendingRequests).toHaveLength(1))
    await waitFor(() =>
      expect(
        screen.queryByRole('status', { name: ko['common.loading'] }),
      ).not.toBeInTheDocument(),
    )
    expect(queryRanking()).not.toBeInTheDocument()
  })

  it('순위 번호는 응답의 rank 그대로다 — 목록에서 내려간 작품이 빠져 번호가 건너뛰어도 다시 매기지 않는다', async () => {
    server.use(
      http.get('*/v1/anime/trending', () =>
        HttpResponse.json({
          takenAt: '2026-10-29T05:35:00Z',
          items: [
            { rank: 1, animeId: 101, title: '가', coverUrl: null, trend: null },
            { rank: 3, animeId: 103, title: '다', coverUrl: null, trend: null },
            { rank: 4, animeId: 104, title: '라', coverUrl: null, trend: null },
          ],
        }),
      ),
    )
    givenWide()
    givenAnonymous()
    await renderApp({ initialPath: '/anime' })
    const rows = within(await findRanking()).getAllByRole('listitem')

    expect(within(rows[1]).getByText('3')).toBeInTheDocument()
    expect(within(rows[2]).getByText('4')).toBeInTheDocument()
  })

  it('케이스 26 — UP 2 · DOWN 1 · NEW · SAME은 접근 이름(i18n 문장)으로 있고 null은 없다', async () => {
    server.use(
      http.get('*/v1/anime/trending', () =>
        HttpResponse.json({
          takenAt: '2026-10-29T05:35:00Z',
          items: [
            ['가', { kind: 'UP', delta: 2 }],
            ['나', { kind: 'DOWN', delta: 1 }],
            ['다', { kind: 'NEW' }],
            ['라', { kind: 'SAME' }],
            ['마', null],
            ['바', { kind: 'SIDEWAYS' }],
          ].map(([title, trend], index) => ({
            rank: index + 1,
            animeId: 100 + index,
            title,
            coverUrl: null,
            trend,
          })),
        }),
      ),
    )
    givenWide()
    givenAnonymous()
    await renderApp({ initialPath: '/anime' })
    const rows = within(await findRanking())
      .getAllByRole('listitem')
      .map((row) => within(row).getByRole('button'))

    expect(rows[0]).toHaveAccessibleName(
      expect.stringContaining(i18n.t('trending.trend.up', { n: 2 })),
    )
    expect(rows[1]).toHaveAccessibleName(
      expect.stringContaining(i18n.t('trending.trend.down', { n: 1 })),
    )
    expect(rows[2]).toHaveAccessibleName(
      expect.stringContaining(i18n.t('trending.trend.new')),
    )
    expect(rows[3]).toHaveAccessibleName(
      expect.stringContaining(i18n.t('trending.trend.same')),
    )
    // 변화가 없거나(null) 모르는 종류면 표시도 문장도 없다 — 이름이 제목뿐이다.
    expect(rows[4]).toHaveAccessibleName('마')
    expect(rows[5]).toHaveAccessibleName('바')
  })
})
