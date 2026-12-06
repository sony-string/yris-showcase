import { describe, expect, it } from 'vitest'
import { useAuthStore } from '@/stores/auth-store'
import {
  CHAT_PANEL_DEFAULT_WIDTH,
  clampChatPanelWidth,
  useChatPanelStore,
} from '@/stores/chat-panel-store'

/** 패널 UI 상태 (SPEC-FDH-12-fe-panel §5 · §8). */

describe('clampChatPanelWidth', () => {
  it('기본 폭보다 좁아지지 않고 720과 화면 절반 중 작은 쪽에서 멈춘다', () => {
    expect(clampChatPanelWidth(300, 1440)).toBe(CHAT_PANEL_DEFAULT_WIDTH)
    expect(clampChatPanelWidth(620, 1440)).toBe(620)
    expect(clampChatPanelWidth(1220, 1440)).toBe(720)
    expect(clampChatPanelWidth(700, 1200)).toBe(600)
  })
})

describe('useChatPanelStore', () => {
  it('입력바의 전송은 패널을 열고 질문을 전송 대기로 둔다', () => {
    useChatPanelStore.getState().openWithQuestion(501, '그 검은 어디에 있어?')

    expect(useChatPanelStore.getState()).toMatchObject({
      openAnimeId: 501,
      draft: '그 검은 어디에 있어?',
      isSendQueued: true,
    })
  })

  it('대화 id는 작품마다 따로이고 「새 대화」(null)와 「아직 모름」(키 없음)이 갈린다', () => {
    const store = useChatPanelStore.getState()
    store.rememberConversation(501, 'conversation-a')
    store.rememberConversation(502, null)

    expect(useChatPanelStore.getState().conversationIds).toStrictEqual({
      501: 'conversation-a',
      502: null,
    })

    store.forgetConversation(501)
    expect(501 in useChatPanelStore.getState().conversationIds).toBe(false)
  })

  it('로그아웃하면 대화 id · 고른 회차 · 입력 중인 질문을 지운다', () => {
    useAuthStore.getState().setAccessToken('token')
    const store = useChatPanelStore.getState()
    store.rememberConversation(501, 'conversation-a')
    store.pickBasis(501, { season: 1, episode: 16, source: 'manual' })
    store.setDraft('쓰던 질문')

    useAuthStore.getState().clear()

    expect(useChatPanelStore.getState()).toMatchObject({
      conversationIds: {},
      pickedBasis: {},
      draft: '',
    })
  })
})
