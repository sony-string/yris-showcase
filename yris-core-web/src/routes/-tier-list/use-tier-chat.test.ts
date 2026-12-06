import { act, renderHook } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { TierChatEvent } from '@/schemas/tier-list'
import { TIER_CHAT_MAX_MESSAGES, useTierChat } from './use-tier-chat'

function chat(id: string, sender = 'aaaa', nonce: string | null = null) {
  return {
    t: 'chat',
    id,
    sender,
    by: '구름',
    text: `글 ${id}`,
    nonce,
  } satisfies TierChatEvent
}

describe('티어표 채팅 상태', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('채팅 탭이 아니면 새 메시지를 세고, 채팅 탭을 열면 지운다', () => {
    const { result } = renderHook(() => useTierChat())

    act(() => result.current.receive(chat('1')))
    act(() => result.current.receive(chat('2')))
    expect(result.current.unread).toBe(2)

    act(() => result.current.setTab('chat'))
    expect(result.current.unread).toBe(0)

    act(() => result.current.receive(chat('3')))
    expect(result.current.unread).toBe(0)
    expect(result.current.messages.map((m) => m.id)).toEqual(['1', '2', '3'])
  })

  it('목록은 상한을 넘으면 오래된 것부터 버린다', () => {
    const { result } = renderHook(() => useTierChat())

    act(() => {
      for (let i = 0; i <= TIER_CHAT_MAX_MESSAGES; i += 1) {
        result.current.receive(chat(String(i)))
      }
    })

    expect(result.current.messages).toHaveLength(TIER_CHAT_MAX_MESSAGES)
    expect(result.current.messages[0].id).toBe('1')
  })

  it('보낸 글은 내 글로 표시하고 새 메시지로 세지 않는다', () => {
    const { result } = renderHook(() => useTierChat())
    const send = vi.fn(() => true)

    act(() => {
      expect(result.current.send('안녕', send)).toBe(true)
    })
    const [text, nonce] = send.mock.calls[0] as unknown as [string, string]
    expect(text).toBe('안녕')

    act(() => result.current.receive(chat('1', 'mine', nonce)))

    expect(result.current.messages[0].isMine).toBe(true)
    expect(result.current.unread).toBe(0)
  })

  it('보내지 못하면 실패를 알리고, 거절되면 슬러그에 맞는 오류다', () => {
    const { result } = renderHook(() => useTierChat())

    act(() => {
      expect(result.current.send('안녕', () => false)).toBe(false)
    })
    expect(result.current.error).toBe('failed')

    act(() => result.current.reject('chat-rate-limited'))
    expect(result.current.error).toBe('rateLimited')

    act(() => {
      result.current.send('다시', () => true)
    })
    expect(result.current.error).toBeNull()
  })

  it('차단하면 그 사람의 글이 사라지고 다시 열어도 유지되며, 모두 해제하면 돌아온다', () => {
    const first = renderHook(() => useTierChat())
    act(() => first.result.current.receive(chat('1', 'aaaa')))
    act(() => first.result.current.receive(chat('2', 'bbbb')))

    act(() => first.result.current.block('aaaa'))

    expect(first.result.current.messages.map((m) => m.id)).toEqual(['2'])
    expect(first.result.current.blockedCount).toBe(1)

    const second = renderHook(() => useTierChat())
    expect(second.result.current.blockedCount).toBe(1)
    act(() => second.result.current.receive(chat('3', 'aaaa')))
    expect(second.result.current.messages).toEqual([])
    expect(second.result.current.unread).toBe(0)

    act(() => first.result.current.unblockAll())
    expect(first.result.current.messages.map((m) => m.id)).toEqual(['1', '2'])
  })
})
