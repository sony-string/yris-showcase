import { Badge } from '@astryxdesign/core'
import type { ReviewViewDetail } from '@/schemas/review'
import { describeBlockType } from './block-types'
import {
  REVIEW_MESSAGES,
  formatQuarantineReleaseStamp,
  formatRebuildPendingLine,
} from './messages'
import { formatTimestamp } from './timestamp'
import { statusBadgeVariant } from './status-display'

interface ViewDetailHeaderProps {
  viewKey: string
  blockType: string
  boundary: number
  /** 경계 회차의 사용자에게 보이는 번호(`S2 · 0화`). 못 만들면 `null`이고 통산 회차만 적는다. */
  boundaryLabel: string | null
  detail: ReviewViewDetail
}

/** 상세 머리 — 뷰 4튜플·상태·사람 수정본 표시·본문 길이·생성 트레이스. */
export function ViewDetailHeader({
  viewKey,
  blockType,
  boundary,
  boundaryLabel,
  detail,
}: ViewDetailHeaderProps) {
  return (
    <section
      aria-label="뷰 식별"
      className="border-border bg-surface flex flex-col gap-2 rounded-lg border px-5 py-4"
    >
      <p className="text-secondary text-[11px] tracking-widest uppercase">
        view 4-tuple
      </p>
      <div className="flex flex-wrap items-center gap-2">
        <h2 className="text-primary text-[17px] font-bold">
          {describeBlockType(blockType)}
        </h2>
        <span className="text-secondary text-[13px]">
          {`경계 ${boundary}화${boundaryLabel ? ` · ${boundaryLabel}` : ''}`}
        </span>
        <Badge
          variant={statusBadgeVariant(detail.status)}
          label={detail.status}
        />
        {/* 사람 수정본은 위험 신호가 아니라 정체 표시라 무채색으로 둔다. */}
        {detail.adminEdited && (
          <Badge variant="neutral" label={REVIEW_MESSAGES.adminEditedBadge} />
        )}
        {detail.rebuildPending && (
          <Badge variant="info" label={REVIEW_MESSAGES.rebuildPendingBadge} />
        )}
        {detail.revisitView && (
          <Badge variant="warning" label={REVIEW_MESSAGES.revisitBadge} />
        )}
      </div>
      {detail.rebuildPending && (
        <p className="text-secondary text-[12px]">
          {formatRebuildPendingLine(
            detail.rebuildPendingAt
              ? formatTimestamp(detail.rebuildPendingAt)
              : '시각 미상',
            detail.rebuildPendingOrigin,
          )}
        </p>
      )}
      {detail.revisitView && (
        <p className="text-warning text-[12px] font-bold">
          {REVIEW_MESSAGES.revisitNotice}
        </p>
      )}
      <p className="text-secondary text-[12px]">{viewKey}</p>
      <p className="text-secondary text-[12px]">
        payload_len · {detail.payloadLen}자
      </p>
      {/* 해제되면 검역 섹션이 사라지므로 이 줄이 유일한 이력 표면이다 — 정체 표시라 색을 얹지 않는다. */}
      {detail.releasedBy && detail.releasedAt && (
        <p className="text-secondary text-[12px]">
          {formatQuarantineReleaseStamp(
            detail.releasedBy,
            formatTimestamp(detail.releasedAt),
          )}
        </p>
      )}
      {detail.generatedTraceUrl && (
        <a
          href={detail.generatedTraceUrl}
          target="_blank"
          rel="noreferrer"
          className="border-border text-primary rounded-full border px-3 py-1.5 text-center text-[13px]"
        >
          트레이스 열기
        </a>
      )}
    </section>
  )
}
