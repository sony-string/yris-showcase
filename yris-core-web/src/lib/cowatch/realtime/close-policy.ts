/**
 * 닫힘 분류 → 다음 시도(SPEC-FDH-234-ext-connection §3.4 · 계약 1-3).
 *
 * 이 모듈이 닫지 않은 소켓이 닫혔을 때만 부른다. 이 모듈이 닫은 경우(구독할 방 0개·로그아웃류·
 * `reconnect()`·user-name 어긋남)는 표를 타지 않는다.
 */

/** 그 시도에서 받은 STOMP ERROR 본문 — `type`이 없으면(`message:Session closed.`) `null`. */
export interface StompErrorSeen {
  type: string | null
}

export type CloseDecision =
  | { kind: 'stop'; reason: 'server-protection' | 'client-error' }
  | { kind: 'retry'; delay: 'jitter' | 'linear' }
  | { kind: 'unauthenticated' }

export function classifyClose(
  code: number,
  error: StompErrorSeen | null,
): CloseDecision {
  if (code === 1008) return { kind: 'stop', reason: 'server-protection' }
  if (error) {
    if (error.type === 'heartbeat-required')
      return { kind: 'stop', reason: 'client-error' }
    if (error.type === 'unauthenticated') return { kind: 'unauthenticated' }
    if (error.type === null) return { kind: 'retry', delay: 'jitter' }
    return { kind: 'retry', delay: 'linear' }
  }
  if (code === 1001 || code === 1012) return { kind: 'retry', delay: 'jitter' }
  return { kind: 'retry', delay: 'linear' }
}

/** 0~2초 = `floor(random() × 2,000)`ms. 서버 재시작·본문 없는 ERROR 뒤. */
export function jitterDelay(random: () => number): number {
  return Math.floor(random() * 2000)
}

/** 3~5초 = `3,000 + floor(random() × 2,000)`ms. 네트워크 끊김과 그 밖. 연속 실패 상한은 없다. */
export function linearDelay(random: () => number): number {
  return 3000 + Math.floor(random() * 2000)
}
