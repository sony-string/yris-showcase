import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { dashboardSummaryQueryOptions } from '@/api/dashboard'
import type { DashboardSummary } from '@/schemas/dashboard'
import { AreaError } from '@/components/AreaError'

interface Tile {
  field: keyof DashboardSummary
  label: string
  /** 수치가 무엇을 센 값인지 한 줄로 밝힌다 — 라벨만으로는 모수가 드러나지 않는다. */
  caption: string
}

const TILES: Tile[] = [
  { field: 'animeCount', label: '등록 작품', caption: '등록 전량 · 철회 포함' },
  {
    field: 'runningAnimeCount',
    label: '실행 중',
    caption: '잡이 대기·실행 중인 작품',
  },
  {
    field: 'failedAnimeCount',
    label: '최근 실행 실패',
    caption: '최근 실행이 실패',
  },
  {
    field: 'pendingReviewViewCount',
    label: '검수 대기 뷰',
    caption: 'draft + validated 뷰',
  },
]

function SummarySection({ children }: { children: ReactNode }) {
  return <section aria-label="현황 요약">{children}</section>
}

/** 전체 현황 4수치. 목록과 같은 주기로 갱신되어 두 영역이 같은 시점을 그린다. */
export function SummaryTiles() {
  const { data, isPending, isError, refetch } = useQuery(
    dashboardSummaryQueryOptions,
  )

  if (isPending) {
    return (
      <SummarySection>
        <div className="border-border bg-surface rounded-lg border">
          <p className="text-secondary py-10 text-center text-[13px]">
            불러오는 중
          </p>
        </div>
      </SummarySection>
    )
  }

  if (isError) {
    return (
      <SummarySection>
        <div className="border-border bg-surface rounded-lg border">
          <AreaError
            area="현황 요약"
            onRetry={() => {
              void refetch()
            }}
          />
        </div>
      </SummarySection>
    )
  }

  return (
    <SummarySection>
      <div className="grid grid-cols-4 gap-5">
        {TILES.map((tile) => (
          <div
            key={tile.field}
            role="group"
            aria-label={tile.label}
            className="border-border bg-surface flex flex-col gap-2 rounded-lg border px-6 py-5"
          >
            <p className="text-secondary text-[12px]">{tile.label}</p>
            <p className="text-primary text-[30px] leading-none font-bold">
              {data[tile.field]}
            </p>
            <p className="text-secondary text-[11px]">{tile.caption}</p>
          </div>
        ))}
      </div>
    </SummarySection>
  )
}
