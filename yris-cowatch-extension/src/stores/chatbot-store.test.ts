import { describe, expect, it } from 'vitest'
import { resetChatbotStore, useChatbotStore } from '@/stores/chatbot-store'

/** 챗봇 화면 UI 상태 (SPEC-FDH-12-fe-panel §5 · §8 · SPEC-ext-chatbot-tab §5). */

describe('useChatbotStore', () => {
  it('대화 id는 작품마다 따로이고 「새 대화」(null)와 「아직 모름」(키 없음)이 갈린다', () => {
    const store = useChatbotStore.getState()
    store.rememberConversation(501, 'conversation-a')
    store.rememberConversation(502, null)

    expect(useChatbotStore.getState().conversationIds).toStrictEqual({
      501: 'conversation-a',
      502: null,
    })

    store.forgetConversation(501)
    expect(501 in useChatbotStore.getState().conversationIds).toBe(false)
  })

  it('리셋하면 대화 id · 고른 회차 · 입력 중인 질문을 지우고 액션은 그대로 쓸 수 있다', () => {
    const store = useChatbotStore.getState()
    store.rememberConversation(501, 'conversation-a')
    store.pickBasis(501, { season: 1, episode: 16, source: 'manual' })
    store.setDraft('쓰던 질문')

    resetChatbotStore()

    expect(useChatbotStore.getState()).toMatchObject({
      conversationIds: {},
      pickedBasis: {},
      draft: '',
    })
    useChatbotStore.getState().setDraft('다음 질문')
    expect(useChatbotStore.getState().draft).toBe('다음 질문')
  })
})
