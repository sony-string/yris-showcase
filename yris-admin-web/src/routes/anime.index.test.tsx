import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { AnimeWorkspaceRow } from '@/schemas/anime'

/**
 * 작품 대시보드 — 타일·영역 격리·폴링 (SPEC 케이스 1~5).
 *
 * 조회는 MSW로만 가른다. 폴링 검증은 실제 20초를 기다릴 수 없으므로 가짜 타이머를 쓰되,
 * `shouldAdvanceTime`으로 시계가 저절로 흐르게 해 Testing Library의 `findBy*`도 함께 산다.
 */

function summaryResponse(overrides: Record<string, number> = {}) {
  return {
    animeCount: 7,
    runningAnimeCount: 1,
    failedAnimeCount: 1,
    pendingReviewViewCount: 80,
    ...overrides,
  }
}

function workspaceRow(
  animeId: number,
  displayTitle: string,
): AnimeWorkspaceRow {
  return {
    animeId,
    displayTitle,
    latestJobStatus: 'succeeded',
    jobCount: 2,
    requestedRange: { start: 1, end: 12 },
    pendingReviewViewCount: 3,
    isWithdrawn: false,
    episodeSeasons: [],
    lastReview: null,
  }
}

function pageResponse(items: AnimeWorkspaceRow[]) {
  return { items, page: 1, size: 10, totalCount: items.length }
}

const summaryArea = () => screen.getByRole('region', { name: '현황 요약' })
const listArea = () => screen.getByRole('region', { name: '작품 목록' })

afterEach(() => {
  vi.useRealTimers()
})

describe('<AnimeDashboardPage />', () => {
  it('「새 작품 등록」은 등록 화면으로 간다 (SPEC-FDH-135-list-ui 케이스 10)', async () => {
    await renderAppWithSession({ initialPath: '/anime' })

    expect(
      await screen.findByRole('link', { name: '새 작품 등록' }),
    ).toHaveAttribute('href', '/anime/manage/new')
  })

  it('요약 응답의 4수치를 타일 네 개로 표시한다', async () => {
    server.use(
      http.get('*/v1/dashboard/summary', () =>
        HttpResponse.json(summaryResponse()),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime' })

    expect(
      await screen.findByRole('group', { name: '등록 작품' }),
    ).toHaveTextContent('7')
    expect(screen.getByRole('group', { name: '실행 중' })).toHaveTextContent(
      '1',
    )
    expect(
      screen.getByRole('group', { name: '최근 실행 실패' }),
    ).toHaveTextContent('1')
    expect(
      screen.getByRole('group', { name: '검수 대기 뷰' }),
    ).toHaveTextContent('80')
  })

  it('요약 조회만 실패하면 타일 영역만 오류·재시도를 보이고 목록·검색은 그대로 동작한다', async () => {
    server.use(
      http.get(
        '*/v1/dashboard/summary',
        () => new HttpResponse(null, { status: 500 }),
      ),
      http.get('*/v1/anime', () =>
        HttpResponse.json(pageResponse([workspaceRow(23, '스파이 패밀리')])),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime' })

    expect(
      await within(summaryArea()).findByText('불러오지 못했습니다'),
    ).toBeInTheDocument()
    expect(
      within(summaryArea()).getByRole('button', {
        name: '현황 요약 다시 시도',
      }),
    ).toBeInTheDocument()
    expect(within(listArea()).getByText('스파이 패밀리')).toBeInTheDocument()
    expect(
      within(listArea()).queryByText('불러오지 못했습니다'),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('combobox', { name: '작품 검색' })).toBeEnabled()
  })

  it('목록 조회만 실패하면 목록 영역만 오류·재시도를 보인다', async () => {
    server.use(
      http.get('*/v1/dashboard/summary', () =>
        HttpResponse.json(summaryResponse()),
      ),
      http.get('*/v1/anime', () => new HttpResponse(null, { status: 500 })),
    )

    await renderAppWithSession({ initialPath: '/anime' })

    expect(
      await within(listArea()).findByText('불러오지 못했습니다'),
    ).toBeInTheDocument()
    expect(
      within(listArea()).getByRole('button', { name: '작품 목록 다시 시도' }),
    ).toBeInTheDocument()
    expect(
      within(summaryArea()).getByRole('group', { name: '등록 작품' }),
    ).toHaveTextContent('7')
    expect(
      within(summaryArea()).queryByText('불러오지 못했습니다'),
    ).not.toBeInTheDocument()
  })

  it('다시 시도를 누르면 실패했던 영역만 다시 조회해 복구된다', async () => {
    let isFirstCall = true
    server.use(
      http.get('*/v1/anime', () => {
        if (isFirstCall) {
          isFirstCall = false
          return new HttpResponse(null, { status: 500 })
        }
        return HttpResponse.json(
          pageResponse([workspaceRow(23, '스파이 패밀리')]),
        )
      }),
    )

    await renderAppWithSession({ initialPath: '/anime' })
    await within(listArea()).findByText('불러오지 못했습니다')

    await userEvent.click(
      within(listArea()).getByRole('button', { name: '작품 목록 다시 시도' }),
    )

    expect(await screen.findByText('스파이 패밀리')).toBeInTheDocument()
  })

  it('20초가 지나면 요약·목록을 다시 조회하고 새 정렬을 그대로 반영한다', async () => {
    let summaryRequestCount = 0
    let listRequestCount = 0
    server.use(
      http.get('*/v1/dashboard/summary', () => {
        summaryRequestCount += 1
        return HttpResponse.json(
          summaryResponse({ runningAnimeCount: summaryRequestCount }),
        )
      }),
      http.get('*/v1/anime', () => {
        listRequestCount += 1
        const rows = [
          workspaceRow(23, '스파이 패밀리'),
          workspaceRow(41, '체인소 맨'),
        ]
        // 두 번째 조회부터는 서버 정렬이 뒤집힌 결과를 내려준다.
        return HttpResponse.json(
          pageResponse(listRequestCount === 1 ? rows : [...rows].reverse()),
        )
      }),
    )

    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderAppWithSession({ initialPath: '/anime' })
    await screen.findByText('스파이 패밀리')
    expect(within(listArea()).getAllByRole('row')[1]).toHaveTextContent(
      '스파이 패밀리',
    )

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })

    expect(summaryRequestCount).toBe(2)
    expect(listRequestCount).toBe(2)
    expect(within(listArea()).getAllByRole('row')[1]).toHaveTextContent(
      '체인소 맨',
    )
    expect(screen.getByRole('group', { name: '실행 중' })).toHaveTextContent(
      '2',
    )
  })

  it('폴링이 한 번 실패해도 다음 주기가 성공하면 오류 표시가 저절로 걷힌다', async () => {
    let listRequestCount = 0
    server.use(
      http.get('*/v1/anime', () => {
        listRequestCount += 1
        if (listRequestCount === 1) {
          return new HttpResponse(null, { status: 500 })
        }
        return HttpResponse.json(
          pageResponse([workspaceRow(23, '스파이 패밀리')]),
        )
      }),
    )

    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderAppWithSession({ initialPath: '/anime' })
    expect(
      await within(listArea()).findByText('불러오지 못했습니다'),
    ).toBeInTheDocument()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })

    expect(within(listArea()).getByText('스파이 패밀리')).toBeInTheDocument()
    expect(
      within(listArea()).queryByText('불러오지 못했습니다'),
    ).not.toBeInTheDocument()
  })
})
