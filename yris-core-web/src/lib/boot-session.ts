import { refreshSession, type RefreshOutcome } from '@/lib/api-client'
import { takeLoginStart, track } from '@/lib/analytics'
import { hasSessionTrace } from '@/lib/session-hint'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 부팅 세션 확정 — 앱 수명당 **정확히 한 번** 돈다(ARCH §9 ① · 케이스 3·4).
 *
 * 이것이 라우터 레벨(`__root`의 `beforeLoad`)에 있는 이유는 **라우트 가드와의 경합** 때문이다.
 * 가드를 React 효과 뒤에 두면 `/profile`에 새로고침으로 직접 들어온 로그인 사용자가 부팅 refresh가
 * 끝나기 전에 판정을 받아 메인으로 튕긴다(케이스 50이 잡으려던 것은 비로그인 진입이지 이것이 아니다).
 * `beforeLoad`에서 이 promise를 기다리면 하위 라우트의 `beforeLoad`는 항상 확정된 세션을 본다.
 *
 * 재동의(403) 처리는 여기서 하지 않는다 — 모달을 여는 게이트는 `AuthGate`가 마운트된 뒤에야
 * 등록되므로, `beforeLoad`에서 기다리면 서로를 기다리다 멈춘다. 그 처리는 `useBootRefresh`가
 * 같은 promise를 다시 읽어서 한다.
 */

let bootPromise: Promise<RefreshOutcome> | null = null

export function ensureBootSession(enabled: boolean): Promise<RefreshOutcome> {
  bootPromise ??= runBoot(enabled)
  return bootPromise
}

async function runBoot(enabled: boolean): Promise<RefreshOutcome> {
  // 둘 중 하나면 재발급을 보내지 않고 헤더를 비로그인으로 확정한다.
  //  - `auth` param을 달고 착지한 경로 — 아직 RT가 없거나 게이트에 막힌 상태라 refresh가 의미 없는
  //    401·403만 만든다. 세션 판정은 모달 제출 후로 미룬다.
  //  - 로그인 흔적이 없는 브라우저(FDH-234 SD-33) — RT 쿠키는 HttpOnly라 JS가 있는지 볼 수 없어,
  //    흔적(OAuth 시작·재발급 성공·재동의 요구가 남긴다)으로 판단한다. 흔적 없이 보내면 비로그인
  //    방문마다 401이 2건(거절 뒤 재시도) 남는다(yris-core-web #84).
  if (!enabled || !hasSessionTrace()) {
    useAuthStore.getState().resolveSession()
    return { status: 'rejected' }
  }

  const outcome = await refreshSession()
  // 성공이든 실패든 **반드시** 확정한다 — 확정하지 않으면 `isSessionResolved`를 기다리는
  // 메인 본문이 영원히 보류돼 화면이 빈 셸로 남는다.
  useAuthStore.getState().resolveSession()
  // 기존 회원이 Google에서 돌아온 순간 — 로그인 시작 표시가 있을 때만 센다(그냥 새로고침과 가른다).
  // 신규 회원은 `auth` param을 달고 와서 이 경로를 타지 않고, 가입 동의 제출에서 센다.
  if (outcome.status === 'renewed') {
    const started = takeLoginStart()
    if (started !== null) {
      track('login', { method: 'google', entry_point: started.entryPoint })
    }
  }
  return outcome
}

/** 테스트 격리용 — 모듈 싱글턴이라 부팅 결과가 다음 테스트로 샌다. */
export function resetBootSession(): void {
  bootPromise = null
}
