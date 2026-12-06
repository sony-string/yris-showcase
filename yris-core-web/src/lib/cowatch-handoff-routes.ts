import { ottSearchParam, type OttProvider } from '@/lib/cowatch-ott'

/**
 * 확장 설치 안내·PC 크롬 계열 아님·끝난 방 화면으로 가는 주소 — 조립은 이 한 곳에서만 한다.
 *
 * 세 화면은 확장 쪽 스토리가 만든다. 경로와 인자는 그쪽 문서가 정하면 여기만 바꾸고, 그전에는
 * 임시 경로(`/cowatch/install` · `/cowatch/unsupported` · `/cowatch/ended`)를 쓴다.
 */

/** 넘기려던 대상 — 들어가려던 방, 또는 만들던 방(아직 ID가 없다). */
export type HandoffSubject = { roomId: string } | { creating: true }

/** 확장이 없으면 설치, 확장이 뒤처졌으면 업데이트, 웹이 뒤처졌으면 새로고침을 안내한다. */
export type InstallReason = 'missing' | 'update' | 'reload'

/** 확인 결과 중 설치 안내로 가는 것들의 사유. */
export function installReasonFor(
  probe: 'missing' | 'outdated' | 'web-outdated',
): InstallReason {
  if (probe === 'missing') return 'missing'
  return probe === 'outdated' ? 'update' : 'reload'
}

function subjectSearch(subject: HandoffSubject) {
  return 'roomId' in subject
    ? { room: subject.roomId }
    : ({ create: 1 } as const)
}

/**
 * 설치 안내 주소 — TVING 방이면 `ott=tving`, 쿠팡플레이 방이면 `ott=coupang-play`를 더해 설치 안내가 확인 결과를
 * 그 OTT 기준으로 본다(LD-17). 예: `/cowatch/install?room=r_…&reason=update&ott=tving`.
 *
 * @param provider 넘기려던 방의 OTT — 모르거나 넷플릭스면 싣지 않는다
 */
export function installRoute(
  subject: HandoffSubject,
  reason: InstallReason,
  provider: OttProvider | null = null,
) {
  const ott = ottSearchParam(provider)
  return {
    to: '/cowatch/install',
    search: {
      ...subjectSearch(subject),
      reason,
      ...(ott === undefined ? {} : { ott }),
    },
  } as const
}

export function unsupportedRoute(subject: HandoffSubject) {
  return { to: '/cowatch/unsupported', search: subjectSearch(subject) } as const
}

export function endedRoute(roomId: string) {
  return { to: '/cowatch/ended', search: { room: roomId } } as const
}
