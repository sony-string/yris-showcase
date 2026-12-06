import { Button } from '@astryxdesign/core/Button'
import {
  DIALOG_SCROLL_BODY_CLASS,
  DIALOG_SCROLL_FRAME_CLASS,
} from '@/components/dialog-scroll-body'
import type { FactPendingCommand } from '@/schemas/fact-list'
import { FactReplaceNotice } from './FactReplaceNotice'

interface FactRemoveConfirmProps {
  unitLabel: string
  targetLabel: string
  reason: string
  /** 막지 않는 경고 — 필수 블록 비움·전투 번호. */
  warnings: readonly string[]
  replaced: readonly FactPendingCommand[]
  accountId: string | null
  /** 대상 전체 정보를 받는 중 — 경고가 아직 다 서지 않았다. */
  isPreparing: boolean
  /** 대상 전체 정보를 못 받았다 — 경고 없이 진행할 수 있다. */
  prepareFailed: boolean
  failure: string | null
  isSubmitting: boolean
  onBack: () => void
  onConfirm: () => void
}

/** 지우기 2단계 — 단위·대상·사유 요약과 경고(막지 않음), 대신할 명령을 보이고 지운다. */
export function FactRemoveConfirm({
  unitLabel,
  targetLabel,
  reason,
  warnings,
  replaced,
  accountId,
  isPreparing,
  prepareFailed,
  failure,
  isSubmitting,
  onBack,
  onConfirm,
}: FactRemoveConfirmProps) {
  return (
    <section aria-label="삭제 확인" className={DIALOG_SCROLL_FRAME_CLASS}>
      <div className={DIALOG_SCROLL_BODY_CLASS}>
        <dl className="bg-muted flex flex-col gap-1 rounded-[8px] px-3 py-2.5 text-[12.5px]">
          <dt className="text-secondary">단위</dt>
          <dd className="text-primary">{unitLabel}</dd>
          <dt className="text-secondary">대상</dt>
          <dd className="text-primary">{targetLabel}</dd>
          <dt className="text-secondary">사유</dt>
          <dd className="text-primary">{reason}</dd>
        </dl>
        {prepareFailed && (
          <p className="text-secondary text-[12.5px]">
            대상 전체 정보를 불러오지 못했습니다 — 경고 없이 진행할 수 있습니다
          </p>
        )}
        {warnings.map((warning) => (
          <p
            key={warning}
            className="bg-brand-coral-tint text-brand-coral rounded-[8px] px-3 py-2 text-[12.5px] font-bold"
          >
            {warning}
          </p>
        ))}
        <FactReplaceNotice commands={replaced} accountId={accountId} />
        {failure && (
          <p role="alert" className="text-error text-[12.5px] font-bold">
            {failure}
          </p>
        )}
      </div>
      <div className="flex justify-end gap-2">
        <Button variant="secondary" label="뒤로" onClick={onBack} />
        <Button
          variant="destructive"
          label="확인하고 지우기"
          isLoading={isSubmitting || isPreparing}
          onClick={onConfirm}
        />
      </div>
    </section>
  )
}
