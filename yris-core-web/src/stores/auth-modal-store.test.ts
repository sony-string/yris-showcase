import { describe, expect, it } from 'vitest'
import { LOGIN_RETURN_STORAGE_KEY, saveLoginReturn } from '@/lib/login-return'
import { closeIfOpenedBy, useAuthModalStore } from '@/stores/auth-modal-store'

/**
 * 로그인 창 스토어의 맥락 창 닫힘 — SPEC-FDH-28-auth-fe §4 케이스 54.
 *
 * 화면이 맥락을 넘겨 연 창은 복귀 기록을 남긴다. 로그인 없이 닫히면 그 기록을 지운다.
 */

function savedReturn(): string | null {
  return window.sessionStorage.getItem(LOGIN_RETURN_STORAGE_KEY)
}

describe('맥락 창 닫힘', () => {
  it('가이드·같이보기·방 만들기·편성표 맥락 창을 로그인 없이 닫으면 복귀 기록을 지운다', () => {
    for (const context of [
      'guide',
      'cowatch',
      'cowatchCreate',
      'cowatchCreatePrivate',
      'cowatchSchedule',
    ] as const) {
      saveLoginReturn('/anime/501/guide/1/3')
      useAuthModalStore.getState().open({ context })

      useAuthModalStore.getState().close()

      expect(savedReturn()).toBeNull()
      expect(useAuthModalStore.getState()).toMatchObject({
        isManuallyOpened: false,
        context: null,
      })
    }
  })

  it('맥락 없이 연 창을 닫아도 복귀 기록은 그대로다', () => {
    saveLoginReturn('/cowatch/rooms/r1')
    useAuthModalStore.getState().open()

    useAuthModalStore.getState().close()

    expect(savedReturn()).not.toBeNull()
  })

  it('closeIfOpenedBy는 그 맥락으로 연 창만 닫고 다른 맥락·맥락 없는 창은 그대로 둔다', () => {
    useAuthModalStore.getState().open({ context: 'guide' })
    closeIfOpenedBy('guide')
    expect(useAuthModalStore.getState().isManuallyOpened).toBe(false)

    useAuthModalStore.getState().open({ context: 'cowatch' })
    closeIfOpenedBy('guide')
    expect(useAuthModalStore.getState()).toMatchObject({
      isManuallyOpened: true,
      context: 'cowatch',
    })
    useAuthModalStore.getState().close()

    useAuthModalStore.getState().open()
    closeIfOpenedBy('cowatchCreate')
    expect(useAuthModalStore.getState().isManuallyOpened).toBe(true)
  })
})
