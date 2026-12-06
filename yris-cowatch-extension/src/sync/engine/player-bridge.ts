import type { PlayerChannel } from '@/lib/player-channel'
import { receiveTabMessage } from '@/sync/engine/receive'
import type { Cmd, Ms, Off, PanelToTab, SyncEngine } from '@/sync/engine/types'

/**
 * 넷플릭스 탭과 엔진 사이(SPEC-FDH-233-sync-engine §1 `PlayerBridge` · ARCH-FDH-234 §5.6).
 *
 * 골격 `playerChannel`로 그 방 짝 탭의 메시지를 받아 Zod로 검사한 뒤 엔진에 넘기고, 엔진의 탭 명령과
 * 회차 열기를 내보낸다. `player/ready`는 골격이 `onReady`로만 주므로 엔진에는 `{type: 'ready'}`로 넣는다.
 */

/** 엔진 입력 하나를 받은 순간(`now`)과 함께 돌리고 나온 명령을 실행하는 결선 쪽 함수. */
export type EngineRunner = (step: (now: Ms) => Cmd[]) => void

export interface PlayerBridge {
  /**
   * 그 방 탭 메시지·탭 준비를 엔진 입력으로 잇는다. 엔진을 만든 바로 그 동기 흐름에서 부른다 — 골격은
   * 늦게 구독한 쪽에도 그 방이 못 찾음이면 마이크로태스크 뒤 `player/lost`를 1회 주는데, 그 전에
   * 풀면 받지 못한다. 돌려준 함수로 둘 다 푼다.
   */
  attach(roomId: string, engine: SyncEngine, run: EngineRunner): Off
  send(roomId: string, msg: PanelToTab): void
  /** 백그라운드 `room/open-tab` — 짝 탭을 앞으로 가져와 회차를 여는 동작은 ext-handoff가 정한다(짝 탭이 없으면 아무것도 안 함). */
  openTab(roomId: string, url: string): void
}

export function createPlayerBridge(channel: PlayerChannel): PlayerBridge {
  return {
    attach(roomId, engine, run) {
      const offMessage = channel.onMessage(roomId, (message) =>
        run((now) => receiveTabMessage(engine, message, now)),
      )
      const offReady = channel.onReady(roomId, () =>
        run((now) => engine.onPlayer({ type: 'ready' }, now)),
      )
      return () => {
        offMessage()
        offReady()
      }
    },
    send: (roomId, msg) => channel.send(roomId, msg),
    openTab: (roomId, url) => channel.openTab(roomId, url),
  }
}
