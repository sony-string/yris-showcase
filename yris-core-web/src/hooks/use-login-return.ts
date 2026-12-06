import { useEffect } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { clearLoginReturn, peekLoginReturn } from '@/lib/login-return'
import { useAuthStore } from '@/stores/auth-store'
import type { AuthSearch } from '@/schemas/auth-search'

/**
 * 로그인 뒤 원래 자리로 되돌린다 — 기록의 **유일한 소비처**다.
 *
 * 셸에 두는 이유는 착지 화면이 정해져 있지 않기 때문이다. OAuth는 언제나 메인으로 내려주지만 신규
 * 가입자는 동의 모달을 지나야 한다 — 어느 경로든 마지막에는 이 셸이 살아 있다.
 *
 * 조건은 둘이다: 세션이 로그인으로 확정됐고, 인증 search param이 없다(동의 모달이 떠 있지 않다 — 떠 있는 동안
 * 옮겨 가면 하던 가입을 잃는다). 가입 퍼널은 기다리지 않는다 — 퍼널은 셸에 살아 돌아간 화면 위에 뜨고, 같이보기
 * 안이면 떠날 때까지 미룬다(`__root`). 기록을 만드는 곳은 같이보기와 가이드다. 같이보기가 꺼진 배포에서는
 * 같이보기 주소로 돌아가지 않고 기록을 지우기만 한다.
 */
export function useLoginReturn(auth: AuthSearch['auth']): void {
  const navigate = useNavigate()
  const isMember = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )

  useEffect(() => {
    // 로그인에 실패해 돌아온 자리다 — 기록만 지우고 아무 데도 가지 않는다.
    if (auth === 'error') {
      clearLoginReturn()
      return
    }
    if (!isMember || auth !== undefined) return

    const to = pendingLoginReturn()
    clearLoginReturn()
    if (to === null) return

    // 주소 문자열 그대로 넘겨 라우터의 search 파서를 거치게 한다. 돌아가는 것이지 새로 가는 것이
    // 아니라 뒤로 가기가 메인을 거치지 않게 교체한다. 가이드로 돌아가면 그 요청이 로그인 복귀임을
    // 이용 기록에 남긴다(가이드 밖 화면은 이 값을 읽지 않는다).
    void navigate({
      href: to,
      replace: true,
      state: { guideEntry: 'login_return' },
    })
  }, [auth, isMember, navigate])
}

/**
 * 곧 돌아갈 자리 — 기록을 지우지 않고 읽는다. 같이보기가 꺼진 배포의 같이보기 주소는 돌아가지 않으므로 없는 것으로
 * 친다.
 */
export function pendingLoginReturn(): string | null {
  const to = peekLoginReturn()
  if (to === null) return null
  return to.startsWith('/cowatch') && !isCowatchEnabled() ? null : to
}
