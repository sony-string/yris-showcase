import { create } from 'zustand'
import { STORAGE_KEYS, writeStored } from '@/lib/storage'
import { useAuthStore } from '@/stores/auth-store'
import type { ChatEpisodeRef } from '@/schemas/chat'

/**
 * 가이드 챗봇 패널의 UI 상태 (SPEC-FDH-12-fe-panel §5).
 *
 * **메모리에만 산다**(`persist` 없음) — 새로고침하면 사라지고, 그때는 목록의 최신 대화를 다시 연다.
 * 서버 상태(대화 · 턴 · 사용량)는 여기 두지 않는다. 대화 id와 고른 회차는 작품마다 따로다.
 */

/** 패널 폭(px) — 기본값보다 좁힐 수 없고, 상한은 720과 화면 폭 절반 중 작은 쪽이다. */
export const CHAT_PANEL_DEFAULT_WIDTH = 420
export const CHAT_PANEL_MAX_WIDTH = 720

/** 화면 폭에 맞춘 패널 폭 — 끌기 · 방향키 · 창 크기 변화가 모두 이 한 곳을 거친다. */
export function clampChatPanelWidth(
  width: number,
  viewportWidth: number,
): number {
  const max = Math.min(CHAT_PANEL_MAX_WIDTH, Math.floor(viewportWidth / 2))
  return Math.max(CHAT_PANEL_DEFAULT_WIDTH, Math.min(width, max))
}

/** 「회차 변경」으로 고른 회차 — 출처가 전송 `basis.kind`가 된다(「내가 본 곳까지」 = progress). */
export interface PickedBasis extends ChatEpisodeRef {
  source: 'progress' | 'manual'
}

interface ChatPanelState {
  /**
   * 패널이 열려 있는 작품 — 닫혀 있으면 null이다. 열림을 작품에 묶어 둔다: 다른 작품의 가이드로
   * 옮겨 간 첫 렌더에서 이미 닫힌 것으로 읽혀, 그 작품의 챗봇 API를 열기도 전에 부르지 않는다.
   */
  openAnimeId: number | null
  width: number
  /** 입력 중인 질문 — 입력바가 넘긴 첫 질문도 여기로 온다. 패널을 닫았다 열어도 남는다. */
  draft: string
  /** 입력바에서 보낸 질문이 전송을 기다리는가 — 패널이 대화를 다 읽은 뒤 한 번 보낸다. */
  isSendQueued: boolean
  /**
   * 다음에 여는 가이드 회차 화면에서 패널을 열지 — 랜딩 챗봇 데모의 끝 갈래(SPEC-FDH-306). 작품 검색으로
   * 보낸 사람은 아직 작품이 정해지지 않아 `open(animeId)`을 미리 부를 수 없고, 미리 열어 두면 가이드
   * 화면이 붙었다 떨어지는 개발 모드(StrictMode)에서 `ChatPanel`의 정리가 닫아 버린다.
   */
  isOpenOnNextGuide: boolean
  /**
   * 작품별 이어 갈 대화. 키가 없으면 「아직 모름」(목록의 최신 대화를 찾는다), `null`이면
   * 「새 대화」(다음 질문이 새 대화를 만든다)다.
   */
  conversationIds: Record<number, string | null>
  pickedBasis: Record<number, PickedBasis>
  open: (animeId: number) => void
  /** 입력바의 전송 — 패널을 열고 그 질문을 첫 전송으로 예약한다. */
  openWithQuestion: (animeId: number, question: string) => void
  /** 다음 가이드 회차 화면에서 패널을 열도록 걸어 둔다. */
  armOpenOnNextGuide: () => void
  /** 걸어 둔 열기를 이 작품으로 열고 걷는다 — 가이드 회차 화면이 연다. */
  openArmed: (animeId: number) => void
  close: () => void
  setWidth: (width: number) => void
  setDraft: (draft: string) => void
  /** 예약된 전송을 걷는다 — 보냈거나, 보낼 수 없는 상태로 확정됐을 때. */
  settleQueuedSend: () => void
  rememberConversation: (animeId: number, conversationId: string | null) => void
  /** 기억한 대화 id를 버려 「아직 모름」으로 되돌린다(404 `conversation-not-found`). */
  forgetConversation: (animeId: number) => void
  pickBasis: (animeId: number, picked: PickedBasis) => void
  clearPickedBasis: (animeId: number) => void
}

const initialState = {
  openAnimeId: null,
  width: CHAT_PANEL_DEFAULT_WIDTH,
  draft: '',
  isSendQueued: false,
  isOpenOnNextGuide: false,
  conversationIds: {},
  pickedBasis: {},
} satisfies Pick<
  ChatPanelState,
  | 'openAnimeId'
  | 'width'
  | 'draft'
  | 'isSendQueued'
  | 'isOpenOnNextGuide'
  | 'conversationIds'
  | 'pickedBasis'
>

function without<T>(record: Record<number, T>, key: number): Record<number, T> {
  return Object.fromEntries(
    Object.entries(record).filter(([entryKey]) => Number(entryKey) !== key),
  )
}

/** 패널을 연 사람에게는 챗봇 첫 강조를 띄우지 않는다 — 어느 길로 열었든(랜딩에서 넘어온 질문 포함) 남긴다. */
function markChatNudgeDone(): void {
  writeStored(STORAGE_KEYS.chatNudge, 'done')
}

export const useChatPanelStore = create<ChatPanelState>((set) => ({
  ...initialState,
  open: (animeId) => {
    markChatNudgeDone()
    set({ openAnimeId: animeId })
  },
  openWithQuestion: (animeId, question) => {
    markChatNudgeDone()
    set({ openAnimeId: animeId, draft: question, isSendQueued: true })
  },
  armOpenOnNextGuide: () => set({ isOpenOnNextGuide: true }),
  openArmed: (animeId) => {
    markChatNudgeDone()
    set({ openAnimeId: animeId, isOpenOnNextGuide: false })
  },
  close: () => set({ openAnimeId: null, isSendQueued: false }),
  setWidth: (width) =>
    set({ width: clampChatPanelWidth(Math.round(width), window.innerWidth) }),
  setDraft: (draft) => set({ draft }),
  settleQueuedSend: () => set({ isSendQueued: false }),
  rememberConversation: (animeId, conversationId) =>
    set((state) => ({
      conversationIds: { ...state.conversationIds, [animeId]: conversationId },
    })),
  forgetConversation: (animeId) =>
    set((state) => ({
      conversationIds: without(state.conversationIds, animeId),
    })),
  pickBasis: (animeId, picked) =>
    set((state) => ({
      pickedBasis: { ...state.pickedBasis, [animeId]: picked },
    })),
  clearPickedBasis: (animeId) =>
    set((state) => ({ pickedBasis: without(state.pickedBasis, animeId) })),
}))

// 로그아웃(토큰이 사라짐) → 대화 id · 고른 회차 · 입력 중인 질문을 지운다(SPEC §8). 남으면 같은 탭의
// 다음 사용자가 지난 사용자의 대화 id로 조회하고, 지난 사용자가 쓰던 질문을 본다. 로그아웃 버튼과
// 갱신 실패(401) 두 경로가 모두 auth 스토어를 거치므로 여기 한 곳에서 본다.
useAuthStore.subscribe((state, previous) => {
  if (previous.accessToken !== null && state.accessToken === null) {
    useChatPanelStore.setState({
      draft: '',
      isSendQueued: false,
      conversationIds: {},
      pickedBasis: {},
    })
  }
})

/** 테스트 격리용 — `setState(_, true)`가 아니라 전용 리셋이라 액션 참조가 날아가지 않는다. */
export function resetChatPanelStore(): void {
  useChatPanelStore.setState(initialState)
}
