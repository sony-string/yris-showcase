import { setUserProperties } from '@/lib/analytics'
import { currentLanguage, i18n } from '@/lib/i18n'
import { useAuthStore } from '@/stores/auth-store'

/**
 * 사용자 속성(표시 언어·로그인 상태)을 앱 상태에 맞춰 둔다. 앱 시작에서 첫 페이지 조회보다 먼저
 * 한 번 부른다 — 그래야 첫 조회부터 표시 언어가 붙는다.
 *
 * 로그인 상태는 세션이 확정된 뒤에만 싣는다. 확정 전에는 늘 비회원으로 보여 회원을 잘못 센다.
 */
export function startUserPropertySync(): () => void {
  function sync() {
    const { isSessionResolved, accessToken } = useAuthStore.getState()
    setUserProperties({
      ui_language: currentLanguage(),
      login_state: isSessionResolved
        ? accessToken === null
          ? 'visitor'
          : 'member'
        : undefined,
    })
  }
  sync()
  const unsubscribeAuth = useAuthStore.subscribe(sync)
  i18n.on('languageChanged', sync)
  return () => {
    unsubscribeAuth()
    i18n.off('languageChanged', sync)
  }
}
