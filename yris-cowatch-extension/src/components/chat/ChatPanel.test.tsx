import { act, fireEvent, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { BASE_MS, ME, input, log, mountChat, wire } from '@/test/chat-panel'

/** SPEC-FDH-237-chat-ui §4 C 케이스 26~34 · 36~37 — P01 본문에 든 채팅 화면. */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllEnvs()
  apiFetch.mockReset()
})

const mount = () => mountChat(apiFetch)

describe('채팅 화면', () => {
  it('입장 — ready 뒤 최근 50개를 그리고 보낸 글은 SEND와 함께 바로 보인다', async () => {
    const fake = await mount()
    act(() =>
      fake.message('R', 'chat', [
        wire(1, 'U1', '미나', '이 장면 진짜 소름 돋는다'),
      ]),
    )
    expect(
      within(log()).getByText('이 장면 진짜 소름 돋는다'),
    ).toBeInTheDocument()

    await userEvent.type(input(), '엔딩곡 좋다{Enter}')
    expect(fake.sent).toEqual([
      {
        roomId: 'R',
        domain: 'chat',
        body: { text: '엔딩곡 좋다' },
        requestId: expect.stringMatching(/^[A-Za-z0-9]{8}$/),
      },
    ])
    expect(input()).toHaveValue('')
    expect(within(log()).getByText('엔딩곡 좋다')).toBeInTheDocument()
    // 확정 전 내 행 닉네임은 스냅샷 참여자 목록의 내 줄
    expect(within(log()).getByText('하늘')).toBeInTheDocument()
  })

  it('3초 안에 확정되지 않으면 「전송 실패」, 에코가 오면 사라진다', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'Date'] })
    vi.setSystemTime(BASE_MS)
    const fake = await mount()
    await userEvent.type(input(), 'hi{Enter}')
    act(() => vi.advanceTimersByTime(3000))
    expect(screen.getByText('전송 실패')).toBeInTheDocument()
    const requestId = fake.sent[0]?.requestId
    act(() =>
      fake.message('R', 'chat', [wire(9, ME, '하늘', 'hi', { c: requestId })]),
    )
    expect(screen.queryByText('전송 실패')).not.toBeInTheDocument()
  })

  it('26 본문은 텍스트로만 그린다', async () => {
    const fake = await mount()
    act(() => fake.message('R', 'chat', [wire(1, 'U1', '미나', '<b>굵게</b>')]))
    expect(within(log()).getByText('<b>굵게</b>')).toBeInTheDocument()
    expect(log().querySelector('b')).toBeNull()
  })

  it('27~29 입력창 붙여넣기·드래그 앤 드롭·복사·잘라내기를 막는다', async () => {
    await mount()
    const field = input()
    expect(fireEvent.paste(field)).toBe(false)
    expect(fireEvent.drop(field)).toBe(false)
    expect(fireEvent.copy(field)).toBe(false)
    expect(fireEvent.cut(field)).toBe(false)
    for (const inputType of [
      'insertFromPaste',
      'insertFromDrop',
      'deleteByCut',
    ]) {
      const event = new InputEvent('beforeinput', {
        inputType,
        cancelable: true,
        bubbles: true,
      })
      field.dispatchEvent(event)
      expect(event.defaultPrevented).toBe(true)
    }
    const typing = new InputEvent('beforeinput', {
      inputType: 'insertText',
      cancelable: true,
    })
    field.dispatchEvent(typing)
    expect(typing.defaultPrevented).toBe(false)
  })

  it('30 목록 복사는 막지 않는다', async () => {
    const fake = await mount()
    act(() => fake.message('R', 'chat', [wire(1, 'U1', '미나', '복사해 가')]))
    expect(fireEvent.copy(within(log()).getByText('복사해 가'))).toBe(true)
  })

  it('31 한글 조합 중 Enter는 보내지 않는다', async () => {
    const fake = await mount()
    fireEvent.change(input(), { target: { value: '안녕' } })
    expect(
      fireEvent.keyDown(input(), { key: 'Enter', isComposing: true }),
    ).toBe(false)
    expect(fake.sent).toEqual([])
    await userEvent.type(input(), '{Enter}')
    expect(fake.sent).toHaveLength(1)
  })

  it('32 맨 아래면 따라 내려가고, 위를 읽는 중이면 그대로', async () => {
    const fake = await mount()
    const scroller = log().parentElement as HTMLElement
    Object.defineProperty(scroller, 'scrollHeight', {
      configurable: true,
      value: 1000,
    })
    Object.defineProperty(scroller, 'clientHeight', {
      configurable: true,
      value: 300,
    })
    act(() => fake.message('R', 'chat', [wire(1, 'U1', '미나', 'a')]))
    expect(scroller.scrollTop).toBe(1000)

    scroller.scrollTop = 100
    fireEvent.scroll(scroller)
    act(() => fake.message('R', 'chat', [wire(2, 'U1', '미나', 'b')]))
    expect(scroller.scrollTop).toBe(100)
  })

  it('33·23 방이 끝나면 알림 줄 한 번, 입력창 잠김', async () => {
    const fake = await mount()
    const ended = {
      eventId: 'e9',
      type: 'room.ended',
      payload: { reason: null },
    }
    act(() => fake.message('R', 'room', ended))
    act(() => fake.message('R', 'room', ended))
    expect(within(log()).getAllByText('방이 종료됐어요')).toHaveLength(1)
    const locked = screen.getByRole('textbox')
    expect(locked).toBeDisabled()
    expect(locked).toHaveAttribute('placeholder', '종료된 방이에요')
    expect(screen.getByRole('button', { name: '보내기' })).toBeDisabled()
  })

  it('34 사유는 입력창 아래 한 줄 — 사전 판정과 서버 거부 모두', async () => {
    const fake = await mount()
    fireEvent.change(input(), { target: { value: '가'.repeat(201) } })
    fireEvent.submit(input().closest('form') as HTMLFormElement)
    expect(screen.getByText('200자까지만 보낼 수 있어요')).toBeInTheDocument()
    expect(input()).toHaveValue('가'.repeat(201))
    expect(fake.sent).toEqual([])

    fireEvent.change(input(), { target: { value: 'ok' } })
    expect(
      screen.queryByText('200자까지만 보낼 수 있어요'),
    ).not.toBeInTheDocument()
    fireEvent.submit(input().closest('form') as HTMLFormElement)
    act(() =>
      fake.error('R', 'chat', {
        type: 'chat-invalid-request',
        requestId: fake.sent[0]?.requestId,
      }),
    )
    expect(
      screen.getByText('보내지 못했어요. 다시 보내 주세요'),
    ).toBeInTheDocument()
    expect(within(log()).queryByText('ok')).not.toBeInTheDocument()
  })

  it.each([
    ['room-ended', '방이 끝나서 보내지 못했어요'],
    ['room-not-found', '방을 찾을 수 없어 보내지 못했어요'],
    ['not-a-member', '방에 입장하지 못했어요'],
    ['kicked', '방장이 이 방에서 내보냈어요'],
  ])(
    '45 권한 거부(%s) — 보낸 줄을 빼고 입력창 아래 사유, 재전송하지 않는다(PRD-FDH-237 US-7.2)',
    async (type, reason) => {
      vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'Date'] })
      vi.setSystemTime(BASE_MS)
      const fake = await mount()
      await userEvent.type(input(), 'ok{Enter}')
      act(() =>
        fake.error('R', 'chat', { type, requestId: fake.sent[0]?.requestId }),
      )
      expect(screen.getByText(reason)).toBeInTheDocument()
      expect(within(log()).queryByText('ok')).not.toBeInTheDocument()
      act(() => vi.advanceTimersByTime(10_000))
      expect(fake.sent).toHaveLength(1)
    },
  )

  it('방장 변경 알림 줄', async () => {
    const fake = await mount()
    act(() =>
      fake.message('R', 'room', {
        eventId: 'e1',
        type: 'room.host-changed',
        payload: {
          host: { userId: 'U1', nickname: '미나', nicknameCode: '004821' },
          hostVersion: 2,
        },
      }),
    )
    expect(
      within(log()).getByText('방장이 미나 님으로 바뀌었어요'),
    ).toBeInTheDocument()
  })
})

describe('방장 왕관', () => {
  /** 그 닉네임 행의 왕관(없으면 null). */
  const crownOf = (nickname: string) =>
    within(
      within(log()).getAllByText(nickname)[0]?.closest('div') as HTMLElement,
    ).queryByRole('img', { name: '방장' })

  it('방장 행 닉네임 앞에 왕관 — 올리면 「방장」, 방장이 바뀌면 따라 옮긴다', async () => {
    const fake = await mountChat(apiFetch, {}, { host: 'U1' })
    act(() =>
      fake.message('R', 'chat', [
        wire(1, 'U1', '미나', '안녕'),
        wire(2, 'U2', '준호', '반가워'),
      ]),
    )
    expect(crownOf('미나')).toHaveAttribute('title', '방장')
    expect(
      crownOf('미나')?.compareDocumentPosition(
        within(log()).getByRole('button', { name: '미나' }),
      ),
    ).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
    expect(crownOf('준호')).toBeNull()

    act(() =>
      fake.message('R', 'room', {
        eventId: 'e1',
        type: 'room.host-changed',
        payload: {
          host: { userId: 'U2', nickname: '준호', nicknameCode: '000173' },
          hostVersion: 2,
        },
      }),
    )
    expect(crownOf('미나')).toBeNull()
    expect(crownOf('준호')).toBeInTheDocument()
  })

  it('내가 방장이면 내 행에도 왕관 — 확정 전 행 포함', async () => {
    await mountChat(apiFetch, {}, { host: ME })
    await userEvent.type(input(), '내 글{Enter}')
    expect(crownOf('하늘')).toBeInTheDocument()
  })
})

describe('메시지 메뉴', () => {
  it('36 남의 닉네임만 누를 수 있다 — 내 닉네임·알림 줄은 없음', async () => {
    const fake = await mount()
    act(() =>
      fake.message('R', 'chat', [
        wire(1, 'U1', '미나', 'a'),
        wire(2, ME, '하늘', 'b'),
      ]),
    )
    expect(
      within(log()).getByRole('button', { name: '미나' }),
    ).toBeInTheDocument()
    expect(
      within(log()).queryByRole('button', { name: '하늘' }),
    ).not.toBeInTheDocument()
    fireEvent.click(within(log()).getByText('하늘'))
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
    // 「•••」도 남의 행에만 — 하나뿐이어야 getByRole이 통과한다
    fireEvent.click(screen.getByRole('button', { name: '더 보기' }))
    expect(screen.getByRole('menu')).toBeInTheDocument()
  })

  it('「프로필」 항목은 기본으로 가려져 있다 — VITE_PROFILE_MENU_ENABLED가 true일 때만 보인다', async () => {
    const fake = await mount()
    act(() => fake.message('R', 'chat', [wire(1, 'U2', '준호', 'a')]))
    fireEvent.click(within(log()).getByRole('button', { name: '준호' }))
    expect(
      screen.getAllByRole('menuitem').map((item) => item.textContent),
    ).toEqual(['신고', '차단'])
  })

  it('39 「프로필」은 자리만 — 누르면 메뉴만 닫힌다', async () => {
    vi.stubEnv('VITE_PROFILE_MENU_ENABLED', 'true')
    const fake = await mount()
    act(() => fake.message('R', 'chat', [wire(1, 'U2', '준호', 'a')]))
    fireEvent.click(within(log()).getByRole('button', { name: '준호' }))
    fireEvent.click(screen.getByRole('menuitem', { name: '프로필' }))
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(fake.sent).toEqual([])
  })

  it('37 프로필 메뉴 — 머리 닉네임·코드, 바깥 누름·Esc로 닫힘', async () => {
    const fake = await mount()
    act(() => fake.message('R', 'chat', [wire(1, 'U1', '준호', 'a')]))
    fireEvent.click(within(log()).getByRole('button', { name: '준호' }))
    const menu = screen.getByRole('menu')
    expect(within(menu).getByText('준호')).toBeInTheDocument()
    expect(within(menu).getByText('#000173')).toBeInTheDocument()
    fireEvent.pointerDown(document.body)
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()

    fireEvent.click(within(log()).getByRole('button', { name: '준호' }))
    fireEvent.keyDown(document, { key: 'Escape' })
    expect(screen.queryByRole('menu')).not.toBeInTheDocument()
  })

  it('37 아래 공간이 모자라면 위로 연다', async () => {
    const fake = await mount()
    act(() => fake.message('R', 'chat', [wire(1, 'U1', '준호', 'a')]))
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(
      function (this: HTMLElement) {
        const bottom = this.hasAttribute('data-chat-scroll')
          ? 500
          : this.hasAttribute('data-chat-menu')
            ? 640
            : 0
        return { bottom } as DOMRect
      },
    )
    fireEvent.click(within(log()).getByRole('button', { name: '준호' }))
    expect(screen.getByRole('menu')).toHaveClass('bottom-full')
  })
})
