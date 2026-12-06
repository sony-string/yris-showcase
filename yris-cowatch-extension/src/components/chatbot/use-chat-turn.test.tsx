import { useState } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { QueryClientProvider } from '@tanstack/react-query'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { useChatTurn } from '@/components/chatbot/use-chat-turn'
import {
  CONVERSATION_ID,
  advanceUntil,
  chatPage,
  chatProblem,
  chatTurn,
  controlledNdjson,
  deltaLine,
  doneLine,
  errorLine,
  evidenceLine,
  ndjsonResponse,
  onChatReconnect,
  onChatSend,
  progressLine,
  startLine,
  usageLine,
  useFlowingFakeTimers,
} from '@/test/chatbot-fixtures'
import { chatbotQueryClient } from '@/lib/chatbot/query-client'
import { i18n } from '@/lib/i18n'
import { serveAccessToken } from '@/sync/engine/test-ports'
import type { EffectiveBasis } from '@/components/chatbot/chat-rules'

/**
 * 전송 상태 훅 — 전송 · 스트림 · 재연결 · 백오프 · 못 보냄 (SPEC-FDH-12-fe-panel §7 작업 5).
 *
 * 화면이 붙기 전에 전송 계층만 본다(케이스 번호는 SPEC-FDH-12-fe-panel §4의 것이다). 시험용 화면이
 * 훅을 그대로 부른다. 요청은 진짜 `apiFetch`로 나가 MSW가 받는다.
 */

const BASIS: EffectiveBasis = { season: 1, episode: 12, kind: 'view' }

function Harness() {
  const [conversationId, setConversationId] = useState<string | null>(null)
  const [ratio, setRatio] = useState<number | null>(null)
  const [rejection, setRejection] = useState('')
  const chat = useChatTurn(501, {
    onStart: setConversationId,
    onUsage: (usage) =>
      setRatio('remainingRatio' in usage ? usage.remainingRatio : null),
    onRejected: (reason) => setRejection(reason),
  })
  return (
    <>
      <button
        type="button"
        onClick={() => chat.send('그 검은 어디에 있어?', BASIS, conversationId)}
      >
        보내기
      </button>
      <button type="button" onClick={() => chat.resend(BASIS)}>
        다시 보내기
      </button>
      <output aria-label="단계">{chat.turn?.phase ?? '없음'}</output>
      <output aria-label="답변">{chat.turn?.text ?? ''}</output>
      <output aria-label="근거 수">{chat.turn?.evidence.length ?? 0}</output>
      <output aria-label="진행 중">{String(chat.isBusy)}</output>
      <output aria-label="대화">{conversationId ?? ''}</output>
      <output aria-label="남은 비율">{ratio ?? ''}</output>
      <output aria-label="거절">{rejection}</output>
    </>
  )
}

function field(name: string) {
  return screen.getByRole('status', { name })
}

async function sendFromHarness() {
  const user = userEvent.setup()
  render(
    <QueryClientProvider client={chatbotQueryClient}>
      <Harness />
    </QueryClientProvider>,
  )
  await user.click(screen.getByRole('button', { name: '보내기' }))
}

beforeEach(async () => {
  await i18n.changeLanguage('ko')
  await serveAccessToken()
})

afterEach(() => {
  vi.useRealTimers()
})

describe('useChatTurn', () => {
  it('케이스 10 — start → delta 3개 → evidence → usage → done을 순서대로 반영하고 대화 id를 넘긴다', async () => {
    const sends = onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '검은 숲에 있어요. '),
        deltaLine(2, '마을 사람들이 지켜요. '),
        deltaLine(3, '12화에도 그대로예요.'),
        evidenceLine(4, [
          { layer: 1, season: 1, episode: 12, blockType: 'world-memo' },
        ]),
        usageLine(5, 0.62, { season: 1, episode: 12 }),
        doneLine(6),
      ]),
    )

    await sendFromHarness()

    await waitFor(() => expect(field('단계')).toHaveTextContent('done'))
    expect(field('답변')).toHaveTextContent(
      '검은 숲에 있어요. 마을 사람들이 지켜요. 12화에도 그대로예요.',
    )
    expect(field('근거 수')).toHaveTextContent('1')
    expect(field('남은 비율')).toHaveTextContent('0.62')
    expect(field('대화')).toHaveTextContent(CONVERSATION_ID)
    expect(field('진행 중')).toHaveTextContent('false')
    expect(sends).toHaveLength(1)
    expect(sends[0]?.path).toBe('newChat/501/send')
    expect(sends[0]?.body).toMatchObject({
      question: '그 검은 어디에 있어?',
      lang: 'ko',
      basis: BASIS,
    })
  })

  it('케이스 25 — delta 2개 뒤 error면 두 문장을 남기고 끊긴 턴이 된다', async () => {
    onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '두 사람은 소꿉친구예요. '),
        deltaLine(2, '가장 먼저 따라나섰어요.'),
        usageLine(3, 0.9, { season: 1, episode: 12 }),
        errorLine(4),
      ]),
    )

    await sendFromHarness()

    await waitFor(() => expect(field('단계')).toHaveTextContent('aborted'))
    expect(field('답변')).toHaveTextContent(
      '두 사람은 소꿉친구예요. 가장 먼저 따라나섰어요.',
    )
    expect(field('진행 중')).toHaveTextContent('false')
  })

  it('케이스 47 — start 직후 error면 문장 없이 끊긴 턴이 된다', async () => {
    onChatSend(() => ndjsonResponse([startLine(), errorLine(1)]))

    await sendFromHarness()

    await waitFor(() => expect(field('단계')).toHaveTextContent('aborted'))
    expect(field('답변')).toBeEmptyDOMElement()
  })

  it('케이스 27 — 종료 이벤트 없이 닫히면 받은 마지막 seq로 재연결해 중복 없이 잇는다', async () => {
    useFlowingFakeTimers()
    onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '첫 문장. '),
        deltaLine(2, '둘째 문장. '),
      ]),
    )
    // 서버가 `after`를 무시하고 처음부터 다시 줘도 이미 받은 seq는 버린다.
    const afters = onChatReconnect(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(2, '둘째 문장. '),
        deltaLine(3, '셋째 문장.'),
        doneLine(4),
      ]),
    )

    await sendFromHarness()

    await advanceUntil(() => expect(field('단계')).toHaveTextContent('done'))
    expect(afters).toStrictEqual([2])
    expect(field('답변')).toHaveTextContent('첫 문장. 둘째 문장. 셋째 문장.')
  })

  it('30초 동안 이벤트가 없으면 연결을 끊고 받은 마지막 seq로 재연결한다', async () => {
    useFlowingFakeTimers()
    const stalled = controlledNdjson()
    onChatSend(() => stalled.response)
    const afters = onChatReconnect(() =>
      ndjsonResponse([startLine(), deltaLine(2, '둘째 문장.'), doneLine(3)]),
    )

    await sendFromHarness()
    stalled.push(startLine())
    stalled.push(deltaLine(1, '첫 문장. '))
    await waitFor(() => expect(field('답변')).toHaveTextContent('첫 문장.'))
    // 29초까지는 기다린다 — 서버의 청크 간격 제한보다 길게 잡은 값이다.
    await act(() => vi.advanceTimersByTimeAsync(29_000))
    expect(afters).toStrictEqual([])

    await act(() => vi.advanceTimersByTimeAsync(1_000))
    await advanceUntil(() => expect(field('단계')).toHaveTextContent('done'))

    expect(afters).toStrictEqual([1])
    expect(field('답변')).toHaveTextContent('첫 문장. 둘째 문장.')
  })

  it('케이스 54 — 진행 신호가 오는 동안에는 재연결하지 않고, 그 뒤 delta가 그대로 붙는다', async () => {
    useFlowingFakeTimers()
    const slow = controlledNdjson()
    onChatSend(() => slow.response)
    const afters = onChatReconnect(() => ndjsonResponse([startLine()]))

    await sendFromHarness()
    slow.push(startLine())
    await waitFor(() => expect(field('단계')).toHaveTextContent('waiting'))
    // 20초마다 진행 신호만 60초 — 줄이 올 때마다 30초를 다시 잰다.
    for (let tick = 0; tick < 3; tick += 1) {
      await act(() => vi.advanceTimersByTimeAsync(20_000))
      slow.push(progressLine('running'))
      await act(() => vi.advanceTimersByTimeAsync(0))
    }
    expect(afters).toStrictEqual([])
    expect(field('단계')).toHaveTextContent('waiting')

    slow.push(deltaLine(1, '오래 걸린 답.'))
    slow.push(doneLine(2))
    slow.close()
    await advanceUntil(() => expect(field('단계')).toHaveTextContent('done'))

    expect(afters).toStrictEqual([])
    expect(field('답변')).toHaveTextContent('오래 걸린 답.')
  })

  it('케이스 28 — 재연결 3번이 모두 종료 이벤트 없이 닫히면 대화를 다시 읽게 하고 턴을 걷는다', async () => {
    useFlowingFakeTimers()
    onChatSend(() => ndjsonResponse([startLine(), deltaLine(1, '첫 문장. ')]))
    const afters = onChatReconnect(() => ndjsonResponse([startLine()]))
    let loads = 0
    server.use(
      http.get(`*/v1/chat/${CONVERSATION_ID}`, () => {
        loads += 1
        return HttpResponse.json(chatPage({ turns: [chatTurn()] }))
      }),
    )

    await sendFromHarness()

    await advanceUntil(() => expect(field('단계')).toHaveTextContent('없음'))
    expect(afters).toStrictEqual([1, 1, 1])
    // 시험용 화면은 대화 로딩 쿼리를 구독하지 않는다 — 무효화만 되고 조회는 패널 쪽 케이스가 본다.
    expect(loads).toBe(0)
  })

  it('케이스 31 — start를 받기 전에 끊기면 같은 requestId로 다시 보낸다', async () => {
    useFlowingFakeTimers()
    const sends = onChatSend(
      () => HttpResponse.error(),
      () => ndjsonResponse([startLine(), deltaLine(1, '답.'), doneLine(2)]),
    )

    await sendFromHarness()

    await advanceUntil(() => expect(field('단계')).toHaveTextContent('done'))
    expect(sends).toHaveLength(2)
    expect(sends[1]?.body.requestId).toBe(sends[0]?.body.requestId)
  })

  it('케이스 32 — server-busy 두 번 뒤 같은 requestId의 세 번째 전송이 성공한다', async () => {
    useFlowingFakeTimers()
    const busy = () => chatProblem(503, 'server-busy')
    const sends = onChatSend(busy, busy, () =>
      ndjsonResponse([startLine(), deltaLine(1, '답.'), doneLine(2)]),
    )

    await sendFromHarness()

    await advanceUntil(() => expect(field('단계')).toHaveTextContent('done'))
    expect(sends).toHaveLength(3)
    expect(new Set(sends.map((send) => send.body.requestId)).size).toBe(1)
    expect(field('답변')).toHaveTextContent('답.')
  })

  it('케이스 33 — server-busy 네 번이면 못 보냄이 되고 「다시 보내기」가 같은 requestId로 보낸다', async () => {
    useFlowingFakeTimers()
    const sends = onChatSend(() => chatProblem(503, 'server-busy'))

    await sendFromHarness()

    await advanceUntil(() => expect(field('단계')).toHaveTextContent('unsent'))
    expect(sends).toHaveLength(4)

    const user = userEvent.setup({
      advanceTimers: (ms) => vi.advanceTimersByTime(ms),
    })
    await user.click(screen.getByRole('button', { name: '다시 보내기' }))
    await waitFor(() => expect(sends).toHaveLength(5))
    expect(new Set(sends.map((send) => send.body.requestId)).size).toBe(1)
  })

  it('409 · 422 · 429는 턴을 걷고 거절 사유를 넘긴다 — 429는 남은 비율을 0으로 알린다', async () => {
    onChatSend(() =>
      chatProblem(429, 'quota-exhausted', { resetAt: '2026-10-06T06:12:00Z' }),
    )

    await sendFromHarness()

    await waitFor(() => expect(field('거절')).toHaveTextContent('exhausted'))
    expect(field('단계')).toHaveTextContent('없음')
    expect(field('남은 비율')).toHaveTextContent('0')
  })
})
