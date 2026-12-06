import { create } from 'zustand'

/**
 * 같이보기 비회원 세션 — 비회원 Access Token만 산다.
 *
 * 회원 토큰(`auth-store`)과 **따로** 둔다. 회원 여부를 보는 화면들은 회원 저장소만 읽으므로 비회원이
 * 회원으로 보이지 않는다. 비회원 토큰은 같이보기 요청·실시간 연결에만 싣고, 회원 토큰이 있으면 늘
 * 회원이 먼저다. 비회원 신원(14일)은 api 호스트의 비회원 쿠키가 들고 있어 여기는 메모리뿐이다 —
 * 회원 토큰과 같은 이유로 `persist`를 붙이지 않는다.
 */
interface GuestSessionState {
  accessToken: string | null
  setAccessToken: (accessToken: string) => void
  clear: () => void
}

const initialState = {
  accessToken: null,
} satisfies Pick<GuestSessionState, 'accessToken'>

export const useGuestSessionStore = create<GuestSessionState>((set) => ({
  ...initialState,
  setAccessToken: (accessToken) => set({ accessToken }),
  clear: () => set({ accessToken: null }),
}))

/** 테스트 격리용 — 모듈 싱글턴이라 비회원 토큰이 다음 테스트로 샌다. */
export function resetGuestSessionStore(): void {
  useGuestSessionStore.setState(initialState)
}
