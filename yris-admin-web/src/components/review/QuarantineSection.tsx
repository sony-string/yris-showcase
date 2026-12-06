import { Button } from '@astryxdesign/core'
import type { ReviewViewDetail } from '@/schemas/review'
import { ReviewCard } from './ReviewCard'
import { REVIEW_MESSAGES, formatQuarantineStamp } from './messages'
import { formatTimestamp } from './timestamp'

interface QuarantineSectionProps {
  detail: ReviewViewDetail
  isSubmitting: boolean
  onRelease: () => void
  onHold: () => void
}

/**
 * 검역 판정 섹션 — 누출 의심 신호가 켜진 뷰에만 선다.
 *
 * 해제는 상태를 검증까지 올리고, 유지 확인은 상태를 그대로 둔 채 확인자·시각만 남긴다.
 * 격리(산출 불량)와 달리 검역은 사람이 판단해야 풀린다.
 */
export function QuarantineSection({
  detail,
  isSubmitting,
  onRelease,
  onHold,
}: QuarantineSectionProps) {
  const isConfirmed =
    detail.quarantineConfirmedBy !== null &&
    detail.quarantineConfirmedAt !== null

  return (
    <ReviewCard title="검역 판정">
      <p className="text-secondary text-[13px]">
        {REVIEW_MESSAGES.quarantineItem}
      </p>

      <div className="flex gap-2">
        <Button
          variant="primary"
          size="sm"
          label="검역 해제"
          isLoading={isSubmitting}
          onClick={onRelease}
        />
        <Button
          variant="secondary"
          size="sm"
          label="검역 유지"
          onClick={onHold}
        />
      </div>

      <p className="text-secondary text-[12px]">
        {REVIEW_MESSAGES.quarantineHoldScope}
      </p>

      {isConfirmed && (
        <p className="text-secondary text-[12px]">
          {formatQuarantineStamp(
            detail.quarantineConfirmedBy ?? '',
            formatTimestamp(detail.quarantineConfirmedAt ?? null),
          )}
        </p>
      )}
    </ReviewCard>
  )
}
