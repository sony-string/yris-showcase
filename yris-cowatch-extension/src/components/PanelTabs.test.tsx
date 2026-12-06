import { act, fireEvent, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse } from 'msw'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { server } from '@/mocks/server'
import { resetSyncViewStore } from '@/sync/engine/sync-view-store'
import { wire } from '@/test/chat-panel'
import {
  advanceUntil,
  chatProblem,
  onChatList,
  recordChatRequests,
  useFlowingFakeTimers,
} from '@/test/chatbot-fixtures'
import {
  EP1,
  EP5,
  chatTab,
  chatbotBody,
  chatbotTab,
  mountRoom,
  watchEpisode,
} from '@/test/chatbot-panel'
import { R } from '@/test/room-testbed'

/**
 * 방 화면의 「채팅」 · 「챗봇」 탭과 챗봇 탭을 여는 판정 — SPEC-ext-chatbot-tab §4 C 케이스 9~12 · 18과
 * §2 「숨겨 둔 채팅 본문이 다시 보이면」. 챗봇 본문 안쪽은 `chatbot/ChatbotTab.test.tsx`가 본다.
 */

afterEach(() => {
  vi.useRealTimers()
  server.events.removeAllListeners('request:start')
  resetSyncViewStore()
})

/** 채팅 목록 — 숨은 본문 안의 것도 찾는다(보이는지는 `toBeVisible`로 가른다). */
const log = () => screen.getByRole('log', { name: '채팅 메시지', hidden: true })

/** 대화가 없는 계정으로 챗봇을 연다. */
async function openChatbot() {
  onChatList(() => HttpResponse.json({ conversations: [], nextCursor: null }))
  await waitFor(() => expect(chatbotTab()).not.toHaveAttribute('aria-disabled'))
  await userEvent.click(chatbotTab())
}

describe('방 화면 탭', () => {
  it('처음에는 머리줄 아래 탭 줄에서 「채팅」이 골라져 있고 채팅 본문이 보인다 — #9', async () => {
    await mountRoom()

    expect(screen.getByRole('tablist')).toBeInTheDocument()
    expect(chatTab()).toHaveAttribute('aria-selected', 'true')
    expect(chatbotTab()).toHaveAttribute('aria-selected', 'false')
    expect(log()).toBeVisible()
    expect(chatbotBody()).toBeNull()
    // 탭 줄은 머리줄(방 제목) 바로 다음이다.
    const header = screen.getByRole('heading', { level: 1 }).closest('header')
    expect(header?.nextElementSibling).toBe(screen.getByRole('tablist'))
  })

  it('가이드 작품이 이어지지 않은 방이면 「챗봇」이 비활성이고 조회를 하지 않는다 — #10', async () => {
    const { gets } = await mountRoom({
      snapshot: {
        anime: {
          cowatchTitleId: 17,
          animeId: null,
          title: { ko: '진격의 거인', en: 'Attack on Titan' },
          coverAssetUrl: null,
        },
      },
    })

    expect(chatbotTab()).toHaveAttribute('aria-disabled', 'true')
    expect(chatbotTab()).toHaveAttribute(
      'title',
      '가이드가 있는 작품에서 쓸 수 있어요',
    )

    await userEvent.click(chatbotTab())

    expect(chatTab()).toHaveAttribute('aria-selected', 'true')
    expect(log()).toBeVisible()
    expect(chatbotBody()).toBeNull()
    expect(gets).toStrictEqual({ title: 0, guide: 0 })
  })

  it('방이 보는 회차까지 공개된 가이드 회차가 없으면 비활성이고 이유를 알린다 — #11', async () => {
    await mountRoom({ guide: () => HttpResponse.json({ seasons: [] }) })

    await waitFor(() =>
      expect(chatbotTab()).toHaveAttribute(
        'title',
        '이 회차는 아직 가이드가 없어요',
      ),
    )
    expect(chatbotTab()).toHaveAttribute('aria-disabled', 'true')
  })

  it('회차 목록 조회가 실패하면 확인 중이다가 비활성인 채로 실패를 알린다 — #11', async () => {
    useFlowingFakeTimers()
    const { gets } = await mountRoom({
      guide: () => chatProblem(500, 'internal-error'),
    })

    expect(chatbotTab()).toHaveAttribute(
      'title',
      '가이드 정보를 확인하고 있어요',
    )
    expect(chatbotTab()).toHaveAttribute('aria-disabled', 'true')

    await advanceUntil(() =>
      expect(chatbotTab()).toHaveAttribute(
        'title',
        '가이드 정보를 불러오지 못했어요',
      ),
    )
    expect(chatbotTab()).toHaveAttribute('aria-disabled', 'true')
    // 조회 캐시의 기본 재시도(1회) 뒤에 실패로 남는다.
    expect(gets.guide).toBe(2)
    expect(log()).toBeVisible()
  })

  it('「챗봇」 탭을 누르기 전에는 챗봇 서버를 부르지 않는다 — #12', async () => {
    const requests = recordChatRequests()
    const { gets } = await mountRoom()

    await waitFor(() =>
      expect(chatbotTab()).not.toHaveAttribute('aria-disabled'),
    )
    expect(chatbotTab()).not.toHaveAttribute('title')
    // 판정이 부른 것은 작품 조회와 회차 목록 한 번씩뿐이다.
    expect(gets).toStrictEqual({ title: 1, guide: 1 })
    expect(requests).toStrictEqual([])
    expect(chatbotBody()).toBeNull()
  })

  it('싱크 화면 모델이 오기 전이면 방 스냅샷의 회차로 판정한다', async () => {
    // 스냅샷의 방 회차는 가이드가 없는 1화다.
    await mountRoom({ episode: null, snapshot: { sync: { episode: EP1 } } })
    await waitFor(() =>
      expect(chatbotTab()).toHaveAttribute(
        'title',
        '이 회차는 아직 가이드가 없어요',
      ),
    )

    watchEpisode(EP5)

    expect(chatbotTab()).not.toHaveAttribute('aria-disabled')
  })

  it('방 회차를 한 번도 받지 못했으면 확인 중인 채로 잠겨 있다', async () => {
    const { gets } = await mountRoom({ episode: null })
    await waitFor(() => expect(gets).toStrictEqual({ title: 1, guide: 1 }))

    expect(chatbotTab()).toHaveAttribute('aria-disabled', 'true')
    expect(chatbotTab()).toHaveAttribute(
      'title',
      '가이드 정보를 확인하고 있어요',
    )
  })

  it('방 회차가 바뀌면 조회를 다시 하지 않고 받아 둔 응답으로 다시 판정한다', async () => {
    const { gets } = await mountRoom()
    await waitFor(() =>
      expect(chatbotTab()).not.toHaveAttribute('aria-disabled'),
    )

    watchEpisode(EP1)

    expect(chatbotTab()).toHaveAttribute('aria-disabled', 'true')
    expect(gets).toStrictEqual({ title: 1, guide: 1 })
  })

  it('「챗봇」을 보는 중 쓸 수 없게 되면 「채팅」으로 돌아가고 챗봇 본문을 내린다 — #18', async () => {
    await mountRoom()
    await openChatbot()
    expect(chatbotTab()).toHaveAttribute('aria-selected', 'true')
    expect(chatbotBody()).toBeVisible()
    expect(log()).not.toBeVisible()

    // 방이 가이드가 없는 1화로 되돌아갔다.
    watchEpisode(EP1)

    expect(chatTab()).toHaveAttribute('aria-selected', 'true')
    expect(chatbotTab()).toHaveAttribute('aria-disabled', 'true')
    expect(chatbotTab()).toHaveAttribute(
      'title',
      '이 회차는 아직 가이드가 없어요',
    )
    expect(log()).toBeVisible()
    expect(chatbotBody()).toBeNull()

    // 다시 쓸 수 있게 돼도 「채팅」에 머문다 — 챗봇 본문은 다시 열 때 마운트한다.
    watchEpisode(EP5)

    expect(chatbotTab()).not.toHaveAttribute('aria-disabled')
    expect(chatTab()).toHaveAttribute('aria-selected', 'true')
    expect(chatbotBody()).toBeNull()
  })

  it('싱크 화면 모델의 방 칸이 잠깐 비어도(재연결) 마지막으로 본 회차로 판정해 챗봇이 내려가지 않는다', async () => {
    // 입장 스냅샷에는 방 회차가 없다 — 방 칸이 비면 물러날 곳이 없다.
    await mountRoom()
    await openChatbot()

    watchEpisode(null)

    expect(chatbotTab()).toHaveAttribute('aria-selected', 'true')
    expect(chatbotBody()).toBeVisible()
  })

  it('숨겨 둔 채팅 목록이 다시 보이면 숨기 전에 맨 아래였을 때만 맨 아래로 맞춘다', async () => {
    const { fake } = await mountRoom()
    const scroller = log().parentElement as HTMLElement
    // 숨은 동안에는 높이가 없다(브라우저의 `display: none`).
    Object.defineProperty(scroller, 'scrollHeight', {
      configurable: true,
      get: () => (scroller.closest('[hidden]') ? 0 : 1000),
    })
    Object.defineProperty(scroller, 'clientHeight', {
      configurable: true,
      get: () => (scroller.closest('[hidden]') ? 0 : 300),
    })
    act(() => fake.message(R, 'chat', [wire(1, 'U1', '민우', 'a')]))
    expect(scroller.scrollTop).toBe(1000)

    await openChatbot()
    act(() => fake.message(R, 'chat', [wire(2, 'U1', '민우', 'b')]))
    expect(scroller.scrollTop).toBe(0)
    await userEvent.click(chatTab())

    expect(scroller.scrollTop).toBe(1000)

    // 위를 읽던 중이었으면 그 자리 그대로다.
    scroller.scrollTop = 100
    fireEvent.scroll(scroller)
    await userEvent.click(chatbotTab())
    act(() => fake.message(R, 'chat', [wire(3, 'U1', '민우', 'c')]))
    await userEvent.click(chatTab())

    expect(scroller.scrollTop).toBe(100)
  })
})
