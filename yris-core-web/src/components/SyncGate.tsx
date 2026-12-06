import { SyncModal } from '@/components/SyncModal'
import { useSyncModal } from '@/hooks/use-sync-modal'

/**
 * 동기화 모달 마운트 지점 — **`__root`에 산다**(SPEC-FDH-121-progress-fe §3).
 *
 * `AuthGate`와 같은 자리·같은 방식이다. 트리거가 "로그인 상태 + 로컬 존재"라 로그인이 성립하는
 * 어느 라우트에서든 서야 하고, 라우트가 바뀌어도 이 컴포넌트는 언마운트되지 않아 진행 중인
 * 제출이 이동 한 번에 끊기지 않는다.
 */
export function SyncGate() {
  const sync = useSyncModal()

  if (!sync.isOpen) return null

  return (
    <SyncModal
      state={sync.state}
      isSubmitting={sync.isSubmitting}
      errorKey={sync.errorKey}
      canRetry={sync.canRetry}
      skippedCount={sync.skippedCount}
      onSubmit={sync.onSubmit}
      onFinish={sync.onFinish}
      onRequestClose={sync.onRequestClose}
      onDiscard={sync.onDiscard}
      onCancelClose={sync.onCancelClose}
    />
  )
}
