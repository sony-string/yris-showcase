import { afterEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { readRecallMemo } from '@/lib/recall-session'
import {
  RECALL_ANIME_ID,
  failed,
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
 * 회차 추론 전송·반영·조회 루프·요청 상태 (SPEC-FDH-112-web §2.4~§2.6 · §5 — 케이스 14~16·25~37·
 * 60·62·64·65·67~69·76~80), 요청 상태별 [대화 초기화] 활성·비활성(케이스 86~88·90·92).
 *
 * 간격(§5.2)을 재는 케이스는 가짜 타이머로 본다(§4). 지터는 `Math.random`을 0.5로 고정해 0으로
 * 만든다 — 간격표 자체를 재야 하므로 ±20% 범위를 흔들 이유가 없다.
 */

afterEach(() => {
  stopRecording()
  vi.useRealTimers()
  vi.restoreAllMocks()
})

/** POST를 받은 순번 그대로 `queued`로 등록하는 목 — 기본 상태 목과 섞지 않으려고 쓴다. */
const acceptQueued: RecallReply = ({ body }) =>
  inProgress('queued', { seq: (body as { seq: number }).seq })

function candidateButtons() {
  return screen.queryAllByRole('button', { name: /^시즌 \d+ · \d+화/ })
}

function resetButton() {
  return screen.getByRole('button', { name: ko['recall.reset'] })
}

/** 첫 대화 한 번(후보 3개)을 끝낸 상태 — seq 2부터 시작하는 케이스의 바탕. */
async function afterFirstExchange() {
  mockPost(acceptQueued)
  mockGet(succeeded({}, { seq: 1 }))
  const opened = await openRecallPanel()
  await sendText(opened.user, '첫 설명')
  await within(opened.panel).findByText('입력 1 / 5')
  return opened
}

function useFakeClock() {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  vi.spyOn(Math, 'random').mockReturnValue(0.5)
}

/** 연속한 요청 사이 간격(ms). */
function gaps(times: number[]): number[] {
  return times.slice(1).map((time, index) => time - (times[index] ?? 0))
}

describe('최신 응답만 반영 (§2.5)', () => {
  it('케이스 14 — seq 2 진행 중에 seq 1 스냅샷이 오면 버리고 화면은 그대로다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockGet(
      succeeded(
        { candidates: [{ seasonNumber: 9, episodeNumber: 9 }] },
        { seq: 1 },
      ),
      () => new Promise<never>(() => {}),
    )

    await sendText(user, '둘째 설명')

    await within(panel).findByText(ko['recall.searching'])
    // 늦게 온 seq 1 결과(시즌 9)는 말풍선이 되지 않는다.
    expect(screen.queryByText('시즌 9 · 9화')).toBeNull()
    expect(within(panel).getByText('입력 1 / 5')).toBeInTheDocument()
    expect(recallInput()).toBeDisabled()
  })

  // 케이스 15·16의 입력 그대로(같은 seq의 succeeded 뒤 running, 같은 succeeded 2번)는 탭당 요청이
  // 1개이고 최종에서 루프가 멈춰 네트워크로는 닿지 않는다 — 그 판정은 `lib/recall-chat.test.ts`가
  // 반영 관문에 직접 넣어 본다. 여기서는 네트워크로 닿는 형태를 화면에서 본다.
  it('케이스 15 보강 — 같은 seq에서 순위가 낮은 스냅샷(running 뒤 queued)은 버리고, 최종 뒤에는 더 묻지 않는다', async () => {
    const requests = recordRequests()
    mockPost(acceptQueued)
    mockGet(
      inProgress('running', { seq: 1 }),
      inProgress('queued', { seq: 1 }),
      succeeded({}, { seq: 1 }),
      inProgress('running', { seq: 1 }),
    )
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await within(panel).findByText(ko['recall.result.candidates'])
    // 최종 뒤 도착할 running은 요청 자체가 없다 — 최종이 뒤집히지 않는다.
    expect(recallRequests(requests, 'GET')).toHaveLength(3)
    expect(within(panel).queryByText(ko['recall.searching'])).toBeNull()
  })

  it('케이스 16 보강 — POST 202가 이미 succeeded면 같은 최종을 다시 묻지 않고 봇 말풍선은 1개다', async () => {
    const requests = recordRequests()
    // POST 202가 이미 최종(같은 순번 재전송의 현재 스냅샷)이고, 조회도 같은 최종을 준다.
    mockPost(succeeded({}, { seq: 1 }))
    mockGet(succeeded({}, { seq: 1 }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await within(panel).findByText(ko['recall.result.candidates'])
    expect(
      within(panel).getAllByText(ko['recall.result.candidates']),
    ).toHaveLength(1)
    expect(candidateButtons()).toHaveLength(3)
    expect(recallRequests(requests, 'GET')).toHaveLength(0)
  })
})

describe('작업 실패와 [다시 보내기] (§5.1)', () => {
  it('케이스 25 — failed면 서버 실패 알림과 [다시 보내기], 글 복원, 직전 버튼 활성이고 정보 부족·연결 확인 문구가 아니며 게이지는 그대로다', async () => {
    const { user, panel } = await afterFirstExchange()
    await within(panel).findByText('오늘 남은 대화 4 / 5')
    mockGet(
      failed('failed', 'recall-upstream-failed', { seq: 2, remaining: 4 }),
    )

    await sendText(user, '둘째 설명')

    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(
      within(panel).getByRole('button', { name: ko['recall.resend'] }),
    ).toBeInTheDocument()
    expect(recallInput()).toHaveValue('둘째 설명')
    expect(candidateButtons()[0]).toBeEnabled()
    expect(within(panel).queryByText(ko['recall.result.needMore'])).toBeNull()
    expect(
      within(panel).queryByText(ko['recall.notice.reconnecting']),
    ).toBeNull()
    expect(within(panel).getByText('오늘 남은 대화 4 / 5')).toBeInTheDocument()
    // 복구 정보는 지워졌다.
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toBeNull()
  })

  it('케이스 26 — [다시 보내기]는 같은 글을 새 seq로 보낸다', async () => {
    const requests = recordRequests()
    const { user, panel } = await afterFirstExchange()
    mockGet(failed('failed', 'recall-upstream-failed', { seq: 2 }))
    await sendText(user, '둘째 설명')
    await within(panel).findByText(ko['recall.notice.failed'])

    mockGet(succeeded({}, { seq: 3 }))
    await user.click(
      within(panel).getByRole('button', { name: ko['recall.resend'] }),
    )

    await within(panel).findByText('입력 3 / 5')
    const posts = recallRequests(requests, 'POST')
    expect(posts.map((post) => post.body)).toEqual([
      expect.objectContaining({ seq: 1, text: '첫 설명' }),
      expect.objectContaining({ seq: 2, text: '둘째 설명' }),
      expect.objectContaining({ seq: 3, text: '둘째 설명' }),
    ])
  })

  it('케이스 27 — timed_out이면 시간 초과 알림이고 글을 복원하며 서버 실패 문구와 다르다', async () => {
    mockPost(acceptQueued)
    mockGet(failed('timed_out', 'recall-timeout'))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '오래 걸리는 장면')

    expect(
      await within(panel).findByText(ko['recall.notice.timedOut']),
    ).toBeInTheDocument()
    expect(within(panel).queryByText(ko['recall.notice.failed'])).toBeNull()
    expect(
      within(panel).getByRole('button', { name: ko['recall.resend'] }),
    ).toBeInTheDocument()
    expect(recallInput()).toHaveValue('오래 걸리는 장면')
  })
})

describe('기한과 조회 루프 (§2.6)', () => {
  it('케이스 31 — deadlineAt이 지난 진행 중이면 GET 1회로 timed_out을 반영한다', async () => {
    const requests = recordRequests()
    mockPost(inProgress('queued', { deadlineAt: '2020-01-01T00:00:00Z' }))
    mockGet(failed('timed_out', 'recall-timeout'))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await within(panel).findByText(ko['recall.notice.timedOut'])
    expect(recallRequests(requests, 'GET')).toHaveLength(1)
  })

  it('케이스 79 — 화면 시계로 deadlineAt이 지났어도 GET이 succeeded면 성공을 반영하고 게이지가 1 줄며 시간 초과 문구가 없다', async () => {
    mockPost(
      inProgress('queued', {
        deadlineAt: '2020-01-01T00:00:00Z',
        remaining: 5,
      }),
    )
    mockGet(succeeded({}, { remaining: 4 }))
    const { user, panel } = await openRecallPanel()
    await within(panel).findByText('오늘 남은 대화 5 / 5')

    await sendText(user, '장면')

    await within(panel).findByText(ko['recall.result.candidates'])
    expect(within(panel).getByText('오늘 남은 대화 4 / 5')).toBeInTheDocument()
    expect(within(panel).queryByText(ko['recall.notice.timedOut'])).toBeNull()
  })

  it('케이스 80 — deadlineAt이 지난 뒤 GET이 running이면 알림 없이 1·2·4초 간격으로 다시 묻는다', async () => {
    useFakeClock()
    const requests = recordRequests()
    const past = '2020-01-01T00:00:00Z'
    mockPost(inProgress('queued', { deadlineAt: past }))
    mockGet(inProgress('running', { deadlineAt: past }))
    const { user, panel } = await openRecallPanel({ fakeTimers: true })

    await sendText(user, '장면')
    await waitFor(() => expect(recallRequests(requests, 'GET')).toHaveLength(1))
    await vi.advanceTimersByTimeAsync(1_000)
    await waitFor(() => expect(recallRequests(requests, 'GET')).toHaveLength(2))
    await vi.advanceTimersByTimeAsync(2_000)
    await waitFor(() => expect(recallRequests(requests, 'GET')).toHaveLength(3))
    await vi.advanceTimersByTimeAsync(4_000)
    await waitFor(() => expect(recallRequests(requests, 'GET')).toHaveLength(4))

    const intervals = gaps(
      recallRequests(requests, 'GET').map((request) => request.at),
    )
    intervals.forEach((interval, index) => {
      const expected = [1_000, 2_000, 4_000][index] ?? 0
      expect(interval).toBeGreaterThanOrEqual(expected * 0.8)
      expect(interval).toBeLessThanOrEqual(expected * 1.2 + 100)
    })
    expect(panel.querySelector('[data-notice]')).toBeNull()
    expect(within(panel).getByText(ko['recall.searching'])).toBeInTheDocument()
  })

  it('케이스 77 — 루프 GET의 last.seq가 기다리는 seq보다 크면 더 묻지 않고 메모를 지운 뒤 알림 없이 새 대화다', async () => {
    const requests = recordRequests()
    mockPost(acceptQueued)
    mockGet(succeeded({}, { seq: 2 }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await waitFor(() =>
      expect(within(panel).queryByText(ko['recall.searching'])).toBeNull(),
    )
    expect(recallRequests(requests)).toHaveLength(2)
    expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(within(panel).queryByText('장면')).toBeNull()
    expect(panel.querySelector('[data-notice]')).toBeNull()
  })

  it('케이스 77 — POST 202의 last.seq가 기다리는 seq보다 커도 같다', async () => {
    const requests = recordRequests()
    mockPost(succeeded({}, { seq: 3 }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await waitFor(() =>
      expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument(),
    )
    expect(recallRequests(requests)).toHaveLength(1)
    expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()
    expect(panel.querySelector('[data-notice]')).toBeNull()
  })
})

describe('GET 오류 (§5.3)', () => {
  it('케이스 28 — GET 네트워크 오류·본문 JSON 오류 뒤 성공이면 연결 확인 중 알림, 자동 재조회, 결과 반영이고 실패 문구가 없다', async () => {
    useFakeClock()
    mockPost(acceptQueued)
    mockGet(
      () => HttpResponse.error(),
      () =>
        new HttpResponse('{"chatId":', {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      succeeded({}),
    )
    const { user, panel } = await openRecallPanel({ fakeTimers: true })

    await sendText(user, '장면')

    expect(
      await within(panel).findByText(ko['recall.notice.reconnecting']),
    ).toBeInTheDocument()
    await vi.advanceTimersByTimeAsync(1_000)
    await vi.advanceTimersByTimeAsync(2_000)
    await within(panel).findByText(ko['recall.result.candidates'])
    expect(
      within(panel).queryByText(ko['recall.notice.reconnecting']),
    ).toBeNull()
    expect(within(panel).queryByText(ko['recall.notice.failed'])).toBeNull()
  })

  it('케이스 29 — GET 오류가 이어지면 1·2·4·8·10·10초 간격으로 다시 묻는다', async () => {
    useFakeClock()
    const requests = recordRequests()
    mockPost(acceptQueued)
    mockGet(() => HttpResponse.error())
    const { user } = await openRecallPanel({ fakeTimers: true })

    await sendText(user, '장면')
    await waitFor(() => expect(recallRequests(requests, 'GET')).toHaveLength(1))
    for (const [index, step] of [
      1_000, 2_000, 4_000, 8_000, 10_000, 10_000,
    ].entries()) {
      await vi.advanceTimersByTimeAsync(step)
      await waitFor(() =>
        expect(recallRequests(requests, 'GET')).toHaveLength(index + 2),
      )
    }

    const intervals = gaps(
      recallRequests(requests, 'GET').map((request) => request.at),
    )
    ;[1_000, 2_000, 4_000, 8_000, 10_000, 10_000].forEach((expected, index) => {
      expect(intervals[index]).toBeGreaterThanOrEqual(expected * 0.8)
      expect(intervals[index]).toBeLessThanOrEqual(expected * 1.2 + 100)
    })
  })

  it('케이스 30 — GET 503에 Retry-After: 5면 지터 없이 5초 뒤 다시 묻는다', async () => {
    useFakeClock()
    // 지터가 끼면 이 값이 흔들린다 — Retry-After 경로에서는 Math.random을 부르지 않아야 한다.
    vi.mocked(Math.random).mockReturnValue(0)
    const requests = recordRequests()
    mockPost(acceptQueued)
    mockGet(
      problem(503, 'recall-unavailable', {}, { 'Retry-After': '5' }),
      succeeded({}),
    )
    const { user, panel } = await openRecallPanel({ fakeTimers: true })

    await sendText(user, '장면')
    await waitFor(() => expect(recallRequests(requests, 'GET')).toHaveLength(1))
    await vi.advanceTimersByTimeAsync(4_900)
    expect(recallRequests(requests, 'GET')).toHaveLength(1)
    await vi.advanceTimersByTimeAsync(200)
    await within(panel).findByText(ko['recall.result.candidates'])

    const [interval] = gaps(
      recallRequests(requests, 'GET').map((request) => request.at),
    )
    expect(interval).toBeGreaterThanOrEqual(5_000)
    expect(interval).toBeLessThanOrEqual(5_200)
  })

  it.each([500, 502, 504])(
    '케이스 67 — 루프 중 GET %i이면 연결 확인 중 알림, 자동 재조회, 복구 정보 유지이고 실패 문구가 없다',
    async (status) => {
      mockPost(acceptQueued)
      mockGet(problem(status, 'about:blank'), succeeded({}))
      const { user, panel } = await openRecallPanel()

      await sendText(user, '장면')

      expect(
        await within(panel).findByText(ko['recall.notice.reconnecting']),
      ).toBeInTheDocument()
      expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toMatchObject({
        seq: 1,
        text: '장면',
      })
      expect(within(panel).queryByText(ko['recall.notice.failed'])).toBeNull()
      await within(panel).findByText(
        ko['recall.result.candidates'],
        undefined,
        { timeout: 3_000 },
      )
    },
  )

  it('케이스 69 — 루프 중 GET 404면 같은 seq·본문으로 POST를 1회 다시 보낸다', async () => {
    const requests = recordRequests()
    mockPost(acceptQueued)
    mockGet(problem(404, 'recall-chat-not-found'), succeeded({}))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await within(panel).findByText(ko['recall.result.candidates'], undefined, {
      timeout: 3_000,
    })
    const posts = recallRequests(requests, 'POST')
    expect(posts).toHaveLength(2)
    expect(posts[1]?.body).toEqual(posts[0]?.body)
  })

  it('케이스 65 — 루프 중 GET 405면 서버 실패 알림(다시 보내기 없음), 메모 삭제, 새 대화다', async () => {
    mockPost(acceptQueued)
    mockGet(problem(405, 'about:blank'))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(
      within(panel).queryByRole('button', { name: ko['recall.resend'] }),
    ).toBeNull()
    expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
  })

  it('케이스 60 — GET 스냅샷에 모르는 필드(text)가 있으면 후보를 반영하지 않고 연결 확인 중·재조회다', async () => {
    mockPost(acceptQueued)
    mockGet(
      { ...succeeded({}), text: '근거 본문' },
      succeeded({ candidates: [{ seasonNumber: 1, episodeNumber: 1 }] }),
    )
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    expect(
      await within(panel).findByText(ko['recall.notice.reconnecting']),
    ).toBeInTheDocument()
    expect(candidateButtons()).toHaveLength(0)
    await within(panel).findByText('시즌 1 · 1화', undefined, {
      timeout: 3_000,
    })
    expect(candidateButtons()).toHaveLength(1)
  })
})

describe('POST 오류 (§5.3)', () => {
  it('케이스 60 — POST 202에 모르는 필드가 있으면 후보를 반영하지 않고 GET을 먼저 보낸다', async () => {
    const requests = recordRequests()
    mockPost({ ...succeeded({}), text: '근거 본문' })
    mockGet(succeeded({ candidates: [{ seasonNumber: 1, episodeNumber: 1 }] }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await within(panel).findByText('시즌 1 · 1화')
    expect(candidateButtons()).toHaveLength(1)
    // 202 스키마 위반은 응답 없음과 같다 — 새로 보내지 않고 먼저 묻는다(§5.3).
    expect(recallRequests(requests).map((request) => request.method)).toEqual([
      'POST',
      'GET',
    ])
  })

  it('케이스 32 — POST 429 recall-busy(Retry-After: 2) 뒤 202면 찾는 중을 유지하고 2초 뒤 같은 seq·본문을 보낸다', async () => {
    useFakeClock()
    const requests = recordRequests()
    mockPost(
      problem(429, 'recall-busy', {}, { 'Retry-After': '2' }),
      acceptQueued,
    )
    mockGet(succeeded({}))
    const { user, panel } = await openRecallPanel({ fakeTimers: true })

    await sendText(user, '장면')
    await waitFor(() =>
      expect(recallRequests(requests, 'POST')).toHaveLength(1),
    )
    expect(within(panel).getByText(ko['recall.searching'])).toBeInTheDocument()
    expect(panel.querySelector('[data-notice]')).toBeNull()
    await vi.advanceTimersByTimeAsync(2_000)
    await within(panel).findByText(ko['recall.result.candidates'])

    const posts = recallRequests(requests, 'POST')
    expect(posts[1]?.body).toEqual(posts[0]?.body)
    const [interval] = gaps(posts.map((post) => post.at))
    expect(interval).toBeGreaterThanOrEqual(2_000)
    expect(interval).toBeLessThanOrEqual(2_200)
  })

  it('케이스 32 — Retry-After가 없으면 1초(±20%) 뒤 같은 seq·본문을 보낸다', async () => {
    useFakeClock()
    const requests = recordRequests()
    mockPost(problem(429, 'recall-busy'), acceptQueued)
    mockGet(succeeded({}))
    const { user, panel } = await openRecallPanel({ fakeTimers: true })

    await sendText(user, '장면')
    await waitFor(() =>
      expect(recallRequests(requests, 'POST')).toHaveLength(1),
    )
    await vi.advanceTimersByTimeAsync(1_000)
    await within(panel).findByText(ko['recall.result.candidates'])

    const [interval] = gaps(
      recallRequests(requests, 'POST').map((post) => post.at),
    )
    expect(interval).toBeGreaterThanOrEqual(800)
    expect(interval).toBeLessThanOrEqual(1_300)
  })

  it('케이스 33 — 429 busy가 6번 이어지면 재전송 5회 뒤 서버 실패 알림이고 글을 복원한다', async () => {
    const requests = recordRequests()
    mockPost(problem(429, 'recall-busy', {}, { 'Retry-After': '0' }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '붐비는 장면')

    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(recallRequests(requests, 'POST')).toHaveLength(6)
    expect(recallInput()).toHaveValue('붐비는 장면')
  })

  it('케이스 34 — POST 네트워크 오류 뒤 GET 404면 같은 seq·본문으로 POST를 1회 다시 보낸다', async () => {
    const requests = recordRequests()
    mockPost(() => HttpResponse.error(), acceptQueued)
    mockGet(problem(404, 'recall-chat-not-found'), succeeded({}))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await within(panel).findByText(ko['recall.result.candidates'], undefined, {
      timeout: 3_000,
    })
    const posts = recallRequests(requests, 'POST')
    expect(posts).toHaveLength(2)
    expect(posts[1]?.body).toEqual(posts[0]?.body)
    expect(recallRequests(requests).map((request) => request.method)).toEqual([
      'POST',
      'GET',
      'POST',
      'GET',
    ])
  })

  it('케이스 68 — POST 502 뒤 GET 404면 찾는 중을 유지하고 같은 seq·본문으로 재전송하며 복구 정보를 둔다', async () => {
    const requests = recordRequests()
    mockPost(problem(502, 'about:blank'), () => new Promise<never>(() => {}))
    mockGet(problem(404, 'recall-chat-not-found'))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await waitFor(
      () => expect(recallRequests(requests, 'POST')).toHaveLength(2),
      { timeout: 3_000 },
    )
    const posts = recallRequests(requests, 'POST')
    expect(posts[1]?.body).toEqual(posts[0]?.body)
    expect(within(panel).getByText(ko['recall.searching'])).toBeInTheDocument()
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toMatchObject({
      seq: 1,
      text: '장면',
    })
  })

  it('케이스 76 — POST 응답 없음과 GET 404가 이어지면 재전송 5회 뒤 서버 실패 알림, 글 복원, 복구 정보 유지다', async () => {
    useFakeClock()
    const requests = recordRequests()
    mockPost(() => HttpResponse.error())
    mockGet(problem(404, 'recall-chat-not-found'))
    const { user, panel } = await openRecallPanel({ fakeTimers: true })

    await sendText(user, '끊기는 장면')
    for (const step of [1_000, 2_000, 4_000, 8_000, 10_000]) {
      await vi.advanceTimersByTimeAsync(step)
    }

    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(recallRequests(requests, 'POST')).toHaveLength(6)
    expect(recallInput()).toHaveValue('끊기는 장면')
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toMatchObject({
      seq: 1,
      text: '끊기는 장면',
    })
  })

  it('케이스 35 — POST 503 recall-unavailable면 서버 실패 알림, 글 복원이고 [다시 보내기]는 같은 seq다', async () => {
    const requests = recordRequests()
    mockPost(
      problem(503, 'recall-unavailable', {}, { 'Retry-After': '5' }),
      acceptQueued,
    )
    mockGet(succeeded({}))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')
    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(recallInput()).toHaveValue('장면')

    await user.click(
      within(panel).getByRole('button', { name: ko['recall.resend'] }),
    )
    await within(panel).findByText(ko['recall.result.candidates'])
    expect(recallRequests(requests, 'POST').map((post) => post.body)).toEqual([
      expect.objectContaining({ seq: 1, text: '장면' }),
      expect.objectContaining({ seq: 1, text: '장면' }),
    ])
  })

  it('케이스 36 — POST 409 recall-in-progress면 서버 실패 알림이고 글을 복원한다', async () => {
    mockPost(problem(409, 'recall-in-progress'))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(recallInput()).toHaveValue('장면')
  })

  it('케이스 62 — POST 400 invalid-request면 서버 실패 알림이고 글을 복원한다', async () => {
    mockPost(problem(400, 'invalid-request'))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(recallInput()).toHaveValue('장면')
  })

  it.each([
    [400, 'recall-state-invalid'],
    [409, 'recall-state-stale'],
    [409, 'recall-request-conflict'],
  ])(
    '케이스 37 — POST %i %s면 결과 만료 알림, 글은 입력창에, [다시 보내기] 없음, 새 대화(입력 0 / 5), 자동 재전송 없음이다',
    async (status, type) => {
      const requests = recordRequests()
      const { user, panel } = await afterFirstExchange()
      mockPost(problem(status, type))

      await sendText(user, '둘째 설명')

      expect(
        await within(panel).findByText(ko['recall.notice.expired']),
      ).toBeInTheDocument()
      expect(recallInput()).toHaveValue('둘째 설명')
      expect(
        within(panel).queryByRole('button', { name: ko['recall.resend'] }),
      ).toBeNull()
      expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
      expect(within(panel).queryByText('첫 설명')).toBeNull()
      expect(readRecallMemo(RECALL_ANIME_ID)).toBeNull()
      expect(recallRequests(requests, 'POST')).toHaveLength(2)
    },
  )

  it('케이스 64 — POST 409 recall-turn-limit면 입력 닫힘 문구이고 전송이 막힌다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockPost(problem(409, 'recall-turn-limit'))

    await sendText(user, '더')

    expect(
      await within(panel).findByText(ko['recall.inputClosed']),
    ).toBeInTheDocument()
    expect(screen.queryByRole('textbox')).toBeNull()
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toBeNull()
  })

  it('케이스 65 — POST 403이면 서버 실패 알림(다시 보내기 없음), 글 복원, 대화는 그대로다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockPost(problem(403, 'about:blank'))

    await sendText(user, '둘째 설명')

    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(
      within(panel).queryByRole('button', { name: ko['recall.resend'] }),
    ).toBeNull()
    expect(recallInput()).toHaveValue('둘째 설명')
    expect(within(panel).getByText('첫 설명')).toBeInTheDocument()
    expect(within(panel).getByText('입력 1 / 5')).toBeInTheDocument()
    expect(sendButton()).toBeEnabled()
  })
})

describe('요청 상태와 [대화 초기화] (SD-19)', () => {
  it('케이스 86 — 찾는 중이면 [대화 초기화]는 비활성이다', async () => {
    const { user, panel } = await afterFirstExchange()
    expect(resetButton()).toBeEnabled()
    mockGet(() => new Promise<never>(() => {}))

    await sendText(user, '둘째 설명')

    await within(panel).findByText(ko['recall.searching'])
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 86 — 연결 확인 중이면 [대화 초기화]는 비활성이다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockGet(() => HttpResponse.error())

    await sendText(user, '둘째 설명')

    await within(panel).findByText(ko['recall.notice.reconnecting'])
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 86 — 혼잡 재전송을 기다리는 동안 [대화 초기화]는 비활성이다', async () => {
    const requests = recordRequests()
    const { user, panel } = await afterFirstExchange()
    mockPost(problem(429, 'recall-busy', {}, { 'Retry-After': '60' }))

    await sendText(user, '둘째 설명')

    await waitFor(() =>
      expect(recallRequests(requests, 'POST')).toHaveLength(2),
    )
    // 응답을 받아 재전송 대기에 들어갈 틈을 준다 — 대기 중에도 찾는 중 그대로다.
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(within(panel).getByText(ko['recall.searching'])).toBeInTheDocument()
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 86 — 로그인이 풀려 보내던 요청이 남으면 [대화 초기화]는 비활성이다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockGet(problem(401, 'unauthenticated'))
    server.use(
      http.post('*/auth/refresh', () => problem(401, 'refresh-rejected')),
    )

    await sendText(user, '둘째 설명')

    await within(panel).findByText(ko['recall.login.prompt'])
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toMatchObject({ seq: 2 })
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 86 — 후보를 확인하는 동안 [대화 초기화]는 비활성이다', async () => {
    const { user } = await afterFirstExchange()
    server.use(
      http.get(
        '*/v1/anime/:animeId/episodes',
        () => new Promise<never>(() => {}),
      ),
    )

    await user.click(candidateButtons()[0] as HTMLElement)

    await waitFor(() => expect(resetButton()).toBeDisabled())
  })

  it('케이스 86 — 재전송 상한을 넘겨 복구 정보가 남은 서버 실패면 [대화 초기화]는 비활성이다', async () => {
    useFakeClock()
    mockPost(acceptQueued)
    mockGet(succeeded({}, { seq: 1 }))
    const { user, panel } = await openRecallPanel({ fakeTimers: true })
    await sendText(user, '첫 설명')
    await within(panel).findByText('입력 1 / 5')
    mockPost(() => HttpResponse.error())
    mockGet(problem(404, 'recall-chat-not-found'))

    await sendText(user, '끊기는 장면')
    for (const step of [1_000, 2_000, 4_000, 8_000, 10_000]) {
      await vi.advanceTimersByTimeAsync(step)
    }

    expect(
      await within(panel).findByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(readRecallMemo(RECALL_ANIME_ID)?.pending).toMatchObject({
      seq: 2,
      text: '끊기는 장면',
    })
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 87 — 오늘 남은 대화가 0이면 이어지는 대화라도 [대화 초기화]는 비활성이다', async () => {
    mockPost(acceptQueued)
    mockGet(succeeded({}, { seq: 1, remaining: 0 }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '첫 설명')

    await within(panel).findByText('오늘 남은 대화 0 / 5')
    expect(recallInput()).toBeEnabled()
    expect(resetButton()).toBeDisabled()
  })

  it('케이스 88 — 한도 조회가 실패해 게이지가 없어도 [대화 초기화]는 게이지 줄 자리에 보이고 후보 응답 뒤 활성이다', async () => {
    mockQuota(problem(503, 'recall-unavailable'))
    const { panel } = await afterFirstExchange()

    expect(within(panel).queryByText(/오늘 남은 대화/)).toBeNull()
    expect(resetButton()).toBeVisible()
    expect(resetButton()).toBeEnabled()
  })

  it('케이스 90 — 후보 응답 2회로 이전 버튼이 Stale이어도 [대화 초기화]는 활성이다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockGet(
      succeeded(
        { candidates: [{ seasonNumber: 2, episodeNumber: 8 }] },
        { seq: 2 },
      ),
    )

    await sendText(user, '둘째 설명')

    await within(panel).findByText('입력 2 / 5')
    const buttons = candidateButtons()
    expect(buttons).toHaveLength(4)
    expect(buttons.slice(0, 3).map((button) => button.dataset.state)).toEqual([
      'stale',
      'stale',
      'stale',
    ])
    expect(buttons[3]).toBeEnabled()
    expect(resetButton()).toBeEnabled()
  })

  it('케이스 90 — 서버 실패 뒤에는 활성이고, 초기화하면 알림과 복원된 글까지 지운 새 대화다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockGet(
      failed('failed', 'recall-upstream-failed', { seq: 2, remaining: 4 }),
    )
    await sendText(user, '둘째 설명')
    await within(panel).findByText(ko['recall.notice.failed'])
    expect(resetButton()).toBeEnabled()

    await user.click(resetButton())
    // 확인 띠는 알림 자리에 뜬다 — 그동안 알림은 가려진다.
    expect(within(panel).queryByText(ko['recall.notice.failed'])).toBeNull()
    await user.click(
      within(panel).getByRole('button', { name: ko['recall.reset.confirm'] }),
    )

    expect(panel.querySelector('[data-notice]')).toBeNull()
    expect(recallInput()).toHaveValue('')
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
    expect(within(panel).queryByText('첫 설명')).toBeNull()
  })

  it('케이스 90 — 후보 응답 뒤 다음 전송이 시간 초과여도 [대화 초기화]는 활성이다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockGet(failed('timed_out', 'recall-timeout', { seq: 2 }))

    await sendText(user, '둘째 설명')

    await within(panel).findByText(ko['recall.notice.timedOut'])
    expect(resetButton()).toBeEnabled()
  })

  it('케이스 90 — 5번째 응답으로 입력이 닫혀도 [대화 초기화]는 활성이다', async () => {
    mockPost(acceptQueued)
    mockGet(succeeded({ canSubmit: false, turn: 5 }, { seq: 1 }))
    const { user, panel } = await openRecallPanel()

    await sendText(user, '장면')

    await within(panel).findByText(ko['recall.inputClosed'])
    expect(resetButton()).toBeEnabled()
  })

  it('케이스 90 — 입력 수 초과로 닫힌 대화도 초기화하면 입력창이 다시 열리고 포커스를 받는다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockPost(problem(409, 'recall-turn-limit'))
    await sendText(user, '더')
    await within(panel).findByText(ko['recall.inputClosed'])
    expect(screen.queryByRole('textbox')).toBeNull()

    await user.click(resetButton())
    await user.click(
      within(panel).getByRole('button', { name: ko['recall.reset.confirm'] }),
    )

    expect(recallInput()).toBeEnabled()
    expect(recallInput()).toHaveFocus()
    expect(within(panel).getByText('입력 0 / 5')).toBeInTheDocument()
  })

  it('케이스 92 — [취소]면 띠만 닫히고 가려졌던 상태 알림과 복원된 글은 그대로다', async () => {
    const { user, panel } = await afterFirstExchange()
    mockGet(failed('failed', 'recall-upstream-failed', { seq: 2 }))
    await sendText(user, '둘째 설명')
    await within(panel).findByText(ko['recall.notice.failed'])

    await user.click(resetButton())
    await user.click(
      within(panel).getByRole('button', { name: ko['recall.reset.cancel'] }),
    )

    expect(
      within(panel).getByText(ko['recall.notice.failed']),
    ).toBeInTheDocument()
    expect(
      within(panel).getByRole('button', { name: ko['recall.resend'] }),
    ).toBeInTheDocument()
    expect(recallInput()).toHaveValue('둘째 설명')
    expect(within(panel).getByText('첫 설명')).toBeInTheDocument()
    expect(resetButton()).toHaveFocus()
  })
})
