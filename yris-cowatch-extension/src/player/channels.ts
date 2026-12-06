import type { TabChannel } from '@/lib/tab-channel'
import type { PlayerCommand } from '@/player/commands'
import type {
  PanelToTabMessage,
  TabToPanelMessage,
} from '@/schemas/player-messages'

/**
 * 통로 표(SPEC-FDH-234-ext-player §2 「통로 받기」·「떼기와 통로 끊김」 · §5.2 · SD-24).
 *
 * 패널이 이을 때마다(창마다 패널, SD-22) 골격 `onPanelConnect`가 통로 하나를 넘긴다. 통로마다
 * `{lockOn, detached}`를 따로 둔다.
 * - 잠금 켜짐 = `!detached && lockOn`인 통로가 있음
 * - 막기 켜짐(= 깨어 있음) = `!detached`인 통로가 있음
 */

export type PlayerTabChannel = TabChannel<PanelToTabMessage, TabToPanelMessage>

interface ChannelEntry {
  lockOn: boolean
  detached: boolean
}

export interface ChannelTableHandlers {
  /** 떼지 않은 통로가 0 → 1+. 판정을 시작한다. */
  onWake(): void
  /** 떼지 않은 통로가 1+ → 0. 쉼으로 간다. */
  onIdle(): void
  /** 이미 깨어 있을 때 새 통로가 붙음 — `ready` 뒤 지금 상태로 답한다. */
  onJoin(channel: PlayerTabChannel): void
  /** 떼지 않은 통로에서 온 재생 명령. */
  onCommand(channel: PlayerTabChannel, command: PlayerCommand): void
}

export interface ChannelTable {
  /** `onPanelConnect` 처리기. */
  accept(channel: PlayerTabChannel): void
  isAwake(): boolean
  isLockOn(): boolean
  /** 떼지 않은 모든 통로에 보낸다. */
  broadcast(message: TabToPanelMessage): void
  /** 그 통로가 떼지 않은 채 표에 있으면 보낸다. */
  send(channel: PlayerTabChannel, message: TabToPanelMessage): void
  closeAll(): void
}

const READY: TabToPanelMessage = { type: 'player/ready' }

export function createChannelTable(
  handlers: ChannelTableHandlers,
): ChannelTable {
  const entries = new Map<PlayerTabChannel, ChannelEntry>()

  const isAwake = () => [...entries.values()].some((entry) => !entry.detached)

  function handleMessage(
    channel: PlayerTabChannel,
    message: PanelToTabMessage,
  ): void {
    const entry = entries.get(channel)
    // 떼어진 통로의 메시지는 답 없이 버린다.
    if (!entry || entry.detached) return
    switch (message.type) {
      case 'player/lock':
        entry.lockOn = message.on
        return
      case 'player/detach':
        entry.detached = true
        if (!isAwake()) handlers.onIdle()
        return
      default:
        handlers.onCommand(channel, message)
    }
  }

  function handleDisconnect(channel: PlayerTabChannel): void {
    const entry = entries.get(channel)
    if (!entry) return
    entries.delete(channel)
    if (!entry.detached && !isAwake()) handlers.onIdle()
  }

  return {
    accept(channel) {
      const wasAwake = isAwake()
      entries.set(channel, { lockOn: false, detached: false })
      channel.onMessage((message) => handleMessage(channel, message))
      channel.onDisconnect(() => handleDisconnect(channel))
      // 통로가 붙으면 `ready`가 먼저다(SD-24). 판정·답은 그 뒤.
      channel.send(READY)
      if (wasAwake) handlers.onJoin(channel)
      else handlers.onWake()
    },
    isAwake,
    isLockOn: () =>
      [...entries.values()].some((entry) => !entry.detached && entry.lockOn),
    broadcast(message) {
      for (const [channel, entry] of entries) {
        if (!entry.detached) channel.send(message)
      }
    },
    send(channel, message) {
      const entry = entries.get(channel)
      if (entry && !entry.detached) channel.send(message)
    },
    closeAll() {
      const channels = [...entries.keys()]
      entries.clear()
      for (const channel of channels) channel.close()
    },
  }
}
