import { Button } from '@astryxdesign/core'
import { PUBLISH_MESSAGES } from './messages'

interface ConfirmStripProps {
  message: string
  confirmLabel: string
  isRunning: boolean
  onCancel: () => void
  onConfirm: () => void
}

/**
 * 인라인 확인 줄 — 이 화면의 확인 수단은 이것 하나다(ARCH §3 모달 금지 · US-3.1·4.1).
 *
 * 공용 `ConfirmProvider`·`useConfirm`이 `__root.tsx`에 깔려 있지만 쓰지 않는다: 그쪽은
 * 모달이고, 이 화면은 확인 중에도 표와 지표가 보여야 «무엇이 나가는가»를 눈으로 맞출 수 있다.
 *
 * **실행 중에서 취소로 돌아가는 길을 두지 않는다**(§5.2 2항) — 동기 요청이라 중단 수단이 없고,
 * 취소 버튼을 살려 두면 눌러도 아무 일이 없는 버튼이 된다.
 */
export function ConfirmStrip({
  message,
  confirmLabel,
  isRunning,
  onCancel,
  onConfirm,
}: ConfirmStripProps) {
  return (
    <div className="border-brand-coral-soft bg-brand-coral-tint flex flex-wrap items-center justify-between gap-3 rounded-[10px] border px-3 py-2">
      <p className="text-brand-coral text-[12.5px] font-bold">{message}</p>
      <div className="flex shrink-0 items-center gap-2">
        <Button
          variant="secondary"
          size="sm"
          label={PUBLISH_MESSAGES.cancelAction}
          isDisabled={isRunning}
          onClick={onCancel}
        />
        <Button
          variant="primary"
          size="sm"
          label={confirmLabel}
          isLoading={isRunning}
          onClick={onConfirm}
        />
      </div>
    </div>
  )
}
