import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { ndjsonResponse } from '@/mocks/chat'
import { setMockSignedIn } from '@/mocks/handlers'
import { setMockVisitorCookie } from '@/mocks/visitor'
import {
  CONVERSATION_ID,
  chatConversation,
  chatPage,
  chatProblem,
  chatTurn,
  deltaLine,
  doneLine,
  onChatList,
  onChatLoad,
  onChatSend,
  startLine,
} from '@/test/chat-fixtures'
import {
  ask,
  composer,
  givenAnonymous,
  givenSignedIn,
  openPanel,
  renderGuide,
  sendButton,
} from '@/test/chat-page'
import { clearLocalSession } from '@/lib/session'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useAuthStore } from '@/stores/auth-store'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import ko from '@/locales/ko.json'

/**
 * 가이드 챗봇 패널 — 비로그인 질문 하나 (SPEC-FDH-12-fe-panel §4 케이스 3 · 55~62).
 *
 * 방문자 번호는 목 core-api가 가이드 조회 응답 헤더로 준다(`mocks/visitor.ts`) — 그래서 패널이 여는
 * 챗봇 요청에 그 번호가 실린다. 한도 셈과 대화 옮기기는 서버 몫이라 응답으로만 정한다.
 */

const ANIME_ID = 501
const VISITOR_A = '6f1c2a3b-4d5e-4f60-8a7b-9c0d1e2f3a4b'
const QUESTION = '힘멜이 검을 못 뽑은 게 왜 중요해?'

interface SeenRequest {
  method: string
  path: string
  authorization: string | null
  visitorId: string | null
}

let seen: SeenRequest[]

beforeEach(() => {
  seen = []
  server.events.on('request:start', ({ request }) => {
    const url = new URL(request.url)
    if (
      !url.pathname.includes('/v1/chat/') &&
      !url.pathname.includes('reading-history')
    ) {
      return
    }
    seen.push({
      method: request.method,
      path: `${url.pathname.replace(/^.*\/v1\//, '')}${url.search}`,
      authorization: request.headers.get('Authorization'),
      visitorId: request.headers.get('X-Yris-Visitor-Id'),
    })
  })
})

afterEach(() => {
  server.events.removeAllListeners('request:start')
})

/** 비로그인 · 쿠키 A — 가이드 조회 응답이 번호 A를 준다. */
async function renderAsVisitor() {
  givenAnonymous()
  setMockVisitorCookie(VISITOR_A)
  const user = userEvent.setup()
  const app = await renderGuide()
  return { user, ...app }
}

function visitorList(canAsk: boolean, withConversation = false) {
  return () =>
    HttpResponse.json({
      conversations: withConversation ? [chatConversation()] : [],
      nextCursor: null,
      usage: { canAsk },
    })
}

function visitorPage(canAsk: boolean) {
  return () =>
    HttpResponse.json(chatPage({ turns: [chatTurn()], usage: { canAsk } }))
}

function visitorAnswer(canAsk: boolean, result = 'answered') {
  return () =>
    ndjsonResponse([
      startLine(),
      ...(result === 'answered'
        ? [deltaLine(1, '검이 증명하는 게 아니에요.')]
        : []),
      { event: 'usage', seq: 2, canAsk },
      doneLine(3, result),
    ])
}

function signIn() {
  act(() => {
    setMockSignedIn(true)
    useAuthStore.getState().setAccessToken('test-access-token')
  })
}

describe('가이드 챗봇 패널 — 비로그인 질문 하나', () => {
  it('케이스 3 — 첫 방문: 입력창이 활성이고 게이지 없이 대화 목록 · 「새 대화」 버튼이 있고 목록 요청에 Authorization 없이 번호 A가 실린다', async () => {
    const { user } = await renderAsVisitor()
    onChatList(visitorList(true))

    const panel = await openPanel(user)

    await waitFor(() => expect(composer()).toBeEnabled())
    expect(composer()).toBeEnabled()
    expect(panel.queryByRole('meter')).not.toBeInTheDocument()
    expect(
      panel.getByRole('button', { name: ko['chat.header.list'] }),
    ).toBeInTheDocument()
    expect(
      panel.getByRole('button', { name: ko['chat.header.newChat'] }),
    ).toBeInTheDocument()
    expect(seen).toContainEqual({
      method: 'GET',
      path: `chat/conversation/${ANIME_ID}?limit=1`,
      authorization: null,
      visitorId: VISITOR_A,
    })
  })

  it('케이스 55 — 답변 뒤 소진: usage {canAsk: false} 뒤 답변이 확정되고 입력창 자리에 소진 뒤 안내와 로그인 버튼이 서며, 버튼이 guide_chat 진입으로 로그인 모달을 연다', async () => {
    const { user } = await renderAsVisitor()
    // 턴이 끝나면 목록을 다시 읽는다 — 서버는 이제 canAsk = false를 준다.
    onChatList(visitorList(true), visitorList(false))
    const sends = onChatSend(visitorAnswer(false))
    const panel = await openPanel(user)
    await waitFor(() => expect(composer()).toBeEnabled())

    await ask(user, QUESTION)

    expect(
      await panel.findByText('검이 증명하는 게 아니에요.'),
    ).toBeInTheDocument()
    expect(await panel.findByText(ko['chat.visitor.limit'])).toBeInTheDocument()
    expect(panel.queryByRole('textbox')).not.toBeInTheDocument()
    expect(sends).toHaveLength(1)

    await user.click(
      panel.getByRole('button', { name: ko['chat.login.button'] }),
    )

    expect(useAuthModalStore.getState().isManuallyOpened).toBe(true)
    expect(useAuthModalStore.getState().entry).toBe('guide_chat')
  })

  it('케이스 56 — 한도 거절: 전송이 429 visitor-limit-reached면 말풍선을 걷고 소진 뒤 안내를 띄우며, 그 질문은 입력 중인 질문으로 남는다', async () => {
    const { user } = await renderAsVisitor()
    onChatList(visitorList(true))
    onChatSend(() => chatProblem(429, 'visitor-limit-reached'))
    const panel = await openPanel(user)
    await waitFor(() => expect(composer()).toBeEnabled())

    await ask(user, QUESTION)

    expect(await panel.findByText(ko['chat.visitor.limit'])).toBeInTheDocument()
    expect(panel.queryByText(QUESTION)).not.toBeInTheDocument()
    expect(useChatPanelStore.getState().draft).toBe(QUESTION)
  })

  it('케이스 57 — 가드 거절 뒤: done.result = refused_scope · usage {canAsk: true}면 답변하지 않은 질문 표지가 서고 입력창은 활성 그대로다', async () => {
    const { user } = await renderAsVisitor()
    onChatList(visitorList(true))
    onChatSend(visitorAnswer(true, 'refused_scope'))
    const panel = await openPanel(user)
    await waitFor(() => expect(composer()).toBeEnabled())

    await ask(user, '오늘 저녁 뭐 먹지?')

    expect(
      await panel.findByText(ko['chat.answer.refused']),
    ).toBeInTheDocument()
    expect(panel.queryByText(ko['chat.visitor.limit'])).not.toBeInTheDocument()
    expect(composer()).toBeEnabled()
  })

  it('케이스 58 — 다시 보기: 목록 최신 1건의 턴이 보이고 canAsk = false면 입력창 자리는 소진 뒤 안내이며 게이지가 없다', async () => {
    const { user } = await renderAsVisitor()
    onChatList(visitorList(false, true))
    onChatLoad(visitorPage(false))

    const panel = await openPanel(user)

    expect(await panel.findByText(chatTurn().answer)).toBeInTheDocument()
    expect(panel.getByText(ko['chat.visitor.limit'])).toBeInTheDocument()
    expect(panel.queryByRole('meter')).not.toBeInTheDocument()
  })

  it('케이스 59 — 번호 없음: 목록 조회가 400 visitor-unidentified면 번호 없음 안내와 로그인 버튼 · 불러오기 실패 표시가 서고 「다시 시도」가 없으며 추가 요청이 없다', async () => {
    const { user } = await renderAsVisitor()
    const lists = onChatList(() => chatProblem(400, 'visitor-unidentified'))

    const panel = await openPanel(user)

    expect(
      await panel.findByText(ko['chat.visitor.unidentified']),
    ).toBeInTheDocument()
    expect(panel.getByText(ko['chat.loadError.title'])).toBeInTheDocument()
    expect(
      panel.queryByRole('button', { name: ko['common.retry'] }),
    ).not.toBeInTheDocument()
    expect(
      panel.getByRole('button', { name: ko['chat.login.button'] }),
    ).toBeInTheDocument()
    await act(() => new Promise((resolve) => setTimeout(resolve, 20)))
    expect(lists).toHaveLength(1)
  })

  it('케이스 60 — 진행도 조회 없음: 비로그인으로 「회차 변경」을 열면 reading-history 요청이 0건이고 「내가 본 곳까지」가 비활성이다', async () => {
    const { user } = await renderAsVisitor()
    onChatList(visitorList(true))
    const panel = await openPanel(user)
    await waitFor(() => expect(composer()).toBeEnabled())

    await user.click(
      panel.getByRole('button', { name: ko['chat.basis.change'] }),
    )
    const dialog = within(
      panel.getByRole('dialog', { name: ko['chat.basisDialog.title'] }),
    )
    await dialog.findByRole('combobox', {
      name: ko['chat.basisDialog.episode'],
    })

    expect(
      dialog.getByRole('button', { name: ko['chat.basisDialog.useProgress'] }),
    ).toBeDisabled()
    expect(
      seen.filter((request) => request.path.includes('reading-history')),
    ).toStrictEqual([])
  })

  it('케이스 61 — 로그인 전환: 케이스 58의 대화를 연 채 로그인하면 같은 대화를 Authorization과 번호 A로 다시 읽고 게이지와 입력창이 선다', async () => {
    const { user } = await renderAsVisitor()
    onChatList(visitorList(false, true))
    onChatLoad(visitorPage(false), () => HttpResponse.json(chatPage()))
    const panel = await openPanel(user)
    await panel.findByText(ko['chat.visitor.limit'])

    signIn()

    await waitFor(() =>
      expect(seen).toContainEqual({
        method: 'GET',
        path: `chat/${CONVERSATION_ID}`,
        authorization: 'Bearer test-access-token',
        visitorId: VISITOR_A,
      }),
    )
    expect(await screen.findByRole('meter')).toBeInTheDocument()
    expect(composer()).toBeEnabled()
    expect(sendButton()).toBeInTheDocument()
  })

  it('케이스 62 — 로그아웃 전환: 회원 대화를 연 채 로그아웃하면 회원 대화가 사라지고 방문자로 목록을 1건 읽는다(Authorization 없음)', async () => {
    givenSignedIn()
    setMockVisitorCookie(VISITOR_A)
    useChatPanelStore.getState().rememberConversation(ANIME_ID, CONVERSATION_ID)
    onChatLoad(() => HttpResponse.json(chatPage()))
    onChatList(visitorList(true))
    const user = userEvent.setup()
    const { queryClient } = await renderGuide()
    const panel = await openPanel(user)
    expect(await panel.findByText(chatTurn().answer)).toBeInTheDocument()

    act(() => clearLocalSession(queryClient))

    await waitFor(() => expect(composer()).toBeEnabled())
    expect(panel.queryByText(chatTurn().answer)).not.toBeInTheDocument()
    expect(
      seen.filter(
        (request) =>
          request.path === `chat/conversation/${ANIME_ID}?limit=1` &&
          request.authorization === null,
      ),
    ).toHaveLength(1)
  })
})
