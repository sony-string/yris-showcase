import { act, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/lib/i18n'
import { log, mid, mountChat, wire } from '@/test/cowatch/chat-panel'

/** SPEC-FDH-237-join-ui §4 케이스 1~4·17 — 채팅 목록의 입장 알림 줄. */

const apiFetch = vi.hoisted(() => vi.fn())
vi.mock('@/lib/cowatch/api-fetch', () => ({ apiFetch }))

afterEach(() => {
  vi.restoreAllMocks()
  apiFetch.mockReset()
})

/** 실시간 입장 원소 — 본문 없이 `t: "join"`. */
const joinWire = (n: number, user: string, nick?: string) => ({
  i: mid(n),
  u: user,
  ...(nick ? { n: nick, k: '000173' } : {}),
  t: 'join',
})

const restItem = (
  n: number,
  userId: string,
  nickname: string,
  text: string | null,
  kind: string | null = null,
) => ({
  messageId: mid(n),
  sender: { userId, nickname, nicknameCode: '000173' },
  text,
  requestId: null,
  moderation: null,
  kind,
})

const lines = () =>
  Array.from(log().children).map((el) => el.textContent?.trim())

describe('입장 알림 줄', () => {
  it('1 실시간 입장 원소면 목록 끝에 「미르 님이 들어왔어요」', async () => {
    const fake = await mountChat(apiFetch)
    act(() => fake.message('R', 'chat', [wire(1, 'U1', '준호', '안녕')]))
    act(() => fake.message('R', 'chat', [joinWire(2, 'U2', '미르')]))
    expect(lines().at(-1)).toBe('미르 님이 들어왔어요')
  })

  it('2 REST 입장 항목(text null)도 같은 줄로 시간순 자리에 그린다', async () => {
    await mountChat(apiFetch, {
      messages: () =>
        Response.json({
          messages: [
            restItem(1, 'U1', '준호', '먼저'),
            restItem(2, 'U2', '미르', null, 'join'),
            restItem(3, 'U2', '미르', '안녕하세요'),
          ],
        }),
    })
    await waitFor(() => expect(lines()).toHaveLength(3))
    expect(lines()[1]).toBe('미르 님이 들어왔어요')
  })

  it('3 입장 줄에는 더보기·닉네임 누름이 없다', async () => {
    const fake = await mountChat(apiFetch)
    act(() => fake.message('R', 'chat', [joinWire(1, 'U2', '미르')]))
    expect(within(log()).queryByRole('button')).not.toBeInTheDocument()
  })

  it('4 차단한 사람의 입장 줄은 그리지 않는다', async () => {
    const fake = await mountChat(apiFetch, {
      blocked: () => Response.json({ userIds: ['U9'] }),
    })
    act(() =>
      fake.message('R', 'chat', [
        joinWire(1, 'U9', '가림'),
        joinWire(2, 'U2', '미르'),
      ]),
    )
    expect(lines()).toEqual(['미르 님이 들어왔어요'])
  })

  it('17 영어 문구, 닉네임이 없으면 「알 수 없음」', async () => {
    const fake = await mountChat(apiFetch)
    act(() => fake.message('R', 'chat', [joinWire(1, 'U2')]))
    expect(lines()).toEqual(['알 수 없음 님이 들어왔어요'])
    await act(() => i18n.changeLanguage('en'))
    act(() => fake.message('R', 'chat', [joinWire(2, 'U3', 'Mir')]))
    expect(screen.getByText('Mir').closest('p')).toHaveTextContent('Mir joined')
  })
})
