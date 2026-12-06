import { afterEach, describe, expect, it } from 'vitest'
import { startUserPropertySync } from '@/lib/analytics-session'
import { i18n } from '@/lib/i18n'
import { useAuthStore } from '@/stores/auth-store'

let stop: (() => void) | null = null

afterEach(() => {
  stop?.()
  stop = null
})

describe('startUserPropertySync', () => {
  it('세션이 확정되기 전에는 로그인 상태를 싣지 않고, 확정·언어 전환 때 바뀐 값을 넣는다', async () => {
    await i18n.changeLanguage('ko')
    stop = startUserPropertySync()

    useAuthStore.getState().setAccessToken('token')
    await i18n.changeLanguage('en')
    useAuthStore.getState().clear()

    expect(window.dataLayer).toEqual([
      { user_properties: { ui_language: 'ko' } },
      { user_properties: { ui_language: 'ko', login_state: 'member' } },
      { user_properties: { ui_language: 'en', login_state: 'member' } },
      { user_properties: { ui_language: 'en', login_state: 'visitor' } },
    ])
  })
})
