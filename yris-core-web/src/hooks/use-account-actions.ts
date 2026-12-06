import { useState } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useQueryClient } from '@tanstack/react-query'
import { requestLogout, withdrawAccount } from '@/api/auth'
import { track } from '@/lib/analytics'
import { cancelRefreshRetry } from '@/lib/api-client'
import { clearLocalSession } from '@/lib/session'

/**
 * 로그아웃·회원 탈퇴 (SPEC-FDH-209-web §3.4 · 동작 정본은 SPEC-FDH-28-auth-fe §2).
 *
 * 로그아웃은 헤더 계정 메뉴(`AccountArea`)와 `/profile` 계정 관리 구역이 **같은 동작**을 부른다 —
 * 진입점만 둘이고 처리는 한 곳이다. 두 벌이면 한쪽만 로컬 정리를 빠뜨리는 어긋남이 생긴다.
 * 회원 탈퇴의 진입점은 `/profile` 계정 관리 구역 하나다.
 *
 * 둘 다 **서버 요청이 실패해도 로컬 세션을 비운다**(C-4 · SPEC-FDH-28-auth-fe 케이스 23).
 * 이 브라우저에 잔존을 남기지 않는 쪽이 우선이고, 남은 서버 세션은 활성 검사가 닫는다.
 *
 * 탈퇴 확인 모달의 열림 상태는 호출부가 갖는다 — 모달을 어디에 그릴지는 진입점이 정한다.
 */
export function useAccountActions() {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [isWithdrawing, setIsWithdrawing] = useState(false)

  async function logout() {
    // 기다리는 재발급 재시도를 끊는다(SPEC-FDH-234-web-refresh · SD-7).
    cancelRefreshRetry()
    try {
      await requestLogout()
    } catch {
      // 일시 오류라도 정리를 멈추지 않는다.
    } finally {
      clearLocalSession(queryClient)
    }
  }

  /** 탈퇴 뒤에는 메인으로 보낸다(SPEC-FDH-28-auth-fe FR-13). */
  async function withdraw() {
    cancelRefreshRetry()
    setIsWithdrawing(true)
    try {
      await withdrawAccount()
      track('account_delete', {})
    } catch {
      // 위와 같음 — 탈퇴 실패도 로컬은 비운다.
    } finally {
      setIsWithdrawing(false)
      clearLocalSession(queryClient)
      // 이탈 확인을 건너뛴다 — `/profile`에서 고치던 값이 있어도 계정이 이미 없으니 「저장하지 않고
      // 나갈까요?」는 물을 것이 없다. 물으면 탈퇴 모달 위에 확인 창이 한 겹 더 뜬다.
      void navigate({ to: '/', ignoreBlocker: true })
    }
  }

  return { logout, withdraw, isWithdrawing }
}
