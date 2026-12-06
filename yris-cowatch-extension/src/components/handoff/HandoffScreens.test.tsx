import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { PanelBody } from '@/components/PanelBody'
import { RoomScreen } from '@/components/handoff/RoomScreen'
import { startTokenManager } from '@/lib/auth/token-manager'
import { useRoomFrameProps } from '@/lib/handoff/ext-room'
import type { Account } from '@/schemas/account'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import type { EntryResult } from '@/stores/open-rooms-store'
import {
  RECONSENT,
  SIGNED_OUT,
  UNREACHABLE,
  renderInLanguage,
  roomSnapshot,
  signedIn,
  writeAccount,
} from '@/test/render-panel'

vi.mock('@/lib/handoff/ext-room', () => ({
  closeRoom: vi.fn(),
  useRoomFrameProps: vi.fn(() => ({})),
}))

const LOBBY_URL = 'http://localhost:5173/cowatch'
const store = () => useOpenRoomsStore.getState()

let tabsCreate: ReturnType<typeof vi.fn>

beforeEach(() => {
  tabsCreate = vi.fn(async () => ({ id: 50 }))
  ;(fakeBrowser.tabs as unknown as Record<string, unknown>).create = tabsCreate
  vi.mocked(useRoomFrameProps).mockReturnValue({})
})

afterEach(() => vi.restoreAllMocks())

/** 계정과 보이는 방·고르기 결과를 두고 패널 본문을 그린다. */
async function renderBody(
  account: Account,
  options: { room?: boolean; entryResult?: EntryResult } = {},
  language: 'ko' | 'en' = 'ko',
) {
  await writeAccount(account)
  store().markPicked()
  if (options.room) store().show('R')
  store().setEntryResult(options.entryResult ?? null)
  return renderInLanguage(<PanelBody />, language)
}

async function region(name: string): Promise<HTMLElement> {
  return screen.findByRole('region', { name })
}

describe('<IntroScreen />', () => {
  it.each([
    {
      language: 'ko' as const,
      title: '애니, 같이 보면서 이야기해요',
      steps: [
        'YRIS에서 방 고르기',
        '「참여하기」 누르기',
        '넷플릭스·TVING·쿠팡플레이 옆 패널에서 함께 보기',
      ],
      cta: 'YRIS에서 방 고르기',
    },
    {
      language: 'en' as const,
      title: 'Watch anime together and chat',
      steps: [
        'Pick a room on YRIS',
        'Press Join',
        'Watch together next to Netflix, TVING, or Coupang Play',
      ],
      cta: 'Pick a room on YRIS',
    },
  ])(
    '패널 언어 $language에서 P00은 마스코트 · 제목 · 번호 붙은 3단계 목록 · 버튼 · 링크 줄 차례로 그린다 — FDH-409 #61',
    async ({ language, title, steps, cta }) => {
      await renderBody(SIGNED_OUT, {}, language)

      const shown = await region('P00')
      expect([...shown.children].map((child) => child.tagName)).toEqual([
        'IMG',
        'H1',
        'OL',
        'BUTTON',
        'NAV',
      ])
      // 마스코트는 꾸밈이라 읽지 않는다.
      expect(shown.querySelector('img')).toHaveAttribute('alt', '')
      expect(
        within(shown).getByRole('heading', { level: 1 }),
      ).toHaveTextContent(title)
      const items = within(within(shown).getByRole('list')).getAllByRole(
        'listitem',
      )
      // 줄마다 번호 뒤에 단계 문구.
      expect(items.map((item) => item.textContent)).toEqual(
        steps.map((step, index) => `${index + 1}${step}`),
      )
      for (const [index, item] of items.entries()) {
        // 번호는 보이기만 하고 목록 차례와 겹쳐 읽히지 않게 숨긴다.
        expect(within(item).getByText(String(index + 1))).toHaveAttribute(
          'aria-hidden',
          'true',
        )
      }
      expect(within(shown).getByRole('button', { name: cta })).toBeVisible()
    },
  )

  it('P00 「YRIS에서 방 고르기」를 누르면 웹 같이보기 목록을 새 탭 1개로 열고 패널은 그대로다 — #65', async () => {
    const user = userEvent.setup()
    await renderBody(SIGNED_OUT)

    await user.click(
      within(await region('P00')).getByRole('button', {
        name: 'YRIS에서 방 고르기',
      }),
    )

    expect(tabsCreate).toHaveBeenCalledTimes(1)
    expect(tabsCreate).toHaveBeenCalledWith({ url: LOBBY_URL })
    expect(await region('P00')).toBeInTheDocument()
  })
})

describe('<SignInScreen /> · <ReconsentScreen />', () => {
  it.each([
    { code: 'P24', account: SIGNED_OUT, label: 'YRIS에서 로그인' },
    { code: 'P25', account: RECONSENT, label: 'YRIS에서 동의하기' },
  ])(
    '$code 「$label」을 누르면 웹 같이보기 목록을 새 탭으로 연다 — #66',
    async ({ code, account, label }) => {
      const user = userEvent.setup()
      await renderBody(account, { room: true })

      await user.click(
        within(await region(code)).getByRole('button', { name: label }),
      )

      expect(tabsCreate).toHaveBeenCalledTimes(1)
      expect(tabsCreate).toHaveBeenCalledWith({ url: LOBBY_URL })
    },
  )
})

describe('<RetryScreen />', () => {
  it('P26 「다시 시도」를 누르면 retryAuth로 토큰 받기를 1회 부른다 — #67', async () => {
    const user = userEvent.setup()
    const stopTokens = startTokenManager()
    await renderBody(UNREACHABLE, { room: true })
    const sendMessage = vi.spyOn(fakeBrowser.runtime, 'sendMessage')

    await user.click(
      within(await region('P26')).getByRole('button', { name: '다시 시도' }),
    )

    await vi.waitFor(() =>
      expect(
        sendMessage.mock.calls.filter(
          ([message]) =>
            (message as { type?: string }).type === 'auth/get-token',
        ),
      ).toHaveLength(1),
    )
    stopTokens()
  })
})

describe('<EntryEndedScreen />', () => {
  it('「같이보기 목록으로」를 누르면 새 탭을 열고 고르기 결과는 그대로다 — #68', async () => {
    const user = userEvent.setup()
    await renderBody(signedIn(), { entryResult: 'entry-ended' })

    await user.click(
      within(await region('방이 끝났어요')).getByRole('button', {
        name: '같이보기 목록으로',
      }),
    )

    expect(tabsCreate).toHaveBeenCalledWith({ url: LOBBY_URL })
    expect(store().entryResult).toBe('entry-ended')
  })
})

describe('패널 언어', () => {
  it.each([
    {
      code: 'P00',
      account: SIGNED_OUT,
      // 「Pick a room on YRIS」는 1단계와 버튼에 두 번 나온다 — 버튼은 위 P00 시험이 본다.
      texts: ['Watch anime together and chat', 'Press Join'],
    },
    {
      code: 'P24',
      account: SIGNED_OUT,
      room: true,
      texts: ['Sign in on YRIS to continue', 'Sign in on YRIS'],
    },
    {
      code: 'P25',
      account: RECONSENT,
      room: true,
      texts: ['Agree to the updated terms to continue', 'Agree on YRIS'],
    },
    {
      code: 'P26',
      account: UNREACHABLE,
      room: true,
      texts: ["Couldn't reach the server", 'Try again'],
    },
    {
      code: '방이 끝났어요',
      account: signedIn(),
      entryResult: 'entry-ended' as const,
      texts: ['This room has ended', 'Back to watch parties'],
    },
    {
      code: '다시 시도',
      account: signedIn(),
      entryResult: 'entry-error' as const,
      texts: ["Couldn't reach the server", 'Try again'],
    },
  ])(
    '패널 언어가 en이면 $code 화면 문구가 영어다 — #69',
    async ({ code, account, room, entryResult, texts }) => {
      await renderBody(account, { room, entryResult }, 'en')

      const shown = await region(code)
      for (const text of texts) {
        expect(within(shown).getByText(text)).toBeInTheDocument()
      }
    },
  )
})

describe('약관 링크', () => {
  const WEB = 'http://localhost:5173'
  const SCREENS = [
    { code: 'P00', account: SIGNED_OUT },
    { code: 'P24', account: SIGNED_OUT, room: true },
    { code: 'P25', account: RECONSENT, room: true },
    { code: 'P26', account: UNREACHABLE, room: true },
    {
      code: '방이 끝났어요',
      account: signedIn(),
      entryResult: 'entry-ended' as const,
    },
    {
      code: '다시 시도',
      account: signedIn(),
      entryResult: 'entry-error' as const,
    },
  ]

  it.each(SCREENS)(
    '$code 화면 맨 끝에 이용약관 · 개인정보처리방침 링크가 패널 언어 ko로 웹 정책 문서를 가리킨다',
    async ({ code, account, room, entryResult }) => {
      await renderBody(account, { room, entryResult })

      const shown = await region(code)
      const links = within(shown).getByRole('navigation', {
        name: '약관과 정책',
      })
      expect(shown.lastElementChild).toBe(links)
      expect(
        within(links)
          .getAllByRole('link')
          .map((link) => [link.textContent, link.getAttribute('href')]),
      ).toEqual([
        ['이용약관', `${WEB}/policies/terms?lang=ko`],
        ['개인정보처리방침', `${WEB}/policies/privacy-policy?lang=ko`],
      ])
      // 가운뎃점은 읽지 않는다.
      expect(links).toHaveTextContent('이용약관·개인정보처리방침')
      expect(within(links).getByText('·')).toHaveAttribute(
        'aria-hidden',
        'true',
      )
    },
  )

  it.each(SCREENS)(
    '패널 언어가 en이면 $code 화면 링크가 영어 이름에 lang=en이다',
    async ({ code, account, room, entryResult }) => {
      await renderBody(account, { room, entryResult }, 'en')

      const links = within(await region(code)).getByRole('navigation', {
        name: 'Terms and policies',
      })
      expect(
        within(links).getByRole('link', { name: 'Terms of Service' }),
      ).toHaveAttribute('href', `${WEB}/policies/terms?lang=en`)
      expect(
        within(links).getByRole('link', { name: 'Privacy Policy' }),
      ).toHaveAttribute('href', `${WEB}/policies/privacy-policy?lang=en`)
    },
  )

  it('링크를 누르면 그 주소를 새 탭 1개로 열고 패널은 그대로다', async () => {
    const user = userEvent.setup()
    await renderBody(SIGNED_OUT)
    const shown = await region('P00')

    await user.click(within(shown).getByRole('link', { name: '이용약관' }))
    await user.click(
      within(shown).getByRole('link', { name: '개인정보처리방침' }),
    )

    expect(tabsCreate.mock.calls).toEqual([
      [{ url: `${WEB}/policies/terms?lang=ko` }],
      [{ url: `${WEB}/policies/privacy-policy?lang=ko` }],
    ])
    expect(await region('P00')).toBeInTheDocument()
  })
})

describe('<RoomScreen />', () => {
  function showRoom(): void {
    store().show('R')
    store().setSnapshot('R', roomSnapshot('R', '프리렌 3화 같이 봐요', 4))
  }

  it('보이는 방 R을 RoomFrame에 제목으로 그리고 싱크 바 자리에 싱크 바를 두며 메뉴·채팅 자리는 비운다 — #70', () => {
    showRoom()

    render(<RoomScreen />)

    const shown = screen.getByRole('region', { name: 'P01' })
    expect(within(shown).getByRole('heading')).toHaveTextContent(
      '프리렌 3화 같이 봐요',
    )
    expect(
      within(shown).queryByRole('button', { name: '방 메뉴' }),
    ).not.toBeInTheDocument()
    // 머리줄 아래에는 싱크 바(FDH-233 — 화면 모델 전이라 불러오는 중)와 본문 자리가 있고 본문은
    // 비어 있다(띠 없음).
    const frame = shown.firstElementChild
    expect(frame?.children).toHaveLength(3)
    expect(within(shown).getByText('싱크 불러오는 중…')).toBeInTheDocument()
    expect(frame?.lastElementChild).toBeEmptyDOMElement()
    expect(useRoomFrameProps).toHaveBeenCalledWith('R')
  })

  it('방 관리 값에 띠와 인원 수 함수가 있으면 RoomFrame이 그대로 받는다 — #71', async () => {
    const user = userEvent.setup()
    const onViewerCountClick = vi.fn()
    vi.mocked(useRoomFrameProps).mockReturnValue({
      banner: <div>방이 끝났어요 띠</div>,
      onViewerCountClick,
    })
    showRoom()

    render(<RoomScreen />)
    await user.click(screen.getByRole('button', { name: '참여자 목록 열기' }))

    expect(screen.getByText('방이 끝났어요 띠')).toBeInTheDocument()
    expect(onViewerCountClick).toHaveBeenCalledTimes(1)
  })

  it('방 관리 값이 비어 있으면 띠도 인원 수 버튼도 없다 — #71', () => {
    showRoom()

    render(<RoomScreen />)

    expect(
      screen.queryByRole('button', { name: '참여자 목록 열기' }),
    ).not.toBeInTheDocument()
    expect(screen.getByText('4명 시청 중')).toBeInTheDocument()
    expect(screen.queryByText('방이 끝났어요 띠')).not.toBeInTheDocument()
  })
})
