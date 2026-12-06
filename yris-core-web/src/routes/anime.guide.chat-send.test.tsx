import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { controlledNdjson, ndjsonResponse } from '@/mocks/chat'
import {
  CONVERSATION_ID,
  TURN_ID,
  advanceUntil,
  chatPage,
  chatProblem,
  chatTurn,
  deltaLine,
  doneLine,
  errorLine,
  evidenceLine,
  onChatLoad,
  onChatReconnect,
  onChatSend,
  recordChatRequests,
  progressLine,
  startLine,
  usageLine,
  useFlowingFakeTimers,
} from '@/test/chat-fixtures'
import {
  ask,
  composer,
  gauge,
  givenSignedIn,
  openPanel,
  renderGuide,
  sendButton,
} from '@/test/chat-page'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import type { ChatEvidenceItem } from '@/schemas/chat'
import ko from '@/locales/ko.json'

/**
 * 가이드 챗봇 패널 — 질문 전송 · 스트림 표시 · 재연결 · 끊긴 답변과 오류 · 게이지 · 근거 · 입력창
 * (SPEC-FDH-12-fe-panel §4 케이스 10 · 19~25 · 27 · 28 · 31~35 · 37~40 · 45 · 47 · 50 · 52 · 53).
 *
 * 같은 전송 케이스의 전송 계층 쪽 기대(재시도 횟수 · seq 버리기)는 `use-chat-turn.test.tsx`에도 있다 —
 * 여기는 사용자가 보는 화면이다.
 */

const ANIME_ID = 501
const QUESTION = '힘멜이 검을 못 뽑은 게 왜 중요해?'
const EMPTY_TITLE = '시즌 1 · 12화까지의 내용을 물어보세요'
const S1E12 = { season: 1, episode: 12 }
/** 층 2 근거 — 와이어에는 출처 필드가 더 실려 온다(패널은 쓰지 않는다). */
const LAYER_2 = {
  layer: 2,
  season: 1,
  episode: 12,
  source: 'wiki',
  sourceKey: 'frieren',
} as ChatEvidenceItem

let chatRequests: string[]

beforeEach(() => {
  chatRequests = recordChatRequests()
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.useRealTimers()
  vi.restoreAllMocks()
})

/** 로그인 · 대화 없음에서 패널을 연다 — 첫 질문이 새 대화를 만든다. */
async function openEmptyPanel() {
  givenSignedIn()
  const user = userEvent.setup()
  await renderGuide()
  const panel = await openPanel(user)
  await panel.findByText(EMPTY_TITLE)
  return { user, panel }
}

/** 턴이 끝난 뒤 패널이 다시 읽을 저장본 — 스트림이 준 것과 같은 내용이어야 화면이 그대로다. */
function givenSaved(...args: Parameters<typeof chatPage>) {
  return onChatLoad(() => HttpResponse.json(chatPage(...args)))
}

function conversationLoads() {
  return chatRequests.filter((request) => request === `GET ${CONVERSATION_ID}`)
}

describe('가이드 챗봇 패널 — 스트림 표시', () => {
  it('케이스 10 — 스트림 표시: start → delta 3개 → evidence → usage → done이면 문장이 순서대로 붙고, done 뒤 보내기가 풀리며, 대화 id를 기억한다', async () => {
    const { user, panel } = await openEmptyPanel()
    const stream = controlledNdjson()
    onChatSend(() => stream.response)
    const answer =
      '검은 숲에 있어요. 마을 사람들이 지켜요. 12화에도 그대로예요.'
    givenSaved({ turns: [chatTurn({ question: QUESTION, answer })] })

    await ask(user, QUESTION)
    expect(await panel.findByText(QUESTION)).toBeInTheDocument()
    expect(composer()).toHaveValue('')

    stream.push(startLine())
    stream.push(deltaLine(1, '검은 숲에 있어요. '))
    expect(await panel.findByText('검은 숲에 있어요.')).toBeInTheDocument()

    stream.push(deltaLine(2, '마을 사람들이 지켜요. '))
    // 도착 중인 문장은 흐리게 따로 그린다 — 앞 문장 뒤에 붙는다.
    const arriving = await panel.findByText('마을 사람들이 지켜요.')
    expect(arriving.parentElement).toHaveTextContent(
      '검은 숲에 있어요. 마을 사람들이 지켜요.',
    )
    expect(arriving.parentElement).toHaveAttribute('aria-live', 'polite')

    await user.type(composer(), '다음 질문')
    expect(sendButton()).toBeDisabled()

    stream.push(deltaLine(3, '12화에도 그대로예요.'))
    stream.push(evidenceLine(4, []))
    stream.push(usageLine(5, 0.94, S1E12))
    stream.push(doneLine(6))
    stream.close()

    expect(await panel.findByText(answer)).toBeInTheDocument()
    await waitFor(() => expect(sendButton()).toBeEnabled())
    expect(useChatPanelStore.getState().conversationIds[ANIME_ID]).toBe(
      CONVERSATION_ID,
    )
    expect(panel.getAllByText(QUESTION)).toHaveLength(1)
  })

  it('케이스 53 — 순서 대기 표시: progress(queued)면 기다리는 중 문구, running이면 찾는 중 문구로 돌아온다', async () => {
    const { user, panel } = await openEmptyPanel()
    const stream = controlledNdjson()
    onChatSend(() => stream.response)
    givenSaved({
      turns: [chatTurn({ question: QUESTION, answer: '첫 문장.' })],
    })

    await ask(user, QUESTION)
    stream.push(startLine())
    stream.push(progressLine('queued'))

    await panel.findByText('질문이 많아 순서를 기다리고 있어요')
    // 기다리는 동안에도 입력은 받되 보내기는 잠근다.
    await user.type(composer(), '다음 질문')
    expect(sendButton()).toBeDisabled()

    stream.push(progressLine('running'))

    await panel.findByText('시즌 1 · 12화까지의 내용에서 찾고 있어요')
    expect(
      panel.queryByText('질문이 많아 순서를 기다리고 있어요'),
    ).not.toBeInTheDocument()

    stream.push(deltaLine(1, '첫 문장.'))

    expect(
      await panel.findByText('시즌 1 · 12화까지의 내용으로 답하는 중'),
    ).toBeInTheDocument()

    stream.push(doneLine(2))
    stream.close()
    await waitFor(() => expect(sendButton()).toBeEnabled())
  })

  it('케이스 45 — 턴 진행 표시: start 뒤 delta 전에는 대기 문구, 첫 delta 뒤에는 답하는 중 문구다', async () => {
    const { user, panel } = await openEmptyPanel()
    const stream = controlledNdjson()
    onChatSend(() => stream.response)
    givenSaved({
      turns: [chatTurn({ question: QUESTION, answer: '첫 문장.' })],
    })

    await ask(user, QUESTION)
    stream.push(startLine())

    // 찾은 요소를 쥐고 있지 않는다 — `start`가 턴 id를 주면 그 턴의 화면이 새로 선다.
    await panel.findByText('시즌 1 · 12화까지의 내용에서 찾고 있어요')

    stream.push(deltaLine(1, '첫 문장.'))

    expect(
      await panel.findByText('시즌 1 · 12화까지의 내용으로 답하는 중'),
    ).toBeInTheDocument()
    expect(
      panel.queryByText('시즌 1 · 12화까지의 내용에서 찾고 있어요'),
    ).not.toBeInTheDocument()

    stream.push(doneLine(2))
    stream.close()

    expect(
      await panel.findByText('시즌 1 · 12화 이하 조각 0개 참조'),
    ).toBeInTheDocument()
  })

  it('케이스 40 — 진행 중 잠금: 스트림 중에도 입력창에 글자는 써지고, 보내기 · 대화 목록 · 「새 대화」 · 「회차 변경」은 비활성이다', async () => {
    const { user, panel } = await openEmptyPanel()
    const stream = controlledNdjson()
    onChatSend(() => stream.response)
    givenSaved({
      turns: [chatTurn({ question: QUESTION, answer: '첫 문장.' })],
    })

    await ask(user, QUESTION)
    stream.push(startLine())
    stream.push(deltaLine(1, '첫 문장.'))
    await panel.findByText('첫 문장.')

    await user.type(composer(), '미리 쓰는 다음 질문')

    expect(composer()).toHaveValue('미리 쓰는 다음 질문')
    expect(composer()).toHaveAttribute(
      'placeholder',
      ko['chat.input.placeholder.busy'],
    )
    expect(sendButton()).toBeDisabled()
    for (const name of [
      ko['chat.header.list'],
      ko['chat.header.newChat'],
      ko['chat.basis.change'],
    ]) {
      expect(panel.getByRole('button', { name })).toBeDisabled()
    }

    stream.push(doneLine(2))
    stream.close()

    await waitFor(() => expect(sendButton()).toBeEnabled())
    for (const name of [
      ko['chat.header.list'],
      ko['chat.header.newChat'],
      ko['chat.basis.change'],
    ]) {
      expect(panel.getByRole('button', { name })).toBeEnabled()
    }
    // 미리 쓴 질문은 답변이 끝나도 남아 있다.
    expect(composer()).toHaveValue('미리 쓰는 다음 질문')
  })

  it('케이스 39 — 모르는 이벤트: {"event": "status"} 줄은 무시하고 계속 받는다', async () => {
    const { user, panel } = await openEmptyPanel()
    onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '앞 문장. '),
        { event: 'status', seq: 2, phase: 'searching' },
        deltaLine(3, '뒤 문장.'),
        doneLine(4),
      ]),
    )
    givenSaved({
      turns: [chatTurn({ question: QUESTION, answer: '앞 문장. 뒤 문장.' })],
    })

    await ask(user, QUESTION)

    expect(await panel.findByText('앞 문장. 뒤 문장.')).toBeInTheDocument()
    expect(panel.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('케이스 24 — 범위 밖 거절: done.result = refused_scope면 답변 위에 답변하지 않은 질문 표지를 둔다', async () => {
    const { user, panel } = await openEmptyPanel()
    const answer = '이 작품의 가이드 범위 밖이라 답하지 않을게요.'
    onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, answer),
        doneLine(2, 'refused_scope'),
      ]),
    )
    givenSaved({
      turns: [
        chatTurn({ question: QUESTION, answer, result: 'refused_scope' }),
      ],
    })

    await ask(user, QUESTION)

    const sign = await panel.findByText(ko['chat.answer.refused'])
    const body = panel.getByText(answer)
    expect(
      sign.compareDocumentPosition(body) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(panel.queryByText(/조각 \d+개 참조/)).not.toBeInTheDocument()
  })
})

describe('가이드 챗봇 패널 — 게이지와 소진', () => {
  it('케이스 19 — 게이지 갱신: usage.remainingRatio = 0.62면 게이지가 62%다', async () => {
    const { user, panel } = await openEmptyPanel()
    expect(gauge()).toHaveAttribute('aria-valuenow', '100')
    const stream = controlledNdjson()
    onChatSend(() => stream.response)
    givenSaved({
      turns: [chatTurn({ question: QUESTION, answer: '답.' })],
      usage: { remainingRatio: 0.62, resetAt: '2026-10-06T06:12:00Z' },
    })

    await ask(user, QUESTION)
    stream.push(startLine())
    stream.push(deltaLine(1, '답.'))
    stream.push(usageLine(2, 0.62, S1E12))

    // 턴이 끝나기 전에 — 저장본을 다시 읽기 전에 — 이벤트만으로 바뀐다.
    await waitFor(() => expect(gauge()).toHaveAttribute('aria-valuenow', '62'))
    expect(panel.getByText('남은 대화 62%')).toBeInTheDocument()

    stream.push(doneLine(3))
    stream.close()

    await waitFor(() => expect(conversationLoads()).toHaveLength(1))
    expect(gauge()).toHaveAttribute('aria-valuenow', '62')
  })

  it('케이스 20 — 소진: 429 quota-exhausted면 게이지가 0%이고 소진 안내에 기기 시간대의 시각이 서며 입력창이 비활성이다', async () => {
    const { user, panel } = await openEmptyPanel()
    const resetAt = new Date(Date.now() + 24 * 60 * 60 * 1000)
    const sends = onChatSend(() =>
      chatProblem(429, 'quota-exhausted', { resetAt: resetAt.toISOString() }),
    )

    await ask(user, QUESTION)

    await waitFor(() => expect(gauge()).toHaveAttribute('aria-valuenow', '0'))
    expect(panel.getByText('남은 대화 0%')).toBeInTheDocument()
    // 기기 시간대의 시각 — 오늘이 아니라서 날짜 말(「내일」)이 붙는다.
    const time = new Intl.DateTimeFormat('ko', {
      hour: 'numeric',
      minute: '2-digit',
    }).format(resetAt)
    expect(panel.getByRole('status')).toHaveTextContent(
      `지금은 더 대화할 수 없어요 — 내일 ${time}에 다시 열려요`,
    )
    expect(composer()).toBeDisabled()
    expect(sendButton()).toBeDisabled()
    // 거절된 질문은 말풍선이 아니라 입력창에 남는다.
    expect(composer()).toHaveValue(QUESTION)
    expect(sends).toHaveLength(1)
  })
})

describe('가이드 챗봇 패널 — 근거 표시', () => {
  const scrollIntoView = vi.fn()
  const animate = vi.fn()

  beforeEach(() => {
    // jsdom에는 스크롤 · Web Animations가 없다 — 불렀는지와 대상만 본다.
    scrollIntoView.mockClear()
    animate.mockClear()
    Element.prototype.scrollIntoView = scrollIntoView
    Element.prototype.animate = animate
  })

  afterEach(() => {
    Reflect.deleteProperty(Element.prototype, 'scrollIntoView')
    Reflect.deleteProperty(Element.prototype, 'animate')
  })

  async function answerWith(evidence: ChatEvidenceItem[]) {
    const opened = await openEmptyPanel()
    onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '답.'),
        evidenceLine(2, evidence),
        doneLine(3),
      ]),
    )
    givenSaved({
      turns: [chatTurn({ question: QUESTION, answer: '답.', evidence })],
    })
    await ask(opened.user, QUESTION)
    await opened.panel.findByText(/조각 \d+개 참조/)
    return opened
  }

  const MIXED: ChatEvidenceItem[] = [
    { layer: 1, season: 1, episode: 12, blockType: 'episode-summary' },
    { layer: 1, season: 1, episode: 12, blockType: 'world-memo' },
    { layer: 1, season: 1, episode: 9, blockType: 'battle-record' },
    LAYER_2,
  ]

  it('케이스 21 — 근거 칩: 지금 12화 · 층 1 12화 2건 · 층 1 9화 1건 · 층 2 1건이면 칩은 2개이고, 칩을 누르면 #<blockType> 요소로 스크롤한다', async () => {
    const { user, panel } = await answerWith(MIXED)

    expect(panel.getByText('시즌 1 · 12화 이하 조각 4개 참조')).toBeVisible()
    const chips = panel.getAllByRole('button', { name: / · 12화$/ })
    expect(chips.map((chip) => chip.textContent)).toStrictEqual([
      '회차별 요약 · 12화',
      '세계관 메모 · 12화',
    ])
    expect(
      panel.queryByRole('button', { name: /전투 기록/ }),
    ).not.toBeInTheDocument()

    await user.click(panel.getByRole('button', { name: '세계관 메모 · 12화' }))

    expect(scrollIntoView).toHaveBeenCalledTimes(1)
    expect(scrollIntoView.mock.contexts[0]).toBe(
      document.getElementById('world-memo'),
    )
    // 2초 강조도 같은 요소에 건다.
    expect(animate.mock.contexts[0]).toBe(document.getElementById('world-memo'))
    expect(animate.mock.calls[0]?.[1]).toMatchObject({ duration: 2000 })
  })

  it('케이스 22 — 칩 없는 답변: evidence에 층 2와 다른 회차의 층 1뿐이면 칩이 0개다', async () => {
    const { panel } = await answerWith([
      { layer: 1, season: 1, episode: 9, blockType: 'battle-record' },
      LAYER_2,
    ])

    expect(panel.getByText('시즌 1 · 12화 이하 조각 2개 참조')).toBeVisible()
    expect(panel.queryByText(ko['chat.evidence.label'])).not.toBeInTheDocument()
    expect(
      panel.queryByRole('button', { name: / · \d+화$/ }),
    ).not.toBeInTheDocument()
  })

  it('케이스 23 — 앵커 없는 블록: 지금 페이지에 그 blockType 블록이 없으면 칩이 비활성이다', async () => {
    // 능력 정리 블록은 이름은 있지만 이 회차의 가이드에 없다.
    expect(document.getElementById('ability-table')).toBeNull()
    const { panel } = await answerWith([
      { layer: 1, season: 1, episode: 12, blockType: 'ability-table' },
      { layer: 1, season: 1, episode: 12, blockType: 'episode-summary' },
    ])

    expect(
      panel.getByRole('button', { name: '능력 정리 · 12화' }),
    ).toBeDisabled()
    expect(
      panel.getByRole('button', { name: '회차별 요약 · 12화' }),
    ).toBeEnabled()
  })

  it('케이스 50 — 회차 이동 뒤 칩: 가이드를 9화로 옮기면 12화 칩이 사라지고 9화 층 1 항목이 칩이 된다', async () => {
    givenSignedIn()
    const user = userEvent.setup()
    const { router } = await renderGuide()
    const panel = await openPanel(user)
    await panel.findByText(EMPTY_TITLE)
    onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '답.'),
        evidenceLine(2, MIXED),
        usageLine(3, 0.94, S1E12),
        doneLine(4),
      ]),
    )
    givenSaved({
      turns: [chatTurn({ question: QUESTION, answer: '답.', evidence: MIXED })],
    })
    await ask(user, QUESTION)
    await panel.findByRole('button', { name: '세계관 메모 · 12화' })

    await act(() =>
      router.navigate({
        to: '/anime/$animeId/guide/$season/$episode',
        params: { animeId: ANIME_ID, season: 1, episode: 9 },
      }),
    )

    expect(
      await panel.findByRole('button', { name: '전투 기록 · 9화' }),
    ).toBeEnabled()
    expect(
      panel.queryByRole('button', { name: / · 12화$/ }),
    ).not.toBeInTheDocument()
    // 패널은 열린 채이고 답변도 그대로다 — 기준은 그 대화가 이미 답한 12화다.
    expect(panel.getByText('답.')).toBeInTheDocument()
    expect(panel.getByText('S1 · 12화 기준')).toBeInTheDocument()
  })
})

describe('가이드 챗봇 패널 — 끊긴 답변과 재연결', () => {
  it('케이스 25 — 끊긴 답변(실시간): delta 2개 뒤 error면 두 문장 + 끊김 상자 + 「다시 질문」이고, 누르면 같은 질문을 새 requestId로 보낸다', async () => {
    const { user, panel } = await openEmptyPanel()
    const partial = '두 사람은 소꿉친구예요. 가장 먼저 따라나섰어요.'
    const sends = onChatSend(
      () =>
        ndjsonResponse([
          startLine(),
          deltaLine(1, '두 사람은 소꿉친구예요. '),
          deltaLine(2, '가장 먼저 따라나섰어요.'),
          errorLine(3),
        ]),
      () =>
        ndjsonResponse([startLine(8), deltaLine(1, '다시 답.'), doneLine(2)]),
    )
    givenSaved({
      turns: [
        chatTurn({
          question: QUESTION,
          answer: partial,
          result: 'aborted',
          status: 'aborted',
        }),
      ],
    })

    await ask(user, QUESTION)

    expect(await panel.findByText(partial)).toBeInTheDocument()
    const notice = await panel.findByRole('alert')
    expect(notice).toHaveTextContent(ko['chat.aborted.partial'])
    // 끊긴 답변에는 안내 줄 · 근거 칩이 없다.
    expect(panel.queryByText(/조각 \d+개 참조/)).not.toBeInTheDocument()
    await waitFor(() => expect(conversationLoads()).toHaveLength(1))

    await user.click(
      within(panel.getByRole('alert')).getByRole('button', {
        name: ko['chat.aborted.askAgain'],
      }),
    )

    await waitFor(() => expect(sends).toHaveLength(2))
    expect(sends[1]?.path).toBe(`${CONVERSATION_ID}/send`)
    expect(sends[1]?.body.question).toBe(QUESTION)
    expect(sends[1]?.body.requestId).not.toBe(sends[0]?.body.requestId)
  })

  it('케이스 47 — 끊긴 답변(문장 없음): start 직후 error면 문장 없이 끊김 상자(문장 없을 때 문구)와 「다시 질문」이다', async () => {
    const { user, panel } = await openEmptyPanel()
    onChatSend(() => ndjsonResponse([startLine(), errorLine(1)]))
    givenSaved({
      turns: [
        chatTurn({
          question: QUESTION,
          answer: '',
          result: 'aborted',
          status: 'aborted',
        }),
      ],
    })

    await ask(user, QUESTION)

    const notice = await panel.findByRole('alert')
    expect(notice).toHaveTextContent(ko['chat.aborted.empty'])
    expect(
      within(notice).getByRole('button', { name: ko['chat.aborted.askAgain'] }),
    ).toBeInTheDocument()
    expect(panel.getByText(QUESTION)).toBeInTheDocument()
    expect(
      panel.queryByText(ko['chat.aborted.partial']),
    ).not.toBeInTheDocument()
    // usage가 오기 전에 끊겼다 — 게이지는 직전 값 그대로다.
    expect(gauge()).toHaveAttribute('aria-valuenow', '100')
  })

  it('케이스 27 — 재연결(중간에 닫힘): delta seq 1~2 뒤 종료 이벤트 없이 닫히면 …/turns/{turnId}/stream?after=2를 부르고 이어 받은 문장이 중복 없이 붙는다', async () => {
    const { user, panel } = await openEmptyPanel()
    onChatSend(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '첫 문장. '),
        deltaLine(2, '둘째 문장. '),
      ]),
    )
    // 서버가 `after`를 무시하고 앞에서부터 다시 줘도 이미 받은 seq는 버린다.
    const afters = onChatReconnect(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(2, '둘째 문장. '),
        deltaLine(3, '셋째 문장.'),
        doneLine(4),
      ]),
    )
    const answer = '첫 문장. 둘째 문장. 셋째 문장.'
    givenSaved({ turns: [chatTurn({ question: QUESTION, answer })] })
    useFlowingFakeTimers()

    await ask(user, QUESTION)

    await advanceUntil(() =>
      expect(panel.getByText(answer)).toBeInTheDocument(),
    )
    expect(afters).toStrictEqual([2])
    expect(chatRequests).toContain(
      `GET ${CONVERSATION_ID}/turns/${TURN_ID}/stream?after=2`,
    )
  })

  it('케이스 28 — 재연결을 다 쓰면: 3번 모두 종료 이벤트가 없으면 대화를 1번 다시 읽어 저장된 턴 상태로 그린다', async () => {
    const { user, panel } = await openEmptyPanel()
    onChatSend(() => ndjsonResponse([startLine(), deltaLine(1, '첫 문장. ')]))
    const afters = onChatReconnect(() => ndjsonResponse([startLine()]))
    givenSaved({
      turns: [
        chatTurn({
          question: QUESTION,
          answer: '첫 문장. 저장된 나머지 문장.',
        }),
      ],
    })
    useFlowingFakeTimers()

    await ask(user, QUESTION)

    await advanceUntil(() =>
      expect(
        panel.getByText('첫 문장. 저장된 나머지 문장.'),
      ).toBeInTheDocument(),
    )
    expect(afters).toStrictEqual([1, 1, 1])
    expect(conversationLoads()).toHaveLength(1)
    expect(panel.getAllByText(QUESTION)).toHaveLength(1)
    expect(panel.queryByRole('alert')).not.toBeInTheDocument()
  })
})

describe('가이드 챗봇 패널 — 전송 오류', () => {
  const answered = () =>
    ndjsonResponse([startLine(), deltaLine(1, '답.'), doneLine(2)])

  it('케이스 31 — start 전 끊김: POST가 네트워크 오류면 같은 requestId로 다시 보낸다', async () => {
    const { user, panel } = await openEmptyPanel()
    const sends = onChatSend(() => HttpResponse.error(), answered)
    givenSaved({ turns: [chatTurn({ question: QUESTION, answer: '답.' })] })
    useFlowingFakeTimers()

    await ask(user, QUESTION)

    await advanceUntil(() => expect(panel.getByText('답.')).toBeInTheDocument())
    expect(sends).toHaveLength(2)
    expect(sends[1]?.body.requestId).toBe(sends[0]?.body.requestId)
  })

  it('케이스 32 — server-busy: 503 두 번 뒤 같은 requestId의 세 번째 전송이 성공하고 턴은 1개다', async () => {
    const { user, panel } = await openEmptyPanel()
    const busy = () => chatProblem(503, 'server-busy')
    const sends = onChatSend(busy, busy, answered)
    givenSaved({ turns: [chatTurn({ question: QUESTION, answer: '답.' })] })
    useFlowingFakeTimers()

    await ask(user, QUESTION)

    await advanceUntil(() => expect(panel.getByText('답.')).toBeInTheDocument())
    expect(sends).toHaveLength(3)
    expect(new Set(sends.map((send) => send.body.requestId)).size).toBe(1)
    expect(panel.getAllByText(QUESTION)).toHaveLength(1)
    expect(panel.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('케이스 33 — 못 보냄: 503 server-busy 네 번이면 질문 말풍선을 남기고 못 보냄 상자를 두며, 「다시 보내기」가 같은 requestId로 보낸다', async () => {
    const { user, panel } = await openEmptyPanel()
    const sends = onChatSend(() => chatProblem(503, 'server-busy'))
    useFlowingFakeTimers()

    await ask(user, QUESTION)

    await advanceUntil(() =>
      expect(panel.getByRole('alert')).toHaveTextContent(
        ko['chat.unsent.message'],
      ),
    )
    expect(sends).toHaveLength(4)
    expect(panel.getByText(QUESTION)).toBeInTheDocument()
    expect(composer()).toHaveValue('')

    await user.click(
      panel.getByRole('button', { name: ko['chat.unsent.resend'] }),
    )

    await waitFor(() => expect(sends).toHaveLength(5))
    expect(new Set(sends.map((send) => send.body.requestId)).size).toBe(1)
    expect(sends[4]?.body.question).toBe(QUESTION)
  })

  it('케이스 34 — conversation-busy: 409면 다른 창 안내를 띄우고 질문이 입력창에 남는다', async () => {
    const { user, panel } = await openEmptyPanel()
    const sends = onChatSend(() => chatProblem(409, 'conversation-busy'))

    await ask(user, QUESTION)

    expect(await panel.findByRole('alert')).toHaveTextContent(
      ko['chat.error.busy'],
    )
    expect(composer()).toHaveValue(QUESTION)
    // 말풍선은 걷는다 — 보내지지 않은 질문이 대화에 남지 않는다.
    expect(panel.queryByText(QUESTION, { selector: 'p' })).toBeNull()
    expect(sends).toHaveLength(1)
    expect(sendButton()).toBeEnabled()
  })

  it('422면 일반 오류 안내를 띄우고 질문이 입력창에 남는다', async () => {
    const { user, panel } = await openEmptyPanel()
    const sends = onChatSend(() => chatProblem(422, 'invalid-request'))

    await ask(user, QUESTION)

    expect(await panel.findByRole('alert')).toHaveTextContent(
      ko['chat.error.generic'],
    )
    expect(composer()).toHaveValue(QUESTION)
    expect(sends).toHaveLength(1)
  })

  it('케이스 35 — 상류 장애: 503 upstream-unavailable이면 못 보냄 상자를 두고 가이드 본문은 그대로다', async () => {
    const { user, panel } = await openEmptyPanel()
    const sends = onChatSend(() => chatProblem(503, 'upstream-unavailable'))

    await ask(user, QUESTION)

    expect(await panel.findByRole('alert')).toHaveTextContent(
      ko['chat.unsent.message'],
    )
    expect(panel.getByText(QUESTION)).toBeInTheDocument()
    // 재시도는 server-busy에만 한다.
    expect(sends).toHaveLength(1)
    expect(
      screen.getByRole('region', { name: ko['guide.blocks.regionLabel'] }),
    ).toBeInTheDocument()
    expect(document.getElementById('episode-summary')).not.toBeNull()
    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument()
  })

  it('401이 갱신 1회 뒤에도 남으면 비로그인으로 바꾸고 방문자로 다시 읽는다', async () => {
    const { user, panel } = await openEmptyPanel()
    const requests = recordChatAuth()
    onChatSend(() => chatProblem(401, 'unauthenticated'))
    // 갱신도 거절된다 — 세션이 끝났다.
    const { setMockSignedIn } = await import('@/mocks/handlers')
    setMockSignedIn(false)

    await ask(user, QUESTION)

    await waitFor(() => expect(composer()).toBeEnabled())
    await waitFor(() =>
      expect(requests).toContainEqual({
        path: `conversation/501`,
        authorization: null,
      }),
    )
    // 질문은 입력 중인 질문으로 돌아온다
    expect(composer()).toHaveValue(QUESTION)
    expect(panel.queryByRole('meter')).not.toBeInTheDocument()
  })
})

/** 대화 목록 · 로딩 요청의 경로와 `Authorization` 유무를 쌓는다. */
function recordChatAuth() {
  const requests: { path: string; authorization: string | null }[] = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (request.method !== 'GET' || !url.pathname.includes('/v1/chat/')) return
    requests.push({
      path: url.pathname.replace(/^.*\/v1\/chat\//, ''),
      authorization: request.headers.get('Authorization'),
    })
  })
  return requests
}

describe('가이드 챗봇 패널 — 입력창', () => {
  it('케이스 37 — 조합 중 Enter: 한글 조합을 끝내는 Enter는 전송이 0건이고, 그 뒤의 Enter가 보낸다', async () => {
    const { user } = await openEmptyPanel()
    const sends = onChatSend(() =>
      ndjsonResponse([startLine(), deltaLine(1, '답.'), doneLine(2)]),
    )
    givenSaved({ turns: [chatTurn({ question: '프리렌', answer: '답.' })] })
    await user.type(composer(), '프리렌')

    // 조합 중 표시는 userEvent로 만들 수 없다 — 키 사건을 직접 일으킨다.
    fireEvent.keyDown(composer(), { key: 'Enter', isComposing: true })
    fireEvent.keyDown(composer(), { key: 'Enter', keyCode: 229 })

    expect(sends).toHaveLength(0)
    expect(composer()).toHaveValue('프리렌')

    await user.keyboard('{Enter}')

    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0]?.body.question).toBe('프리렌')
  })

  it('케이스 38 — 길이 초과: 501자면 길이 초과 안내가 서고 보내기가 잠기며, 500자로 줄이면 풀리고, 빈 입력도 보내기가 잠긴다', async () => {
    const { user, panel } = await openEmptyPanel()
    const sends = onChatSend(() => HttpResponse.error())
    expect(sendButton()).toBeDisabled()

    await user.click(composer())
    await user.paste('가'.repeat(501))

    expect(panel.getByRole('alert')).toHaveTextContent(
      '질문이 너무 길어요. 500자 안으로 줄여 주세요.',
    )
    expect(composer()).toBeInvalid()
    expect(sendButton()).toBeDisabled()
    await user.keyboard('{Enter}')
    expect(sends).toHaveLength(0)

    await user.keyboard('{Backspace}')

    expect(composer().value).toHaveLength(500)
    expect(panel.queryByRole('alert')).not.toBeInTheDocument()
    expect(sendButton()).toBeEnabled()

    await user.clear(composer())

    expect(sendButton()).toBeDisabled()
  })

  it('케이스 52 — 여러 줄: Shift+Enter는 보내지 않고 줄을 바꾼다(8번이면 9줄) — 높이 상한은 e2e가 잰다', async () => {
    const { user } = await openEmptyPanel()
    const sends = onChatSend(() => HttpResponse.error())
    await user.click(composer())

    for (let line = 1; line <= 8; line += 1) {
      await user.keyboard(`${line}줄{Shift>}{Enter}{/Shift}`)
    }
    await user.keyboard('9줄')

    expect(composer().value.split('\n')).toHaveLength(9)
    expect(sends).toHaveLength(0)
    // 7줄(20px × 7 + 여백)에서 멈추고 그 뒤는 입력창 안에서 스크롤한다 — 실제 높이는 `e2e/chat-panel.spec.ts`.
    expect(composer()).toHaveClass('max-h-39', 'overflow-y-auto')
  })
})
