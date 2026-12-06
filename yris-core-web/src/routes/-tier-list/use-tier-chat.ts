import { useMemo, useRef, useState } from 'react'
import { readStored, STORAGE_KEYS, writeStored } from '@/lib/storage'
import type { TierChatEvent } from '@/schemas/tier-list'

/** 화면에 남기는 메시지 수 — 넘으면 오래된 것부터 버린다. 지난 대화를 다시 받을 길은 없다. */
export const TIER_CHAT_MAX_MESSAGES = 200

/** 차단 목록 상한 — 저장 칸이 끝없이 늘지 않게 오래된 것부터 버린다. */
const MAX_BLOCKS = 500

export type TierPanelTab = 'tray' | 'chat'
export type TierChatError = 'rateLimited' | 'failed'

export interface TierChatMessage {
  id: string
  sender: string
  by: string | null
  text: string
  isMine: boolean
}

function readBlocks(): string[] {
  try {
    const stored: unknown = JSON.parse(
      readStored(STORAGE_KEYS.tierChatBlocks) ?? '[]',
    )
    return Array.isArray(stored)
      ? stored.filter((value) => typeof value === 'string')
      : []
  } catch {
    return []
  }
}

/**
 * 티어표 채팅 상태 — 연결된 뒤 받은 메시지만 메모리에 둔다. 차단은 서버 몰래 이 브라우저에서만 걸러 낸다(`sender`는
 * 재접속해도 같다). 받은 글이 내 글인지는 보낼 때 실은 `nonce`로 안다.
 */
export function useTierChat() {
  const [received, setReceived] = useState<readonly TierChatMessage[]>([])
  const [tab, setTabState] = useState<TierPanelTab>('tray')
  const [unread, setUnread] = useState(0)
  const [error, setError] = useState<TierChatError | null>(null)
  const [blocks, setBlocks] = useState(readBlocks)
  const noncesRef = useRef(new Set<string>())
  const sentCountRef = useRef(0)
  const messages = useMemo(
    () => received.filter((message) => !blocks.includes(message.sender)),
    [received, blocks],
  )

  function setTab(next: TierPanelTab) {
    setTabState(next)
    if (next === 'chat') setUnread(0)
  }

  function saveBlocks(next: string[]) {
    setBlocks(next)
    writeStored(STORAGE_KEYS.tierChatBlocks, JSON.stringify(next))
  }

  function receive(event: TierChatEvent) {
    const isMine = noncesRef.current.delete(event.nonce ?? '')
    setReceived((current) =>
      [
        ...current,
        {
          id: event.id,
          sender: event.sender,
          by: event.by ?? null,
          text: event.text,
          isMine,
        },
      ].slice(-TIER_CHAT_MAX_MESSAGES),
    )
    if (tab !== 'chat' && !isMine && !blocks.includes(event.sender)) {
      setUnread((count) => count + 1)
    }
  }

  function send(
    text: string,
    transport: (text: string, nonce: string) => boolean,
  ): boolean {
    sentCountRef.current += 1
    const nonce = `${Date.now().toString(36)}-${sentCountRef.current}`
    noncesRef.current.add(nonce)
    const isSent = transport(text, nonce)
    if (!isSent) noncesRef.current.delete(nonce)
    setError(isSent ? null : 'failed')
    return isSent
  }

  return {
    messages,
    tab,
    setTab,
    unread,
    error,
    blockedCount: blocks.length,
    receive,
    send,
    reject: (type: string) =>
      setError(type === 'chat-rate-limited' ? 'rateLimited' : 'failed'),
    block: (sender: string) =>
      saveBlocks([...blocks, sender].slice(-MAX_BLOCKS)),
    unblockAll: () => saveBlocks([]),
  }
}

export type TierChat = ReturnType<typeof useTierChat>
