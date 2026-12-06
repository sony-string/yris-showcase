import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { JobRow } from '@/schemas/anime-overview'

/**
 * 개요 탭 전체 — 20초 동주기 폴링·조작 후 재조회·영역 격리·펼침 유지
 * (SPEC 케이스 8·19·20·21).
 */

const historyArea = () => screen.getByRole('region', { name: '실행 이력' })

function jobRow(overrides: Partial<JobRow> & Pick<JobRow, 'jobId'>): JobRow {
  return {
    jobType: 'incremental',
    status: 'running',
    stageStates: {
      collect: {
        status: 'done',
        unitCount: 4,
        isolatedCount: 0,
        succeededCount: 4,
      },
    },
    failureReason: null,
    requestedRange: { start: 8, end: 17 },
    requestedIsEmpty: false,
    effectiveRange: null,
    effectiveIsEmpty: null,
    traceUrl: null,
    queuedAt: '2026-08-14T05:30:00Z',
    cancelRequestedAt: null,
    cancelRequestedBy: null,
    ...overrides,
  }
}

afterEach(() => {
  vi.useRealTimers()
})

describe('<OverviewTab />', () => {
  it('20초마다 다섯 영역의 조회를 함께 다시 부른다', async () => {
    const counts = {
      progress: 0,
      registration: 0,
      signals: 0,
      commands: 0,
      jobs: 0,
    }
    server.use(
      http.get('*/v1/anime/:animeId/progress', () => {
        counts.progress += 1
        return HttpResponse.json({
          displayTitle: '스파이 패밀리',
          jobCount: 1,
          progressedThrough: 7,
          latestJob: null,
        })
      }),
      http.get('*/v1/anime/:animeId/registration', () => {
        counts.registration += 1
        return HttpResponse.json({
          wikiEntrypoint: null,
          sourceToggles: {},
          anilistMediaIds: null,
          tmdbSeriesId: null,
          blockSelection: ['summary', 'relationship'],
          musicSource: 'youtube',
          withdrawnAt: null,
          withdrawnBy: null,
        })
      }),
      http.get('*/v1/anime/:animeId/blocking-signals', () => {
        counts.signals += 1
        return HttpResponse.json({
          subtitleMappingUnresolvedCount: 0,
          subtitleAbsenceUnconfirmedCount: 0,
        })
      }),
      http.get('*/v1/anime/:animeId/pending-commands', () => {
        counts.commands += 1
        return HttpResponse.json({ items: [], hasActiveJob: false })
      }),
      http.get('*/v1/anime/:animeId/jobs', () => {
        counts.jobs += 1
        return HttpResponse.json({ items: [jobRow({ jobId: 'job-42' })] })
      }),
    )

    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })
    await waitFor(() => expect(counts.jobs).toBe(1))

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })

    await waitFor(() => {
      expect(counts).toStrictEqual({
        progress: 2,
        registration: 2,
        signals: 2,
        commands: 2,
        jobs: 2,
      })
    })
  })

  it('폴링이 행을 다시 그려도 펼쳐 둔 잡은 펼친 채로 남는다', async () => {
    let status = 'running'
    server.use(
      http.get('*/v1/anime/:animeId/jobs', () =>
        HttpResponse.json({ items: [jobRow({ jobId: 'job-42', status })] }),
      ),
    )

    vi.useFakeTimers({ shouldAdvanceTime: true })
    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await userEvent.click(
      within(historyArea()).getAllByRole('button', { expanded: false })[0],
    )
    expect(
      within(historyArea()).getByRole('button', { expanded: true }),
    ).toBeInTheDocument()

    status = 'failed'
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000)
    })

    expect(await within(historyArea()).findByText('실패')).toBeInTheDocument()
    expect(
      within(historyArea()).getByRole('button', { expanded: true }),
    ).toBeInTheDocument()
  })

  it('반영 실행이 성공하면 실행 이력과 미소화 명령을 곧바로 다시 부른다', async () => {
    let jobsRequestCount = 0
    let commandsRequestCount = 0
    server.use(
      http.get('*/v1/anime/:animeId/jobs', () => {
        jobsRequestCount += 1
        return HttpResponse.json({ items: [] })
      }),
      http.get('*/v1/anime/:animeId/pending-commands', () => {
        commandsRequestCount += 1
        return HttpResponse.json({
          items: [
            {
              commandId: 'cmd-901',
              commandType: 'block_regen',
              targetLabel: '12화 · KO · 인물 관계도',
              createdAt: '2026-08-13T05:20:00Z',
            },
          ],
          hasActiveJob: false,
        })
      }),
      // 발주 응답은 빈 바디 200이다 — 잡 식별자는 응답 시점에 없다.
      http.post(
        '*/v1/anime/:animeId/jobs',
        () => new HttpResponse(null, { status: 200 }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '미소화 검수 명령' })
    const jobsBefore = jobsRequestCount
    const commandsBefore = commandsRequestCount

    await userEvent.click(
      screen.getByRole('button', { name: '반영 실행 (1건)' }),
    )

    expect(
      await screen.findByText(
        '발주를 접수했습니다 — 실행 이력에 곧 나타납니다',
      ),
    ).toBeInTheDocument()
    await waitFor(() => {
      expect(jobsRequestCount).toBeGreaterThan(jobsBefore)
      expect(commandsRequestCount).toBeGreaterThan(commandsBefore)
    })
  })

  it('실행 이력 조회만 실패하면 그 영역만 오류·재시도로 처리하고 나머지는 그대로 둔다', async () => {
    server.use(
      http.get(
        '*/v1/anime/:animeId/jobs',
        () => new HttpResponse(null, { status: 500 }),
      ),
      // 등록 설정 응답을 여기서 못 박는다. 작품 등록 슬라이스가 같은 경로에 자기 모양의 목을
      // 먼저 걸어 두어 목 기본값으로는 이 카드가 오류로 떨어진다 — 두 모양의 정본은 이 두
      // 슬라이스가 아니라 그 엔드포인트의 소유자가 정한다. 값은 목 기본 데이터와 같다.
      http.get('*/v1/anime/:animeId/registration', () =>
        HttpResponse.json({
          wikiEntrypoint: 'https://namu.wiki/w/스파이 패밀리',
          sourceToggles: { subs: true, anilistImage: true },
          anilistMediaIds: [
            { season: 1, mediaId: 153800 },
            { season: 2, mediaId: 167223 },
          ],
          tmdbSeriesId: 209867,
          blockSelection: ['summary', 'relationship'],
          musicSource: 'youtube',
          withdrawnAt: null,
          withdrawnBy: null,
        }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '실행 이력' }),
    ).toHaveTextContent('불러오지 못했습니다')
    expect(
      within(historyArea()).getByRole('button', {
        name: '실행 이력 다시 시도',
      }),
    ).toBeInTheDocument()
    expect(
      await screen.findByRole('region', { name: '작품 요약' }),
    ).toHaveTextContent('스파이 패밀리')
    expect(
      await screen.findByRole('region', { name: '등록 설정' }),
    ).toHaveTextContent('시즌 1')
    expect(
      await screen.findByRole('region', { name: '미소화 검수 명령' }),
    ).toBeInTheDocument()
  })
})
