import { create } from 'zustand'
import type { RoomState } from '@/lib/cowatch/room/room-state'
import type { Member } from '@/schemas/room-events'

/**
 * 방 상태 저장소(SPEC-FDH-234-ext-room §3.1·§5 · ARCH §5.8 · SD-23).
 *
 * 방마다 방 상태·참여자 목록·목록 버전과, 보이는 방의 목록 판·확인 창 화면 상태를 든다. 패널
 * 메모리에만 있다(저장 안 함). **쓰기는 `lib/room/` 안에서만** 한다 — 233·237은 `lib/room/room-state`
 * 의 읽기 함수를 쓰고, 화면 부품(`components/room/`)은 셀렉터로 읽기만 한다.
 */

export interface RoomRecord {
  state: RoomState
  /** 마지막으로 알린 참여자 집합(계약 4-1). 모르면 `null`. */
  members: Member[] | null
  memberVersion: number | null
}

/**
 * P28 확인 창 — 대상 한 사람. `pending`은 응답을 기다리는 중, `failed`는 창을 닫고 목록 판(P27)이 실패
 * 알림 상자를 보이는 중이다(Figma FDH-234 P28e).
 */
export interface KickDialog {
  roomId: string
  userId: string
  /** 창을 연 순간의 이름 — 요청 중에 대상 줄이 빠져도 제목을 그대로 둔다. */
  nickname: string | null
  nicknameCode: string | null
  status: 'idle' | 'pending' | 'failed'
}

/** 확인 창이 화면에 떠 있는가 — `failed`면 창은 닫혀 있다. */
export function isKickDialogOpen(
  dialog: KickDialog | null,
): dialog is KickDialog {
  return dialog !== null && dialog.status !== 'failed'
}

interface RoomStateStoreState {
  rooms: Record<string, RoomRecord>
  /** 보이는 방의 P27 목록 판이 열렸는가. */
  listOpen: boolean
  kickDialog: KickDialog | null
  putRecord(roomId: string, record: RoomRecord): void
  deleteRecord(roomId: string): void
  clearRecords(): void
  setListOpen(listOpen: boolean): void
  setKickDialog(kickDialog: KickDialog | null): void
}

const initialState = {
  rooms: {} as Record<string, RoomRecord>,
  listOpen: false,
  kickDialog: null as KickDialog | null,
}

export const useRoomStateStore = create<RoomStateStoreState>()((set) => ({
  ...initialState,
  putRecord: (roomId, record) =>
    set((state) =>
      state.rooms[roomId] === record
        ? state
        : { rooms: { ...state.rooms, [roomId]: record } },
    ),
  deleteRecord: (roomId) =>
    set((state) => {
      if (!(roomId in state.rooms)) return state
      return {
        rooms: Object.fromEntries(
          Object.entries(state.rooms).filter(([id]) => id !== roomId),
        ),
      }
    }),
  clearRecords: () => set({ rooms: {} }),
  setListOpen: (listOpen) => set({ listOpen }),
  setKickDialog: (kickDialog) => set({ kickDialog }),
}))

/** 시험용 — 모듈 싱글턴이라 테스트 사이에 값이 새지 않게 처음 상태로 되돌린다. */
export function resetRoomStateStore(): void {
  useRoomStateStore.setState(initialState)
}
