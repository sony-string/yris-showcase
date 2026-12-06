import { useEffect, useState } from 'react'
import { COWATCH_STATUSES } from '@/schemas/cowatch-titles'
import type { CowatchStatus } from '@/schemas/cowatch-titles'
import { statusLabel } from './messages'

/** 마지막 입력 뒤 이만큼 멈추면 주소를 바꾼다(web §2 목록). */
const SEARCH_DEBOUNCE_MS = 400

interface TitleListFiltersProps {
  query?: string
  status?: CowatchStatus
  /** 검색어 확정 — 빈 검색어는 `undefined`다. 주소를 **교체**로 바꾼다(기록 없음). */
  onQueryChange: (query: string | undefined) => void
  onStatusChange: (status: CowatchStatus | undefined) => void
}

/**
 * 목록 조건 줄의 두 칸 — 상태 거르기와 TMDB 작품명 검색(시안 230.0 filter-row 순서).
 * 줄의 나머지(건수·버튼)는 목록 쪽이 붙인다.
 *
 * 검색은 400ms 멈춤으로 확정한다. 글자마다 주소를 바꾸면 뒤로 가기가 글자 단위로 되감기므로
 * 검색어는 기록 없이 바꾼다. 상태는 고르는 순간 적용한다.
 */
export function TitleListFilters({
  query,
  status,
  onQueryChange,
  onStatusChange,
}: TitleListFiltersProps) {
  const [draft, setDraft] = useState(query ?? '')

  /**
   * 주소가 밖에서 바뀌면 입력칸도 따라간다 — 뒤로 가기, 그리고 **400 복구로 조건이 통째로
   * 풀렸을 때**다(렌더 중 조정 패턴, 문의 목록 선례).
   */
  const [appliedQuery, setAppliedQuery] = useState(query)
  if (query !== appliedQuery) {
    setAppliedQuery(query)
    setDraft(query ?? '')
  }

  useEffect(() => {
    const next = draft.trim()
    if (next === (query ?? '')) return
    const timer = setTimeout(
      () => onQueryChange(next === '' ? undefined : next),
      SEARCH_DEBOUNCE_MS,
    )
    return () => clearTimeout(timer)
  }, [draft, query, onQueryChange])

  return (
    <>
      <label className="border-border bg-surface flex h-[39px] w-[120px] items-center rounded-[10px] border px-3.5">
        <span className="sr-only">상태</span>
        <select
          aria-label="상태"
          value={status ?? ''}
          onChange={(event) =>
            onStatusChange(
              event.target.value === ''
                ? undefined
                : (event.target.value as CowatchStatus),
            )
          }
          className="text-primary w-full bg-transparent text-[11px] font-medium outline-none"
        >
          <option value="">상태 전체</option>
          {COWATCH_STATUSES.map((value) => (
            <option key={value} value={value}>
              {statusLabel(value)}
            </option>
          ))}
        </select>
      </label>
      <input
        type="search"
        aria-label="TMDB 작품명 검색"
        placeholder="TMDB 작품명 검색"
        value={draft}
        onChange={(event) => setDraft(event.target.value)}
        className="border-border bg-surface text-primary placeholder:text-primary h-[39px] w-[200px] rounded-[10px] border px-3.5 text-[11px] font-medium outline-none"
      />
    </>
  )
}
