import { useEffect, useSyncExternalStore } from 'react'
import {
  getRejoinWait,
  subscribeRejoinWait,
  type RejoinWait,
} from '@/lib/handoff/rejoin-wait'
import { retryRoomPick, startRoomPicker } from '@/lib/handoff/room-picker'

const ROOM_PICKER = { retry: retryRoomPick } as const

/**
 * 패널 방 고르기·멱등 입장을 패널 수명 동안 띄운다(SPEC-FDH-234-ext-handoff §3.2). 고른 결과는
 * 연 방 목록과 스토어 `entryResult`로 읽는다. `retry`는 마지막 고르기를 다시 한다.
 *
 * 패널마다 한 번만 부른다(`usePanelStartup`). 화면은 이 훅 대신 `retryRoomPick`을 쓴다.
 */
export function useRoomPicker(): { retry(): void } {
  useEffect(() => startRoomPicker(), [])
  return ROOM_PICKER
}

/** 회원 ↔ 비회원으로 바뀌어 보던 방에서 빠진 채 웹에서 다시 참여하기를 기다리는 중이면 그 기다림. */
export function useRejoinWait(): RejoinWait | null {
  return useSyncExternalStore(subscribeRejoinWait, getRejoinWait)
}
