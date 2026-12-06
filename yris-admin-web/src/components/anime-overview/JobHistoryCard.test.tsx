import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { JobRow, StageState } from '@/schemas/anime-overview'

/**
 * 실행 이력 카드 — 전량 아코디언·9단계·구간 3상태·잡 취소·재시도 (SPEC 케이스 6·7·9·10·15·17·18·23).
 *
 * 아코디언 접힘은 Astryx Collapsible이 CSS로 처리하므로 DOM에는 접힌 내용도 남는다 —
 * 펼침 여부는 트리거의 `aria-expanded`로 본다(접근성 상태가 곧 화면 상태다).
 */

const historyArea = () => screen.getByRole('region', { name: '실행 이력' })

/** 파이프라인이 도는 순서 — 화면이 그려야 하는 순서의 정본이다. */
const STAGE_ORDER = [
  'collect',
  'mapping_validate',
  'subtitle_derive',
  'extract',
  'reconcile',
  'score',
  'enrich',
  'process',
  'materialize',
]

const NINE_STAGES: Record<string, StageState> = Object.fromEntries(
  STAGE_ORDER.map((key) => [
    key,
    { status: 'done', unitCount: 10, isolatedCount: 0, succeededCount: 10 },
  ]),
)

/** 단계 그리드에 그려진 키를 화면에 놓인 순서 그대로 읽는다. */
function renderedStageKeys() {
  const grid = within(historyArea()).getByRole('list', { name: '단계 진행' })
  return within(grid)
    .getAllByRole('listitem')
    .map((card) => within(card).getByText(/^[a-z_]+$/).textContent)
}

function jobRow(overrides: Partial<JobRow> & Pick<JobRow, 'jobId'>): JobRow {
  return {
    jobType: 'incremental',
    status: 'succeeded',
    stageStates: NINE_STAGES,
    failureReason: null,
    requestedRange: { start: 1, end: 12 },
    requestedIsEmpty: false,
    effectiveRange: { start: 1, end: 12 },
    effectiveIsEmpty: false,
    traceUrl: null,
    queuedAt: '2026-08-14T05:30:00Z',
    cancelRequestedAt: null,
    cancelRequestedBy: null,
    ...overrides,
  }
}

function jobsResponse(items: JobRow[]) {
  return http.get('*/v1/anime/:animeId/jobs', () =>
    HttpResponse.json({ items }),
  )
}

function progressResponse(progressedThrough: number | null) {
  return http.get('*/v1/anime/:animeId/progress', () =>
    HttpResponse.json({
      displayTitle: '스파이 패밀리',
      jobCount: 3,
      progressedThrough,
      latestJob: null,
    }),
  )
}

/** 접힌 행의 트리거 버튼들 — 화면에 그려진 순서 그대로 온다. */
function rowTriggers() {
  return within(historyArea()).getAllByRole('button', { expanded: false })
}

describe('<JobHistoryCard />', () => {
  it('받은 잡 전량을 응답이 준 시간 역순 그대로 접힌 행으로 그린다', async () => {
    server.use(
      jobsResponse([
        jobRow({ jobId: 'job-42', requestedRange: { start: 8, end: 17 } }),
        jobRow({ jobId: 'job-41', requestedRange: { start: 6, end: 7 } }),
        jobRow({
          jobId: 'job-1',
          jobType: 'onboarding',
          requestedRange: { start: 1, end: 5 },
        }),
      ]),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    const triggers = rowTriggers()
    expect(triggers).toHaveLength(3)
    expect(triggers[0]).toHaveTextContent('요청 8–17화')
    expect(triggers[1]).toHaveTextContent('요청 6–7화')
    expect(triggers[2]).toHaveTextContent('onboarding')
    expect(historyArea()).toHaveTextContent('3건')
  })

  it('행을 펼치면 9단계를 한글 표기·상태·유닛/성공/격리 수와 함께 그린다', async () => {
    server.use(jobsResponse([jobRow({ jobId: 'job-42' })]))

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await userEvent.click(rowTriggers()[0])

    expect(
      within(historyArea()).getByRole('button', { expanded: true }),
    ).toBeInTheDocument()
    const area = historyArea()
    for (const label of [
      '수집',
      '자막 유도',
      '매핑 검증',
      '추출',
      '정합',
      '보강',
      '가공',
      '채점',
      '물질화',
    ]) {
      expect(area).toHaveTextContent(`${label} · 완료`)
    }
    expect(area).toHaveTextContent('유닛 10 · 성공 10 · 격리 0')
  })

  it('응답이 키를 어떤 순서로 싣든 9단계를 파이프라인 순서로 그리고 모르는 단계는 뒤에 붙인다', async () => {
    const shuffled: Record<string, StageState> = {}
    for (const key of [...STAGE_ORDER].reverse()) {
      shuffled[key] = NINE_STAGES[key]
    }
    shuffled.dedupe = {
      status: 'pending',
      unitCount: 0,
      isolatedCount: 0,
      succeededCount: 0,
    }
    server.use(
      jobsResponse([jobRow({ jobId: 'job-42', stageStates: shuffled })]),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await userEvent.click(rowTriggers()[0])

    expect(renderedStageKeys()).toStrictEqual([...STAGE_ORDER, 'dedupe'])
  })

  it('실패한 단계 뒤에 남은 대기는 중단으로, 그 앞의 대기는 대기 그대로 그린다', async () => {
    const pending: StageState = {
      status: 'pending',
      unitCount: 0,
      isolatedCount: 0,
      succeededCount: 0,
    }
    server.use(
      jobsResponse([
        jobRow({
          jobId: 'job-40',
          status: 'failed',
          failureReason: '보강 단계 격리 한도 초과 — 유닛 3건 연속 실패',
          stageStates: {
            ...NINE_STAGES,
            subtitle_derive: pending,
            enrich: {
              status: 'failed',
              unitCount: 24,
              isolatedCount: 2,
              succeededCount: 11,
            },
            process: pending,
            materialize: pending,
          },
        }),
      ]),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await userEvent.click(rowTriggers()[0])

    const area = historyArea()
    expect(area).toHaveTextContent('자막 유도 · 대기')
    expect(area).toHaveTextContent('보강 · 실패')
    expect(area).toHaveTextContent('가공 · 중단')
    expect(area).toHaveTextContent('물질화 · 중단')
    expect(area).toHaveTextContent(
      '보강 단계 격리 한도 초과 — 유닛 3건 연속 실패',
    )
  })

  it('구간 3상태를 정상 구간·아직 말할 수 없음·신규 회차 없음으로 갈라 그린다', async () => {
    server.use(
      jobsResponse([
        jobRow({
          jobId: 'job-42',
          status: 'running',
          requestedRange: { start: 8, end: 17 },
          effectiveRange: null,
          effectiveIsEmpty: null,
        }),
        jobRow({
          jobId: 'job-41',
          requestedRange: null,
          requestedIsEmpty: true,
          effectiveRange: null,
          effectiveIsEmpty: true,
        }),
        jobRow({
          jobId: 'job-1',
          requestedRange: { start: 1, end: 5 },
          effectiveRange: { start: 1, end: 5 },
        }),
      ]),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    const triggers = rowTriggers()
    expect(triggers[0]).toHaveTextContent(
      '요청 8–17화 · 실효 아직 말할 수 없음',
    )
    expect(triggers[1]).toHaveTextContent('신규 회차 없음(명령 소화)')
    expect(triggers[2]).toHaveTextContent('요청 1–5화 · 실효 1–5화')
  })

  it('알 수 없는 잡 상태는 받은 문자열 그대로 회색 배지로 그린다', async () => {
    server.use(jobsResponse([jobRow({ jobId: 'job-42', status: 'throttled' })]))

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    expect(within(historyArea()).getByText('throttled')).toHaveAttribute(
      'data-variant',
      'neutral',
    )
  })

  it('실행 중인 잡을 취소하면 접수 스탬프를 즉시 표시한다', async () => {
    server.use(
      jobsResponse([jobRow({ jobId: 'job-42', status: 'running' })]),
      http.post('*/v1/jobs/:jobId/cancel', () =>
        HttpResponse.json({
          cancelRequestedAt: '2026-08-14T05:40:00Z',
          cancelRequestedBy: 'admin@yris.live',
        }),
      ),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await userEvent.click(rowTriggers()[0])
    await userEvent.click(
      within(historyArea()).getByRole('button', { name: /잡 취소/ }),
    )
    await userEvent.click(screen.getByRole('button', { name: '취소 요청' }))

    expect(
      await within(historyArea()).findByText(/취소 요청됨 · admin@yris\.live/),
    ).toBeInTheDocument()
  })

  it('종단된 잡 행에는 취소를 노출하지 않는다', async () => {
    server.use(jobsResponse([jobRow({ jobId: 'job-1', status: 'succeeded' })]))

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    expect(
      within(historyArea()).queryByRole('button', { name: /잡 취소/ }),
    ).not.toBeInTheDocument()
  })

  it('실패 잡 재시도는 진행 총합 다음 회차부터 실패 잡의 요청 끝까지로 발주한다', async () => {
    let launchBody: unknown = null
    server.use(
      progressResponse(14),
      jobsResponse([
        jobRow({
          jobId: 'job-40',
          status: 'failed',
          requestedRange: { start: 10, end: 20 },
          effectiveRange: null,
          effectiveIsEmpty: null,
          failureReason: '보강 단계 격리 한도 초과',
        }),
      ]),
      http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
        launchBody = await request.json()
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await userEvent.click(
      within(historyArea()).getByRole('button', { name: /재시도/ }),
    )

    await waitFor(() =>
      expect(launchBody).toStrictEqual({
        episodeRange: { start: 15, end: 20 },
      }),
    )
  })

  it('반영 잡의 재시도는 잠그지 않고 반영 실행과 같은 본문으로 발주한다', async () => {
    let launchBody: unknown = null
    server.use(
      progressResponse(12),
      jobsResponse([
        jobRow({
          jobId: 'job-45',
          jobType: 'incremental',
          status: 'failed',
          requestedRange: { start: 1, end: 12 },
          effectiveRange: null,
          effectiveIsEmpty: null,
        }),
      ]),
      http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
        launchBody = await request.json()
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    const retry = within(historyArea()).getByRole('button', { name: /재시도/ })
    await waitFor(() => expect(retry).toBeEnabled())
    await userEvent.click(retry)

    await waitFor(() =>
      expect(launchBody).toStrictEqual({ jobType: 'incremental' }),
    )
  })

  it('반영 잡 뒤에 성공한 잡이 있으면 재시도를 잠그고 사유를 표시한다', async () => {
    server.use(
      progressResponse(12),
      jobsResponse([
        jobRow({
          jobId: 'job-46',
          jobType: 'onboarding',
          status: 'succeeded',
          queuedAt: '2026-09-29T07:42:00Z',
        }),
        jobRow({
          jobId: 'job-45',
          jobType: 'incremental',
          status: 'failed',
          requestedRange: { start: 1, end: 12 },
          effectiveRange: null,
          effectiveIsEmpty: null,
          queuedAt: '2026-09-29T07:41:00Z',
        }),
      ]),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await waitFor(() =>
      expect(
        within(historyArea()).getByRole('button', { name: /재시도/ }),
      ).toBeDisabled(),
    )
    expect(historyArea()).toHaveTextContent(
      '이후 성공한 실행이 있습니다 — 다시 반영하려면 「반영 실행」을 누르세요',
    )
  })

  it('구간 없이 나갔던 실패 잡의 재시도는 본문 없이 발주한다', async () => {
    let launchBodyText: string | null = null
    server.use(
      progressResponse(7),
      jobsResponse([
        jobRow({
          jobId: 'job-41',
          status: 'failed',
          requestedRange: null,
          requestedIsEmpty: true,
          effectiveRange: null,
          effectiveIsEmpty: null,
        }),
      ]),
      http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
        launchBodyText = await request.text()
        return new HttpResponse(null, { status: 200 })
      }),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await userEvent.click(
      within(historyArea()).getByRole('button', { name: /재시도/ }),
    )

    await waitFor(() => expect(launchBodyText).toBe(''))
  })

  it('요청 끝까지 이미 만들어졌으면 재시도를 잠그고 사유를 표시한다', async () => {
    server.use(
      progressResponse(12),
      jobsResponse([
        jobRow({
          jobId: 'job-40',
          status: 'failed',
          requestedRange: { start: 6, end: 12 },
          effectiveRange: null,
          effectiveIsEmpty: null,
        }),
      ]),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await waitFor(() =>
      expect(
        within(historyArea()).getByRole('button', { name: /재시도/ }),
      ).toBeDisabled(),
    )
    expect(historyArea()).toHaveTextContent(
      '이미 그 구간까지 만들어졌습니다 — 새 구간은 잡 실행 페이지에서',
    )
  })

  it('실행 중인 잡이 있으면 실패 잡의 재시도도 잠근다', async () => {
    server.use(
      progressResponse(5),
      jobsResponse([
        jobRow({ jobId: 'job-42', status: 'running' }),
        jobRow({
          jobId: 'job-40',
          status: 'failed',
          requestedRange: { start: 6, end: 12 },
          effectiveRange: null,
          effectiveIsEmpty: null,
        }),
      ]),
    )

    await renderAppWithSession({ initialPath: '/anime/23' })
    await screen.findByRole('region', { name: '실행 이력' })

    await waitFor(() =>
      expect(
        within(historyArea()).getByRole('button', { name: /재시도/ }),
      ).toBeDisabled(),
    )
    expect(historyArea()).toHaveTextContent(
      '실행 중인 잡이 있어 발주할 수 없습니다',
    )
  })

  it('실행 이력이 없으면 빈 상태 문구를 그린다', async () => {
    server.use(jobsResponse([]))

    await renderAppWithSession({ initialPath: '/anime/23' })

    expect(
      await screen.findByRole('region', { name: '실행 이력' }),
    ).toHaveTextContent('실행 이력이 없습니다')
  })
})

describe('<JobHistoryCard /> — 사실만 반영', () => {
  const failedFactApply = (overrides: Partial<JobRow> = {}) =>
    jobRow({
      jobId: 'job-fact',
      jobType: 'fact_apply',
      status: 'failed',
      stageStates: Object.fromEntries(
        STAGE_ORDER.map((key) => [
          key,
          ['score', 'process', 'materialize'].includes(key)
            ? {
                status: key === 'score' ? 'failed' : 'pending',
                unitCount: 1,
                isolatedCount: 1,
                succeededCount: 0,
              }
            : {
                status: 'done',
                unitCount: 0,
                isolatedCount: 0,
                succeededCount: 0,
              },
        ]),
      ),
      failureReason: '원천 사실 명령 소화 실패 1건',
      requestedRange: null,
      requestedIsEmpty: true,
      effectiveRange: null,
      effectiveIsEmpty: null,
      ...overrides,
    })

  it('사실만 반영 실패 행은 유형 이름·건너뛴 단계·실패 원인과 사실 목록 링크를 보인다', async () => {
    server.use(jobsResponse([failedFactApply()]), progressResponse(24))
    await renderAppWithSession({ initialPath: '/anime/12' })
    await screen.findByRole('region', { name: '실행 이력' })

    const [trigger] = rowTriggers()
    expect(trigger).toHaveTextContent('fact_apply · 사실만 반영')
    expect(trigger).toHaveTextContent('회차 없음(사실만 반영)')

    await userEvent.click(trigger)

    const grid = within(historyArea()).getByRole('list', { name: '단계 진행' })
    expect(within(grid).getAllByText(/건너뜀/)).toHaveLength(6)
    expect(within(grid).queryByText(/· 완료 ·/)).not.toBeInTheDocument()
    expect(within(grid).getByText(/다시 만들 뷰 기록/)).toBeInTheDocument()
    expect(historyArea()).toHaveTextContent('원천 사실 명령 소화 실패 1건')
    expect(
      within(historyArea()).getByRole('link', { name: '사실 목록에서 확인' }),
    ).toHaveAttribute('href', '/anime/12/facts')
  })

  it('사실만 반영 잡을 다시 시도하면 같은 유형으로 발주한다', async () => {
    const bodies: unknown[] = []
    server.use(
      jobsResponse([failedFactApply()]),
      progressResponse(24),
      http.post('*/v1/anime/:animeId/jobs', async ({ request }) => {
        bodies.push(await request.json())
        return new HttpResponse(null, { status: 200 })
      }),
    )
    await renderAppWithSession({ initialPath: '/anime/12' })
    await screen.findByRole('region', { name: '실행 이력' })

    await userEvent.click(
      within(historyArea()).getByRole('button', { name: /^재시도/ }),
    )

    await waitFor(() => {
      expect(bodies).toStrictEqual([{ jobType: 'fact_apply' }])
    })
  })

  it('사실만 반영 실패 뒤 성공한 실행이 있으면 재시도를 잠그고 사유를 보인다', async () => {
    server.use(
      jobsResponse([
        jobRow({ jobId: 'job-later', queuedAt: '2026-08-15T00:00:00Z' }),
        failedFactApply({ queuedAt: '2026-08-14T00:00:00Z' }),
      ]),
      progressResponse(24),
    )
    await renderAppWithSession({ initialPath: '/anime/12' })
    await screen.findByRole('region', { name: '실행 이력' })

    expect(
      within(historyArea()).getByRole('button', { name: /^재시도/ }),
    ).toBeDisabled()
    expect(historyArea()).toHaveTextContent(
      '이후 성공한 실행이 원천 사실 명령을 소화했습니다 — 새로 고친 사실은 사실 목록의 「사실만 반영」으로',
    )
  })

  it('반영 잡 실패 뒤 사실만 반영만 성공했으면 반영 잡 재시도를 잠그지 않는다', async () => {
    server.use(
      jobsResponse([
        jobRow({
          jobId: 'job-fact-ok',
          jobType: 'fact_apply',
          requestedRange: null,
          requestedIsEmpty: true,
          queuedAt: '2026-08-15T00:00:00Z',
        }),
        jobRow({
          jobId: 'job-reflection',
          status: 'failed',
          requestedRange: { start: 1, end: 12 },
          queuedAt: '2026-08-14T00:00:00Z',
        }),
      ]),
      progressResponse(12),
    )
    await renderAppWithSession({ initialPath: '/anime/12' })
    await screen.findByRole('region', { name: '실행 이력' })

    expect(
      within(historyArea()).getByRole('button', { name: /^재시도/ }),
    ).toBeEnabled()
  })
})
