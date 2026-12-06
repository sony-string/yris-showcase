import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import {
  CHATBOT_MOCK_MEMBER_B,
  chatbotMockConversationOf,
  resetChatbotMocks,
} from '@/mocks/chatbot-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 챗봇 대화 화면 (SPEC-FDH-356-admin-web 케이스 14·15·18).
 *
 * 목의 최애의 아이 대화(턴 3)를 쓴다 — 둘째 턴이 「그럼 아쿠아가…」(#9817)다.
 */

const NOW = new Date('2026-10-26T22:00:37+09:00')
const SECOND_TURN = 9817

const scrollIntoView = vi.fn()

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  resetChatbotMocks()
  // jsdom은 scrollIntoView를 구현하지 않는다 — 부른 인자만 본다.
  Element.prototype.scrollIntoView = scrollIntoView
  scrollIntoView.mockClear()
})

afterEach(() => {
  vi.useRealTimers()
})

function conversation() {
  const found = chatbotMockConversationOf(SECOND_TURN)
  if (!found) throw new Error('목에 대화가 없다')
  return found
}

function cards() {
  return screen.getAllByRole('article')
}

describe('대화 화면', () => {
  // SPEC 케이스 14.
  it('턴 카드를 시간순으로 그리고, 들어온 턴을 강조·펼침·가운데로 스크롤하며 대화 정보를 보인다', async () => {
    const { conversationId, turns } = conversation()
    await renderAppWithSession({
      initialPath: `/chatbot/conversations/${conversationId}?turn=${SECOND_TURN}`,
    })

    // 첫 렌더는 라우트 청크를 받은 뒤라 전체 묶음이 함께 돌 때 기본 1초를 넘기기도 한다.
    await screen.findByRole(
      'complementary',
      { name: '대화 정보' },
      { timeout: 5000 },
    )
    expect(cards().map((card) => card.getAttribute('aria-label'))).toEqual(
      turns.map((turn) => `#${turn.turnId}`),
    )
    expect(cards()[1]).toHaveAttribute('aria-current', 'true')
    expect(cards()[0]).not.toHaveAttribute('aria-current')
    expect(
      within(cards()[1]).getByRole('button', {
        name: `#${SECOND_TURN} 자세히 보기`,
      }),
    ).toHaveAttribute('aria-expanded', 'true')
    expect(
      await screen.findByRole('region', {
        name: `#${SECOND_TURN} 자세히 보기`,
      }),
    ).toBeInTheDocument()
    expect(scrollIntoView).toHaveBeenCalledTimes(1)
    expect(scrollIntoView).toHaveBeenCalledWith({ block: 'center' })
    expect(scrollIntoView.mock.contexts[0]).toBe(cards()[1])

    const info = screen.getByRole('complementary', { name: '대화 정보' })
    const tokenSum = turns.reduce((sum, turn) => sum + turn.totalTokens, 0)
    const costSum = turns.reduce((sum, turn) => sum + turn.costUsdMicro, 0)
    expect(info).toHaveTextContent('턴3')
    expect(info).toHaveTextContent(`토큰 합${tokenSum.toLocaleString('en-US')}`)
    expect(info).toHaveTextContent(
      `비용 합$${(costSum / 1_000_000).toFixed(4)}`,
    )
    expect(info).toHaveTextContent(CHATBOT_MOCK_MEMBER_B.id)
    // 질문·답은 카드가 이미 보인다 — 자세히 보기에서는 숨긴다.
    expect(
      within(
        screen.getByRole('region', { name: `#${SECOND_TURN} 자세히 보기` }),
      ).queryByText('질문'),
    ).toBeNull()
  })

  it('턴 카드를 누르면 턴 행과 같은 규칙으로 펼치고 접는다', async () => {
    const { conversationId, turns } = conversation()
    await renderAppWithSession({
      initialPath: `/chatbot/conversations/${conversationId}`,
    })
    const first = (await screen.findAllByRole('article'))[0]
    const expand = within(first).getByRole('button', { name: /자세히 보기/ })
    expect(expand).toHaveAttribute('aria-expanded', 'false')
    expect(scrollIntoView).not.toHaveBeenCalled()

    await userEvent.click(within(first).getByText(turns[0].question))
    expect(expand).toHaveAttribute('aria-expanded', 'true')
    await userEvent.click(within(first).getByText(turns[0].question))
    expect(expand).toHaveAttribute('aria-expanded', 'false')
  })

  it('turn이 그 대화에 없으면 강조 없이 그린다', async () => {
    const { conversationId } = conversation()
    await renderAppWithSession({
      initialPath: `/chatbot/conversations/${conversationId}?turn=1`,
    })
    await screen.findAllByRole('article')

    expect(
      cards().filter((card) => card.hasAttribute('aria-current')),
    ).toHaveLength(0)
    expect(scrollIntoView).not.toHaveBeenCalled()
  })

  // SPEC 케이스 15.
  it('「이 사용자의 다른 기록 보기」는 그 사용자의 전체 기간 턴 목록으로 간다', async () => {
    const { conversationId } = conversation()
    const { router } = await renderAppWithSession({
      initialPath: `/chatbot/conversations/${conversationId}?turn=${SECOND_TURN}`,
    })

    await userEvent.click(
      await screen.findByRole('link', { name: '이 사용자의 다른 기록 보기' }),
    )

    await waitFor(() => expect(router.state.location.pathname).toBe('/chatbot'))
    expect(router.state.location.search).toEqual({
      tab: 'turns',
      ownerId: CHATBOT_MOCK_MEMBER_B.id,
      range: 'all',
    })
    expect(
      await screen.findByRole('textbox', { name: '사용자 식별번호' }),
    ).toHaveValue(CHATBOT_MOCK_MEMBER_B.id)
    expect(screen.getByRole('combobox', { name: '작품' })).toHaveValue('')
    expect(screen.getByRole('combobox', { name: '처리 결과' })).toHaveValue('')
    expect(
      screen.getByRole('button', { name: '기간 전체 기간' }),
    ).toBeInTheDocument()
  })

  it('「← 턴 목록으로」는 앱 안에서 왔으면 뒤로, 새로 열었으면 기본 목록으로 간다', async () => {
    const { conversationId } = conversation()
    const { router } = await renderAppWithSession({
      initialPath: `/chatbot/conversations/${conversationId}`,
    })
    await userEvent.click(
      await screen.findByRole('button', { name: '← 턴 목록으로' }),
    )
    await waitFor(() => expect(router.state.location.pathname).toBe('/chatbot'))
    expect(router.state.location.search.range).toBe('7d')

    // 앱 안에서 왔다 — 목록 → 대화 → 뒤로.
    await act(() =>
      router.navigate({
        to: '/chatbot/conversations/$conversationId',
        params: { conversationId },
      }),
    )
    const back = vi.spyOn(router.history, 'back')
    await userEvent.click(
      await screen.findByRole('button', { name: '← 턴 목록으로' }),
    )
    await waitFor(() => expect(router.state.location.pathname).toBe('/chatbot'))
    expect(back).toHaveBeenCalledTimes(1)
  })

  // SPEC 케이스 18.
  it('없는 대화(404)면 「대화를 찾을 수 없어요」와 「턴 목록으로」다', async () => {
    const { router } = await renderAppWithSession({
      initialPath:
        '/chatbot/conversations/00000000-0000-4000-8000-000000000000',
    })

    expect(await screen.findByText('대화를 찾을 수 없어요')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('link', { name: '턴 목록으로' }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/chatbot'))
  })

  it('대화 조회가 503이면 챗봇 DB 문구와 다시 시도다', async () => {
    server.use(
      http.get('*/v1/chatbot/conversations/:id', () =>
        HttpResponse.json(
          { type: 'chatbot-unavailable', title: 'x', status: 503 },
          { status: 503 },
        ),
      ),
    )
    await renderAppWithSession({
      initialPath: `/chatbot/conversations/${conversation().conversationId}`,
    })

    expect(
      await screen.findByText('챗봇 기록을 지금 불러올 수 없어요'),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: '대화 다시 시도' }),
    ).toBeInTheDocument()
  })
})
