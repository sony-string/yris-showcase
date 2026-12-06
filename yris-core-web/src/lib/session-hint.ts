import {
  STORAGE_KEYS,
  readStored,
  removeStored,
  writeStored,
} from '@/lib/storage'

/**
 * 로그인 흔적 — 부팅이 재발급(`POST /auth/refresh`)을 보낼지 가르는 표시
 * (SPEC-FDH-234-web-refresh §2 「로그인 흔적」·「부팅 판단」 · FDH-234 SD-33).
 *
 * RT 쿠키는 HttpOnly·`Path=/auth`라 JS가 있는지 볼 수 없다. 그래서 부팅은 로그인 여부와 상관없이
 * 늘 재발급을 보냈고, 비로그인 방문 한 번에 401이 2건(거절 뒤 재시도) 남았다(yris-core-web #84).
 * 쿠키 대신 「세션이 생겼을 수 있는 일」의 흔적을 이 브라우저에 남기고, 흔적이 없으면 부팅이
 * 재발급을 건너뛴다.
 *
 * - 남기는 때: OAuth 시작 직전(`api/auth.ts`) · 재발급 200 · 재발급 403 `reconsent-required`
 * - 지우는 때: 재발급이 재시도까지 두 번 모두 401 `refresh-rejected`로 끝났을 때(§3.3) ·
 *   로그아웃·탈퇴(`clearStoredNamespace()`의 `yris.` 접두 일괄 삭제가 함께 지운다)
 */

/**
 * 이 브라우저에 세션이 있을 수 있는가 — 흔적이나 표시용 프로필 캐시(`yris.profile`)가 있으면 참이다.
 *
 * 프로필 캐시도 보는 이유: 흔적이 생기기 전(이 변경 배포 전)에 로그인해 둔 사용자는 흔적 없이
 * 프로필 캐시만 갖고 있다. 그 사람을 비로그인으로 떨어뜨리지 않는다.
 *
 * 저장소를 읽지 못하면 참이다(보내는 쪽). `readStored()`는 예외를 삼키고 null을 돌려줘 「못 읽음」과
 * 「없음」이 갈리지 않으므로 여기서 직접 잡는다 — 못 읽는 브라우저에서 보내지 않으면 로그인한
 * 사람이 매번 비로그인으로 보인다.
 */
export function hasSessionTrace(): boolean {
  try {
    const storage = window.localStorage
    return (
      storage.getItem(STORAGE_KEYS.sessionHint) !== null ||
      storage.getItem(STORAGE_KEYS.profile) !== null
    )
  } catch {
    return true
  }
}

/** 흔적을 지금 시각으로 남긴다 — 쓰기 실패는 삼킨다(지금 화면은 그대로 성립한다). */
export function markSessionHint(): void {
  writeStored(STORAGE_KEYS.sessionHint, String(Date.now()))
}

/**
 * 흔적과 프로필 캐시를 지운다 — 단, 흔적 값이 `startedAt` 이상이면 둘 다 둔다(§3.3).
 *
 * `startedAt`은 거절로 끝난 재발급 묶음이 시작된 시각이다. 그사이 다른 탭이 재발급에 성공했거나
 * 로그인을 시작했으면 흔적이 그 뒤 시각으로 바뀌어 있다 — 그것을 지우면 그 세션을 다음 부팅이
 * 보지 못한다. 흔적이 없거나 숫자가 아니면 지운다.
 */
export function clearSessionHint(startedAt: number): void {
  const recorded = Number(readStored(STORAGE_KEYS.sessionHint) ?? Number.NaN)
  if (Number.isFinite(recorded) && recorded >= startedAt) return
  removeStored(STORAGE_KEYS.sessionHint)
  removeStored(STORAGE_KEYS.profile)
}
