import { useId, useState } from 'react'
import type { ReactNode } from 'react'
import { CheckboxInput, Dialog } from '@astryxdesign/core'
import { BUTTON } from '../-cowatch-titles/ui'

interface SlotWarningRequest {
  warnings: string[]
  period: string
  confirmLabel: string
  resolve: (ok: boolean) => void
}

/**
 * 칸에 넣기 전 확인 — 넣을 칸에 빈 사진·문구가 있으면 하나씩 체크받고 게시 기간을 함께 보인다.
 *
 * 빈 칸은 일부러일 수 있어 막지 않는다. 모두 체크해야 넣기가 눌린다. 빈 것이 없으면 묻지 않고 바로 넘어간다.
 * `ask`는 넣어도 되면 `true`로 풀린다.
 */
export function useSlotWarning(): {
  ask: (
    warnings: string[],
    period: string,
    confirmLabel: string,
  ) => Promise<boolean>
  dialog: ReactNode
} {
  const [request, setRequest] = useState<SlotWarningRequest | null>(null)

  function ask(warnings: string[], period: string, confirmLabel: string) {
    if (warnings.length === 0) return Promise.resolve(true)
    return new Promise<boolean>((resolve) =>
      setRequest({ warnings, period, confirmLabel, resolve }),
    )
  }

  function settle(ok: boolean) {
    request?.resolve(ok)
    setRequest(null)
  }

  return {
    ask,
    dialog: request && (
      <SlotWarningDialog request={request} onSettle={settle} />
    ),
  }
}

function SlotWarningDialog({
  request,
  onSettle,
}: {
  request: SlotWarningRequest
  onSettle: (ok: boolean) => void
}) {
  const headingId = useId()
  const [checked, setChecked] = useState<string[]>([])
  const isAllChecked = request.warnings.every((w) => checked.includes(w))

  return (
    <Dialog
      isOpen
      width={480}
      padding={6}
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) onSettle(false)
      }}
    >
      <div className="flex flex-col gap-4">
        <div className="flex flex-col gap-1">
          <h2 id={headingId} className="text-primary text-[16px] font-bold">
            비어 있는 게 있어요
          </h2>
          <p className="text-secondary text-[13px]">
            일부러 비운 거라면 하나씩 확인하고 넣으면 돼요.
          </p>
        </div>
        <ul className="flex flex-col gap-2">
          {request.warnings.map((warning) => (
            <li key={warning}>
              <CheckboxInput
                label={warning}
                value={checked.includes(warning)}
                onChange={(isChecked) =>
                  setChecked((prev) =>
                    isChecked
                      ? [...prev, warning]
                      : prev.filter((w) => w !== warning),
                  )
                }
              />
            </li>
          ))}
        </ul>
        <p className="border-border bg-muted/50 text-primary rounded-lg border px-3 py-2 text-[13px]">
          게시 기간 · {request.period}
        </p>
        <div className="flex justify-end gap-2">
          <button
            type="button"
            onClick={() => onSettle(false)}
            className={BUTTON.outline}
          >
            취소
          </button>
          <button
            type="button"
            disabled={!isAllChecked}
            onClick={() => onSettle(true)}
            className={BUTTON.dark}
          >
            {request.confirmLabel}
          </button>
        </div>
      </div>
    </Dialog>
  )
}
