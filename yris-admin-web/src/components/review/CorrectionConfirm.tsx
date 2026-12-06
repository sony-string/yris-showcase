import { Button } from '@astryxdesign/core'
import { CORRECTION_MODES } from './correction-modes'
import {
  DIALOG_SCROLL_BODY_CLASS,
  DIALOG_SCROLL_FRAME_CLASS,
} from '@/components/dialog-scroll-body'
import type { CorrectionMode } from '@/api/review'
import { REVIEW_MESSAGES, formatRemoveSiblingCards } from './messages'

interface CorrectionConfirmProps {
  mode: CorrectionMode
  cardLabel: string
  /** 원천 사실 고치기의 바뀌는 값 — 카드 삭제면 없다. */
  change: { field: string; current: string; next: string } | null
  /** 원천 사실 고치기에서 고른 회차 사실의 회차 — 회차별 사실이 없는 옛 판이면 없다. */
  episodeOrdinal: number | null
  factCardCount: number
  reason: string
  isSubmitting: boolean
  onBack: () => void
  onConfirm: () => void
}

/**
 * 근원 방식의 적재 전 확인 — 페이지 안 단계다(브라우저 확인 창을 쓰지 않는다).
 *
 * 근원 방식은 다음 증분 잡에서 그 사실이 실린 모든 회차·두 언어 뷰를 다시 만든다(「사실만
 * 반영」은 뷰를 그대로 두고 챗봇 데이터만 먼저 바꾼다). 무엇을 바꾸는지와 그 범위를 한 번 더
 * 보여 준 뒤에 적재한다.
 */
export function CorrectionConfirm({
  mode,
  cardLabel,
  change,
  episodeOrdinal,
  factCardCount,
  reason,
  isSubmitting,
  onBack,
  onConfirm,
}: CorrectionConfirmProps) {
  const modeInfo = CORRECTION_MODES.find((entry) => entry.value === mode)

  return (
    <section
      aria-label={REVIEW_MESSAGES.correctionConfirmHeading}
      className={DIALOG_SCROLL_FRAME_CLASS}
    >
      <div
        role="group"
        aria-label="적재 전 확인 내용"
        className={DIALOG_SCROLL_BODY_CLASS}
      >
        <h3 className="text-primary text-[13px] font-bold">
          {REVIEW_MESSAGES.correctionConfirmHeading} · {modeInfo?.label}
        </h3>
        <dl className="bg-muted flex flex-col gap-1 rounded-[8px] px-3 py-2.5 text-[12px]">
          <dt className="text-secondary">대상 카드</dt>
          <dd className="text-primary">{cardLabel}</dd>
          {episodeOrdinal !== null && (
            <>
              <dt className="text-secondary">고칠 회차 사실</dt>
              <dd className="text-primary">{episodeOrdinal}화</dd>
            </>
          )}
          {change && (
            <>
              <dt className="text-secondary">{change.field}</dt>
              <dd className="text-primary break-all">
                {change.current} → {change.next}
              </dd>
            </>
          )}
          <dt className="text-secondary">사유</dt>
          <dd className="text-primary">{reason}</dd>
        </dl>
        <p className="bg-brand-coral-soft text-brand-coral rounded-[8px] px-3 py-2 text-[12px]">
          {modeInfo?.description}
        </p>
        {mode === 'remove' && factCardCount > 1 && (
          <p role="alert" className="text-brand-coral text-[12px]">
            {formatRemoveSiblingCards(factCardCount)}
          </p>
        )}
      </div>
      <div className="flex justify-end gap-2">
        <Button variant="secondary" label="뒤로" onClick={onBack} />
        <Button
          variant="primary"
          label="확인하고 적재"
          isLoading={isSubmitting}
          onClick={onConfirm}
        />
      </div>
    </section>
  )
}
