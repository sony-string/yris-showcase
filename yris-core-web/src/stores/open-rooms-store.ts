import { create } from 'zustand'
import type { RoomSnapshot } from '@/schemas/room-snapshot'

/**
 * 연 방 목록(SPEC-FDH-234-ext-shell §2 「연 방 목록」 · §3.3 · LD-14 · SD-22).
 *
 * 이 패널이 연 방을 최근에 보인 순으로 최대 5개 든다. **맨 앞 줄이 보이는 방**이다. 패널은 탭
 * 하나에 붙어 그 탭의 방만 고르므로(`lib/tab-panel.ts`) 지금은 방이 하나까지만 든다.
 * 패널 메모리에만 있다(저장 안 함) — 패널을 닫으면 사라지고, 다시 열면 ext-handoff가 LD-4로 고른다.
 *
 * - 넣고 순서를 바꾸는 쪽: ext-handoff(`show`·`setSnapshot`·`markPicked`·`setEntryResult`)
 * - `closed` 표시와 빼기: ext-room(`markClosed`·`remove`) — 여섯째 방으로 밀린 줄은 골격이 뺀다
 * - 인원 수 고침: ext-connection(`setViewerCount`). 나머지는 읽기만 한다
 *
 * 웹 채팅 화면(SPEC-FDH-344-chat-web §3.1)은 같은 모양에 채팅 화면의 방 하나만 담는다 — 화면이 뜰 때
 * `show`·`setSnapshot`으로 넣고 떠날 때 비운다. 방 고르기·5개 상한은 쓰지 않는다.
 */

/** 연 방 목록 상한(LD-14, 계약 1-4 한 연결 방 5개). */
export const OPEN_ROOMS_LIMIT = 5

export interface OpenRoom {
  roomId: string
  snapshot: RoomSnapshot | null
  viewerCount: number | null
  closed: 'kicked' | 'ended' | null
}

/** 방 고르기 결과 — 목록이 빈 채로 끝난 입장(§5.2). */
export type EntryResult = 'entry-ended' | 'entry-error' | null

interface OpenRoomsState {
  /** `rooms[0]` = 보이는 방. */
  rooms: OpenRoom[]
  /** 방 고르기가 끝났는가(LD-4). 끝나기 전 본문은 로딩이다. */
  picked: boolean
  entryResult: EntryResult
  setEntryResult(result: EntryResult): void
  show(roomId: string): void
  setSnapshot(roomId: string, snapshot: RoomSnapshot): void
  setViewerCount(roomId: string, viewerCount: number): void
  markClosed(roomId: string, reason: 'kicked' | 'ended'): void
  remove(roomId: string): void
  /** 목록과 고르기 결과를 함께 비운다. 계정이 바뀌면 골격이 부른다. */
  clear(): void
  markPicked(): void
}

const initialState = {
  rooms: [] as OpenRoom[],
  picked: false,
  entryResult: null as EntryResult,
}

function updateRoom(
  rooms: OpenRoom[],
  roomId: string,
  patch: (room: OpenRoom) => OpenRoom,
): OpenRoom[] {
  if (!rooms.some((room) => room.roomId === roomId)) return rooms
  return rooms.map((room) => (room.roomId === roomId ? patch(room) : room))
}

export const useOpenRoomsStore = create<OpenRoomsState>()((set) => ({
  ...initialState,
  setEntryResult: (entryResult) => set({ entryResult }),
  show: (roomId) =>
    set((state) => {
      const existing = state.rooms.find((room) => room.roomId === roomId)
      const rest = state.rooms.filter((room) => room.roomId !== roomId)
      const front: OpenRoom = existing ?? {
        roomId,
        snapshot: null,
        viewerCount: null,
        closed: null,
      }
      // 여섯째가 되면 맨 끝 줄(가장 오래 보이지 않은 방)을 뺀다.
      return { rooms: [front, ...rest].slice(0, OPEN_ROOMS_LIMIT) }
    }),
  setSnapshot: (roomId, snapshot) =>
    set((state) => ({
      rooms: updateRoom(state.rooms, roomId, (room) => ({
        ...room,
        snapshot,
        viewerCount: snapshot.viewerCount,
      })),
    })),
  setViewerCount: (roomId, viewerCount) =>
    set((state) => ({
      rooms: updateRoom(state.rooms, roomId, (room) => ({
        ...room,
        viewerCount,
      })),
    })),
  markClosed: (roomId, reason) =>
    set((state) => ({
      rooms: updateRoom(state.rooms, roomId, (room) => ({
        ...room,
        closed: reason,
      })),
    })),
  remove: (roomId) =>
    set((state) => {
      if (!state.rooms.some((room) => room.roomId === roomId)) return state
      return { rooms: state.rooms.filter((room) => room.roomId !== roomId) }
    }),
  clear: () => set({ rooms: [], entryResult: null }),
  markPicked: () => set({ picked: true }),
}))

/** 보이는 방(목록 맨 앞 줄). 없으면 `null`. */
export function useVisibleRoom(): OpenRoom | null {
  return useOpenRoomsStore((state) => state.rooms[0] ?? null)
}

/** 시험용 — 모듈 싱글턴이라 테스트 사이에 값이 새지 않게 처음 상태로 되돌린다. */
export function resetOpenRoomsStore(): void {
  useOpenRoomsStore.setState(initialState)
}
