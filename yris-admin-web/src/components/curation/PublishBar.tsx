import { Button } from '@astryxdesign/core'
import type { CurationReleaseEvent } from '@/schemas/curation'
import { CURATION_MESSAGES, describeLastRelease } from './messages'
import type { PendingChangeSummary } from './pending-composition'
import { describePendingChanges } from './pending-composition'

interface PublishBarProps {
  changes: PendingChangeSummary
  /** 지금 메인에 나가 있는 섹션 수 — 보류가 아니라 서버가 말하는 현재다. */
  publishedCount: number
  lastRelease: CurationReleaseEvent | null
  isApplying: boolean
  onApply: () => void
  onDiscard: () => void
}

/**
 * 게시 구성 반영 바. 보류가 있으면 바탕과 점이 물들어 "아직 메인에 나가지 않았다"를 계속
 * 말한다 — 이 바를 누르기 전에는 조립 중 구성이 메인에 새지 않는다.
 */
export function PublishBar({
  changes,
  publishedCount,
  lastRelease,
  isApplying,
  onApply,
  onDiscard,
}: PublishBarProps) {
  const hasPending = changes.total > 0

  return (
    <section
      aria-label="게시 구성 반영"
      className={`flex items-center justify-between gap-6 rounded-lg border px-6 py-4 ${
        hasPending
          ? 'border-brand-coral bg-brand-coral-soft'
          : 'border-border bg-surface'
      }`}
    >
      <div className="flex min-w-0 flex-1 items-center gap-5">
        <div className="flex shrink-0 flex-col gap-1 whitespace-nowrap">
          <p className="text-brand-coral text-[10px] font-bold tracking-[1.5px]">
            PUBLISH CONFIG
          </p>
          <p className="text-primary text-[15px] font-bold">
            게시 구성을 모아서 반영
          </p>
        </div>

        <div className="flex min-w-0 items-center gap-2.5">
          <span
            aria-hidden="true"
            className={`size-2 shrink-0 rounded-full ${
              hasPending
                ? 'bg-brand-coral ring-brand-coral-soft ring-4'
                : 'bg-border'
            }`}
          />
          <div className="flex min-w-0 flex-col gap-1">
            <p
              className={`truncate text-[13px] font-bold ${
                hasPending ? 'text-brand-coral' : 'text-primary'
              }`}
            >
              {hasPending
                ? describePendingChanges(changes)
                : CURATION_MESSAGES.noPendingChange}
            </p>
            <p className="text-secondary truncate text-[12px]">
              포함·보관 전환과 순서 이동이 여기에 모였다가 한 번에 반영됩니다.
            </p>
          </div>
        </div>
      </div>

      <div className="flex shrink-0 items-center gap-4">
        <div className="flex shrink-0 flex-col items-end gap-1 whitespace-nowrap">
          <p className="text-primary text-[12px] font-bold">
            현재 게시 구성 · {publishedCount}개 섹션
          </p>
          <p className="text-secondary text-[11px]">
            {lastRelease
              ? describeLastRelease(
                  lastRelease.actorName,
                  lastRelease.appliedAt,
                )
              : ''}
          </p>
        </div>
        <Button
          variant="secondary"
          size="sm"
          label="보류 되돌리기"
          isDisabled={!hasPending}
          onClick={onDiscard}
        />
        <Button
          variant="primary"
          size="sm"
          label={`게시 구성 반영 (${changes.total}건)`}
          isDisabled={!hasPending}
          isLoading={isApplying}
          onClick={onApply}
        />
      </div>
    </section>
  )
}
