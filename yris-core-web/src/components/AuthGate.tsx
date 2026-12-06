import { AuthModal } from '@/components/AuthModal'
import { useAuthModal } from '@/hooks/use-auth-modal'

/**
 * 모달 마운트 지점 — **`__root`에 산다**(§3.1).
 *
 * 403 재동의 게이트는 어느 라우트에서든 터질 수 있고, 그때 "현재 라우트에 param만 얹는"
 * 이동이 성립해야 한다. `/` 전용으로 두면 정책 문서 페이지에서 막힌 요청이 모달을 띄우지
 * 못한다. 라우트가 바뀌어도 이 컴포넌트는 언마운트되지 않으므로 재동의 게이트 등록도
 * 앱 수명 내내 유지된다.
 */
export function AuthGate() {
  const modal = useAuthModal()

  if (!modal.isOpen) return null

  return (
    <AuthModal
      state={modal.state}
      consentItems={modal.consentItems}
      checkedSlugs={modal.checkedSlugs}
      errorKey={modal.errorKey}
      isSubmitting={modal.isSubmitting}
      birthDate={modal.birthDate}
      onBirthDateChange={modal.onBirthDateChange}
      onGoogleStart={modal.onGoogleStart}
      onToggle={modal.onToggle}
      onSubmit={modal.onSubmit}
      onClose={modal.onClose}
      context={modal.context}
    />
  )
}
