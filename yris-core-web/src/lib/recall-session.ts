import { recallMemoSchema, type RecallMemo } from '@/schemas/episode-recall'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 회차 추론 대화 메모 (SPEC-FDH-112-web §3.5) — 작품별 **탭 `sessionStorage`** 값.
 *
 * 탭 밖 복구(`localStorage`·계정별 최근 요청 API)는 1차 범위 밖이다(SD-16 · LD-18). 그래서 이 값은
 * `yris.` 접두 localStorage 일괄 삭제(`clearStoredNamespace`)에 닿지 않고, 로그아웃·탈퇴 정리가
 * {@link clearRecallMemos}를 따로 부른다(§2.9 1).
 *
 * 저장소 접근 예외(프라이빗 모드·용량 초과)는 삼킨다 — 그때 잃는 것은 새로고침 뒤 복귀뿐이다.
 */

export const RECALL_MEMO_PREFIX = 'yris.recall.'

export function recallMemoKey(animeId: number): string {
  return `${RECALL_MEMO_PREFIX}${animeId}`
}

/** 읽기 — JSON·스키마 오류면 지우고 없는 것으로 본다(케이스 61). */
export function readRecallMemo(animeId: number): RecallMemo | null {
  let raw: string | null
  try {
    raw = window.sessionStorage.getItem(recallMemoKey(animeId))
  } catch {
    return null
  }
  if (raw === null) return null
  try {
    return recallMemoSchema.parse(JSON.parse(raw))
  } catch {
    removeRecallMemo(animeId)
    return null
  }
}

export function writeRecallMemo(animeId: number, memo: RecallMemo): void {
  try {
    window.sessionStorage.setItem(recallMemoKey(animeId), JSON.stringify(memo))
  } catch {
    // 복귀만 안 된다 — 화면은 그대로 성립한다.
  }
}

export function removeRecallMemo(animeId: number): void {
  try {
    window.sessionStorage.removeItem(recallMemoKey(animeId))
  } catch {
    // 위와 같음.
  }
}

/**
 * `yris.recall.` 키를 전부 지운다 — 로그아웃·탈퇴(§2.9 1)와 다른 계정 감지(§2.9 3).
 *
 * `Object.keys(sessionStorage)`가 아니라 표준 `length`/`key()`로 훑는다 — 전자는 키를 자기 속성으로
 * 노출하는 구현에서만 동작해 삭제가 조용히 무동작이 된다(`lib/storage.ts`와 같은 이유).
 */
export function clearRecallMemos(): void {
  try {
    const keys: string[] = []
    for (let index = 0; index < window.sessionStorage.length; index += 1) {
      const key = window.sessionStorage.key(index)
      if (key?.startsWith(RECALL_MEMO_PREFIX)) keys.push(key)
    }
    keys.forEach((key) => window.sessionStorage.removeItem(key))
  } catch {
    // 접근 자체가 막힌 환경에서는 애초에 저장된 것이 없다.
  }
}

/**
 * AT payload의 `sub`(계정 uid)를 소문자로 읽는다 — 서명은 검증하지 않는다(대조용일 뿐이고 검증은
 * 서버 몫이다). `/v1/users/me`에는 uid가 없어 이 경로뿐이다.
 *
 * 읽을 수 없는 토큰(형식 밖)은 빈 문자열로 본다. 서버가 주는 AT는 늘 `sub`를 갖고, 빈 값은
 * 목 토큰(`mock-access-token`) 같은 개발 경로에서만 생긴다.
 */
export function uidFromAccessToken(accessToken: string): string {
  const payload = accessToken.split('.')[1]
  if (payload === undefined) return ''
  try {
    const base64 = payload.replace(/-/g, '+').replace(/_/g, '/')
    const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, '=')
    const claims: unknown = JSON.parse(atob(padded))
    if (
      typeof claims === 'object' &&
      claims !== null &&
      'sub' in claims &&
      typeof claims.sub === 'string'
    ) {
      return claims.sub.toLowerCase()
    }
    return ''
  } catch {
    return ''
  }
}

/** 현재 계정 — AT가 없으면 null(대조하지 않는다, §3.5). */
export function currentRecallUid(): string | null {
  const { accessToken } = useAuthStore.getState()
  return accessToken ? uidFromAccessToken(accessToken) : null
}
