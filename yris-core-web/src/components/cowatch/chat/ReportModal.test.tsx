import { act, fireEvent, screen, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { MessageTime } from '@/lib/cowatch/chat/chat-codec'
import { useOpenRoomsStore } from '@/stores/open-rooms-store'
import {
  BASE_MS,
  becomeReady,
  callsTo,
  deferred,
  log,
  mid,
  mountChat,
  wire,
  type ChatRoutes,
} from '@/test/cowatch/chat-panel'
import { roomSnapshot } from '@/test/cowatch/render-panel'

/** SPEC-FDH-239-report-ui §4 C 케이스 28~31 · 35 — 메시지 메뉴에서 여는 신고 모달. */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/cowatch/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.restoreAllMocks()
  apiFetch.mockReset()
})

async function mountWith(routes: ChatRoutes = {}, text = '이거 스포 아님?') {
  const fake = await mountChat(apiFetch, routes)
  act(() =>
    fake.message('R', 'chat', [
      wire(1, 'U1', '미나', text),
      wire(2, 'U2', '준호', '다른 메시지'),
    ]),
  )
  return fake
}

/** 미나 행의 「•••」 → 「신고」. */
function openFromMore() {
  const row = within(log()).getByText('미나').parentElement as HTMLElement
  fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
  fireEvent.click(screen.getByRole('menuitem', { name: '신고' }))
  return screen.getByRole('dialog', { name: '메시지 신고' })
}

const button = (dialog: HTMLElement, name: string) =>
  within(dialog).getByRole('button', { name })

/** 비동기 응답이 반영될 때까지. */
const settle = () => act(async () => {})

describe('신고 모달', () => {
  it('28 더보기 메뉴로 열기 — 대상 상자에 닉네임·태그·시:분·본문', async () => {
    await mountWith()
    const dialog = openFromMore()
    expect(within(dialog).getByText('미나')).toBeInTheDocument()
    expect(within(dialog).getByText('#000173')).toBeInTheDocument()
    expect(
      within(dialog).getByText(MessageTime.hhmm(BASE_MS + 1000, 'ko')),
    ).toBeInTheDocument()
    expect(within(dialog).getByText('이거 스포 아님?')).toBeInTheDocument()
    // 첫 포커스는 첫 사유
    expect(
      within(dialog).getByRole('radio', { name: '욕설/분쟁' }),
    ).toHaveFocus()
  })

  it('29 프로필 메뉴로 열기 — 그 행이 대상', async () => {
    await mountWith()
    fireEvent.click(within(log()).getByRole('button', { name: '준호' }))
    fireEvent.click(screen.getByRole('menuitem', { name: '신고' }))
    const dialog = screen.getByRole('dialog', { name: '메시지 신고' })
    expect(within(dialog).getByText('다른 메시지')).toBeInTheDocument()
    expect(
      within(dialog).queryByText('이거 스포 아님?'),
    ).not.toBeInTheDocument()
  })

  it('30 사유 · 기타 입력란 · 카운터 — 제출 흐림/켜짐', async () => {
    await mountWith()
    const dialog = openFromMore()
    expect(button(dialog, '신고')).toBeDisabled()

    fireEvent.click(within(dialog).getByRole('radio', { name: '스포일러' }))
    expect(button(dialog, '신고')).toBeEnabled()
    expect(within(dialog).queryByRole('textbox')).not.toBeInTheDocument()

    fireEvent.click(within(dialog).getByRole('radio', { name: '기타' }))
    const other = within(dialog).getByRole('textbox', {
      name: '어떤 점이 문제였는지 적어 주세요',
    })
    expect(button(dialog, '신고')).toBeDisabled()
    expect(within(dialog).getByText('0/200')).toBeInTheDocument()

    fireEvent.change(other, { target: { value: '계속 시비' } })
    expect(within(dialog).getByText('5/200')).toBeInTheDocument()
    expect(button(dialog, '신고')).toBeEnabled()

    fireEvent.change(other, { target: { value: '가'.repeat(201) } })
    expect(within(dialog).getByText('201/200')).toHaveClass('text-brand-coral')
    expect(button(dialog, '신고')).toBeDisabled()
  })

  it('31 제출 중 → 완료 · 차단 묻기 → 차단 중 → 가득 참 · 실패', async () => {
    const report = deferred()
    const block = deferred()
    await mountWith({
      report: () => report.promise,
      block: () => block.promise,
    })
    const dialog = openFromMore()
    fireEvent.click(within(dialog).getByRole('radio', { name: '도배' }))
    fireEvent.click(button(dialog, '신고'))
    expect(button(dialog, '신고 중…')).toBeDisabled()

    report.resolve(new Response(null, { status: 200 }))
    await settle()
    expect(within(dialog).getByText('신고했어요')).toBeInTheDocument()
    expect(
      within(dialog).getByText('미나 님을 차단할까요?'),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        '차단하면 이 사용자의 메시지가 더 이상 보이지 않아요. 상대에게는 알리지 않아요.',
      ),
    ).toBeInTheDocument()

    fireEvent.click(button(dialog, '차단'))
    expect(button(dialog, '차단 중…')).toBeDisabled()
    block.resolve(new Response(null, { status: 409 }))
    await settle()
    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      '차단 목록이 가득 찼어요. 지금은 더 차단할 수 없어요.',
    )
    // 가득 참이면 「닫기」만
    expect(within(dialog).queryByRole('button', { name: '차단' })).toBeNull()
  })

  it('31 차단 실패면 안내 뒤 다시 누를 수 있다', async () => {
    const blocks = [new Response(null, { status: 503 })]
    await mountWith({ block: () => blocks.shift() ?? new Response(null) })
    const dialog = openFromMore()
    fireEvent.click(within(dialog).getByRole('radio', { name: '광고' }))
    fireEvent.click(button(dialog, '신고'))
    await settle()

    fireEvent.click(button(dialog, '차단'))
    await settle()
    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      '차단하지 못했어요. 연결을 확인하고 다시 눌러 주세요.',
    )
    fireEvent.click(button(dialog, '차단'))
    expect(callsTo(apiFetch, '/v1/blocked-users/U1', 'PUT')).toBe(2)
  })

  it('31 신고 실패 — 모달 안 안내, 다시 제출', async () => {
    const replies = [
      new Response(null, { status: 503 }),
      new Response(null, { status: 200 }),
    ]
    await mountWith({ report: () => replies.shift() ?? new Response(null) })
    const dialog = openFromMore()
    fireEvent.click(within(dialog).getByRole('radio', { name: '욕설/분쟁' }))
    fireEvent.click(button(dialog, '신고'))
    await settle()
    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      '신고하지 못했어요. 연결을 확인하고 다시 눌러 주세요.',
    )
    fireEvent.click(button(dialog, '신고'))
    await settle()
    expect(within(dialog).getByText('신고했어요')).toBeInTheDocument()
  })

  it('31 신고한 메시지는 메뉴에 「신고함」(누를 수 없음)', async () => {
    await mountWith()
    const dialog = openFromMore()
    fireEvent.click(within(dialog).getByRole('radio', { name: '욕설/분쟁' }))
    fireEvent.click(button(dialog, '신고'))
    await settle()
    fireEvent.click(button(dialog, '닫기'))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()

    const row = within(log()).getByText('미나').parentElement as HTMLElement
    fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
    expect(screen.getByRole('menuitem', { name: '신고함' })).toBeDisabled()
  })

  it('31 「신고함」은 방을 옮겼다 돌아와도 남는다(PRD-FDH-239 US-2-5)', async () => {
    const fake = await mountChat(apiFetch, {
      messages: (roomId) =>
        Response.json({
          messages:
            roomId === 'R'
              ? [
                  {
                    messageId: mid(1),
                    sender: {
                      userId: 'U1',
                      nickname: '미나',
                      nicknameCode: '000173',
                    },
                    text: '이거 스포 아님?',
                    requestId: null,
                    moderation: 'clean',
                  },
                ]
              : [],
        }),
    })
    const dialog = openFromMore()
    fireEvent.click(within(dialog).getByRole('radio', { name: '스포일러' }))
    fireEvent.click(button(dialog, '신고'))
    await settle()
    fireEvent.click(button(dialog, '닫기'))

    act(() => {
      const rooms = useOpenRoomsStore.getState()
      rooms.show('Y')
      rooms.setSnapshot('Y', roomSnapshot('Y', '다른 방', 2))
    })
    await becomeReady(apiFetch, fake, 'Y')
    act(() => useOpenRoomsStore.getState().show('R'))
    const row = (await within(log()).findByText('미나'))
      .parentElement as HTMLElement
    fireEvent.click(within(row).getByRole('button', { name: '더 보기' }))
    expect(screen.getByRole('menuitem', { name: '신고함' })).toBeDisabled()
  })

  it('35 대상 본문은 텍스트로만 그린다', async () => {
    await mountWith({}, '<b>굵게</b>')
    const dialog = openFromMore()
    expect(within(dialog).getByText('<b>굵게</b>')).toBeInTheDocument()
    expect(dialog.querySelector('p b')).toBeNull()
  })
})
