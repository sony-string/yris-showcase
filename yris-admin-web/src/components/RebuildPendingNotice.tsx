import { useQuery } from '@tanstack/react-query'
import { Button } from '@astryxdesign/core/Button'
import { rebuildPendingQueryOptions } from '@/api/fact-list'
import { DASHBOARD_POLL_INTERVAL_MS } from '@/api/polling'
import { formatTimestamp } from '@/lib/format-timestamp'
import type { RebuildPending } from '@/schemas/fact-list'

interface RebuildPendingNoticeProps {
  animeId: string | number
  /** 개요 탭은 그 탭의 폴링 간격으로 다시 읽는다. 사실 목록은 폴링하지 않는다. */
  polling?: boolean
  /** 「새로 읽기」 — 주면 단추를 그린다. */
  onRefresh?: () => void
}

/** 「다음 증분 잡에서 다시 만들어질 뷰 n개 — 승인 a · …」 — 0인 칸은 뺀다. */
function formatRebuildPending(data: RebuildPending) {
  const parts = [
    ['승인', data.approved],
    ['게시 중', data.published],
    ['숨김', data.hidden],
    ['그 밖', data.other],
  ]
    .filter(([, count]) => count !== 0)
    .map(([label, count]) => `${label} ${count}`)
  const edited =
    data.adminEdited > 0
      ? ` · 사람 수정본 ${data.adminEdited}개 포함(다시 만든 내용이 달라지면 덮입니다)`
      : ''
  const recorded = data.latestRecordedAt
    ? ` · 기록 ${formatTimestamp(data.latestRecordedAt)}`
    : ''
  return `다음 증분 잡에서 다시 만들어질 뷰 ${data.total}개 — ${parts.join(' · ')}${edited}${recorded}`
}

/**
 * 다시 만들어질 뷰 안내 줄 — 「사실만 반영」이 사실을 바꿔 다음 증분 잡에서 다시 만들어질 뷰의
 * 수. 자기 조회라 실패해도 품은 카드는 그대로 서고 이 줄만 오류와 다시 시도를 보인다.
 */
export function RebuildPendingNotice({
  animeId,
  polling = false,
  onRefresh,
}: RebuildPendingNoticeProps) {
  const { data, isPending, isError, refetch } = useQuery({
    ...rebuildPendingQueryOptions(Number(animeId)),
    refetchInterval: polling ? DASHBOARD_POLL_INTERVAL_MS : false,
  })

  if (isError) {
    return (
      <div className="flex items-center gap-2 text-[12.5px]">
        <p className="text-secondary">
          다시 만들어질 뷰 수를 불러오지 못했습니다
        </p>
        <Button
          variant="secondary"
          size="sm"
          label="다시 시도"
          aria-label="다시 만들어질 뷰 수 다시 시도"
          onClick={() => {
            void refetch()
          }}
        />
      </div>
    )
  }
  if (isPending || data.total === 0) return null

  return (
    <div className="flex flex-wrap items-center gap-2 text-[12.5px]">
      <p role="status" className="text-primary">
        {formatRebuildPending(data)}
      </p>
      {onRefresh && (
        <Button
          variant="secondary"
          size="sm"
          label="새로 읽기"
          onClick={onRefresh}
        />
      )}
    </div>
  )
}
