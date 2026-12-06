import type {
  GuideRequestSort,
  GuideRequestStatusFilter,
} from '@/schemas/guide-requests'

const STATUS_OPTIONS: { value: GuideRequestStatusFilter; label: string }[] = [
  { value: 'preparing', label: '준비 중' },
  { value: 'all', label: '전체' },
]

const SORT_OPTIONS: { value: GuideRequestSort; label: string }[] = [
  { value: 'count', label: '요청 많은 순' },
  { value: 'recent', label: '최근 요청 순' },
]

interface GuideRequestFiltersProps {
  status: GuideRequestStatusFilter
  sort: GuideRequestSort
  onStatusChange: (status: GuideRequestStatusFilter) => void
  onSortChange: (sort: GuideRequestSort) => void
}

/**
 * 좁히기 줄 — 상태와 정렬 알약 둘. 고르는 순간 적용된다.
 *
 * 문의 목록과 같은 조형이다: 라벨을 컨트롤 안에 넣어 줄 높이를 한 칸으로 눌러야 그 아래 표가
 * 화면 위쪽에서 시작한다.
 */
export function GuideRequestFilters({
  status,
  sort,
  onStatusChange,
  onSortChange,
}: GuideRequestFiltersProps) {
  return (
    <div className="flex flex-wrap items-start gap-2">
      <label className="border-border bg-surface flex h-9 items-center gap-2 rounded-full border pr-3 pl-3.5">
        <span className="text-secondary text-[12px]">상태</span>
        <select
          value={status}
          onChange={(event) =>
            onStatusChange(event.target.value as GuideRequestStatusFilter)
          }
          className="text-primary bg-transparent text-[13px] font-bold outline-none"
        >
          {STATUS_OPTIONS.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
      </label>

      <label className="border-border bg-surface flex h-9 items-center gap-2 rounded-full border pr-3 pl-3.5">
        <span className="text-secondary text-[12px]">정렬</span>
        <select
          value={sort}
          onChange={(event) =>
            onSortChange(event.target.value as GuideRequestSort)
          }
          className="text-primary bg-transparent text-[13px] font-bold outline-none"
        >
          {SORT_OPTIONS.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
      </label>
    </div>
  )
}
