import { create } from 'zustand'
import { track, type LoginEntryPoint } from '@/lib/analytics'
import { clearAutoJoinIntent } from '@/lib/cowatch-auto-join'
import { clearLoginReturn } from '@/lib/login-return'

/**
 * 사용자가 **직접 연** 로그인 모달의 열림 상태 (SPEC-FDH-28-auth-fe §5).
 *
 * 모달 표시 상태의 정본은 URL search param이지만(§3.1), "헤더의 로그인 버튼을 눌러 연 Default
 * 상태"만은 URL에 실을 값이 없다 — 그 상태에는 서버가 준 착지 param이 없기 때문이다.
 * param을 하나 발명해 넣으면 새로고침에 로그인 모달이 되살아나고, 그건 착지 모달(케이스 43)과
 * 달리 복원할 이유가 없는 상태다. 그래서 이 한 조각만 메모리에 둔다.
 *
 * 계정 메뉴처럼 여러 컴포넌트가 여는 진입점이 될 자리라 `useState`가 아니라 스토어다.
 *
 * 화면이 먼저 연 창은 맥락을 들고 있어 제목·부제가 그 자리 문구가 된다 — 같이보기 방 모달·채팅 화면
 * (`cowatch`), 방 만들기 모달의 「방 만들기」(`cowatchCreate`, 비번방이면 비밀번호를 다시 넣으라는 문장이 붙는
 * `cowatchCreatePrivate`), 편성표에서 편성하려는 비회원(`cowatchSchedule`), 가이드를 내려 읽을 때(`guide`). 이 창들은 로그인
 * 복귀 기록(같이보기는 자동 참여 표시도)을 남기므로 로그인 없이 닫히면 함께 지운다. 창을 연 모달(방 모달·만들기 모달)은 창 아래에 그대로
 * 남는다 — 창을 닫으면 하던 화면이 다시 보인다.
 */
export type AuthModalContext =
  | 'cowatch'
  | 'cowatchCreate'
  | 'cowatchCreatePrivate'
  | 'cowatchSchedule'
  | 'guide'

interface AuthModalState {
  isManuallyOpened: boolean
  context: AuthModalContext | null
  /** 창을 연 안내 — 방문 분석이 어느 안내가 로그인을 이끄는지 세는 데만 쓴다. */
  entry: LoginEntryPoint | null
  open: (options?: {
    context?: AuthModalContext
    entry?: LoginEntryPoint
  }) => void
  close: () => void
}

const initialState = {
  isManuallyOpened: false,
  context: null,
  entry: null,
} satisfies Pick<AuthModalState, 'isManuallyOpened' | 'context' | 'entry'>

export const useAuthModalStore = create<AuthModalState>((set, get) => ({
  ...initialState,
  open: (options) => {
    const entry =
      options?.entry ?? (options?.context === 'cowatch' ? 'cowatch' : null)
    track('login_modal_open', { entry_point: entry ?? undefined })
    set({
      isManuallyOpened: true,
      context: options?.context ?? null,
      entry,
    })
  },
  close: () => {
    const { context, isManuallyOpened } = get()
    if (context !== null && isManuallyOpened) {
      clearLoginReturn()
      clearAutoJoinIntent()
    }
    set({ isManuallyOpened: false, context: null, entry: null })
  },
}))

/** 그 맥락으로 연 창이 아직 떠 있으면 닫는다 — 창을 연 화면이 떠날 때 부른다. */
export function closeIfOpenedBy(context: AuthModalContext): void {
  const state = useAuthModalStore.getState()
  if (state.isManuallyOpened && state.context === context) state.close()
}

/** 테스트 격리용 — `setState(_, true)`가 아니라 전용 리셋이라 액션 참조가 날아가지 않는다. */
export function resetAuthModalStore(): void {
  useAuthModalStore.setState(initialState)
}
