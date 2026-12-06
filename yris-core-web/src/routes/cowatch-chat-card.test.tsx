import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { SyncStateFull } from '@/lib/cowatch/sync/schemas'
import {
  chatSnapshot,
  connectChat,
  freezeClock,
  fullState,
  goOnline,
  NETFLIX_URL,
  openChat,
  positionOf,
  pushSyncState,
} from '@/test/cowatch/chat-screen'
import { fakeSockets } from '@/test/cowatch/fake-sockets'
import { preloadCowatchRoutes } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 웹 채팅 화면의 재생 카드(SPEC-FDH-344-chat-web §4 케이스 10·11·13·14) — PC 배치 왼쪽 열의 큰 카드로 본다.
 * 방 재생 위치는 `performance.now()`를 멈춰 재고, 1초 타이머는 진짜다.
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

const EPISODE_6_URL = 'https://www.netflix.com/watch/81004132'

const log = () => screen.getByRole('log', { name: ko['panel.chat.list'] })
const card = () =>
  screen.getByRole('region', { name: ko['cowatch.chat.card.label'] })
const timer = () =>
  within(card()).getByRole('timer', { name: ko['cowatch.chat.card.timeLabel'] })

/** 스냅샷의 위치 상태와 `GET …/sync`를 같은 상태로 맞춰 열고, 카드가 시각을 그릴 때까지 기다린다. */
async function openWith(state: SyncStateFull = fullState()) {
  const app = await openChat({
    sync: state,
    snapshot: chatSnapshot({ sync: positionOf(state) }),
  })
  const socket = await connectChat()
  await within(card()).findByRole('timer')
  return { ...app, socket }
}

/** 새 탭 열기는 jsdom이 하지 못한다 — 누름의 기본 동작만 막는다(화면의 클릭 처리는 돈다). */
function preventNavigation() {
  const handle = (event: Event) => event.preventDefault()
  document.addEventListener('click', handle)
  return () => document.removeEventListener('click', handle)
}

describe('방 재생 위치', () => {
  // 케이스 10
  it('PLAYING 734,000ms를 받으면 「12:14」, 1초 뒤 「12:15」이고, 3,734초는 「1:02:14」다', async () => {
    const clock = freezeClock()
    const { socket } = await openWith()

    expect(timer()).toHaveTextContent(/^12:14$/)
    clock.advance(1000)
    await waitFor(() => expect(timer()).toHaveTextContent(/^12:15$/), {
      timeout: 2000,
    })

    pushSyncState(socket, fullState({ positionMs: 3_734_000, syncVersion: 11 }))
    expect(timer()).toHaveTextContent(/^1:02:14$/)
    expect(timer()).toHaveClass('tabular-nums')
  })

  // 줄 2·3은 마지막 값에 멈춘다(SPEC-FDH-344-chat-web §2 「재생 카드」).
  it('끊긴 동안은 끊긴 순간의 「12:19」에 멈추고, 다시 연결 중 → 멈춤 → 「다시 연결」로 상태가 바뀌어도 그대로다', async () => {
    const user = userEvent.setup()
    const clock = freezeClock()
    const { socket } = await openWith()
    clock.advance(5000)
    await waitFor(() => expect(timer()).toHaveTextContent(/^12:19$/), {
      timeout: 2000,
    })

    act(() => socket.serverClose(1006))
    await within(card()).findByText(ko['cowatch.sync.card.reconnecting.title'])
    clock.advance(60_000)
    goOnline()
    const retry = await waitFor(() => {
      const [, second] = fakeSockets()
      if (second === undefined) throw new Error('다시 연결한 소켓이 아직 없다')
      return second
    })
    act(() => retry.serverClose(1008, 'too-many-connections'))
    await within(card()).findByText(
      ko['cowatch.sync.card.connectionLost.title'],
    )
    expect(timer()).toHaveTextContent(/^12:19$/)

    clock.advance(60_000)
    await user.click(
      within(card()).getByRole('button', {
        name: ko['cowatch.sync.button.reconnect'],
      }),
    )
    await within(card()).findByText(ko['cowatch.sync.card.reconnecting.title'])
    // 1초 타이머가 한 번 더 그려도 그대로다.
    await act(() => new Promise((resolve) => setTimeout(resolve, 1100)))
    expect(timer()).toHaveTextContent(/^12:19$/)
  })
})

describe('넷플릭스에서 열기', () => {
  // 케이스 11
  it('재생 중 12:14면 t=734를 넣은 주소를 새 탭 링크로 연다', async () => {
    freezeClock()
    await openWith()

    const link = within(card()).getByRole('link', {
      name: '넷플릭스에서 12분 14초부터 열기',
    })
    expect(link).toHaveAttribute('href', `${NETFLIX_URL}?t=734`)
    expect(link).toHaveAttribute('target', '_blank')
    expect(link).toHaveAttribute('rel', 'noopener')
    expect(link).toHaveTextContent(ko['cowatch.chat.card.open_NETFLIX'])
  })

  // 케이스 11
  it('준비중이면 t를 넣지 않는다', async () => {
    freezeClock()
    await openWith(
      fullState({ status: 'PREPARING', playing: false, positionMs: 0 }),
    )

    expect(
      within(card()).getByRole('link', {
        name: ko['cowatch.chat.card.open_NETFLIX'],
      }),
    ).toHaveAttribute('href', NETFLIX_URL)
  })

  // 케이스 11
  it('ott.url에 다른 쿼리가 있으면 기존 쿼리 뒤에 t=734를 붙인다', async () => {
    freezeClock()
    await openWith(
      fullState({
        ott: {
          provider: 'NETFLIX',
          videoId: '81004131',
          url: `${NETFLIX_URL}?trackId=14170286`,
          urlStatus: 'OK',
        },
      }),
    )

    expect(
      within(card()).getByRole('link', {
        name: '넷플릭스에서 12분 14초부터 열기',
      }),
    ).toHaveAttribute('href', `${NETFLIX_URL}?trackId=14170286&t=734`)
  })
})

describe('회차 바뀜', () => {
  const episode6 = fullState({
    episode: { cowatchEpisodeId: 4106, season: 1, episode: 6 },
    positionMs: 0,
    syncVersion: 11,
    ott: {
      provider: 'NETFLIX',
      videoId: '81004132',
      url: EPISODE_6_URL,
      urlStatus: 'OK',
    },
  })

  // 케이스 13
  it('5화 뒤 6화 상태를 받으면 알림 줄 「방장이 6화로 넘어갔어요」와 카드 강조·「6화 열기」를 보이고, 누르면 6화 링크로 열고 원래대로 돌아간다', async () => {
    const user = userEvent.setup()
    freezeClock()
    const { socket } = await openWith()
    // 화면을 연 뒤 처음 받은 상태로는 알림 줄이 없다.
    expect(within(log()).queryByText(/넘어갔어요/)).not.toBeInTheDocument()

    pushSyncState(socket, episode6)

    expect(
      await within(log()).findByText('방장이 6화로 넘어갔어요'),
    ).toBeVisible()
    expect(
      within(card()).getByText(ko['cowatch.chat.card.episodeChanged']),
    ).toBeVisible()
    expect(card()).toHaveClass('border-brand-coral')
    const link = within(card()).getByRole('link', {
      name: '넷플릭스에서 0분 0초부터 열기',
    })
    expect(link).toHaveTextContent('6화 열기')
    expect(link).toHaveAttribute('href', `${EPISODE_6_URL}?t=0`)

    const restore = preventNavigation()
    await user.click(link)
    restore()

    expect(
      within(card()).queryByText(ko['cowatch.chat.card.episodeChanged']),
    ).not.toBeInTheDocument()
    expect(card()).not.toHaveClass('border-brand-coral')
    expect(link).toHaveTextContent(ko['cowatch.chat.card.open_NETFLIX'])
  })

  // 케이스 13
  it('누르지 않아도 1분이 지나면 원래대로 돌아간다', async () => {
    const { socket } = await openWith()
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout'],
      shouldAdvanceTime: true,
    })

    pushSyncState(socket, episode6)
    expect(
      await within(card()).findByText(ko['cowatch.chat.card.episodeChanged']),
    ).toBeVisible()

    act(() => vi.advanceTimersByTime(59_000))
    expect(
      within(card()).getByText(ko['cowatch.chat.card.episodeChanged']),
    ).toBeVisible()
    act(() => vi.advanceTimersByTime(1_000))
    expect(
      within(card()).queryByText(ko['cowatch.chat.card.episodeChanged']),
    ).not.toBeInTheDocument()
    expect(within(card()).getByRole('link')).toHaveTextContent(
      ko['cowatch.chat.card.open_NETFLIX'],
    )
  })

  // 케이스 13
  it('시즌 1·12화 뒤 시즌 2·1화 상태를 받으면 「방장이 시즌 2 · 1화로 넘어갔어요」다', async () => {
    const { socket } = await openWith(
      fullState({
        episode: { cowatchEpisodeId: 4112, season: 1, episode: 12 },
      }),
    )

    pushSyncState(
      socket,
      fullState({
        episode: { cowatchEpisodeId: 4201, season: 2, episode: 1 },
        positionMs: 0,
        syncVersion: 11,
      }),
    )

    expect(
      await within(log()).findByText('방장이 시즌 2 · 1화로 넘어갔어요'),
    ).toBeVisible()
    expect(within(card()).getByRole('link')).toHaveTextContent(
      '시즌 2 · 1화 열기',
    )
  })
})

describe('링크 없음', () => {
  // 케이스 14
  it('ott.url이 없으면 열기 버튼을 끄고 「이 회차는 넷플릭스 링크가 없어 열 수 없어요」를 보이며, 시각은 그대로 보인다', async () => {
    freezeClock()
    await openWith(
      fullState({
        ott: {
          provider: 'NETFLIX',
          videoId: null,
          url: null,
          urlStatus: 'MISSING',
        },
      }),
    )

    expect(
      within(card()).getByRole('button', {
        name: ko['cowatch.chat.card.noLink_NETFLIX'],
      }),
    ).toBeDisabled()
    expect(within(card()).queryByRole('link')).not.toBeInTheDocument()
    expect(
      within(card()).getByText(ko['cowatch.chat.card.noLinkNote_NETFLIX']),
    ).toBeVisible()
    expect(timer()).toHaveTextContent(/^12:14$/)
  })
})
