import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { ndjsonResponse } from '@/mocks/chat'
import { setIntersecting } from '@/test/intersection-observer'
import { guideAnime } from '@/mocks/handlers'
import * as chatRules from '@/components/chat/chat-rules'
import {
  CONVERSATION_ID,
  OTHER_CONVERSATION_ID,
  chatConversation,
  chatPage,
  chatProblem,
  chatTurn,
  deltaLine,
  doneLine,
  onChatList,
  onChatLoad,
  onChatReconnect,
  onChatSend,
  recordChatRequests,
  startLine,
} from '@/test/chat-fixtures'
import {
  askFromBar,
  composer,
  gauge,
  givenAnonymous,
  givenSignedIn,
  inputBar,
  openPanel,
  queryPanel,
  renderGuide,
  sendButton,
} from '@/test/chat-page'
import { useAuthStore } from '@/stores/auth-store'
import * as chatPanelStore from '@/stores/chat-panel-store'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import ko from '@/locales/ko.json'

/**
 * 가이드 챗봇 패널 — 진입 · 대화 로딩 · 대화 목록 · 새 대화 · 격리
 * (SPEC-FDH-12-fe-panel §4 케이스 1 · 2 · 4~9 · 17 · 18 · 26 · 29 · 36 · 41~44 · 46).
 *
 * 비로그인은 `anime.guide.chat-visitor.test.tsx`, 전송 · 스트림 · 오류는 `anime.guide.chat-send.test.tsx`, 실효 기준 · 회차 변경 · 폭 조절은
 * `anime.guide.chat-basis.test.tsx`가 본다. 배치 · 끌어서 폭 조절(케이스 30 · 48)은 e2e다.
 */

const ANIME_ID = 501
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/

let chatRequests: string[]

beforeEach(() => {
  chatRequests = recordChatRequests()
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
  vi.restoreAllMocks()
})

function givenRememberedConversation(conversationId = CONVERSATION_ID) {
  useChatPanelStore.getState().rememberConversation(ANIME_ID, conversationId)
}

function page(...args: Parameters<typeof chatPage>) {
  return () => HttpResponse.json(chatPage(...args))
}

function isBefore(first: HTMLElement, second: HTMLElement): boolean {
  return Boolean(
    first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING,
  )
}

describe('가이드 챗봇 패널 — 진입', () => {
  it('케이스 1 — 닫힌 상태: 입력바가 보이고 패널은 없으며 /v1/chat/* 요청이 0건이다', async () => {
    givenSignedIn()
    await renderGuide()

    expect(inputBar()).toBeInTheDocument()
    expect(queryPanel()).not.toBeInTheDocument()
    expect(chatRequests).toStrictEqual([])
  })

  it('케이스 2 — 입력바로 첫 질문: 패널이 열리고 입력바가 숨으며 newChat 전송 1건에 question · lang · basis · requestId가 실린다', async () => {
    givenSignedIn()
    const question = '프리렌은 왜 여행을 떠났어?'
    const sends = onChatSend(() =>
      ndjsonResponse([startLine(), deltaLine(1, '답.'), doneLine(2)]),
    )
    onChatLoad(page({ turns: [chatTurn({ question, answer: '답.' })] }))
    const user = userEvent.setup()
    await renderGuide()

    const panel = await askFromBar(user, question)

    expect(await panel.findByText('답.')).toBeInTheDocument()
    expect(inputBar()).not.toBeInTheDocument()
    expect(sends).toHaveLength(1)
    expect(sends[0]?.path).toBe(`newChat/${ANIME_ID}/send`)
    expect(sends[0]?.body).toStrictEqual({
      question,
      lang: 'ko',
      basis: { season: 1, episode: 12, kind: 'view' },
      requestId: expect.stringMatching(UUID) as string,
    })
  })

  it('입력바의 「챗봇 열기」를 누르면 질문 없이 패널이 열리고, 쓰던 글은 남으며 전송은 0건이다', async () => {
    givenSignedIn()
    const sends = onChatSend(() => ndjsonResponse([startLine(), doneLine(1)]))
    const user = userEvent.setup()
    await renderGuide()
    const bar = within(
      screen.getByRole('form', { name: ko['chat.inputBar.label'] }),
    )
    await user.type(bar.getByRole('textbox'), '쓰던 질문')

    await user.click(
      bar.getByRole('button', { name: ko['chat.inputBar.open'] }),
    )

    const panel = within(
      await screen.findByRole('complementary', { name: ko['chat.title'] }),
    )
    expect(inputBar()).not.toBeInTheDocument()
    expect(sends).toHaveLength(0)

    await user.click(
      panel.getByRole('button', { name: ko['chat.header.close'] }),
    )
    expect(
      within(
        await screen.findByRole('form', { name: ko['chat.inputBar.label'] }),
      ).getByRole('textbox'),
    ).toHaveValue('쓰던 질문')
  })

  it('푸터가 화면에 보이는 동안 입력바가 숨고, 푸터가 벗어나면 쓰던 글과 함께 돌아온다', async () => {
    const user = userEvent.setup()
    await renderGuide()
    await user.type(
      within(inputBar() as HTMLElement).getByRole('textbox'),
      '쓰던 질문',
    )

    act(() => setIntersecting(true))
    expect(inputBar()).not.toBeInTheDocument()

    act(() => setIntersecting(false))
    expect(within(inputBar() as HTMLElement).getByRole('textbox')).toHaveValue(
      '쓰던 질문',
    )
  })

  it('케이스 4 — 로그인 미확정(부팅 중): 입력창이 비활성이고 안내가 없으며 /v1/chat/* 요청이 0건이다 → 확정되면 그때 1건', async () => {
    givenAnonymous()
    const user = userEvent.setup()
    await renderGuide()
    // 부팅 갱신이 끝나기 전의 화면 — 라우터가 그 전에는 페이지를 그리지 않아, 그린 뒤 되돌려 만든다.
    act(() => useAuthStore.setState({ isSessionResolved: false }))

    const panel = await openPanel(user)

    expect(composer()).toBeDisabled()
    expect(sendButton()).toBeDisabled()
    expect(panel.queryByText(ko['chat.visitor.limit'])).not.toBeInTheDocument()
    expect(panel.queryByRole('meter')).not.toBeInTheDocument()
    expect(chatRequests).toStrictEqual([])

    act(() => useAuthStore.setState({ isSessionResolved: true }))

    await waitFor(() =>
      expect(chatRequests).toStrictEqual([
        `GET conversation/${ANIME_ID}?limit=1`,
      ]),
    )
  })
})

describe('가이드 챗봇 패널 — 대화 로딩', () => {
  it('케이스 5 — 기억한 대화: 목록 조회 없이 GET /v1/chat/{id} 1건이고 턴이 오래된 → 최신 순이다', async () => {
    givenSignedIn()
    givenRememberedConversation()
    onChatLoad(
      page({
        turns: [
          chatTurn({ turnId: 5, question: '첫 질문', answer: '첫 답.' }),
          chatTurn({ turnId: 7, question: '둘째 질문', answer: '둘째 답.' }),
        ],
      }),
    )
    const user = userEvent.setup()
    await renderGuide()

    const panel = await openPanel(user)

    const second = await panel.findByText('둘째 답.')
    expect(
      isBefore(panel.getByText('첫 질문'), panel.getByText('첫 답.')),
    ).toBe(true)
    expect(isBefore(panel.getByText('첫 답.'), second)).toBe(true)
    expect(chatRequests).toStrictEqual([`GET ${CONVERSATION_ID}`])
  })

  it('케이스 6 — 목록 최신: 기억한 대화가 없으면 conversation/{animeId}?limit=1 뒤 그 대화를 읽는다', async () => {
    givenSignedIn()
    onChatList(() =>
      HttpResponse.json({
        conversations: [chatConversation()],
        nextCursor: null,
      }),
    )
    onChatLoad(page())
    const user = userEvent.setup()
    await renderGuide()

    const panel = await openPanel(user)

    expect(await panel.findByText(chatTurn().answer)).toBeInTheDocument()
    expect(chatRequests).toStrictEqual([
      `GET conversation/${ANIME_ID}?limit=1`,
      `GET ${CONVERSATION_ID}`,
    ])
  })

  it('케이스 7 — 대화 없음: 빈 상태를 보이고 게이지는 100%다', async () => {
    givenSignedIn()
    const user = userEvent.setup()
    await renderGuide()

    const panel = await openPanel(user)

    expect(
      await panel.findByText('시즌 1 · 12화까지의 내용을 물어보세요'),
    ).toBeInTheDocument()
    expect(panel.getByText(ko['chat.empty.description'])).toBeInTheDocument()
    expect(gauge()).toHaveAttribute('aria-valuenow', '100')
    expect(panel.getByText('남은 대화 100%')).toBeInTheDocument()
    expect(composer()).toBeEnabled()
  })

  it('케이스 8 — 기억한 대화가 404 conversation-not-found면 id를 버리고 목록의 최신 1건으로 한 번 다시 연다', async () => {
    givenSignedIn()
    givenRememberedConversation(OTHER_CONVERSATION_ID)
    onChatLoad(() => chatProblem(404, 'conversation-not-found'), page())
    onChatList(() =>
      HttpResponse.json({
        conversations: [chatConversation()],
        nextCursor: null,
      }),
    )
    const user = userEvent.setup()
    await renderGuide()

    const panel = await openPanel(user)

    expect(await panel.findByText(chatTurn().answer)).toBeInTheDocument()
    expect(chatRequests).toStrictEqual([
      `GET ${OTHER_CONVERSATION_ID}`,
      `GET conversation/${ANIME_ID}?limit=1`,
      `GET ${CONVERSATION_ID}`,
    ])
    expect(
      useChatPanelStore.getState().conversationIds[ANIME_ID],
    ).toBeUndefined()
  })

  it('케이스 9 — 이전 턴 로딩: 맨 위까지 스크롤하면 cursor=<turnId>로 부르고, 부르는 동안 불러오는 중 표시를 두며, 받은 턴을 기존 턴 위에 잇는다', async () => {
    givenSignedIn()
    givenRememberedConversation()
    let releaseOlder: (response: Response) => void = () => {}
    onChatLoad(
      page({
        turns: [chatTurn({ turnId: 30, question: '최근 질문' })],
        nextCursor: 30,
      }),
      () =>
        new Promise<Response>((resolve) => {
          releaseOlder = resolve
        }),
    )
    const user = userEvent.setup()
    await renderGuide()
    const panel = await openPanel(user)
    await panel.findByText('최근 질문')

    // jsdom에는 레이아웃이 없어 스크롤 위치가 늘 맨 위다 — 스크롤 사건만 일으킨다.
    fireEvent.scroll(panel.getByTestId('chat-turn-list'))

    expect(await panel.findByRole('status')).toHaveTextContent(
      ko['chat.loadingOlder'],
    )
    expect(chatRequests).toStrictEqual([
      `GET ${CONVERSATION_ID}`,
      `GET ${CONVERSATION_ID}?cursor=30`,
    ])

    releaseOlder(
      HttpResponse.json(
        chatPage({ turns: [chatTurn({ turnId: 10, question: '예전 질문' })] }),
      ),
    )

    const older = await panel.findByText('예전 질문')
    expect(isBefore(older, panel.getByText('최근 질문'))).toBe(true)
    expect(panel.queryByRole('status')).not.toBeInTheDocument()
  })

  it('케이스 46 — 턴별 기준: 로딩한 턴 둘의 answerBasis가 12화 · 15화면 각 답변 위 안내 줄이 12화 · 15화다', async () => {
    givenSignedIn()
    givenRememberedConversation()
    onChatLoad(
      page({
        conversation: chatConversation({
          answerBasis: { season: 1, episode: 15 },
        }),
        turns: [
          chatTurn({
            turnId: 5,
            answer: '12화 기준의 답.',
            answerBasis: { season: 1, episode: 12 },
          }),
          chatTurn({
            turnId: 7,
            answer: '15화 기준의 답.',
            answerBasis: { season: 1, episode: 15 },
          }),
        ],
      }),
    )
    const user = userEvent.setup()
    await renderGuide()

    const panel = await openPanel(user)

    const first = await panel.findByText('시즌 1 · 12화 이하 조각 0개 참조')
    const second = panel.getByText('시즌 1 · 15화 이하 조각 0개 참조')
    expect(isBefore(first, panel.getByText('12화 기준의 답.'))).toBe(true)
    expect(isBefore(panel.getByText('12화 기준의 답.'), second)).toBe(true)
    expect(isBefore(second, panel.getByText('15화 기준의 답.'))).toBe(true)
  })

  it('케이스 26 — 끊긴 답변(로딩): result = aborted인 턴은 그때까지의 문장 아래에 끊김 상자와 「다시 질문」을 둔다', async () => {
    givenSignedIn()
    givenRememberedConversation()
    const question = '힘멜과 하이터는 어떤 사이야?'
    onChatLoad(
      page({
        turns: [
          chatTurn({
            question,
            answer: '두 사람은 소꿉친구예요. 가장 먼저 따라나섰어요.',
            result: 'aborted',
            status: 'aborted',
          }),
        ],
      }),
    )
    const sends = onChatSend(() =>
      ndjsonResponse([startLine(8), deltaLine(1, '다시 답.'), doneLine(2)]),
    )
    const user = userEvent.setup()
    await renderGuide()

    const panel = await openPanel(user)

    expect(
      await panel.findByText('두 사람은 소꿉친구예요. 가장 먼저 따라나섰어요.'),
    ).toBeInTheDocument()
    const notice = panel.getByRole('alert')
    expect(notice).toHaveTextContent(ko['chat.aborted.partial'])

    await user.click(
      within(notice).getByRole('button', { name: ko['chat.aborted.askAgain'] }),
    )

    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0]?.path).toBe(`${CONVERSATION_ID}/send`)
    expect(sends[0]?.body.question).toBe(question)
    expect(sends[0]?.body.requestId).toMatch(UUID)
  })

  it('케이스 29 — 새로고침: 로딩한 마지막 턴이 status = streaming이면 after=0으로 재연결해 이어 받는다', async () => {
    givenSignedIn()
    givenRememberedConversation()
    const streaming = chatTurn({
      answer: '',
      result: null,
      status: 'streaming',
    })
    onChatLoad(
      page({ turns: [streaming] }),
      page({ turns: [chatTurn({ answer: '이어서 온 문장.' })] }),
    )
    const afters = onChatReconnect(() =>
      ndjsonResponse([
        startLine(),
        deltaLine(1, '이어서 온 문장.'),
        doneLine(2),
      ]),
    )
    const user = userEvent.setup()
    await renderGuide()

    const panel = await openPanel(user)

    expect(await panel.findByText('이어서 온 문장.')).toBeInTheDocument()
    expect(panel.getByText(streaming.question)).toBeInTheDocument()
    expect(afters).toStrictEqual([0])
    await waitFor(() => expect(sendButton()).toBeDisabled())
    expect(chatRequests).toContain(
      `GET ${CONVERSATION_ID}/turns/${streaming.turnId}/stream?after=0`,
    )
  })

  it('케이스 44 — 불러오기 실패: 대화 로딩이 500이면 실패 표시와 「다시 시도」를 두고 입력창을 비활성으로 두며, 「다시 시도」가 다시 조회한다', async () => {
    givenSignedIn()
    givenRememberedConversation()
    onChatLoad(() => chatProblem(500, 'internal-error'), page())
    const user = userEvent.setup()
    await renderGuide()

    const panel = await openPanel(user)

    expect(
      await panel.findByText(ko['chat.loadError.title']),
    ).toBeInTheDocument()
    expect(
      panel.getByText(ko['chat.loadError.description']),
    ).toBeInTheDocument()
    expect(composer()).toBeDisabled()
    expect(panel.queryByRole('meter')).not.toBeInTheDocument()

    await user.click(panel.getByRole('button', { name: ko['common.retry'] }))

    expect(await panel.findByText(chatTurn().answer)).toBeInTheDocument()
    expect(composer()).toBeEnabled()
    expect(chatRequests).toStrictEqual([
      `GET ${CONVERSATION_ID}`,
      `GET ${CONVERSATION_ID}`,
    ])
  })
})

describe('가이드 챗봇 패널 — 새 대화 · 대화 목록', () => {
  async function openLoadedConversation() {
    givenSignedIn()
    givenRememberedConversation()
    onChatLoad(
      page({
        conversation: chatConversation({
          answerBasis: { season: 1, episode: 15 },
        }),
        turns: [chatTurn({ answerBasis: { season: 1, episode: 15 } })],
      }),
    )
    const user = userEvent.setup()
    await renderGuide()
    const panel = await openPanel(user)
    await panel.findByText(chatTurn().answer)
    return { user, panel }
  }

  it('케이스 17 — 새 대화: 확인하면 빈 상태가 되고 기준이 지금 보는 회차로 돌아가며 다음 전송이 newChat으로 간다', async () => {
    const { user, panel } = await openLoadedConversation()
    expect(panel.getByText('S1 · 15화 기준')).toBeInTheDocument()
    const sends = onChatSend(() =>
      ndjsonResponse([
        startLine(8, OTHER_CONVERSATION_ID),
        deltaLine(1, '새 답.'),
        doneLine(2),
      ]),
    )

    await user.click(
      panel.getByRole('button', { name: ko['chat.header.newChat'] }),
    )
    const dialog = within(
      panel.getByRole('dialog', { name: ko['chat.newChat.title'] }),
    )
    await user.click(
      dialog.getByRole('button', { name: ko['chat.newChat.confirm'] }),
    )

    expect(
      panel.getByText('시즌 1 · 12화까지의 내용을 물어보세요'),
    ).toBeInTheDocument()
    expect(panel.queryByText(chatTurn().answer)).not.toBeInTheDocument()
    expect(panel.getByText('S1 · 12화 기준')).toBeInTheDocument()
    expect(panel.queryByRole('dialog')).not.toBeInTheDocument()

    await user.type(composer(), '새 질문')
    await user.click(sendButton())

    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0]?.path).toBe(`newChat/${ANIME_ID}/send`)
    expect(sends[0]?.body.basis).toStrictEqual({
      season: 1,
      episode: 12,
      kind: 'view',
    })
  })

  it('케이스 18 — 새 대화 취소: 확인 창에서 취소하면 대화와 기준이 그대로다', async () => {
    const { user, panel } = await openLoadedConversation()

    await user.click(
      panel.getByRole('button', { name: ko['chat.header.newChat'] }),
    )
    await user.click(
      within(panel.getByRole('dialog')).getByRole('button', {
        name: ko['chat.newChat.cancel'],
      }),
    )

    expect(panel.queryByRole('dialog')).not.toBeInTheDocument()
    expect(panel.getByText(chatTurn().answer)).toBeInTheDocument()
    expect(panel.getByText('S1 · 15화 기준')).toBeInTheDocument()
    expect(useChatPanelStore.getState().conversationIds[ANIME_ID]).toBe(
      CONVERSATION_ID,
    )
  })

  const yesterday = () =>
    new Date(Date.now() - 24 * 60 * 60 * 1000).toISOString()

  function threeConversations() {
    return [
      chatConversation(),
      chatConversation({
        conversationId: OTHER_CONVERSATION_ID,
        title: '페른은 언제 제자가 됐어?',
        answerBasis: { season: 1, episode: 9 },
        lastTurnAt: yesterday(),
      }),
      chatConversation({
        conversationId: '3c1d2e4f-5a6b-4c7d-8e9f-0a1b2c3d4e5f',
        title: '마왕성은 어디에 있어?',
        answerBasis: null,
        lastTurnAt: yesterday(),
      }),
    ]
  }

  it('케이스 41 — 대화 목록: 줄마다 제목 · 기준 회차 · 마지막 시각을 보이고 지금 대화 표지는 1개다', async () => {
    const { user, panel } = await openLoadedConversation()
    onChatList(() =>
      HttpResponse.json({
        conversations: threeConversations(),
        nextCursor: null,
      }),
    )

    await user.click(
      panel.getByRole('button', { name: ko['chat.header.list'] }),
    )

    expect(
      await panel.findByRole('heading', { name: ko['chat.list.title'] }),
    ).toBeInTheDocument()
    const rows = await panel.findAllByRole('listitem')
    expect(rows).toHaveLength(3)
    expect(rows[0]).toHaveTextContent('힘멜이 검을 못 뽑은 게 왜 중요해?')
    expect(rows[0]).toHaveTextContent('S1 · 12화 기준 · 방금')
    expect(rows[1]).toHaveTextContent('페른은 언제 제자가 됐어?')
    expect(rows[1]).toHaveTextContent('S1 · 9화 기준 · 어제')
    expect(rows[2]).toHaveTextContent('마왕성은 어디에 있어?')
    expect(panel.getAllByText(ko['chat.list.current'])).toHaveLength(1)
    expect(rows[0]).toHaveTextContent(ko['chat.list.current'])
    expect(panel.getByText('장송의 프리렌에서 나눈 대화')).toBeInTheDocument()
    // 목록 화면에는 기준 줄 · 게이지 · 입력창이 없다(Figma `4058:1199`).
    expect(panel.queryByRole('meter')).not.toBeInTheDocument()
    expect(panel.queryByRole('textbox')).not.toBeInTheDocument()
  })

  it('케이스 42 — 목록에서 고름: 다른 대화 줄을 누르면 GET /v1/chat/{id}로 읽어 턴 화면으로 돌아가고 고른 회차가 지워진다', async () => {
    const { user, panel } = await openLoadedConversation()
    act(() =>
      useChatPanelStore
        .getState()
        .pickBasis(ANIME_ID, { season: 1, episode: 16, source: 'manual' }),
    )
    onChatList(() =>
      HttpResponse.json({
        conversations: threeConversations(),
        nextCursor: null,
      }),
    )
    onChatLoad(
      page({
        conversation: chatConversation({
          conversationId: OTHER_CONVERSATION_ID,
          answerBasis: { season: 1, episode: 9 },
        }),
        turns: [chatTurn({ turnId: 3, answer: '다른 대화의 답.' })],
      }),
    )

    await user.click(
      panel.getByRole('button', { name: ko['chat.header.list'] }),
    )
    await user.click(
      await panel.findByRole('button', { name: /페른은 언제 제자가 됐어\?/ }),
    )

    expect(await panel.findByText('다른 대화의 답.')).toBeInTheDocument()
    expect(
      panel.getByRole('heading', { name: ko['chat.title'] }),
    ).toBeInTheDocument()
    expect(chatRequests).toContain(`GET ${OTHER_CONVERSATION_ID}`)
    expect(useChatPanelStore.getState().pickedBasis[ANIME_ID]).toBeUndefined()
    expect(useChatPanelStore.getState().conversationIds[ANIME_ID]).toBe(
      OTHER_CONVERSATION_ID,
    )
    // 고른 16화가 지워졌으니 기준은 지금 보는 12화다(그 대화의 답변 기준 9화보다 뒤).
    expect(panel.getByText('S1 · 12화 기준')).toBeInTheDocument()
  })

  it('케이스 43 — 목록 더 보기: nextCursor가 있으면 더 보기 버튼이 cursor=<conversationId>로 불러 아래에 잇는다', async () => {
    const { user, panel } = await openLoadedConversation()
    const lists = onChatList(
      () =>
        HttpResponse.json({
          conversations: [chatConversation()],
          nextCursor: CONVERSATION_ID,
        }),
      () =>
        HttpResponse.json({
          conversations: [
            chatConversation({
              conversationId: OTHER_CONVERSATION_ID,
              title: '페른은 언제 제자가 됐어?',
              lastTurnAt: yesterday(),
            }),
          ],
          nextCursor: null,
        }),
    )

    await user.click(
      panel.getByRole('button', { name: ko['chat.header.list'] }),
    )
    await user.click(
      await panel.findByRole('button', { name: ko['chat.list.more'] }),
    )

    await waitFor(() => expect(panel.getAllByRole('listitem')).toHaveLength(2))
    const rows = panel.getAllByRole('listitem')
    expect(rows[1]).toHaveTextContent('페른은 언제 제자가 됐어?')
    expect(lists[1]?.searchParams.get('cursor')).toBe(CONVERSATION_ID)
    expect(
      panel.queryByRole('button', { name: ko['chat.list.more'] }),
    ).not.toBeInTheDocument()
  })
})

describe('가이드 챗봇 패널 — 화면 안의 조회 실패', () => {
  it('대화 목록 조회가 실패하면 목록 화면 안에 오류와 「다시 시도」를 두고, 턴 화면은 그대로다', async () => {
    givenSignedIn()
    givenRememberedConversation()
    onChatLoad(page())
    onChatList(
      () => chatProblem(500, 'internal-error'),
      () =>
        HttpResponse.json({
          conversations: [chatConversation()],
          nextCursor: null,
        }),
    )
    const user = userEvent.setup()
    await renderGuide()
    const panel = await openPanel(user)
    await panel.findByText(chatTurn().answer)

    await user.click(
      panel.getByRole('button', { name: ko['chat.header.list'] }),
    )

    expect(await panel.findByText(ko['chat.list.error'])).toBeInTheDocument()

    await user.click(panel.getByRole('button', { name: ko['common.retry'] }))

    expect(await panel.findAllByRole('listitem')).toHaveLength(1)

    await user.click(
      panel.getByRole('button', { name: ko['chat.header.back'] }),
    )

    expect(panel.getByText(chatTurn().answer)).toBeInTheDocument()
    expect(composer()).toBeEnabled()
  })

  it('회차 목록 조회가 실패하면 모달 안에 오류와 「다시 시도」를 두고, 다시 시도가 회차 선택을 띄운다', async () => {
    givenSignedIn()
    // 가이드 라우트가 회차 목록을 미리 받으므로(SPEC-FDH-371-core-web) 모달이 열릴 때까지 계속 실패시킨다.
    let isDown = true
    server.use(
      http.get('*/v1/anime/:animeId/episodes', () => {
        if (isDown) return chatProblem(500, 'internal-error')
        return HttpResponse.json({
          seasons: [
            {
              seasonNumber: 1,
              episodes: Array.from({ length: 12 }, (_, index) => ({
                episodeNumber: index + 1,
                title: null,
              })),
            },
          ],
        })
      }),
    )
    const user = userEvent.setup()
    await renderGuide()
    const panel = await openPanel(user)
    await panel.findByText('시즌 1 · 12화까지의 내용을 물어보세요')

    await user.click(
      panel.getByRole('button', { name: ko['chat.basis.change'] }),
    )
    const dialog = within(panel.getByRole('dialog'))

    expect(
      await dialog.findByText(ko['episodeDialog.error']),
    ).toBeInTheDocument()
    expect(
      dialog.getByRole('button', { name: ko['chat.basisDialog.confirm'] }),
    ).toBeDisabled()

    isDown = false
    await user.click(
      dialog.getByRole('button', { name: ko['episodeDialog.retry'] }),
    )

    expect(
      await dialog.findByRole('combobox', {
        name: ko['chat.basisDialog.episode'],
      }),
    ).toHaveValue('12')
  })
})

describe('가이드 챗봇 패널 — 격리', () => {
  it('케이스 36 — 패널 렌더 오류: 패널 컴포넌트가 throw하면 패널 자리에만 오류를 보이고 가이드 블록은 그대로다', async () => {
    givenSignedIn()
    // 렌더 예외는 네트워크 목으로 만들 수 없다 — 패널이 렌더 중에 부르는 계산 하나를 깨뜨린다.
    vi.spyOn(chatRules, 'gaugePercent').mockImplementation(() => {
      throw new Error('패널 렌더 실패')
    })
    vi.spyOn(console, 'error').mockImplementation(() => {})
    const user = userEvent.setup()
    await renderGuide()

    const panel = await openPanel(user)

    expect(await panel.findByRole('alert')).toHaveTextContent(
      ko['chat.error.generic'],
    )
    expect(
      screen.getByRole('region', { name: ko['guide.blocks.regionLabel'] }),
    ).toBeInTheDocument()
    expect(document.getElementById('episode-summary')).not.toBeNull()
    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument()
  })
  it('케이스 36 보강 — 오류 표시마저 그리지 못하면 패널을 닫아 입력바를 돌려놓고, 가이드 블록은 그대로다', async () => {
    givenSignedIn()
    // 패널의 틀(폭 조절 손잡이)이 렌더 중에 부르는 계산 — 오류 표시도 같은 틀을 쓴다.
    vi.spyOn(chatPanelStore, 'clampChatPanelWidth').mockImplementation(() => {
      throw new Error('패널 틀 렌더 실패')
    })
    vi.spyOn(console, 'error').mockImplementation(() => {})
    const user = userEvent.setup()
    await renderGuide()

    await user.click(
      screen.getByRole('button', { name: ko['chat.input.send'] }),
    )

    await waitFor(() => expect(inputBar()).toBeInTheDocument())
    expect(queryPanel()).not.toBeInTheDocument()
    expect(useChatPanelStore.getState().openAnimeId).toBeNull()
    expect(
      screen.getByRole('region', { name: ko['guide.blocks.regionLabel'] }),
    ).toBeInTheDocument()
    expect(document.getElementById('episode-summary')).not.toBeNull()
  })
  it('다른 작품의 가이드로 이동하면 패널을 닫고 그 작품은 닫힌 채로 시작한다', async () => {
    givenSignedIn()
    givenRememberedConversation()
    onChatLoad(page())
    const user = userEvent.setup()
    const { router } = await renderGuide()
    const panel = await openPanel(user)
    await panel.findByText(chatTurn().answer)
    await user.type(composer(), '쓰다 만 질문')
    const before = chatRequests.length

    await act(() =>
      router.navigate({
        to: '/anime/$animeId/guide/$season/$episode',
        params: { animeId: guideAnime.notReadyId, season: 1, episode: 1 },
      }),
    )

    await waitFor(() => expect(queryPanel()).not.toBeInTheDocument())
    expect(inputBar()).toBeInTheDocument()
    expect(useChatPanelStore.getState().draft).toBe('')
    // 옮겨 간 작품에서는 패널을 열기 전이라 챗봇 API를 부르지 않는다.
    expect(chatRequests.slice(before)).toStrictEqual([])
  })
})
