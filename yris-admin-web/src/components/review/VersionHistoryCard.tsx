import { useState } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import { Button } from '@astryxdesign/core'
import { selectActiveVersion, viewVersionsQueryOptions } from '@/api/review'
import { AreaError } from '@/components/AreaError'
import { ReviewCard } from './ReviewCard'
import { VersionHistoryRow } from './VersionHistoryRow'
import {
  REVIEW_MESSAGES,
  describeActiveVersionFailure,
  formatRegenBadge,
} from './messages'

const CARD_TITLE = '판 이력'

interface VersionHistoryCardProps {
  viewKey: string
  /** 지금 프리뷰가 그리는 판. null이면 대표 판이다. */
  viewedVersion: number | null
  /** 판을 고르면 프리뷰가 그 판으로 바뀐다. null은 대표 판으로 돌아온다는 뜻이다. */
  onViewVersion: (version: number | null) => void
  /** 대표 지정이 끝나면 재조회 지도를 태운다 — 판 이력과 상세가 함께 갱신된다. */
  onActiveVersionChanged: () => void
}

/**
 * 판 이력 카드 — 판 행·프리뷰 전환·대표 지정·재생성 배지.
 *
 * 판 줄을 누르면 **프리뷰가 그 판의 본문으로 바뀐다**(대표 판 줄을 다시 누르면 돌아온다).
 * 열람은 게시 중에도 항상 열려 있고, 대표 지정만 게시 중에 잠긴다. 재생성 신판이 자동으로
 * 대표가 된 뷰는 직전 게시 판으로 한 번에 되돌릴 통로를 함께 그린다.
 */
export function VersionHistoryCard({
  viewKey,
  viewedVersion,
  onViewVersion,
  onActiveVersionChanged,
}: VersionHistoryCardProps) {
  const { data, isPending, isError, refetch } = useQuery(
    viewVersionsQueryOptions(viewKey),
  )
  const [notice, setNotice] = useState<string | null>(null)

  const selectMutation = useMutation({
    mutationFn: (version: number) => selectActiveVersion(viewKey, version),
    onSuccess: () => {
      setNotice(null)
      onActiveVersionChanged()
    },
    onError: (error) => setNotice(describeActiveVersionFailure(error)),
  })

  if (isPending) {
    return (
      <ReviewCard title={CARD_TITLE}>
        <p className="text-secondary text-[13px]">{REVIEW_MESSAGES.loading}</p>
      </ReviewCard>
    )
  }

  if (isError) {
    return (
      <ReviewCard title={CARD_TITLE}>
        <AreaError
          area={CARD_TITLE}
          onRetry={() => {
            void refetch()
          }}
        />
      </ReviewCard>
    )
  }

  const activeVersion = data.items.find((item) => item.isActive)
  const isLocked = activeVersion?.status === 'published'
  // 직전 게시 판 — 재생성 신판이 대표가 됐어도 서빙은 이 판이 계속 나간다.
  const publishedVersion = data.items.find(
    (item) => !item.isActive && item.versionPublishedAt !== null,
  )
  const isRegenPending =
    activeVersion !== undefined &&
    activeVersion.status !== 'published' &&
    publishedVersion !== undefined

  return (
    <ReviewCard
      title={CARD_TITLE}
      description="판을 누르면 프리뷰가 그 판으로 바뀝니다"
    >
      {isRegenPending && publishedVersion && (
        <div className="flex flex-col gap-2">
          <p className="text-brand-coral text-[12px]">
            {formatRegenBadge(publishedVersion.version)}
          </p>
          <Button
            variant="secondary"
            size="sm"
            label={`직전 판 v${publishedVersion.version}으로 복귀`}
            isLoading={selectMutation.isPending}
            onClick={() => selectMutation.mutate(publishedVersion.version)}
          />
        </div>
      )}

      <ul className="flex flex-col gap-2">
        {data.items.map((version) => (
          <li key={version.version}>
            <VersionHistoryRow
              version={version}
              isLocked={isLocked}
              // 대표 판을 볼 때는 대표 줄이 곧 보는 중이다 — 프리뷰가 그 판을 그리고 있다.
              isViewed={
                viewedVersion === null
                  ? version.isActive
                  : viewedVersion === version.version
              }
              onView={() =>
                onViewVersion(version.isActive ? null : version.version)
              }
              onSelectActive={() => selectMutation.mutate(version.version)}
            />
          </li>
        ))}
      </ul>

      {isLocked && (
        <p className="text-secondary text-[12px]">
          {REVIEW_MESSAGES.activeVersionLocked}
        </p>
      )}

      {notice && (
        <p role="status" className="text-primary text-[12px]">
          {notice}
        </p>
      )}
    </ReviewCard>
  )
}
