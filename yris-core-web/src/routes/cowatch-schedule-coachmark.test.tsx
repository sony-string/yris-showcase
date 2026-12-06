import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { act, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { readStored, STORAGE_KEYS } from '@/lib/storage'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 편성표 안내 말풍선(core-web #180) — 같이보기 로비의 「편성표」 버튼 아래 안내.
 *
 * 닫기 전에는 로비에 올 때마다 뜨고, 닫기·Esc·편성표 열기로 닫으면 이 브라우저에서는 다시 안 뜬다. 바깥을 눌러도
 * 닫히지 않는다. 「다시 들어온다」는 앱을 내렸다 다시 띄워 본다 — 저장소는 테스트 사이에만 비운다(setup.ts).
 *
 * **문구 자체는 검증하지 않는다** — 단언은 번들 값을 참조한다.
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  vi.restoreAllMocks()
})

async function openLobby({
  path = '/cowatch',
  language = 'ko' as 'ko' | 'en',
} = {}) {
  setMockSignedIn(false)
  const rendered = await renderApp({ initialPath: path, language })
  await screen.findAllByRole('article')
  return { ...rendered, user: userEvent.setup() }
}

function coachmarkTitle(): HTMLElement | null {
  return screen.queryByText(ko['cowatch.schedule.coachmark.title'])
}

function scheduleButton(): HTMLElement {
  return screen.getByRole('button', { name: ko['cowatch.schedule.open'] })
}

function closeButton(): HTMLElement {
  return screen.getByRole('button', {
    name: ko['cowatch.schedule.coachmark.close'],
  })
}

describe('편성표 안내 말풍선', () => {
  it('같이보기 로비에 처음 들어오면 편성표 버튼 아래에 안내 말풍선이 뜨고, 두 줄이 버튼 설명으로 읽힌다', async () => {
    await openLobby()

    expect(coachmarkTitle()).toBeInTheDocument()
    expect(
      screen.getByText(ko['cowatch.schedule.coachmark.hint']),
    ).toBeInTheDocument()
    expect(scheduleButton()).toHaveAccessibleDescription(
      `${ko['cowatch.schedule.coachmark.title']} ${ko['cowatch.schedule.coachmark.hint']}`,
    )
  })

  it('표시 언어가 영어면 영문 안내가 뜬다', async () => {
    await openLobby({ language: 'en' })

    expect(
      screen.getByText(en['cowatch.schedule.coachmark.title']),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('button', {
        name: en['cowatch.schedule.coachmark.close'],
      }),
    ).toBeInTheDocument()
  })

  it('닫기를 누르면 사라지고, 로비에 다시 들어와도 뜨지 않는다', async () => {
    const first = await openLobby()

    await first.user.click(closeButton())

    expect(coachmarkTitle()).not.toBeInTheDocument()
    expect(scheduleButton()).not.toHaveAccessibleDescription()
    expect(readStored(STORAGE_KEYS.scheduleCoachmark)).toBe('done')

    first.unmount()
    await openLobby()
    expect(coachmarkTitle()).not.toBeInTheDocument()
  })

  it('Esc를 누르면 닫히고 다시 뜨지 않는다', async () => {
    const { user } = await openLobby()

    await user.keyboard('{Escape}')

    expect(coachmarkTitle()).not.toBeInTheDocument()
    expect(readStored(STORAGE_KEYS.scheduleCoachmark)).toBe('done')
  })

  it('편성표 버튼을 누르면 편성표가 열리고, 편성표를 닫은 뒤에도 안내는 다시 뜨지 않는다', async () => {
    const { user, router } = await openLobby()

    await user.click(scheduleButton())

    await screen.findByRole('dialog', { name: ko['cowatch.schedule.title'] })
    expect(coachmarkTitle()).not.toBeInTheDocument()
    expect(readStored(STORAGE_KEYS.scheduleCoachmark)).toBe('done')

    await act(() => router.navigate({ to: '/cowatch', search: {} }))
    await waitFor(() => {
      expect(
        screen.queryByRole('dialog', { name: ko['cowatch.schedule.title'] }),
      ).not.toBeInTheDocument()
    })
    expect(coachmarkTitle()).not.toBeInTheDocument()
  })

  it('편성표 주소로 바로 들어와도 안내를 닫은 것으로 친다', async () => {
    setMockSignedIn(false)
    const { router } = await renderApp({ initialPath: '/cowatch?schedule=1' })
    await screen.findByRole('dialog', { name: ko['cowatch.schedule.title'] })

    expect(readStored(STORAGE_KEYS.scheduleCoachmark)).toBe('done')

    await act(() => router.navigate({ to: '/cowatch', search: {} }))
    await screen.findAllByRole('article')
    expect(coachmarkTitle()).not.toBeInTheDocument()
  })

  it('말풍선 바깥을 눌러도 닫히지 않는다', async () => {
    const { user } = await openLobby()

    await user.click(
      screen.getByRole('heading', {
        level: 1,
        name: ko['cowatch.lobby.title'],
      }),
    )
    await user.click(screen.getAllByRole('article')[0])

    expect(coachmarkTitle()).toBeInTheDocument()
    expect(readStored(STORAGE_KEYS.scheduleCoachmark)).toBeNull()
  })

  it('닫기 전에는 로비에 다시 들어올 때마다 뜬다', async () => {
    const first = await openLobby()
    expect(coachmarkTitle()).toBeInTheDocument()

    first.unmount()
    await openLobby()

    expect(coachmarkTitle()).toBeInTheDocument()
    expect(readStored(STORAGE_KEYS.scheduleCoachmark)).toBeNull()
  })

  it('방 주소 모달이 로비 위에 떠 있는 동안은 숨기만 하고 닫은 것으로 치지 않는다', async () => {
    setMockSignedIn(false)
    const { router } = await renderApp({
      initialPath: `/cowatch/rooms/${MOCK_ROOM_R1_ID}`,
    })
    await screen.findAllByRole('article')

    expect(coachmarkTitle()).not.toBeInTheDocument()
    expect(readStored(STORAGE_KEYS.scheduleCoachmark)).toBeNull()

    await act(() => router.navigate({ to: '/cowatch', search: {} }))
    await waitFor(() => {
      expect(coachmarkTitle()).toBeInTheDocument()
    })
  })

  it('브라우저 저장소를 쓸 수 없어도 로비와 안내가 그대로 뜨고 닫힌다', async () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new DOMException('막힘', 'SecurityError')
    })
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('막힘', 'SecurityError')
    })
    const { user } = await openLobby()

    expect(coachmarkTitle()).toBeInTheDocument()
    await user.click(closeButton())

    expect(coachmarkTitle()).not.toBeInTheDocument()
    expect(screen.getAllByRole('article').length).toBeGreaterThan(0)
  })
})
