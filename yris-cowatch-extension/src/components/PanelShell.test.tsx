import { act, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { PanelShell } from '@/components/PanelShell'
import { setLanguage } from '@/lib/i18n'
import { startBackground } from '@/lib/start-background'
import { SIGNED_OUT, signedIn, writeAccount } from '@/test/render-panel'

let stopBackground: () => void

beforeEach(() => {
  stopBackground = startBackground()
})

afterEach(() => stopBackground())

describe('<PanelShell />', () => {
  it('패널이 열리면 getAccessToken을 1회 불러 상태를 정한다 — #41', async () => {
    const sendMessage = vi.spyOn(fakeBrowser.runtime, 'sendMessage')

    render(<PanelShell />)

    // 쿠키가 없으니 판정은 로그아웃이고, 방이 없으니 P00이다(SD-13).
    expect(
      await screen.findByRole('region', { name: 'P00' }),
    ).toBeInTheDocument()
    const tokenRequests = sendMessage.mock.calls.filter(
      ([message]) => (message as { type?: string }).type === 'auth/get-token',
    )
    expect(tokenRequests).toHaveLength(1)
  })

  it('패널 머리에는 언어 선택란이 없다 — 채팅 설정 패널로 옮겼다', async () => {
    render(<PanelShell />)
    await screen.findByRole('region', { name: 'P00' })

    expect(
      screen.queryByRole('button', { name: /^언어:/ }),
    ).not.toBeInTheDocument()
  })

  it('다른 창 패널이 언어를 바꾸면 이 패널도 바뀐다 — #55', async () => {
    render(<PanelShell />)
    await screen.findByRole('region', { name: 'P00' })

    // 다른 창의 패널이 고른 값 — 같은 `chrome.storage.local`에 쓴다.
    await act(() => fakeBrowser.storage.local.set({ 'yris.language': 'en' }))

    await waitFor(() => expect(document.documentElement.lang).toBe('en'))
  })

  it('언어 en에서 로그아웃이 되어도 저장값 en은 그대로다 — #56', async () => {
    await writeAccount(signedIn())
    render(<PanelShell />)
    await screen.findByRole('region')
    await act(() => setLanguage('en'))

    await act(() => writeAccount(SIGNED_OUT))
    await waitFor(async () =>
      expect(
        (await fakeBrowser.storage.session.get('account')).account,
      ).toEqual(SIGNED_OUT),
    )

    expect(await fakeBrowser.storage.local.get('yris.language')).toEqual({
      'yris.language': 'en',
    })
  })
})
