import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  inProgress,
  mockGet,
  mockPost,
  mockQuota,
  openRecallPanel,
  problem,
  recallInput,
  recallRequests,
  recordRequests,
  sendButton,
  sendText,
  stopRecording,
  succeeded,
  type RecallReply,
} from '@/test/recall'
import ko from '@/locales/ko.json'

/**
 * 남은 대화 한도 — 게이지·소진 알림·충전 (SPEC-FDH-112-web §2.3 · 케이스 38~42·83).
 *
 * 시간이 흐르는 케이스(39)는 가짜 타이머로 본다(§4).
 */

afterEach(() => {
  stopRecording()
  vi.useRealTimers()
})

const acceptQueued: RecallReply = ({ body }) =>
  inProgress('queued', { seq: (body as { seq: number }).seq })

/** 지금부터 `ms` 뒤의 ISO 시각(초 단위 — 계약 형식). */
function after(ms: number): string {
  return new Date(Date.now() + ms).toISOString().replace(/\.\d+Z$/, 'Z')
}

const MINUTE = 60_000
const HOUR = 60 * MINUTE

function quotaNotice(): HTMLElement | null {
  return document.querySelector('[data-notice="quotaExhausted"]')
}

describe('한도 (§2.3)', () => {
  it('케이스 38 — 한도 0인 새 대화면 입력이 막히고 소진 알림이 「8시간 12분」이며 POST는 0건이다', async () => {
    const requests = recordRequests()
    // 8시간 11분 30초 남음 → 분 단위로 올려 8시간 12분.
    mockQuota({
      remaining: 0,
      resetsAt: after(8 * HOUR + 11 * MINUTE + 30_000),
    })

    const { panel } = await openRecallPanel()

    expect(
      await within(panel).findByText('오늘 남은 대화 0 / 5'),
    ).toBeInTheDocument()
    expect(quotaNotice()).toHaveTextContent(
      '사용 가능한 대화 5회를 모두 사용했어요. 8시간 12분 뒤 다시 충전돼요.',
    )
    expect(recallInput()).toBeDisabled()
    expect(sendButton()).toBeDisabled()
    expect(recallRequests(requests, 'POST')).toHaveLength(0)
  })

  it('케이스 39 — 충전 시각까지 {t}가 1분마다 줄고, 지나면 한도를 다시 조회해 입력을 연다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let quotaCalls = 0
    const resetsAt = after(2 * MINUTE + 30_000)
    server.use(
      http.get('*/v1/episode-recall/quota', () => {
        quotaCalls += 1
        return HttpResponse.json(
          quotaCalls === 1
            ? { remaining: 0, limit: 5, resetsAt }
            : { remaining: 5, limit: 5, resetsAt: null },
        )
      }),
    )
    const { panel } = await openRecallPanel({ fakeTimers: true })
    await waitFor(() => expect(quotaNotice()).toHaveTextContent('3분 뒤'))

    await vi.advanceTimersByTimeAsync(MINUTE)
    await waitFor(() => expect(quotaNotice()).toHaveTextContent('2분 뒤'))
    await vi.advanceTimersByTimeAsync(MINUTE)
    await waitFor(() => expect(quotaNotice()).toHaveTextContent('1분 뒤'))
    expect(recallInput()).toBeDisabled()

    await vi.advanceTimersByTimeAsync(31_000)

    await waitFor(() => expect(quotaCalls).toBe(2))
    await waitFor(() => expect(recallInput()).toBeEnabled())
    expect(quotaNotice()).toBeNull()
    expect(within(panel).getByText('오늘 남은 대화 5 / 5')).toBeInTheDocument()
  })

  it('케이스 40 — 첫 succeeded를 받은 대화는 한도가 0이 돼도 입력이 열려 있다', async () => {
    mockQuota({ remaining: 1, resetsAt: after(HOUR) })
    mockPost(acceptQueued)
    mockGet(succeeded({}, { remaining: 0, resetsAt: after(HOUR) }))
    const { user, panel } = await openRecallPanel()
    await within(panel).findByText('오늘 남은 대화 1 / 5')

    await sendText(user, '마지막 대화')

    await within(panel).findByText('오늘 남은 대화 0 / 5')
    expect(recallInput()).toBeEnabled()
    expect(quotaNotice()).toBeNull()
  })

  it('케이스 41 — POST 429 recall-quota-exhausted면 소진 알림, 게이지 0 / 5, 입력 막힘이고 쓴 글은 그대로다', async () => {
    mockQuota({ remaining: 1, resetsAt: after(HOUR) })
    mockPost(
      problem(
        429,
        'recall-quota-exhausted',
        { resetsAt: after(2 * HOUR) },
        { 'Retry-After': '7200' },
      ),
    )
    const { user, panel } = await openRecallPanel()
    await within(panel).findByText('오늘 남은 대화 1 / 5')

    await sendText(user, '막히는 대화')

    await waitFor(() => expect(quotaNotice()).toHaveTextContent('2시간 뒤'))
    expect(within(panel).getByText('오늘 남은 대화 0 / 5')).toBeInTheDocument()
    expect(recallInput()).toBeDisabled()
    expect(recallInput()).toHaveValue('막히는 대화')
  })

  it('케이스 42 — 한도 GET이 503이면 게이지를 숨기고, 뒤이어 스냅샷을 받아도 숨긴 채 입력은 열려 있다', async () => {
    mockQuota(problem(503, 'recall-unavailable', {}, { 'Retry-After': '5' }))
    mockPost(acceptQueued)
    mockGet(succeeded({}, { remaining: 4 }))
    const requests = recordRequests()
    const { user, panel } = await openRecallPanel()
    await waitFor(() =>
      expect(
        requests.filter((request) => request.path.endsWith('/quota')),
      ).toHaveLength(1),
    )
    expect(recallInput()).toBeEnabled()

    await sendText(user, '장면')

    await within(panel).findByText(ko['recall.result.candidates'])
    expect(within(panel).queryByText(/오늘 남은 대화/)).toBeNull()
    expect(recallInput()).toBeEnabled()
  })

  it.each([
    ['59분 30초', 59 * MINUTE + 30_000, '1시간'],
    ['8시간 59분 30초', 8 * HOUR + 59 * MINUTE + 30_000, '9시간'],
    ['20초', 20_000, '1분'],
  ])(
    '케이스 83 — 남은 %s는 「%s」로 적는다',
    async (_label, remainingMs, expected) => {
      mockQuota({ remaining: 0, resetsAt: after(remainingMs) })

      await openRecallPanel()

      await waitFor(() =>
        expect(quotaNotice()).toHaveTextContent(
          `사용 가능한 대화 5회를 모두 사용했어요. ${expected} 뒤 다시 충전돼요.`,
        ),
      )
      expect(screen.getByRole('progressbar')).toBeInTheDocument()
    },
  )
})
