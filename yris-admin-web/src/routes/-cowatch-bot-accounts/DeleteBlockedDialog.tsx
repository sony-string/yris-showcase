import { useId } from 'react'
import { Dialog } from '@astryxdesign/core'
import type { CowatchBotAccountItem } from '@/schemas/cowatch-bot-accounts'
import { BUTTON } from '../-cowatch-titles/ui'
import { accountLabel, blockedBotLine } from './display'
import { ACCOUNT_MESSAGES } from './messages'

interface DeleteBlockedDialogProps {
  /** 거절된 행 — 지우기를 누를 때 마지막으로 받은 값이다. */
  account: CowatchBotAccountItem
  onClose: () => void
}

/**
 * 지우기 거절 창(6C) — 409 `cowatch-bot-account-running` 뒤에만 뜬다(늘 확인 창 → DELETE → 409).
 *
 * 409 응답에는 봇 칸이 없다(ARCH-FDH-336 §5 ①). 작은 줄은 그 행의 마지막으로 받은 `bot`이 `OPENING`·
 * `RUNNING`일 때만 보인다 — 목록이 낡아 「쓰는 봇 없음」이던 행은 작은 줄 없이 뜬다.
 */
export function DeleteBlockedDialog({
  account,
  onClose,
}: DeleteBlockedDialogProps) {
  const headingId = useId()
  const line = blockedBotLine(account.bot)
  return (
    <Dialog
      isOpen
      width={480}
      padding={6}
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <div className="flex flex-col gap-[14px]">
        <div className="flex flex-col gap-1">
          <h2 id={headingId} className="text-primary text-[16px] font-bold">
            {ACCOUNT_MESSAGES.blockedTitle}
          </h2>
          <p className="text-secondary text-[11px]">{accountLabel(account)}</p>
        </div>
        <p className="text-primary text-[12px]">
          {ACCOUNT_MESSAGES.blockedBody}
        </p>
        {line !== null && (
          <p className="text-secondary/70 text-[11px]">{line}</p>
        )}
        <div className="flex justify-end">
          <button type="button" className={BUTTON.dark} onClick={onClose}>
            {ACCOUNT_MESSAGES.ok}
          </button>
        </div>
      </div>
    </Dialog>
  )
}
