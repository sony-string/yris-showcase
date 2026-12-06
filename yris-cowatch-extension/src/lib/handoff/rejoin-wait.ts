/**
 * 회원 ↔ 비회원으로 바뀌어 보던 방에서 빠진 채, 웹에서 다시 참여해 넘겨받기를 기다리는가 — 방 고르기
 * (`room-picker.ts`)가 쓰고 P00 자리가 읽는다.
 *
 * 짝을 남기는 바뀜이 오는 순간(연 방 목록을 비우기 전) 걸고, 새 신원의 참여 목록을 확인하는 동안은 `reason`이
 * null이다(P00 자리는 로딩). 확인 뒤 참여자가 아니면 이유를 정한다 — 방을 보이게 되거나 기다리지 않기로 하면
 * 걷는다.
 *
 * - `login`(같은 사람의 비회원 → 회원, 웹 로그인): 소개 화면 대신 「로그인했어요」 대기 화면.
 * - `logout`(회원 → 비회원, 웹 로그아웃): 소개 화면에 안내 한 줄을 더한다.
 */
export interface RejoinWait {
  /** 새 신원의 참여 목록을 확인하는 중이면 null. */
  reason: 'login' | 'logout' | null
  /** 짝을 남겨 둔 방. */
  roomId: string
  /** 마지막으로 본 그 방의 제목 — 모르면 null. */
  title: string | null
  /**
   * 바뀌기 전에 이 탭에서 영상을 한 번이라도 찾았는가 — 기다리는 동안 넷플릭스 탭이 재생 화면을 떠나면 방을
   * 나간 것으로 보고 남긴 짝을 지운다(`lib/leave-player.ts`). 영상을 찾기 전이었으면 지우지 않는다.
   */
  played: boolean
}

let current: RejoinWait | null = null
const listeners = new Set<() => void>()

export function setRejoinWait(next: RejoinWait | null): void {
  if (current === next) return
  current = next
  for (const listener of [...listeners]) listener()
}

/** `useSyncExternalStore`용 — `hooks/use-room-picker.ts`가 쓴다. */
export function subscribeRejoinWait(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export function getRejoinWait(): RejoinWait | null {
  return current
}

/** 시험용 — 표시와 구독을 처음으로 되돌린다. */
export function resetRejoinWaitForTest(): void {
  current = null
  listeners.clear()
}
