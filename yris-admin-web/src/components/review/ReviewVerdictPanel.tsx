import { Button, CheckboxInput } from '@astryxdesign/core'
import type { ReviewViewDetail } from '@/schemas/review'
import { ReviewCard } from './ReviewCard'
import { VerdictItemView } from './VerdictItemView'
import { REVIEW_MESSAGES, formatApproveGateCheck } from './messages'
import type { Verdict } from './verdict-items'

interface ReviewVerdictPanelProps {
  detail: ReviewViewDetail
  verdict: Verdict
  /** 승인이 막힌 사유 — 서버 재료로 판정한 결과만 들어온다. */
  blockers: string[]
  isAcknowledged: boolean
  boundary: number
  lang: string
  batchCount: number
  areShortcutsEnabled: boolean
  isSubmitting: boolean
  onAcknowledgedChange: (isAcknowledged: boolean) => void
  onApprove: () => void
  onBatchApprove: () => void
  onCancelApproval: () => void
}

/**
 * 검수 판단 패널 — 어긋난 항목·확인 체크·승인·일괄 승인·승인 취소.
 *
 * 자격 판정은 서버 재료(상태·미소화 명령·신호)에서만 나오고 화면은 그 사유를 옮겨 적는다.
 * 승인 이후 상태의 뷰는 읽기 전용이라 승인 취소만 열린다.
 */
export function ReviewVerdictPanel({
  detail,
  verdict,
  blockers,
  isAcknowledged,
  boundary,
  lang,
  batchCount,
  areShortcutsEnabled,
  isSubmitting,
  onAcknowledgedChange,
  onApprove,
  onBatchApprove,
  onCancelApproval,
}: ReviewVerdictPanelProps) {
  const hasItems = verdict.blocking.length > 0 || verdict.advisory.length > 0
  const countLabel =
    verdict.blocking.length > 0
      ? `걸린 것 ${verdict.blocking.length}건`
      : '걸린 것 없음'

  return (
    <ReviewCard title="검수 판단" countLabel={countLabel}>
      {!hasItems && (
        <p className="bg-muted text-secondary rounded-[12px] px-4 py-3 text-[13px]">
          {REVIEW_MESSAGES.noVerdictItems}
        </p>
      )}

      {verdict.blocking.length > 0 && (
        <ul className="flex flex-col gap-2">
          {verdict.blocking.map((item) => (
            <VerdictItemView key={item.key} item={item} isBlocking />
          ))}
        </ul>
      )}

      {verdict.advisory.length > 0 && (
        <div className="border-border flex flex-col gap-2 border-t border-dashed pt-3">
          <p className="text-secondary text-[12px]">
            {REVIEW_MESSAGES.advisoryHeading}
          </p>
          <ul className="flex flex-col gap-2">
            {verdict.advisory.map((item) => (
              <VerdictItemView key={item.key} item={item} isBlocking={false} />
            ))}
          </ul>
        </div>
      )}

      {verdict.sourceVerdict === 'pass' && (
        <p className="bg-muted text-secondary rounded-[8px] px-4 py-2 text-[12px]">
          {REVIEW_MESSAGES.sourceVerdictPass}
        </p>
      )}

      {verdict.blocking.length > 0 && (
        <div className="bg-check-surface border-border rounded-[8px] border px-4 py-3">
          <CheckboxInput
            label={formatApproveGateCheck(verdict.blocking.length)}
            value={isAcknowledged}
            onChange={onAcknowledgedChange}
          />
        </div>
      )}

      <Button
        variant="primary"
        label={areShortcutsEnabled ? '승인 (A)' : '승인'}
        isDisabled={blockers.length > 0}
        isLoading={isSubmitting}
        onClick={onApprove}
      />
      <Button
        variant="secondary"
        label={`${boundary}화 · ${lang.toUpperCase()} 일괄 승인 (${batchCount}건)`}
        isDisabled={batchCount === 0}
        onClick={onBatchApprove}
      />

      {detail.status === 'approved' && (
        <Button
          variant="secondary"
          label="승인 취소"
          onClick={onCancelApproval}
        />
      )}

      <p className="text-secondary text-[12px]">
        {blockers.length > 0
          ? blockers.join(' · ')
          : '걸린 항목이 없어 바로 승인할 수 있습니다'}
      </p>
    </ReviewCard>
  )
}
