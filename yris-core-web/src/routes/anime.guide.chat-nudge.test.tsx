import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient } from '@tanstack/react-query'
import { getResponse, http, HttpResponse } from 'msw'
import { guideAnime, handlers } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { onChatSend } from '@/test/chat-fixtures'
import { givenAnonymous, givenSignedIn, inputBar } from '@/test/chat-page'
import { setIntersecting } from '@/test/intersection-observer'
import { renderApp } from '@/test/test-utils'
import { clearLocalSession } from '@/lib/session'
import { readStored, STORAGE_KEYS, writeStored } from '@/lib/storage'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import ko from '@/locales/ko.json'

/**
 * 가이드 챗봇 첫 강조 (SPEC-FDH-306 §4 케이스 21~27 · 31 · 32) — 가이드를 처음 읽는 사람에게 입력바를 한 번
 * 강조하고 질문 하나를 건넨다.
 *
 * jsdom에는 레이아웃이 없어 블록의 위쪽 끝이 모두 0이다 — 틀 있는 블록이 그려진 회차는 사용자가 내려 읽은 첫
 * 스크롤에서 가운데 선에 닿은 것으로 보이고, 둘 중 문서 앞의 인물 관계도가 고른다. 블록 위치 · 진행률의 판정은
 * `hooks/use-chat-nudge.test.ts`가, 실제 스크롤은 e2e `chat-nudge.spec.ts`가 본다. 페이지 높이와 스크롤
 * 위치는 `guide-scroll-login.test.tsx`처럼 직접 놓는다(화면 768 · 페이지 10,768 → 0.5 = 5,000px).
 */

const EPISODE_12 = `/anime/${guideAnime.animeId}/guide/1/12`
const GRAPH_LINE = ko['chat.nudge.line.character-graph']
const GRAPH_QUESTION = '프리렌이랑 페른이 언제 처음 만났어?'
const PAGE_HEIGHT = 10_768
const HALF = 5_000

beforeEach(() => {
  setPageHeight(PAGE_HEIGHT)
})

afterEach(() => {
  setScrollY(0)
  setPageHeight(0)
  vi.useRealTimers()
})

function setPageHeight(height: number) {
  Object.defineProperty(document.documentElement, 'scrollHeight', {
    value: height,
    configurable: true,
  })
}

function setScrollY(y: number) {
  Object.defineProperty(window, 'scrollY', { value: y, configurable: true })
}

/** 사용자가 휠로 굴려 움직인 스크롤. */
function scrollTo(y: number) {
  act(() => {
    window.dispatchEvent(new WheelEvent('wheel'))
    setScrollY(y)
    window.dispatchEvent(new Event('scroll'))
  })
}

/** 사용자 입력 없이 움직인 스크롤 — 뒤로 가기의 스크롤 복원. */
function restoreScrollTo(y: number) {
  act(() => {
    setScrollY(y)
    window.dispatchEvent(new Event('scroll'))
  })
}

async function openGuide(path = EPISODE_12, { signedIn = true } = {}) {
  if (signedIn) givenSignedIn()
  else givenAnonymous()
  const rendered = await renderApp({ initialPath: path })
  await screen.findByRole('heading', { level: 1 })
  return { ...rendered, user: userEvent.setup() }
}

function queryNudge(line = GRAPH_LINE) {
  return screen.queryByText(line)
}

function eventsNamed(name: string): unknown[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params]
      : [],
  )
}

/** 틀 있는 블록(인물 관계도 · 세계관 메모)을 뺀 가이드 응답 — 회차 공통 질문이 진행률 0.5에서 뜬다. */
function withoutTemplateBlocks() {
  server.use(
    http.get('*/v1/anime/:animeId/guide', async ({ request }) => {
      const original = await getResponse(handlers, request)
      if (original === undefined) return HttpResponse.error()
      const body = (await original.json()) as { blocks: { type: string }[] }
      return HttpResponse.json({
        ...body,
        blocks: body.blocks.filter(
          (block) =>
            block.type !== 'character-graph' && block.type !== 'world-memo',
        ),
      })
    }),
  )
}

describe('챗봇 첫 강조 — 뜨는 때', () => {
  it('케이스 17 — 인물 관계도가 그려진 회차를 사용자가 내려 읽으면 입력바를 강조하고 「인물 관계도가 헷갈리면 물어보세요」를 알리며 관계 질문을 건넨다 — 초점은 그대로다', async () => {
    await openGuide()
    const focused = document.activeElement

    scrollTo(100)

    const line = await screen.findByText(GRAPH_LINE)
    expect(line).toHaveAttribute('role', 'status')
    expect(
      screen.getByRole('button', { name: GRAPH_QUESTION }),
    ).toBeInTheDocument()
    expect(inputBar()).toHaveClass('shadow-chat-bar-focus')
    expect(document.activeElement).toBe(focused)
  })

  it('케이스 19 — 틀 있는 블록이 없는 회차는 진행률 0.49에서 띄우지 않고 0.5에서 회차 공통 질문으로 띄운다', async () => {
    withoutTemplateBlocks()
    await openGuide()

    scrollTo(HALF - 100)
    expect(queryNudge(ko['chat.nudge.line.common'])).not.toBeInTheDocument()

    scrollTo(HALF)
    expect(
      await screen.findByText(ko['chat.nudge.line.common']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: ko['chat.nudge.question.common'] }),
    ).toBeInTheDocument()
  })

  it('케이스 21 — 사용자 입력 없는 스크롤(뒤로 가기 복원) · 다른 모달이 떠 있는 동안 · 그 모달이 닫힌 뒤 첫 스크롤에서는 띄우지 않는다', async () => {
    await openGuide()

    restoreScrollTo(800)
    expect(queryNudge()).not.toBeInTheDocument()

    act(() => useAuthModalStore.getState().open())
    scrollTo(900)
    expect(queryNudge()).not.toBeInTheDocument()
    act(() => useAuthModalStore.getState().close())
    scrollTo(1000)
    expect(queryNudge()).not.toBeInTheDocument()

    scrollTo(1100)
    expect(await screen.findByText(GRAPH_LINE)).toBeInTheDocument()
  })

  it('케이스 22 — 가이드가 준비되지 않은 회차(블록 0개)에서는 띄우지 않는다', async () => {
    await openGuide(`/anime/${guideAnime.notReadyId}/guide/1/1`)
    scrollTo(HALF)
    expect(queryNudge(ko['chat.nudge.line.common'])).not.toBeInTheDocument()
  })

  it('케이스 22 — 푸터가 보여 입력바가 숨은 동안에는 띄우지 않는다', async () => {
    await openGuide()
    act(() => setIntersecting(true))

    scrollTo(100)
    expect(queryNudge()).not.toBeInTheDocument()
  })

  it('케이스 22 — 패널이 열려 있는 동안에는 띄우지 않는다', async () => {
    await openGuide()
    act(() => useChatPanelStore.getState().open(guideAnime.animeId))

    scrollTo(100)
    expect(queryNudge()).not.toBeInTheDocument()
  })
})

describe('챗봇 첫 강조 — 한 번', () => {
  it('케이스 23 — 한 번 뜨면 기록이 남아 다른 회차에서도 다시 뜨지 않는다', async () => {
    const { user } = await openGuide()
    scrollTo(100)
    await screen.findByText(GRAPH_LINE)
    expect(readStored(STORAGE_KEYS.chatNudge)).toBe('done')

    await user.click(screen.getByRole('link', { name: /이전 회차/ }))
    await screen.findByRole('heading', { level: 1 })
    await waitFor(() => expect(queryNudge()).not.toBeInTheDocument())
    scrollTo(200)
    expect(queryNudge()).not.toBeInTheDocument()
  })

  it('케이스 23 — 패널을 먼저 연 사람(랜딩에서 넘어온 질문 포함)에게는 띄우지 않는다', async () => {
    await openGuide()
    act(() => {
      useChatPanelStore
        .getState()
        .openWithQuestion(guideAnime.animeId, '하이터는 누구야?')
      useChatPanelStore.getState().close()
    })

    scrollTo(100)
    expect(queryNudge()).not.toBeInTheDocument()
  })

  it('케이스 27 — 로그아웃하면 기록이 지워져 다시 대상이 된다', () => {
    writeStored(STORAGE_KEYS.chatNudge, 'done')

    clearLocalSession(new QueryClient())

    expect(readStored(STORAGE_KEYS.chatNudge)).toBeNull()
  })
})

describe('챗봇 첫 강조 — 접힘 · 질문', () => {
  it('케이스 24 — 8초가 지나면 접고 다시 띄우지 않는다', async () => {
    vi.useFakeTimers({
      shouldAdvanceTime: true,
      toFake: ['setTimeout', 'clearTimeout'],
    })
    await openGuide()
    scrollTo(100)
    await screen.findByText(GRAPH_LINE)

    act(() => vi.advanceTimersByTime(8000))
    expect(queryNudge()).not.toBeInTheDocument()
    expect(inputBar()).not.toHaveClass('shadow-chat-bar-focus')
    scrollTo(200)
    expect(queryNudge()).not.toBeInTheDocument()
  })

  it('케이스 24 — 닫기를 누르면 접는다', async () => {
    const { user } = await openGuide()
    scrollTo(100)
    await screen.findByText(GRAPH_LINE)

    await user.click(screen.getByRole('button', { name: '안내 닫기' }))
    expect(queryNudge()).not.toBeInTheDocument()
  })

  it('케이스 24 — 입력바의 「챗봇 열기」로 패널이 열리면 접고, 패널을 닫아도 다시 띄우지 않는다', async () => {
    const { user } = await openGuide()
    scrollTo(100)
    await screen.findByText(GRAPH_LINE)

    await user.click(
      within(inputBar() as HTMLElement).getByRole('button', {
        name: ko['chat.inputBar.open'],
      }),
    )
    const panel = await screen.findByRole('complementary', {
      name: ko['chat.title'],
    })
    expect(queryNudge()).not.toBeInTheDocument()

    await user.click(
      within(panel).getByRole('button', { name: ko['chat.header.close'] }),
    )
    await waitFor(() => expect(inputBar()).toBeInTheDocument())
    expect(queryNudge()).not.toBeInTheDocument()
  })

  it('케이스 25 — 말풍선의 질문 칩을 누르면 패널이 열리고 그 질문이 첫 전송이 된다', async () => {
    const sends = onChatSend()
    const { user } = await openGuide()
    scrollTo(100)
    await screen.findByText(GRAPH_LINE)

    await user.click(screen.getByRole('button', { name: GRAPH_QUESTION }))

    await screen.findByRole('complementary', { name: ko['chat.title'] })
    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0].body.question).toBe(GRAPH_QUESTION)
  })

  it('케이스 25 — 비로그인도 질문 칩으로 질문 하나를 보낸다', async () => {
    const sends = onChatSend()
    const { user } = await openGuide(EPISODE_12, { signedIn: false })
    scrollTo(100)
    await screen.findByText(GRAPH_LINE)

    await user.click(screen.getByRole('button', { name: GRAPH_QUESTION }))

    await waitFor(() => expect(sends).toHaveLength(1))
    expect(sends[0].body.question).toBe(GRAPH_QUESTION)
  })

  it('케이스 26 — 펄스는 움직임이 허용될 때만 돈다(움직임 줄이기면 글로우만)', async () => {
    await openGuide()
    scrollTo(100)
    await screen.findByText(GRAPH_LINE)

    const bar = inputBar() as HTMLElement
    expect(bar).toHaveClass(
      'shadow-chat-bar-focus',
      'motion-safe:animate-chat-bar-pulse',
    )
    expect(bar).not.toHaveClass('animate-chat-bar-pulse')
  })
})

describe('챗봇 첫 강조 — GA', () => {
  it('케이스 31 — 강조가 뜨면 chat_nudge_show(인물 관계도면 block_type)를 보낸다', async () => {
    await openGuide()
    scrollTo(100)
    await screen.findByText(GRAPH_LINE)

    expect(eventsNamed('chat_nudge_show')).toStrictEqual([
      {
        chat_type: 'guide',
        anime_id: guideAnime.animeId,
        block_type: 'character-graph',
      },
    ])
  })

  it('케이스 31 — 회차 공통 질문으로 뜨면 block_type 없이 보낸다', async () => {
    withoutTemplateBlocks()
    await openGuide()
    scrollTo(HALF)
    await screen.findByText(ko['chat.nudge.line.common'])

    expect(eventsNamed('chat_nudge_show')).toStrictEqual([
      { chat_type: 'guide', anime_id: guideAnime.animeId },
    ])
  })

  it('케이스 32 — 질문 칩으로 패널이 열리면 chat_open(nudge_question · 글자 수)을 보낸다', async () => {
    onChatSend()
    const { user } = await openGuide()
    scrollTo(100)
    await screen.findByText(GRAPH_LINE)

    await user.click(screen.getByRole('button', { name: GRAPH_QUESTION }))

    expect(eventsNamed('chat_open')).toStrictEqual([
      {
        chat_type: 'guide',
        anime_id: guideAnime.animeId,
        open_method: 'nudge_question',
        question_length: [...GRAPH_QUESTION].length,
      },
    ])
  })
})
