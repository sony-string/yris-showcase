import { create } from 'zustand'
import { track } from '@/lib/analytics'
import type { ProfileSaveError } from '@/lib/profile-save-errors'
import type { Gender } from '@/schemas/user-profile'

/**
 * 가입 퍼널의 단계·건너뛰기 상태 (SPEC-FDH-128-fe §3.2 · ARCH §6 D-8).
 *
 * **메모리에만 산다.** 주소창에 단계를 넣지 않는 것이 결정이다 — 절차 상태가 URL에 드러나면
 * 손으로 고쳐 넣을 수 있고, `persist`를 붙이면 새로고침에 유령 단계가 되살아난다. 대가는
 * "새로고침하면 퍼널이 사라진다"이고, 그때도 계정과 서버가 채운 값은 온전하다(§8).
 *
 * `stage`가 `null`이면 닫힘이다. 컴포넌트는 단계를 들지 않고 이 스토어의 파생값을 받는다(§3.1).
 */

export type SignupFunnelStage =
  'intro' | 'gender' | 'nickname' | 'saving' | 'complete'

export interface SignupFunnelResult {
  nickname: string
  nicknameCode: string
}

interface SignupFunnelState {
  stage: SignupFunnelStage | null
  gender: Gender | null
  skipped: { gender: boolean; nickname: boolean }
  /** 저장 실패 사유. 시각 같은 문구 값은 원천으로 들고, 그리는 쪽이 표시 언어로 쓴다. */
  error?: ProfileSaveError
  result?: SignupFunnelResult
  openIntro: () => void
  start: () => void
  selectGender: (gender: Gender) => void
  next: () => void
  skipGender: () => void
  back: () => void
  submitting: () => void
  skipNickname: () => void
  complete: (result: SignupFunnelResult) => void
  fail: (error: ProfileSaveError) => void
  close: () => void
}

const initialState = {
  stage: null,
  gender: null,
  skipped: { gender: false, nickname: false },
  error: undefined,
  result: undefined,
} satisfies Pick<
  SignupFunnelState,
  'stage' | 'gender' | 'skipped' | 'error' | 'result'
>

export const useSignupFunnelStore = create<SignupFunnelState>((set) => ({
  ...initialState,
  // 단계를 옮기는 동작이 `signup_profile_step`을 보낸다 — 저장 실패로 2/2에 되돌아온 것은 세지 않는다.
  openIntro: () => {
    track('signup_profile_step', { step: 'intro' })
    set({ ...initialState, stage: 'intro' })
  },
  start: () => {
    track('signup_profile_step', { step: 'gender' })
    set({ stage: 'gender' })
  },
  selectGender: (gender) => set({ gender }),
  next: () => {
    track('signup_profile_step', { step: 'nickname' })
    set({ stage: 'nickname' })
  },
  // 건너뛴 성별도 값은 실린다 — 저장이 전체 교체라 안 실은 항목은 비워진다(ARCH §6 D-12).
  skipGender: () => {
    track('signup_profile_step', { step: 'nickname' })
    set((state) => ({
      stage: 'nickname',
      gender: 'OTHER',
      skipped: { ...state.skipped, gender: true },
    }))
  },
  // 되돌아가면 고른 값을 지운다(SD-9) — 1/2가 미선택으로 다시 열려야 "고르지 않음"이 성립한다.
  back: () => {
    track('signup_profile_step', { step: 'gender' })
    set((state) => ({
      stage: 'gender',
      gender: null,
      skipped: { ...state.skipped, gender: false },
    }))
  },
  submitting: () =>
    set((state) => ({
      stage: 'saving',
      error: undefined,
      skipped: { ...state.skipped, nickname: false },
    })),
  skipNickname: () =>
    set((state) => ({
      stage: 'saving',
      error: undefined,
      skipped: { ...state.skipped, nickname: true },
    })),
  complete: (result) => set({ stage: 'complete', error: undefined, result }),
  // 실패는 2/2로 되돌린다 — 입력값은 화면이 들고 있어 그대로 남는다(FR-13).
  fail: (error) => set({ stage: 'nickname', error }),
  close: () => set(initialState),
}))

/** 테스트 격리용 — 스토어는 모듈 싱글턴이라 테스트 사이에 단계가 샌다. */
export function resetSignupFunnelStore(): void {
  useSignupFunnelStore.setState(initialState)
}
