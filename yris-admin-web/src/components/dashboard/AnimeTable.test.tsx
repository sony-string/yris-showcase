import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { AnimeWorkspaceRow } from '@/schemas/anime'
import { formatShortTimestamp } from '@/lib/format-timestamp'

/**
 * 작품 목록 — 행 표시·페이징·빈 상태·행 라우팅 (SPEC 케이스 6~12·18).
 *
 * 목록은 대시보드 화면 안에서만 존재하므로 화면째 띄워 검증한다 — 페이지 상태와 자동 보정이
 * 라우트 컴포넌트와 목록 사이에 걸쳐 있어 따로 떼면 그 배선이 빠진다.
 */

function workspaceRow(
  overrides: Partial<AnimeWorkspaceRow> & Pick<AnimeWorkspaceRow, 'animeId'>,
): AnimeWorkspaceRow {
  return {
    displayTitle: `작품 ${overrides.animeId}`,
    latestJobStatus: 'succeeded',
    jobCount: 2,
    requestedRange: { start: 1, end: 12 },
    pendingReviewViewCount: 3,
    isWithdrawn: false,
    episodeSeasons: [],
    lastReview: null,
    ...overrides,
  }
}

function rowsOfPage(page: number, count: number): AnimeWorkspaceRow[] {
  return Array.from({ length: count }, (_, index) =>
    workspaceRow({ animeId: (page - 1) * 10 + index + 1 }),
  )
}

const listArea = () => screen.getByRole('region', { name: '작품 목록' })

function tableRow(displayTitle: string) {
  const row = within(listArea())
    .getAllByRole('row')
    .find((candidate) => candidate.textContent?.includes(displayTitle))
  if (!row) throw new Error(`${displayTitle} 행을 찾지 못했다`)
  return row
}

/** 행 오른쪽의 검수 대기 뷰 수 칸 — 행 안의 다른 숫자와 섞이지 않게 칸으로 좁힌다. */
function pendingReviewCell(displayTitle: string) {
  const cells = within(tableRow(displayTitle)).getAllByRole('cell')
  return cells[cells.length - 1]
}

afterEach(() => {
  vi.useRealTimers()
})

describe('<AnimeTable />', () => {
  it('페이지 번호를 누르면 그 페이지를 조회해 행을 갈아 끼우고 현재 페이지를 표시한다', async () => {
    server.use(
      http.get('*/v1/anime', ({ request }) => {
        const page = Number(new URL(request.url).searchParams.get('page'))
        return HttpResponse.json({
          items: page === 1 ? rowsOfPage(1, 10) : rowsOfPage(2, 7),
          page,
          size: 10,
          totalCount: 17,
        })
      }),
    )

    await renderAppWithSession({ initialPath: '/anime' })
    expect(await screen.findByText('작품 1')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: '2페이지' }))

    expect(await screen.findByText('작품 11')).toBeInTheDocument()
    expect(screen.queryByText('작품 1')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '2페이지' })).toHaveAttribute(
      'aria-current',
      'page',
    )
  })

  it('갱신된 전체 건수로 현재 페이지가 범위 밖이 되면 마지막 페이지로 스스로 옮겨 간다', async () => {
    let totalCount = 25
    server.use(
      http.get('*/v1/anime', ({ request }) => {
        const page = Number(new URL(request.url).searchParams.get('page'))
        const offset = (page - 1) * 10
        const remaining = Math.max(0, Math.min(10, totalCount - offset))
        return HttpResponse.json({
          items: rowsOfPage(page, remaining),
          page,
          size: 10,
          totalCount,
        })
      }),
    )

    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('작품 1')

    await userEvent.click(screen.getByRole('button', { name: '3페이지' }))
    expect(await screen.findByText('작품 21')).toBeInTheDocument()

    // 다음 폴링에서 작품이 9개로 줄면 3페이지는 사라진 페이지가 된다.
    totalCount = 9
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })

    expect(screen.getByRole('button', { name: '1페이지' })).toHaveAttribute(
      'aria-current',
      'page',
    )
    expect(screen.getByText('작품 1')).toBeInTheDocument()
    expect(await screen.findByText('1–9 / 전체 9개')).toBeInTheDocument()
  })

  it('보던 중에 작품이 전부 사라지면 빈 상태를 그리고 페이지는 1로 돌아간다', async () => {
    let totalCount = 25
    server.use(
      http.get('*/v1/anime', ({ request }) => {
        const page = Number(new URL(request.url).searchParams.get('page'))
        const offset = (page - 1) * 10
        const remaining = Math.max(0, Math.min(10, totalCount - offset))
        return HttpResponse.json({
          items: rowsOfPage(page, remaining),
          page,
          size: 10,
          totalCount,
        })
      }),
    )

    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('작품 1')
    await userEvent.click(screen.getByRole('button', { name: '3페이지' }))
    await screen.findByText('작품 21')

    totalCount = 0
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })

    expect(
      await screen.findByText(
        '등록된 작품이 없습니다. 작품을 등록하면 파이프라인 현황이 여기에 표시됩니다.',
      ),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('button', { name: '3페이지' }),
    ).not.toBeInTheDocument()
  })

  it('등록 작품이 0개면 시작 안내와 작품 등록 링크를 그린다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({ items: [], page: 1, size: 10, totalCount: 0 }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime' })

    expect(
      await screen.findByText(
        '등록된 작품이 없습니다. 작품을 등록하면 파이프라인 현황이 여기에 표시됩니다.',
      ),
    ).toBeInTheDocument()
    expect(
      within(listArea()).getByRole('link', { name: '작품 등록' }),
    ).toHaveAttribute('href', '/anime/manage/new')
  })

  it('행을 클릭하면 그 작품 워크스페이스로 이동한다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [workspaceRow({ animeId: 23, displayTitle: '스파이 패밀리' })],
          page: 1,
          size: 10,
          totalCount: 1,
        }),
      ),
    )

    const { router } = await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('스파이 패밀리')

    await userEvent.click(
      within(listArea()).getByRole('link', { name: '스파이 패밀리' }),
    )

    // 작품 주소는 index 라우트가 첫 탭으로 보낸다 — 도착지는 개요 탭이다
    // (SPEC-FDH-134-workspace-nav LD-3).
    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/anime/23/overviews')
    })
  })

  it('잡 상태 5종을 상태별 배지 라벨과 색 계열로 그린다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            workspaceRow({ animeId: 1, latestJobStatus: 'queued' }),
            workspaceRow({ animeId: 2, latestJobStatus: 'running' }),
            workspaceRow({ animeId: 3, latestJobStatus: 'succeeded' }),
            workspaceRow({ animeId: 4, latestJobStatus: 'failed' }),
            workspaceRow({ animeId: 5, latestJobStatus: 'canceled' }),
          ],
          page: 1,
          size: 10,
          totalCount: 5,
        }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime' })

    // 「실행 중」은 요약 타일 라벨에도 있어 목록 영역 안에서만 찾는다.
    const list = within(
      await screen.findByRole('region', { name: '작품 목록' }),
    )

    expect(list.getByText('대기')).toHaveAttribute('data-variant', 'cyan')
    expect(list.getByText('실행 중')).toHaveAttribute('data-variant', 'blue')
    expect(list.getByText('성공')).toHaveAttribute('data-variant', 'green')
    expect(list.getByText('실패')).toHaveAttribute('data-variant', 'red')
    expect(list.getByText('취소')).toHaveAttribute('data-variant', 'neutral')
  })

  it('철회된 작품 행에는 철회됨 배지를 상태 배지와 나란히 그린다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            workspaceRow({
              animeId: 77,
              displayTitle: '리코리스 리코일',
              isWithdrawn: true,
            }),
            workspaceRow({ animeId: 23, displayTitle: '스파이 패밀리' }),
          ],
          page: 1,
          size: 10,
          totalCount: 2,
        }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('리코리스 리코일')

    expect(tableRow('리코리스 리코일')).toHaveTextContent('철회됨')
    expect(tableRow('스파이 패밀리')).not.toHaveTextContent('철회됨')
  })

  it('실행 이력이 없는 작품 행은 요청 이력 없음만 적고 상태 배지를 달지 않는다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            workspaceRow({
              animeId: 31,
              displayTitle: '강철의 연금술사',
              latestJobStatus: null,
              jobCount: 0,
              requestedRange: null,
            }),
          ],
          page: 1,
          size: 10,
          totalCount: 1,
        }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('강철의 연금술사')

    expect(tableRow('강철의 연금술사')).toHaveTextContent('요청 이력 없음')
    expect(tableRow('강철의 연금술사')).toHaveTextContent('실행 이력 0건')
    expect(screen.queryByText('성공')).not.toBeInTheDocument()
  })

  it('발주 이력이 있는 행은 누적 요청 회차 범위를 적는다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            workspaceRow({
              animeId: 23,
              displayTitle: '스파이 패밀리',
              requestedRange: { start: 1, end: 12 },
            }),
          ],
          page: 1,
          size: 10,
          totalCount: 1,
        }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime' })

    expect(await screen.findByText(/누적 요청 1–12화/)).toBeInTheDocument()
  })

  it('행마다 자기 작품의 검수 대기 뷰 수를 표시한다', async () => {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: [
            workspaceRow({
              animeId: 23,
              displayTitle: '스파이 패밀리',
              pendingReviewViewCount: 18,
            }),
            workspaceRow({
              animeId: 41,
              displayTitle: '체인소 맨',
              pendingReviewViewCount: 4,
            }),
          ],
          page: 1,
          size: 10,
          totalCount: 2,
        }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('스파이 패밀리')

    expect(pendingReviewCell('스파이 패밀리')).toHaveTextContent('18')
    expect(pendingReviewCell('체인소 맨')).toHaveTextContent('4')
  })
})

describe('<AnimeTable /> 회차 칩·마지막 검수 (SPEC-FDH-338)', () => {
  const twoSeasons = [
    {
      season: 1,
      registeredCount: 24,
      generatedCount: 24,
      publishedCount: 23,
      hiddenCount: 1,
    },
    {
      season: 2,
      registeredCount: 23,
      generatedCount: 6,
      publishedCount: 0,
      hiddenCount: 0,
    },
  ]

  function serveRows(rows: AnimeWorkspaceRow[]) {
    server.use(
      http.get('*/v1/anime', () =>
        HttpResponse.json({
          items: rows,
          page: 1,
          size: 10,
          totalCount: rows.length,
        }),
      ),
    )
  }

  const chipsOf = (displayTitle: string) =>
    within(tableRow(displayTitle)).getByRole('button', { name: /^등록/ })

  it('칩에는 시즌 합계를 보이고, 생성이 게시보다 많으면 게시 칩을 코랄로 그린다', async () => {
    serveRows([
      workspaceRow({
        animeId: 12,
        displayTitle: '주술회전',
        episodeSeasons: twoSeasons,
      }),
    ])
    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('주술회전')

    const chips = chipsOf('주술회전')
    expect(chips).toHaveAccessibleName('등록 47화 · 생성 30화 · 게시 23화')
    expect(within(chips).getByText('게시').closest('span')).toHaveClass(
      'text-brand-coral',
    )
    expect(within(chips).getByText('등록').closest('span')).not.toHaveClass(
      'text-brand-coral',
    )
  })

  it('회차 축이 없는 작품은 칩을 그리지 않는다', async () => {
    serveRows([workspaceRow({ animeId: 31, displayTitle: '강철의 연금술사' })])
    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('강철의 연금술사')

    expect(
      within(tableRow('강철의 연금술사')).queryByRole('button', {
        name: /^등록/,
      }),
    ).not.toBeInTheDocument()
    expect(tableRow('강철의 연금술사')).toHaveTextContent('실행 이력 2건')
  })

  it('칩에 마우스를 올리면 시즌별 표를 띄우고, 시즌이 둘 이상이면 합계 줄을 단다', async () => {
    serveRows([
      workspaceRow({
        animeId: 12,
        displayTitle: '주술회전',
        episodeSeasons: twoSeasons,
      }),
      workspaceRow({
        animeId: 41,
        displayTitle: '체인소 맨',
        episodeSeasons: [twoSeasons[0]],
      }),
    ])
    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('주술회전')

    await userEvent.hover(chipsOf('주술회전'))
    const tooltip = await screen.findByRole('tooltip')
    const seasonTwo = within(tooltip).getByRole('row', { name: /시즌 2/ })
    const [registered, generated, published, hidden] =
      within(seasonTwo).getAllByRole('cell')
    expect(
      [registered, generated, published, hidden].map((c) => c.textContent),
    ).toEqual(['23', '6', '0', '0'])
    expect(published).toHaveClass('text-brand-coral-soft')
    expect(hidden).not.toHaveClass('text-brand-coral-soft')
    expect(
      within(within(tooltip).getByRole('row', { name: /시즌 1/ }))
        .getAllByRole('cell')
        .at(3),
    ).toHaveClass('text-brand-coral-soft')
    expect(
      within(tooltip).getByRole('row', { name: /합계/ }),
    ).toHaveTextContent('합계4730231')

    await userEvent.unhover(chipsOf('주술회전'))
    await userEvent.hover(chipsOf('체인소 맨'))
    await waitFor(() => {
      expect(screen.getByRole('tooltip')).toHaveTextContent('시즌 1')
    })
    expect(
      within(screen.getByRole('tooltip')).queryByRole('row', { name: /합계/ }),
    ).not.toBeInTheDocument()
  })

  it('키보드 초점이 칩에 오면 시즌별 표를 띄운다', async () => {
    serveRows([
      workspaceRow({
        animeId: 12,
        displayTitle: '주술회전',
        episodeSeasons: twoSeasons,
      }),
    ])
    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('주술회전')

    const chips = chipsOf('주술회전')
    while (document.activeElement !== chips) {
      await userEvent.tab()
    }

    expect(await screen.findByRole('tooltip')).toHaveTextContent('시즌 2')
  })

  it('칩을 눌러도 작품으로 이동하지 않는다', async () => {
    serveRows([
      workspaceRow({
        animeId: 12,
        displayTitle: '주술회전',
        episodeSeasons: twoSeasons,
      }),
    ])
    const { router } = await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('주술회전')

    await userEvent.click(chipsOf('주술회전'))

    expect(router.state.location.pathname).toBe('/anime')
  })

  it('마지막 검수가 있으면 이름과 시각을, 없으면 빈 칸을 그린다', async () => {
    const occurredAt = '2026-10-22T12:40:00Z'
    serveRows([
      workspaceRow({
        animeId: 12,
        displayTitle: '주술회전',
        lastReview: { actorName: '김민우', occurredAt },
      }),
      workspaceRow({ animeId: 44, displayTitle: '죠죠의 기묘한 모험' }),
    ])
    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('주술회전')

    const reviewCell = (title: string) =>
      within(tableRow(title)).getAllByRole('cell')[1]
    expect(reviewCell('주술회전')).toHaveTextContent(
      `김민우마지막 검수 · ${formatShortTimestamp(occurredAt)}`,
    )
    expect(reviewCell('죠죠의 기묘한 모험')).toBeEmptyDOMElement()
  })
})
