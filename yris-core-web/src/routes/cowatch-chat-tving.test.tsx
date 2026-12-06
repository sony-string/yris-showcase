import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { SyncStateFull } from '@/lib/cowatch/sync/schemas'
import {
  chatSnapshot,
  connectChat,
  freezeClock,
  fullState,
  openChat,
  positionOf,
  TVING_URL,
} from '@/test/cowatch/chat-screen'
import { preloadCowatchRoutes } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 웹 채팅 화면 — TVING 방의 재생 카드·띄우기 카드(SPEC-FDH-409-web §4 케이스 45·47·48·49). 넷플릭스 방(케이스 46)은
 * `cowatch-chat-card.test.tsx`·`cowatch-analytics.test.tsx`가 지금 단언 그대로 본다.
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  vi.restoreAllMocks()
})

const card = () =>
  screen.getByRole('region', { name: ko['cowatch.chat.card.label'] })

function eventsNamed(name: string): Record<string, unknown>[] {
  return (window.dataLayer ?? []).flatMap((entry) =>
    typeof entry === 'object' &&
    entry !== null &&
    'event' in entry &&
    entry.event === name &&
    'event_params' in entry
      ? [entry.event_params as Record<string, unknown>]
      : [],
  )
}

/** TVING 방 T1의 채팅 화면 — 스냅샷 OTT를 고르고(없으면 키를 뺀다) 같은 상태로 연다. */
async function openTvingChat(
  state: SyncStateFull,
  snapshotProvider: string | undefined = 'TVING',
) {
  const { provider: _provider, ...snapshot } = chatSnapshot({
    sync: positionOf(state),
  })
  void _provider
  await openChat({
    sync: state,
    snapshot:
      snapshotProvider === undefined
        ? snapshot
        : { ...snapshot, provider: snapshotProvider },
  })
  await connectChat()
  await within(card()).findByRole('timer')
}

/** 새 탭 열기는 jsdom이 하지 못한다 — 누름의 기본 동작만 막는다. */
function preventNavigation() {
  const handle = (event: Event) => event.preventDefault()
  document.addEventListener('click', handle)
  return () => document.removeEventListener('click', handle)
}

describe('TVING 방 재생 카드', () => {
  // 케이스 45
  it('재생 중 61초여도 시작 위치 없이 ott.url을 「TVING에서 열기」로 열고, 누르면 cowatch_ott_open(tving)을 보낸다', async () => {
    freezeClock()
    await openTvingChat(fullState({ positionMs: 61_000 }, 'TVING'))

    const link = within(card()).getByRole('link', { name: 'TVING에서 열기' })
    expect(link).toHaveAttribute('href', TVING_URL)
    expect(link).toHaveTextContent('TVING에서 열기')

    const restore = preventNavigation()
    await userEvent.click(link)
    restore()

    expect(eventsNamed('cowatch_ott_open')).toStrictEqual([
      { link_provider: 'tving' },
    ])
  })

  // 케이스 47
  it('피드 ott.url이 없으면 「TVING 링크 없음」 버튼과 「이 회차는 TVING 링크가 없어 열 수 없어요」를 보인다', async () => {
    freezeClock()
    const state = fullState({}, 'TVING')
    await openTvingChat({
      ...state,
      ott: state.ott === null ? null : { ...state.ott, url: null },
    })

    expect(
      within(card()).getByRole('button', { name: 'TVING 링크 없음' }),
    ).toBeDisabled()
    expect(
      within(card()).getByText('이 회차는 TVING 링크가 없어 열 수 없어요'),
    ).toBeInTheDocument()
  })

  // 케이스 49
  it('스냅샷에 provider 키가 없어도 피드 ott.provider가 TVING이면 TVING 문구와 t 없는 링크다', async () => {
    freezeClock()
    await openTvingChat(fullState({}, 'TVING'), undefined)

    expect(
      within(card()).getByRole('link', { name: 'TVING에서 열기' }),
    ).toHaveAttribute('href', TVING_URL)
    expect(
      screen.getByText('TVING을 보면서 채팅을 따로 띄워 둘 수 있어요.'),
    ).toBeInTheDocument()
  })
})

describe('TVING 방 띄우기 카드', () => {
  // 케이스 48
  it('PC 채팅 화면의 띄우기 카드는 「TVING을 보면서 채팅을 따로 띄워 둘 수 있어요.」다', async () => {
    await openTvingChat(fullState({}, 'TVING'))

    expect(
      screen.getByText('TVING을 보면서 채팅을 따로 띄워 둘 수 있어요.'),
    ).toBeVisible()
  })
})
