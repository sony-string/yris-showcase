import type { RoomSummary } from '@/schemas/cowatch'
import { mockRoomOtt, ottLinkOf } from './cowatch-catalog'

/**
 * 같이보기 웹 채팅 화면의 목(SPEC-FDH-344-chat-web §3.2) — 방 재생 상태(`GET …/sync`)와 클린챗 설정 값, 방마다의
 * 입장 알림 설정(SPEC-FDH-237-join-ui — 없으면 켬). 실시간
 * 서버는 목에 없어 dev(`npm run dev`)의 채팅 화면은 다시 연결 중으로 남는다(§6). 테스트는 `server.use`로 덮는다.
 */

/** 목 방 재생 상태의 기준 위치 — 12:14. */
export const MOCK_SYNC_POSITION_MS = 734_000

let cleanbotEnabled = true
const joinNotices = new Map<string, boolean>()

export function getMockCleanbot(): boolean {
  return cleanbotEnabled
}

export function setMockCleanbot(enabled: boolean): void {
  cleanbotEnabled = enabled
}

export function getMockJoinNotice(roomId: string): boolean {
  return joinNotices.get(roomId) ?? true
}

export function setMockJoinNotice(roomId: string, enabled: boolean): void {
  joinNotices.set(roomId, enabled)
}

export function resetMockCowatchChat(): void {
  cleanbotEnabled = true
  joinNotices.clear()
}

/**
 * 방 요약으로 전체 상태(계약 6-2 B 본문)를 만든다 — 진행 회차가 없으면 시작 회차의 준비중이다. `ott`는 방 OTT의
 * 링크다(SPEC-FDH-409-web §3.11).
 */
export function toMockSyncState(room: RoomSummary) {
  const episode = room.nowEpisode ?? room.episodeRange.start
  const provider = mockRoomOtt(room)
  const link = ottLinkOf(episode.cowatchEpisodeId, provider)
  const url = link?.url ?? null
  const isPlaying = room.nowEpisode !== null
  return {
    episode,
    playing: isPlaying,
    positionMs: isPlaying ? MOCK_SYNC_POSITION_MS : 0,
    referenceAt: new Date().toISOString(),
    syncVersion: 1,
    ott: {
      provider,
      videoId: link?.videoId ?? null,
      url,
      urlStatus: url === null ? 'MISSING' : 'OK',
    },
    status: isPlaying ? 'PLAYING' : 'PREPARING',
    completed: false,
    finalEpisode: false,
    changeVersion: null,
    reportSeq: isPlaying ? 1 : null,
    reportIntervalMs: 5_000,
    hostReporting: true,
    hostGraceMs: 60_000,
    cause: null,
  }
}
