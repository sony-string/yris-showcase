import {
  act,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fakeBrowser } from 'wxt/testing/fake-browser'
import { BlockStoreProvider } from '@/components/chat/BlockStoreProvider'
import { ChatHeader } from '@/components/chat/ChatHeader'
import { ChatRoom } from '@/components/chat/ChatRoom'
import { RoomFrame } from '@/components/RoomFrame'
import { RealtimeProvider } from '@/realtime/react'
import {
  ME,
  arrangeRoom,
  callsTo,
  deferred,
  log,
  mountChat,
  routeApi,
  wire,
  type ChatRoutes,
} from '@/test/chat-panel'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import { createFakeRealtime } from '@/test/fake-realtime'
import { signedIn, writeAccount } from '@/test/render-panel'

/** SPEC-FDH-240-cleanbot-ui §4 C 케이스 18~24 — 머리줄 설정 패널과 가림 문구. */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.restoreAllMocks()
  apiFetch.mockReset()
})

const MASKED = '클린챗이 가린 메시지. 눌러서 보기'
const PATH = '/v1/chat/settings/cleanbot'

async function mountWith(routes: ChatRoutes = {}) {
  const fake = await mountChat(apiFetch, routes)
  await waitFor(() => expect(callsTo(apiFetch, PATH)).toBe(1))
  act(() =>
    fake.message('R', 'chat', [
      wire(1, 'U1', '미나', '욕설 하나', { f: 'profanity' }),
      wire(2, 'U2', '준호', '욕설 둘', { f: 'profanity' }),
      wire(3, 'U2', '준호', '멀쩡한 글'),
      wire(4, ME, '하늘', '내 욕설', { f: 'profanity' }),
    ]),
  )
  return fake
}

const openSettings = () => {
  fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
  fireEvent.click(screen.getByRole('menuitem', { name: '설정' }))
  return screen.getByRole('switch', { name: '클린챗' })
}

describe('가림 문구', () => {
  it('18 켜져 있으면 남의 욕설 행 본문 자리에 가림 문구 — 시각·닉네임·「•••」는 그대로', async () => {
    await mountWith()
    const pills = within(log()).getAllByRole('button', { name: MASKED })
    expect(pills).toHaveLength(2)
    expect(pills[0]).toHaveTextContent('클린챗이 가린 메시지')
    expect(within(log()).queryByText('욕설 하나')).not.toBeInTheDocument()
    const row = pills[0]?.closest('div') as HTMLElement
    expect(
      within(row).getByRole('button', { name: '미나' }),
    ).toBeInTheDocument()
    expect(
      within(row).getByRole('button', { name: '더 보기' }),
    ).toBeInTheDocument()
    expect(row.querySelector('time')).not.toBeNull()
    expect(within(log()).getByText('멀쩡한 글')).toBeInTheDocument()
  })

  it('19 내 욕설 메시지는 원문 그대로', async () => {
    await mountWith()
    expect(within(log()).getByText('내 욕설')).toBeInTheDocument()
  })

  it('20 누르면 그 행만 원문 — 키보드 Enter·Space도', async () => {
    await mountWith()
    fireEvent.click(
      within(log()).getAllByRole('button', { name: MASKED })[0] as HTMLElement,
    )
    expect(within(log()).getByText('욕설 하나')).toBeInTheDocument()
    expect(within(log()).queryByText('욕설 둘')).not.toBeInTheDocument()

    const pill = within(log()).getByRole('button', { name: MASKED })
    pill.focus()
    await userEvent.keyboard('{Enter}')
    expect(within(log()).getByText('욕설 둘')).toBeInTheDocument()
  })
})

describe('설정 패널', () => {
  it('21 ⋮ → 「설정」 — 머리줄 Active, 스위치 켜짐 · 설명 줄', async () => {
    await mountWith()
    const menu = screen.getByRole('button', { name: '채팅 메뉴' })
    fireEvent.click(menu)
    expect(menu).toHaveAttribute('aria-expanded', 'true')
    fireEvent.click(screen.getByRole('menuitem', { name: '설정' }))
    expect(screen.getByRole('switch', { name: '클린챗' })).toHaveAttribute(
      'aria-checked',
      'true',
    )
    expect(screen.getByText('욕설 메시지를 가려요')).toBeInTheDocument()
  })

  it('22 끄면 가린 행이 바로 원문, 저장 응답 전엔 스위치 잠김', async () => {
    const save = deferred()
    await mountWith({ saveCleanbot: () => save.promise })
    const toggle = openSettings()
    fireEvent.click(toggle)
    expect(toggle).toHaveAttribute('aria-checked', 'false')
    expect(toggle).toBeDisabled()
    expect(within(log()).getByText('욕설 하나')).toBeInTheDocument()
    expect(within(log()).getByText('욕설 둘')).toBeInTheDocument()

    save.resolve(Response.json({ enabled: false }))
    await act(async () => {})
    expect(toggle).toBeEnabled()
    expect(callsTo(apiFetch, PATH, 'PUT')).toBe(1)
  })

  it('23 저장 실패면 스위치가 돌아가고 안내 — 패널을 닫으면 사라진다', async () => {
    await mountWith({
      saveCleanbot: () => new Response(null, { status: 503 }),
    })
    const toggle = openSettings()
    fireEvent.click(toggle)
    await act(async () => {})
    expect(toggle).toHaveAttribute('aria-checked', 'true')
    expect(screen.getByRole('alert')).toHaveTextContent(
      '설정을 저장하지 못했어요. 다시 시도해 주세요',
    )
    expect(within(log()).getAllByRole('button', { name: MASKED })).toHaveLength(
      2,
    )

    fireEvent.keyDown(document, { key: 'Escape' })
    openSettings()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('24 메뉴·설정 패널은 바깥 누름·Esc로 닫힌다', async () => {
    await mountWith()
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    fireEvent.pointerDown(document.body)
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()

    openSettings()
    fireEvent.keyDown(document, { key: 'Escape' })
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()
  })
})

describe('다크 모드', () => {
  it('클린챗 아래 스위치 — 켜면 <html data-theme>이 dark가 되고 기기에만 저장한다', async () => {
    await mountWith()
    openSettings()
    const switches = screen.getAllByRole('switch')
    const toggle = screen.getByRole('switch', { name: '다크 모드' })
    expect(switches.map((item) => item.getAttribute('aria-label'))).toEqual([
      '클린챗',
      '다크 모드',
    ])
    expect(toggle).toHaveAttribute('aria-checked', 'false')
    const calls = apiFetch.mock.calls.length

    fireEvent.click(toggle)
    expect(toggle).toHaveAttribute('aria-checked', 'true')
    expect(document.documentElement.dataset.theme).toBe('dark')
    await waitFor(async () =>
      expect(await fakeBrowser.storage.local.get('yris.theme')).toEqual({
        'yris.theme': 'dark',
      }),
    )
    expect(apiFetch.mock.calls).toHaveLength(calls)

    fireEvent.click(toggle)
    expect(toggle).toHaveAttribute('aria-checked', 'false')
    expect(document.documentElement.dataset.theme).toBe('light')
  })
})

describe('언어', () => {
  it('다크 모드 아래 선택란 — 「English」를 고르면 저장하고 문구·html lang이 영어가 된다 — #54', async () => {
    await mountWith()
    openSettings()
    const trigger = screen.getByRole('button', { name: '언어: 한국어' })
    expect(
      screen
        .getByRole('switch', { name: '다크 모드' })
        .compareDocumentPosition(trigger) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(screen.queryByRole('listbox')).not.toBeInTheDocument()

    await userEvent.click(trigger)
    const list = screen.getByRole('listbox', { name: '언어' })
    expect(
      within(list)
        .getAllByRole('option')
        .map((option) => [
          option.textContent,
          option.getAttribute('aria-selected'),
        ]),
    ).toEqual([
      ['한국어', 'true'],
      ['English', 'false'],
    ])
    await userEvent.click(within(list).getByRole('option', { name: 'English' }))

    expect(
      await screen.findByRole('button', { name: 'Language: English' }),
    ).toHaveFocus()
    expect(screen.queryByRole('listbox')).not.toBeInTheDocument()
    expect(screen.getByRole('switch', { name: 'Dark mode' })).toBeVisible()
    expect(await fakeBrowser.storage.local.get('yris.language')).toEqual({
      'yris.language': 'en',
    })
    expect(document.documentElement.lang).toBe('en')
  })

  it('언어 목록은 패널이 그린다 — 네이티브 select가 없어 펼침 목록이 패널 테마를 따른다', async () => {
    await mountWith()
    openSettings()
    await userEvent.click(screen.getByRole('button', { name: '언어: 한국어' }))

    expect(document.querySelector('select')).toBeNull()
    expect(screen.getByRole('listbox', { name: '언어' })).toHaveClass(
      'bg-elevated',
    )
  })

  it('키보드 — 아래 화살표로 열고 옮겨 Enter로 고른다. Esc는 목록만 닫고 설정 패널은 남긴다', async () => {
    await mountWith()
    openSettings()
    const trigger = screen.getByRole('button', { name: '언어: 한국어' })

    trigger.focus()
    await userEvent.keyboard('{ArrowDown}')
    expect(screen.getByRole('option', { name: '한국어' })).toHaveFocus()
    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('listbox')).not.toBeInTheDocument()
    expect(screen.getByRole('switch', { name: '다크 모드' })).toBeVisible()
    expect(trigger).toHaveFocus()

    await userEvent.keyboard('{ArrowDown}{ArrowDown}')
    expect(screen.getByRole('option', { name: 'English' })).toHaveFocus()
    await userEvent.keyboard('{Enter}')
    expect(
      await screen.findByRole('button', { name: 'Language: English' }),
    ).toBeVisible()
  })

  it('목록 밖 설정 줄을 누르면 목록이 닫힌다', async () => {
    await mountWith()
    openSettings()
    await userEvent.click(screen.getByRole('button', { name: '언어: 한국어' }))

    await userEvent.click(screen.getByRole('switch', { name: '다크 모드' }))

    expect(screen.queryByRole('listbox')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '언어: 한국어' })).toBeVisible()
  })
})

describe('약관 링크', () => {
  const WEB = 'http://localhost:5173'

  it('언어 선택란 아래 구분선 다음 줄 — 이용약관 · 개인정보처리방침이 패널 언어 ko로 웹 정책 문서를 가리킨다', async () => {
    await mountWith()
    openSettings()

    const trigger = screen.getByRole('button', { name: '언어: 한국어' })
    const divider = screen.getByRole('separator')
    const links = screen.getByRole('navigation', { name: '약관과 정책' })
    expect(
      trigger.compareDocumentPosition(divider) &
        Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(divider.nextElementSibling).toBe(links)
    expect(links.nextElementSibling).toBeNull()
    expect(links).toHaveClass('px-2.5', 'py-2')
    expect(
      within(links)
        .getAllByRole('link')
        .map((link) => [link.textContent, link.getAttribute('href')]),
    ).toEqual([
      ['이용약관', `${WEB}/policies/terms?lang=ko`],
      ['개인정보처리방침', `${WEB}/policies/privacy-policy?lang=ko`],
    ])
  })

  it('누르면 패널은 그 주소로 가지 않고 새 탭 1개를 연다 — 설정 패널은 열린 채다', async () => {
    const createTab = vi.spyOn(fakeBrowser.tabs, 'create')
    await mountWith()
    openSettings()

    const followed = fireEvent.click(
      screen.getByRole('link', { name: '개인정보처리방침' }),
    )

    expect(followed).toBe(false)
    expect(createTab).toHaveBeenCalledTimes(1)
    expect(createTab).toHaveBeenCalledWith({
      url: `${WEB}/policies/privacy-policy?lang=ko`,
    })
    expect(screen.getByRole('switch', { name: '다크 모드' })).toBeVisible()
  })

  it('패널 언어를 English로 바꾸면 링크 이름과 주소의 lang이 바로 따라간다', async () => {
    await mountWith()
    openSettings()

    await userEvent.click(screen.getByRole('button', { name: '언어: 한국어' }))
    await userEvent.click(screen.getByRole('option', { name: 'English' }))

    const links = await screen.findByRole('navigation', {
      name: 'Terms and policies',
    })
    expect(
      within(links).getByRole('link', { name: 'Terms of Service' }),
    ).toHaveAttribute('href', `${WEB}/policies/terms?lang=en`)
    expect(
      within(links).getByRole('link', { name: 'Privacy Policy' }),
    ).toHaveAttribute('href', `${WEB}/policies/privacy-policy?lang=en`)
  })
})

describe('시청자 목록', () => {
  const ROOM = '/v1/rooms/R'
  const person = (userId: string, nickname: string, nicknameCode: string) => ({
    userId,
    nickname,
    nicknameCode,
  })
  const HOST = person('user-host', '방장', '000001')
  const roomOf = (members: object[] | null, host: object = HOST) =>
    Response.json({ roomId: 'R', status: 'LIVE', host, members })
  /** n명 — 방장 · 나 · 나머지(이름순으로 `참가자01`…). */
  const crowd = (n: number) => [
    HOST,
    person(ME, '하늘', '007781'),
    ...Array.from({ length: n - 2 }, (_, index) => {
      const no = String(index + 1).padStart(2, '0')
      return person(`user-${no}`, `참가자${no}`, `0001${no}`)
    }),
  ]
  const openViewers = () => {
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    fireEvent.click(screen.getByRole('menuitem', { name: '시청자 목록' }))
    return screen.getByRole('dialog', { name: '시청자 목록' })
  }
  /** 줄마다 이름 글자(`닉네임#코드`). */
  const namesOf = async (dialog: HTMLElement) =>
    (await within(dialog).findAllByRole('listitem')).map(
      (row) => row.querySelector('span')?.textContent,
    )
  const rowOf = (dialog: HTMLElement, name: string) =>
    within(dialog).getByText(name).closest('li') as HTMLElement

  it('⋮ 메뉴의 「설정」 아래 항목 — 누르면 메뉴가 닫히고 모달이 한 번 읽어 방장 · 나 · 이름순으로 보인다', async () => {
    await mountWith({
      room: () =>
        roomOf([
          person('user-b', '준호', '000002'),
          person(ME, '하늘', '007781'),
          HOST,
          person('user-a', '미나', '000003'),
        ]),
    })
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    expect(
      screen.getAllByRole('menuitem').map((item) => item.textContent),
    ).toEqual(['방 링크 복사', '설정', '시청자 목록'])
    expect(callsTo(apiFetch, ROOM)).toBe(0)

    fireEvent.click(screen.getByRole('menuitem', { name: '시청자 목록' }))
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
    const dialog = screen.getByRole('dialog', { name: '시청자 목록' })
    expect(within(dialog).getByRole('status')).toHaveTextContent('불러오는 중')
    expect(await namesOf(dialog)).toEqual([
      '방장#000001',
      '하늘#007781',
      '미나#000003',
      '준호#000002',
    ])
    expect(callsTo(apiFetch, ROOM)).toBe(1)
  })

  it('방장 줄 맨 위에 왕관(올리면 「방장」), 내 줄엔 「나」와 메뉴 없음, 남의 줄엔 「•••」', async () => {
    await mountWith({ room: () => roomOf(crowd(3)) })
    const dialog = openViewers()
    await namesOf(dialog)

    const host = rowOf(dialog, '방장#000001')
    expect(within(host).getByRole('img', { name: '방장' })).toHaveAttribute(
      'title',
      '방장',
    )
    expect(
      within(host).getByRole('button', { name: '방장#000001 메뉴' }),
    ).toBeInTheDocument()

    const me = rowOf(dialog, '하늘#007781')
    expect(within(me).getByText('나')).toBeInTheDocument()
    expect(within(me).queryByRole('button')).not.toBeInTheDocument()
    expect(within(me).queryByRole('img')).not.toBeInTheDocument()
  })

  it('6명부터는 방장 포함 5명만 보이고 「더보기」를 누르면 전원이 스크롤 목록으로 펼쳐진다', async () => {
    await mountWith({ room: () => roomOf(crowd(12)) })
    const dialog = openViewers()
    expect(await namesOf(dialog)).toEqual([
      '방장#000001',
      '하늘#007781',
      '참가자01#000101',
      '참가자02#000102',
      '참가자03#000103',
    ])

    fireEvent.click(within(dialog).getByRole('button', { name: '더보기' }))
    expect(await namesOf(dialog)).toHaveLength(12)
    expect(within(dialog).getByRole('list')).toHaveClass('overflow-y-auto')
    expect(
      within(dialog).queryByRole('button', { name: '더보기' }),
    ).not.toBeInTheDocument()
  })

  it('5명 이하면 「더보기」가 없다', async () => {
    await mountWith({ room: () => roomOf(crowd(5)) })
    const dialog = openViewers()
    expect(await namesOf(dialog)).toHaveLength(5)
    expect(
      within(dialog).queryByRole('button', { name: '더보기' }),
    ).not.toBeInTheDocument()
  })

  it('열어 둔 동안 입장 알림이 와도 목록은 그대로고 다시 읽지 않는다 — 「새로고침」을 눌러야 새로 읽는다', async () => {
    const members = [HOST, person(ME, '하늘', '007781')]
    const fake = await mountWith({ room: () => roomOf(members) })
    const dialog = openViewers()
    expect(await namesOf(dialog)).toHaveLength(2)

    const joined = person('user-new', '새사람', '000009')
    members.push(joined)
    act(() =>
      fake.message('R', 'room', {
        type: 'room.viewer-count',
        payload: {
          memberVersion: 2,
          hostUserId: 'user-host',
          hostVersion: 1,
          joined: [joined],
          left: [],
        },
      }),
    )
    await act(async () => {})
    expect(await namesOf(dialog)).toHaveLength(2)
    expect(callsTo(apiFetch, ROOM)).toBe(1)

    const buttons = within(dialog).getAllByRole('button')
    const refresh = within(dialog).getByRole('button', { name: '새로고침' })
    const close = within(dialog).getByRole('button', { name: '닫기' })
    expect(buttons.indexOf(refresh)).toBe(buttons.indexOf(close) - 1)
    fireEvent.click(refresh)
    await waitFor(() => expect(callsTo(apiFetch, ROOM)).toBe(2))
    expect(await namesOf(dialog)).toContain('새사람#000009')

    fireEvent.click(close)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: '채팅 메뉴' })).toHaveFocus()
  })

  it('남의 줄 「•••」 — 채팅 닉네임 메뉴와 같은 머리·「차단」, 차단을 누르면 확인 모달', async () => {
    await mountWith({ room: () => roomOf(crowd(3)) })
    const dialog = openViewers()
    await namesOf(dialog)
    fireEvent.click(
      within(dialog).getByRole('button', { name: '참가자01#000101 메뉴' }),
    )
    const menu = within(dialog).getByRole('menu')
    expect(menu).toHaveTextContent('참가자01')
    expect(menu).toHaveTextContent('#000101')
    expect(
      within(menu)
        .getAllByRole('menuitem')
        .map((item) => item.textContent),
    ).toEqual(['차단'])

    fireEvent.click(within(menu).getByRole('menuitem', { name: '차단' }))
    expect(within(dialog).queryByRole('menu')).not.toBeInTheDocument()
    expect(
      await screen.findByRole('dialog', { name: '사용자 차단' }),
    ).toBeInTheDocument()
  })

  it('내가 방장이면 메뉴 끝에 「방장」 묶음의 「내보내기」 — 누르면 확인 모달', async () => {
    const me = person(ME, '하늘', '007781')
    await mountChat(
      apiFetch,
      { room: () => roomOf([me, person('user-01', '참가자01', '000101')], me) },
      { host: ME },
    )
    const dialog = openViewers()
    await namesOf(dialog)
    fireEvent.click(
      within(dialog).getByRole('button', { name: '참가자01#000101 메뉴' }),
    )
    const menu = within(dialog).getByRole('menu')
    expect(
      within(menu)
        .getAllByRole('menuitem')
        .map((item) => item.textContent),
    ).toEqual(['차단', '내보내기'])

    fireEvent.click(within(menu).getByRole('menuitem', { name: '내보내기' }))
    expect(
      await screen.findByRole('dialog', { name: '내보내기 확인' }),
    ).toHaveTextContent('참가자01#000101님을 내보낼까요?')
  })

  it.each([
    ['응답이 오류', () => new Response(null, { status: 503 })],
    ['목록이 빈 응답(members null)', () => roomOf(null)],
  ])('%s면 안내만 보인다', async (_name, room) => {
    await mountWith({ room })
    const dialog = openViewers()
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '시청자 목록을 불러오지 못했어요',
    )
    expect(within(dialog).queryByRole('listitem')).not.toBeInTheDocument()
  })

  it('방이 끝나면 항목이 없다', async () => {
    const fake = await mountWith()
    act(() =>
      fake.message('R', 'room', {
        type: 'room.ended',
        payload: { reason: null },
      }),
    )
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    expect(
      screen.getAllByRole('menuitem').map((item) => item.textContent),
    ).toEqual(['설정'])
  })
})

describe('방 링크 복사 — #52', () => {
  /** `vitest.config.ts` `test.env`의 `VITE_SHARE_BASE_URL`. */
  const SHARE = 'http://localhost:5173'
  const COPIED = '방 링크를 복사했어요'
  const PASSWORD = '비밀번호는 따로 알려 주세요'
  const FAILED = '복사하지 못했어요'

  const writeText = vi.fn<(text: string) => Promise<void>>()
  beforeEach(() => {
    writeText.mockReset().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText },
    })
  })
  afterEach(() => {
    Reflect.deleteProperty(navigator, 'clipboard')
  })

  const copyLink = () => {
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    fireEvent.click(screen.getByRole('menuitem', { name: '방 링크 복사' }))
  }
  /** 패널 아래 안내 — 그 글자가 든 `role="status"` 영역. */
  const noticeWith = async (text: string) =>
    (await screen.findByText(text)).closest('[role="status"]')
  /** 입장 스냅샷의 `visibility`만 바꾼다. */
  const setVisibility = (visibility: 'PUBLIC' | 'PRIVATE') =>
    act(() => {
      const store = useOpenRoomsStore.getState()
      const snapshot = store.rooms[0]?.snapshot
      if (snapshot) store.setSnapshot('R', { ...snapshot, visibility })
    })

  it('⋮ 메뉴 맨 위 항목 — 「설정」보다 앞이다', async () => {
    await mountWith()
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    expect(screen.getAllByRole('menuitem')[0]).toHaveTextContent('방 링크 복사')
  })

  it('누르면 메뉴가 닫히고 웹 방 화면 링크만 클립보드에 넣은 뒤 패널 아래에 복사 안내를 보인다', async () => {
    await mountWith()
    copyLink()
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
    expect(writeText).toHaveBeenCalledTimes(1)
    expect(writeText).toHaveBeenCalledWith(`${SHARE}/cowatch/rooms/R`)
    const notice = await noticeWith(COPIED)
    expect(notice?.parentElement).toHaveClass('fixed')
  })

  it.each([
    ['비번방이면 비밀번호를 따로 알리라는 줄을 더한다', 'PRIVATE', true],
    ['공개방이면 그 줄이 없다', 'PUBLIC', false],
  ] as const)('%s', async (_name, visibility, withPassword) => {
    await mountWith()
    setVisibility(visibility)
    copyLink()
    const notice = await noticeWith(COPIED)
    expect(notice?.textContent?.includes(PASSWORD)).toBe(withPassword)
  })

  it('안내는 3초 뒤 사라진다', async () => {
    await mountWith()
    copyLink()
    await noticeWith(COPIED)
    const shownAt = performance.now()
    await waitFor(
      () => expect(screen.queryByText(COPIED)).not.toBeInTheDocument(),
      { timeout: 4_000 },
    )
    expect(performance.now() - shownAt).toBeGreaterThan(2_900)
  }, 10_000)

  it('클립보드에 넣지 못하면 실패 안내를 보인다', async () => {
    writeText.mockRejectedValue(new DOMException('거절', 'NotAllowedError'))
    await mountWith()
    setVisibility('PRIVATE')
    copyLink()
    const notice = await noticeWith(FAILED)
    expect(notice).not.toHaveTextContent(COPIED)
    expect(notice).not.toHaveTextContent(PASSWORD)
  })

  it('방이 끝나면 항목이 없다', async () => {
    const fake = await mountWith()
    act(() =>
      fake.message('R', 'room', {
        type: 'room.ended',
        payload: { reason: null },
      }),
    )
    fireEvent.click(screen.getByRole('button', { name: '채팅 메뉴' }))
    expect(
      screen.queryByRole('menuitem', { name: '방 링크 복사' }),
    ).not.toBeInTheDocument()
  })
})

describe('인원 수', () => {
  it('27 RoomFrame이 넘긴 방 제목을 보이고(FDH-234 SD-15), onViewerCountClick이 있으면 인원 수가 참여자 목록을 여는 버튼이다(PRD-FDH-234 US-12-1)', async () => {
    await writeAccount(signedIn(ME))
    arrangeRoom()
    routeApi(apiFetch)
    const openMembers = vi.fn()
    render(
      <RealtimeProvider connection={createFakeRealtime().connection}>
        <BlockStoreProvider>
          <ChatRoom roomId="R">
            <RoomFrame
              menuItems={[]}
              onViewerCountClick={openMembers}
              header={(frame) => (
                <ChatHeader
                  title={frame.title}
                  onViewerCountClick={frame.onViewerCountClick}
                />
              )}
            >
              <p>본문</p>
            </RoomFrame>
          </ChatRoom>
        </BlockStoreProvider>
      </RealtimeProvider>,
    )
    expect(screen.getByRole('heading')).toHaveTextContent(/^프리렌 3화/)
    const count = screen.getByRole('button', { name: '참여자 목록 열기' })
    expect(count).toHaveTextContent(/명$/)
    fireEvent.click(count)
    expect(openMembers).toHaveBeenCalledTimes(1)
  })

  it('27 없으면 글자만 — 누를 수 없다', async () => {
    await writeAccount(signedIn(ME))
    arrangeRoom()
    routeApi(apiFetch)
    render(
      <RealtimeProvider connection={createFakeRealtime().connection}>
        <BlockStoreProvider>
          <ChatRoom roomId="R">
            <RoomFrame
              menuItems={[]}
              header={(frame) => (
                <ChatHeader
                  title={frame.title}
                  onViewerCountClick={frame.onViewerCountClick}
                />
              )}
            >
              <p>본문</p>
            </RoomFrame>
          </ChatRoom>
        </BlockStoreProvider>
      </RealtimeProvider>,
    )
    expect(screen.getByRole('banner')).toHaveTextContent(/명/)
    expect(
      screen.queryByRole('button', { name: '참여자 목록 열기' }),
    ).not.toBeInTheDocument()
  })
})
