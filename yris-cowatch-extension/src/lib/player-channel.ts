import { z } from 'zod'
import { browser } from 'wxt/browser'
import type { Browser } from 'wxt/browser'
import { connectTab, type TabChannel } from '@/lib/tab-channel'
import { roomTabResponseSchema } from '@/schemas/messages'
import { useOpenRoomsStore, type OpenRoom } from '@/stores/open-rooms-store'

/**
 * 방별 플레이어 통로(SPEC-FDH-234-ext-shell §2 「방별 플레이어 통로」 · SD-22 · SD-24 · ARCH §5.6).
 *
 * 연 방 목록의 방마다 그 방 짝 넷플릭스 탭 하나와 `connectTab`으로 잇는다. FDH-233 sync-engine이
 * 받는 `PlayerChannel`의 구현체다. 칸 검사는 받는 쪽이 ARCH §5.6 스키마(ext-player)로 한다 —
 * 여기는 `type`이 문자열인지만 본다. 잠금 다시 보내기와 보이는 방 가리기는 하지 않는다(FDH-233).
 */

export interface PlayerChannel {
  send(roomId: string, msg: { type: string }): void
  onMessage(roomId: string, cb: (msg: unknown) => void): () => void
  onReady(roomId: string, cb: () => void): () => void
  openTab(roomId: string, url: string): void
}

const playerMessageSchema = z.looseObject({ type: z.string() })
type PlayerMessage = z.infer<typeof playerMessageSchema>

const PLAYER_LOST = { type: 'player/lost' } as const
const PLAYER_READY = 'player/ready'
const PLAYER_STATE = 'player/state'
/** 탭이 영상을 찾았다고 알리는 메시지(ARCH §5.6) — 받으면 못 찾음 기억을 푼다. */
const PLAYER_FOUND_TYPES: ReadonlySet<string> = new Set([
  PLAYER_READY,
  PLAYER_STATE,
])
const ROOMS_BY_TAB_KEY = 'rooms.byTab'

interface RoomLink {
  /** 마지막으로 찾은 짝 탭. `undefined`는 아직 찾는 중. */
  tabId: number | null | undefined
  channel: TabChannel<PlayerMessage, { type: string }> | null
  /** 늦게 끝난 찾기를 버리는 표식. */
  lookup: number
  /**
   * 지금 못 찾음인가 — 통로 끊김·짝 없음으로 넣었거나 탭이 `player/lost`를 보냈다. 탭의 찾음
   * 알림(`player/ready`·`player/state`)이 오면 풀린다. 켜져 있으면 끊김 lost를 다시 넣지 않는다.
   */
  lost: boolean
  /** 이 탭에서 영상을 한 번이라도 찾았는가(`player/state`). 짝 탭이 바뀌면 지운다. */
  played: boolean
}

const links = new Map<string, RoomLink>()
const messageSubscribers = new Map<string, Set<(msg: unknown) => void>>()
const readySubscribers = new Map<string, Set<() => void>>()

function subscribe<T>(
  map: Map<string, Set<T>>,
  roomId: string,
  cb: T,
): () => void {
  const set = map.get(roomId) ?? new Set<T>()
  set.add(cb)
  map.set(roomId, set)
  return () => {
    map.get(roomId)?.delete(cb)
  }
}

function deliver(roomId: string, msg: unknown): void {
  for (const cb of [...(messageSubscribers.get(roomId) ?? [])]) cb(msg)
}

function markLost(roomId: string, link: RoomLink): void {
  if (link.lost) return
  link.lost = true
  deliver(roomId, PLAYER_LOST)
}

async function findPairedTab(roomId: string): Promise<number | null> {
  try {
    const response: unknown = await browser.runtime.sendMessage({
      type: 'room/tab',
      roomId,
    })
    const parsed = roomTabResponseSchema.safeParse(response ?? null)
    return parsed.success ? (parsed.data?.tabId ?? null) : null
  } catch {
    // 처리기가 없거나(ext-handoff 전) 백그라운드가 답하지 못함 — 짝 탭 없음과 같다.
    return null
  }
}

function connectRoom(roomId: string, link: RoomLink, tabId: number): void {
  const channel = connectTab<PlayerMessage, { type: string }>(
    tabId,
    playerMessageSchema,
  )
  link.channel = channel
  channel.onMessage((message) => {
    // 못 찾음 기억 — 이어진 탭이 직접 보낸 lost(예: 넷플릭스 홈이라 영상 없음)도 기억해야 늦게
    // 구독한 쪽이 받는다. 찾음 알림(ready·state)이 오면 푼다. 이어지기만 해서는 풀지 않는다.
    if (message.type === PLAYER_LOST.type) link.lost = true
    else if (PLAYER_FOUND_TYPES.has(message.type)) link.lost = false
    if (message.type === PLAYER_STATE) link.played = true
    if (message.type === PLAYER_READY) {
      for (const cb of [...(readySubscribers.get(roomId) ?? [])]) cb()
      return
    }
    deliver(roomId, message)
  })
  channel.onDisconnect((reason) => {
    // 같은 탭 새로 읽기는 다시 이어지기를 기다린다. 백그라운드가 대신 알리지 않는다(ARCH §5.6).
    if (reason !== 'disconnected') markLost(roomId, link)
  })
}

/** 그 방 짝 탭을 다시 찾고, 바뀌었으면 옛 통로를 닫고 새 탭에 잇는다. */
async function relink(roomId: string): Promise<void> {
  const link = links.get(roomId)
  if (!link) return
  const lookup = ++link.lookup
  const tabId = await findPairedTab(roomId)
  if (links.get(roomId) !== link || link.lookup !== lookup) return
  if (tabId === link.tabId) return

  link.channel?.close()
  link.channel = null
  link.tabId = tabId
  link.played = false
  if (tabId === null) {
    markLost(roomId, link)
    return
  }
  connectRoom(roomId, link, tabId)
}

function forget(roomId: string): void {
  links.get(roomId)?.channel?.close()
  links.delete(roomId)
  messageSubscribers.delete(roomId)
  readySubscribers.delete(roomId)
}

/** 연 방 목록을 따라 통로를 열고 닫는다. `closed`인 방도 목록에 있는 동안은 둔다. */
function syncRooms(rooms: OpenRoom[]): void {
  const roomIds = new Set(rooms.map((room) => room.roomId))
  for (const roomId of [...links.keys()]) {
    if (!roomIds.has(roomId)) forget(roomId)
  }
  for (const roomId of roomIds) {
    if (links.has(roomId)) continue
    links.set(roomId, {
      tabId: undefined,
      channel: null,
      lookup: 0,
      lost: false,
      played: false,
    })
    void relink(roomId)
  }
}

export const playerChannel: PlayerChannel = {
  send(roomId, msg) {
    // 이어져 있지 않으면 버린다 — TabChannel이 이어진 동안만 보낸다.
    links.get(roomId)?.channel?.send(msg)
  },
  onMessage(roomId, cb) {
    const unsubscribe = subscribe(messageSubscribers, roomId, cb)
    // 늦게 구독한 쪽도 지금 못 찾음 상태를 알게 그 구독자에게만 1회 준다. 이미 받던 구독자는
    // 다시 받지 않는다. 구독을 마친 뒤(마이크로태스크) 아직 구독 중이고 여전히 못 찾음일 때만 준다.
    if (links.get(roomId)?.lost) {
      queueMicrotask(() => {
        const stillSubscribed = messageSubscribers.get(roomId)?.has(cb)
        if (stillSubscribed && links.get(roomId)?.lost) cb(PLAYER_LOST)
      })
    }
    return unsubscribe
  },
  onReady: (roomId, cb) => subscribe(readySubscribers, roomId, cb),
  openTab(roomId, url) {
    // 회차 열기는 탭 메시지가 아니라 백그라운드 요청이다(LD-11). 처리기는 ext-handoff.
    void Promise.resolve(
      browser.runtime.sendMessage({ type: 'room/open-tab', roomId, url }),
    ).catch(() => {})
  },
}

/** 그 방 짝 탭에서 영상을 한 번이라도 찾았는가 — 재생 화면을 떠나면 방을 나가는 판정(`leave-player.ts`). */
export function hasPlayed(roomId: string): boolean {
  return links.get(roomId)?.played ?? false
}

/**
 * 패널이 열려 있는 동안 통로 관리를 띄운다(`PanelShell`이 부른다). 방이 목록에 들어올 때와
 * `rooms.byTab` 변경 이벤트 때 짝 탭을 다시 찾는다. 돌려준 함수로 모두 닫는다.
 */
export function startPlayerChannel(): () => void {
  syncRooms(useOpenRoomsStore.getState().rooms)
  const unsubscribeRooms = useOpenRoomsStore.subscribe((state, previous) => {
    if (state.rooms !== previous.rooms) syncRooms(state.rooms)
  })
  const handlePairsChanged = (changes: {
    [key: string]: Browser.storage.StorageChange
  }) => {
    if (!(ROOMS_BY_TAB_KEY in changes)) return
    for (const roomId of links.keys()) void relink(roomId)
  }
  browser.storage.session.onChanged.addListener(handlePairsChanged)

  return () => {
    unsubscribeRooms()
    browser.storage.session.onChanged.removeListener(handlePairsChanged)
    for (const roomId of [...links.keys()]) forget(roomId)
    messageSubscribers.clear()
    readySubscribers.clear()
  }
}
