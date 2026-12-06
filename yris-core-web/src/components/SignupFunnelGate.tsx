import { SignupFunnelModal } from '@/components/SignupFunnelModal'
import { useSignupFunnel } from '@/hooks/use-signup-funnel'

/**
 * 퍼널 마운트 지점 — **`__root`에 산다**(SPEC-FDH-128-fe §3.1 · ARCH §6 D-8).
 *
 * `AuthGate`·`SyncGate`와 같은 자리·같은 방식이다. 퍼널에는 전용 라우트가 없고(SD-8) 동의
 * 모달이 닫히는 자리에서 그대로 이어지므로, 라우트가 바뀌어도 언마운트되지 않아야 한다.
 */
export function SignupFunnelGate() {
  const funnel = useSignupFunnel()

  if (!funnel.isOpen || funnel.stage === null) return null

  return (
    <SignupFunnelModal
      stage={funnel.stage}
      gender={funnel.gender}
      skipped={funnel.skipped}
      currentCode={funnel.currentCode}
      isNameReady={funnel.isNameReady}
      error={funnel.error}
      result={funnel.result}
      onStart={funnel.onStart}
      onLater={funnel.onLater}
      onSelectGender={funnel.onSelectGender}
      onNext={funnel.onNext}
      onSkip={funnel.onSkip}
      onBack={funnel.onBack}
      onSubmit={funnel.onSubmit}
      onRetryName={funnel.onRetryName}
      onFinish={funnel.onFinish}
      onClose={funnel.onClose}
    />
  )
}
