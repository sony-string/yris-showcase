import {
  unsupportedRoute,
  type HandoffSubject,
} from '@/lib/cowatch-handoff-routes'
import { isRoomIdFormat } from '@/lib/cowatch-room-input'
import type { HandoffSearch } from '@/routes/-cowatch-handoff-search'

/**
 * 설치 안내 셋의 이동 대상 — 들어가려던 방, 만들던 방, 또는 대상 없음.
 *
 * 대상은 주소에서만 읽는다(SD-1). 입장 자격이나 통과 사실은 어디에도 남기지 않는다.
 */
export type HandoffTarget =
  { kind: 'room'; roomId: string } | { kind: 'creating' } | { kind: 'none' }

/** 방 ID 형식이 맞으면 방, 아니고 `create=1`이면 만들던 방, 둘 다 아니면 대상 없음. */
export function parseHandoffTarget(search: HandoffSearch): HandoffTarget {
  if (search.room !== undefined && isRoomIdFormat(search.room)) {
    return { kind: 'room', roomId: search.room }
  }
  if (search.create === 1) return { kind: 'creating' }
  return { kind: 'none' }
}

/** 주소 조립 모듈이 받는 대상 — 대상 없음은 실을 것이 없다. */
function subjectOf(target: HandoffTarget): HandoffSubject | null {
  if (target.kind === 'room') return { roomId: target.roomId }
  return target.kind === 'creating' ? { creating: true } : null
}

/** 같은 대상으로 PC 크롬 계열 아님 화면에 가는 주소. 대상이 없으면 인자 없이 간다. */
export function unsupportedRouteFor(target: HandoffTarget) {
  const subject = subjectOf(target)
  return subject === null
    ? ({ to: '/cowatch/unsupported', search: {} } as const)
    : unsupportedRoute(subject)
}

/** 주소 인자 넷을 한 문자열로 — 설치 안내 본문이 이것을 `key`로 받아 인자가 바뀌면 처음부터 시작한다. */
export function handoffSearchKey(search: HandoffSearch): string {
  return [
    search.room ?? '',
    search.create ?? '',
    search.reason ?? '',
    search.ott ?? '',
  ].join('|')
}
