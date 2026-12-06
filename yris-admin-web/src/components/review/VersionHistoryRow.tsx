import { Badge, Button } from '@astryxdesign/core'
import type { ViewVersion } from '@/schemas/review'
import { REVIEW_MESSAGES } from './messages'
import { statusBadgeVariant } from './status-display'
import { formatTimestamp } from './timestamp'

interface VersionHistoryRowProps {
  version: ViewVersion
  /** 대표 판이 게시 중이면 대표 지정이 잠긴다 — 되돌리기·내림은 게시 탭 몫이다. */
  isLocked: boolean
  /** 지금 프리뷰가 그리고 있는 판인가. 대표 여부와 별개다 — 과거 판을 열어 둘 수 있다. */
  isViewed: boolean
  onView: () => void
  onSelectActive: () => void
}

/**
 * 판 이력 한 줄 — 번호·상태·대표 여부·보는 중 여부·사람 수정본·시각.
 *
 * 줄을 누르면 프리뷰가 그 판으로 바뀐다. 「대표」는 서빙 기준이고 「보는 중」은 지금 화면에
 * 그려진 판이라 서로 다른 말이므로, 배지 색을 갈라 한 줄에 나란히 세운다.
 */
export function VersionHistoryRow({
  version,
  isLocked,
  isViewed,
  onView,
  onSelectActive,
}: VersionHistoryRowProps) {
  return (
    <div
      className={`flex flex-wrap items-center gap-2 rounded-[12px] border px-3 py-2 ${
        isViewed ? 'border-brand-coral bg-muted' : 'border-border'
      }`}
    >
      <button
        type="button"
        aria-label={`v${version.version} 판 보기`}
        aria-current={isViewed ? 'true' : undefined}
        onClick={onView}
        className="flex min-w-0 flex-1 flex-wrap items-center gap-2 text-left"
      >
        <span className="text-primary text-[13px] font-bold">
          v{version.version}
        </span>
        <Badge
          variant={statusBadgeVariant(version.status)}
          label={version.status}
        />
        {version.isActive && <Badge variant="info" label="대표" />}
        {isViewed && (
          <Badge variant="purple" label={REVIEW_MESSAGES.viewedVersionBadge} />
        )}
        {version.adminEdited && (
          <Badge variant="neutral" label={REVIEW_MESSAGES.adminEditedBadge} />
        )}
        <span className="text-secondary text-[12px] whitespace-nowrap">
          {formatTimestamp(version.createdAt)}
        </span>
      </button>

      {!version.isActive && (
        <Button
          variant="secondary"
          size="sm"
          label="이 버전을 대표로"
          aria-label={`v${version.version} 이 버전을 대표로`}
          isDisabled={isLocked}
          onClick={onSelectActive}
        />
      )}
    </div>
  )
}
