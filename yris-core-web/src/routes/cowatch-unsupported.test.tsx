import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import {
  installTestExtension,
  sentOfType,
  setUserAgentData,
} from '@/test/fake-extension'
import ko from '@/locales/ko.json'

/**
 * `/cowatch/unsupported`(W10b) — PC 크롬 계열이 아닐 때 방 만들기 안내, 방 대상은 방 주소로(채팅 참여 —
 * SPEC-FDH-344-chat-web), PC 크롬 계열에서 열었을 때의 이동(SPEC-FDH-234-web-install §4).
 */

const R1 = MOCK_ROOM_R1_ID

beforeAll(async () => {
  await preloadCowatchRoutes()
})

afterEach(() => {
  vi.restoreAllMocks()
})

/** 모바일 크롬 — 확장은 심어 두되 확인이 나가지 않아야 한다. */
async function openOnMobile(path: string) {
  installTestExtension()
  setUserAgentData({ brands: ['Google Chrome'], mobile: true })
  setMockSignedIn(true)
  return renderApp({ initialPath: path })
}

describe('/cowatch/unsupported', () => {
  // #66
  it('모바일에서 방 대상으로 열면 방 주소로 교체 이동하고 확장 확인은 보내지 않는다', async () => {
    const { router } = await openOnMobile(`/cowatch/unsupported?room=${R1}`)

    await waitFor(() =>
      expect(router.state.location.pathname).toBe(`/cowatch/rooms/${R1}`),
    )
    expect(router.history.length).toBe(1)
    expect(sentOfType('ping')).toHaveLength(0)
  })

  // #69
  it('만들던 방 대상이면 대상 칸 없이 목록으로를 보이고, 주석은 채팅으로 참여할 수 있다고 알린다', async () => {
    await openOnMobile('/cowatch/unsupported?create=1')

    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: ko['cowatch.unsupported.title'],
      }),
    ).toBeVisible()
    expect(screen.getByText(ko['cowatch.unsupported.bodyOther'])).toBeVisible()
    expect(
      screen.queryByText(ko['cowatch.handoffTarget.room']),
    ).not.toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: ko['cowatch.handoffTarget.list'] }),
    ).toHaveAttribute('href', '/cowatch')
    expect(screen.getByText(ko['cowatch.unsupported.footnote'])).toBeVisible()
    expect(sentOfType('ping')).toHaveLength(0)
  })

  // #70
  it.each([
    ['방', `/cowatch/unsupported?room=${R1}`, `/cowatch/rooms/${R1}`, ''],
    ['만들던 방', '/cowatch/unsupported?create=1', '/cowatch', '?create=1'],
    ['대상 없음', '/cowatch/unsupported', '/cowatch', ''],
  ])(
    'PC 크롬에서 %s 대상으로 열면 그 대상으로 교체 이동한다',
    async (_label, path, pathname, searchStr) => {
      setUserAgentData()
      installTestExtension()
      setMockSignedIn(true)
      const { router } = await renderApp({ initialPath: path })

      await waitFor(() => expect(router.state.location.pathname).toBe(pathname))
      expect(router.state.location.searchStr).toBe(searchStr)
      expect(router.history.length).toBe(1)
    },
  )

  // #70
  it.each([
    ['PC 엣지', 'Microsoft Edge'],
    ['PC 웨일', 'Whale'],
  ])(
    '%s에서 방 대상으로 열면 그 방으로 교체 이동한다',
    async (_label, brand) => {
      setUserAgentData({ brands: ['Chromium', brand], mobile: false })
      installTestExtension()
      setMockSignedIn(true)
      const { router } = await renderApp({
        initialPath: `/cowatch/unsupported?room=${R1}`,
      })

      await waitFor(() =>
        expect(router.state.location.pathname).toBe(`/cowatch/rooms/${R1}`),
      )
      expect(router.history.length).toBe(1)
    },
  )
})
