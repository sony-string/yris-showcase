import { create } from 'zustand'

// FDH-99가 선행 복제해 둔 STUB를 이 슬라이스가 회수했다(SPEC-FDH-28-auth-fe §1 — 소유는 auth-fe).
// 경로·export가 그대로라 FDH-99·FDH-101의 import는 손대지 않았다.

/**
 * 세션 상태 — Access Token만 산다 (context/auth.md FE 공통 규칙).
 *
 * `persist` 미들웨어를 붙이지 않는 것이 계약이다: AT를 localStorage에 두면 XSS 한 번에
 * 세션이 통째로 샌다. 표시용 프로필은 서버 상태라 TanStack Query가 관리하고 여기 복사해 두지
 * 않는다 — "서버 상태를 Zustand·useState에 복사하지 않는다(이중 원천 금지)".
 *
 * 3상태 = `!isSessionResolved`(미확정) / `isSessionResolved && !accessToken`(비로그인) /
 * `isSessionResolved && accessToken`(로그인).
 */
interface AuthState {
  accessToken: string | null
  /** 부팅 refresh가 끝났는가 — 끝나기 전에는 메인 본문을 렌더하지 않는다. */
  isSessionResolved: boolean
  setAccessToken: (accessToken: string) => void
  resolveSession: () => void
  clear: () => void
}

const initialState = {
  accessToken: null,
  isSessionResolved: false,
} satisfies Pick<AuthState, 'accessToken' | 'isSessionResolved'>

export const useAuthStore = create<AuthState>((set) => ({
  ...initialState,
  setAccessToken: (accessToken) =>
    set({ accessToken, isSessionResolved: true }),
  resolveSession: () => set({ isSessionResolved: true }),
  clear: () => set({ accessToken: null, isSessionResolved: true }),
}))

// 테스트 격리용. "Zustand 스토어는 모듈 싱글턴이라 테스트 간 상태가 샌다 — `setup.ts`의
// `afterEach`에서 초기 상태로 되돌린다."

export function resetAuthStore(): void {
  useAuthStore.setState(initialState)
}
