import { useCallback, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { Button, Dialog, DialogHeader } from '@astryxdesign/core'
import { ConfirmContext } from './confirm-context'
import type { ConfirmFn, ConfirmOptions } from './confirm-context'

/**
 * 공용 확인 모달 provider — 셸이 `__root.tsx`에 한 번만 깐다(ARCH-FDH-131 §6 ④ · SD-5).
 *
 * 열려 있는 동안 다시 호출되는 경우는 이번 스토리에 없다(사용처 0개) — 중첩 처리를 미리
 * 만들지 않는다(SPEC §5).
 */
export function ConfirmProvider({ children }: { children: ReactNode }) {
  const [pending, setPending] = useState<ConfirmOptions | null>(null)
  // 대기 중인 Promise의 resolve를 들고 있다가 사용자가 고르면 확정한다.
  // state가 아니라 ref인 이유 — 이 값이 바뀐다고 다시 그릴 것이 없다.
  const resolveRef = useRef<((answer: boolean) => void) | null>(null)

  const confirm = useCallback<ConfirmFn>((options) => {
    setPending(options)
    return new Promise<boolean>((resolve) => {
      resolveRef.current = resolve
    })
  }, [])

  function settle(answer: boolean) {
    resolveRef.current?.(answer)
    resolveRef.current = null
    setPending(null)
  }

  return (
    <ConfirmContext.Provider value={confirm}>
      {children}

      {pending && (
        <Dialog
          isOpen
          // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — ESC는 살려 둔다. 어느 쪽이든 취소다.
          purpose="form"
          onOpenChange={(isOpen) => {
            if (!isOpen) settle(false)
          }}
        >
          <DialogHeader title={pending.title} />

          {pending.description && (
            <p className="text-secondary text-[13px]">{pending.description}</p>
          )}

          <div className="mt-4 flex justify-end gap-2">
            {/* Astryx Button은 `label`이 필수다 — 접근 가능 이름을 children에 맡기지 않는다. */}
            <Button
              variant="secondary"
              label={pending.cancelLabel ?? '취소'}
              onClick={() => settle(false)}
            />
            <Button
              variant={pending.destructive ? 'destructive' : 'primary'}
              label={pending.confirmLabel ?? '확인'}
              onClick={() => settle(true)}
            />
          </div>
        </Dialog>
      )}
    </ConfirmContext.Provider>
  )
}
