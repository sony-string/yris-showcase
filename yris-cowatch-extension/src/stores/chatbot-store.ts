import { create } from 'zustand'
import type { ChatEpisodeRef } from '@/schemas/chatbot'

/**
 * 가이드 챗봇 화면의 UI 상태 (SPEC-FDH-12-fe-panel §5 · SPEC-ext-chatbot-tab §5) — core-web
 * `stores/chat-panel-store.ts`를 옮긴 것이다. 열림 · 폭 · 입력바 예약 전송은 익스텐션에 없어 뺐다
 * (열림은 방 화면의 탭이 든다).
 *
 * **메모리에만 산다**(`persist` 없음) — 패널을 닫으면 사라지고, 그때는 목록의 최신 대화를 다시 연다.
 * 서버 상태(대화 · 턴 · 사용량)는 여기 두지 않는다. 대화 id와 고른 회차는 작품마다 따로다.
 */

/** 「회차 변경」으로 고른 회차 — 출처가 전송 `basis.kind`가 된다(「내가 본 곳까지」 = progress). */
export interface PickedBasis extends ChatEpisodeRef {
  source: 'progress' | 'manual'
}

interface ChatbotState {
  /** 입력 중인 질문 — 탭을 오가도 남는다. */
  draft: string
  /**
   * 작품별 이어 갈 대화. 키가 없으면 「아직 모름」(목록의 최신 대화를 찾는다), `null`이면
   * 「새 대화」(다음 질문이 새 대화를 만든다)다.
   */
  conversationIds: Record<number, string | null>
  pickedBasis: Record<number, PickedBasis>
  setDraft: (draft: string) => void
  rememberConversation: (animeId: number, conversationId: string | null) => void
  /** 기억한 대화 id를 버려 「아직 모름」으로 되돌린다(404 `conversation-not-found`). */
  forgetConversation: (animeId: number) => void
  pickBasis: (animeId: number, picked: PickedBasis) => void
  clearPickedBasis: (animeId: number) => void
}

const initialState = {
  draft: '',
  conversationIds: {},
  pickedBasis: {},
} satisfies Pick<ChatbotState, 'draft' | 'conversationIds' | 'pickedBasis'>

function without<T>(record: Record<number, T>, key: number): Record<number, T> {
  return Object.fromEntries(
    Object.entries(record).filter(([entryKey]) => Number(entryKey) !== key),
  )
}

export const useChatbotStore = create<ChatbotState>((set) => ({
  ...initialState,
  setDraft: (draft) => set({ draft }),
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

/**
 * 대화 id · 고른 회차 · 입력 중인 질문을 지운다. 계정이 바뀌면 방 화면 조립(`PanelBody`)이 부른다 —
 * 남으면 같은 패널의 다음 사용자가 지난 사용자의 대화 id로 조회하고, 지난 사용자가 쓰던 질문을 본다
 * (웹은 로그아웃 구독이 하던 일이다). 테스트 셋업도 매 테스트 뒤 부른다.
 *
 * `setState(_, true)`가 아니라 전용 리셋이라 액션 참조가 날아가지 않는다.
 */
export function resetChatbotStore(): void {
  useChatbotStore.setState(initialState)
}
