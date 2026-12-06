import { SCHEDULE_ROOM_OPEN_LEAD_MS } from '@/lib/cowatch-schedule-time'
import type { ScheduleSlot } from '@/schemas/cowatch-schedule'

/**
 * 내 편성 — 편성표 블록의 「내 편성」 표시와 취소 판단. 판별 칸과 버튼 조건은 편성표 계약 v2를 따른다
 * (경로·슬러그는 `api/cowatch-schedule.ts`).
 */

/**
 * 내 편성인가 — 편성한 회원의 uid(`scheduledBy.userId`)가 로그인한 uid(AT `sub`)와 같다. 운영 편성
 * (`scheduledBy` null)과 비로그인(uid null)은 늘 아니다. uid는 대소문자를 가리지 않는다.
 */
export function isMyScheduleSlot(
  slot: Pick<ScheduleSlot, 'scheduledBy'>,
  viewerUid: string | null,
): boolean {
  if (viewerUid === null || slot.scheduledBy === null) return false
  return slot.scheduledBy.userId.toLowerCase() === viewerUid.toLowerCase()
}

/**
 * 내 편성 패널의 갈래 — `cancellable`은 「편성 취소」를 보이고, `closed`는 방이 열려(또는 시작 1시간 안이라)
 * 취소할 수 없고, `ended`는 끝난 편성이라 정보만 보인다.
 */
export type MyScheduleSlotState = 'cancellable' | 'closed' | 'ended'

/**
 * 내 편성을 지금 취소할 수 있는가 — 계약 v2의 버튼 조건대로 상태가 `SCHEDULED`이고 지금이 시작 1시간 전(봇이
 * 방을 여는 때)보다 앞이면 된다. 최종 판정은 서버가 하고 거절은 오류로 받는다. 모르는 상태는 버튼 없이
 * 안내만 둔다.
 */
export function myScheduleSlotState(
  slot: Pick<ScheduleSlot, 'status' | 'startsAt'>,
  now: number,
): MyScheduleSlotState {
  if (slot.status === 'ENDED') return 'ended'
  const closesAt = Date.parse(slot.startsAt) - SCHEDULE_ROOM_OPEN_LEAD_MS
  return slot.status === 'SCHEDULED' && now < closesAt
    ? 'cancellable'
    : 'closed'
}
