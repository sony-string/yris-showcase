import { useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { revealActivitiesQueryOptions } from '@/api/name-reveals'
import { AreaError } from '@/components/AreaError'
import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import { formatTimestamp } from '@/lib/format-timestamp'
import type { RevealActivityRow } from '@/schemas/name-reveals'
import { BADGE } from './controls'
import {
  ACTIVITY_MESSAGES,
  describeQueryFailure,
  describeRevealActor,
  describeRevealChange,
  describeRevealValue,
  formatCountLine,
} from './messages'

const COLUMNS = [
  { label: '시각', width: 'w-[140px]' },
  { label: '이름', width: 'w-[200px]' },
  { label: '종류', width: 'w-[110px]' },
  { label: '이전 → 새', width: 'w-[230px]' },
  { label: '행위자', width: 'w-[140px]' },
  { label: '사유', width: '' },
]

/**
 * 공개 회차 서브 탭의 패널 — 변경 기록을 한 쪽 20개로 보인다. 필터가 없고 쪽만 옮긴다.
 *
 * 이 패널이 마운트돼야 조회가 처음 나간다 — 다른 서브 탭을 열어 둔 동안 미리 돌리지 않는다.
 */
export function RevealActivityPanel({ animeId }: { animeId: number }) {
  const [page, setPage] = useState(1)
  const { data, isPending, isError, error, refetch, isPlaceholderData } =
    useQuery({
      ...revealActivitiesQueryOptions(animeId, page),
      placeholderData: keepPreviousData,
    })

  if (isPending) {
    return (
      <p className="text-secondary px-[22px] py-5 text-[13px]">
        {ACTIVITY_MESSAGES.loading}
      </p>
    )
  }
  if (isError) {
    const failure = describeQueryFailure(error)
    return (
      <div className="px-[22px] pb-5">
        <AreaError
          area={ACTIVITY_MESSAGES.revealsTab}
          message={failure.message}
          onRetry={
            failure.retryable
              ? () => {
                  void refetch()
                }
              : undefined
          }
        />
      </div>
    )
  }
  if (data.page.totalCount === 0) {
    return (
      <p
        role="status"
        className="border-border text-secondary border-t py-10 text-center text-[13px]"
      >
        {ACTIVITY_MESSAGES.emptyReveals}
      </p>
    )
  }

  const rows = data.page.items
  return (
    <div
      aria-busy={isPlaceholderData}
      className={`mt-4 flex flex-col ${isPlaceholderData ? 'opacity-60' : ''}`}
    >
      <div className="overflow-x-auto">
        <table
          aria-label="공개 회차 변경 목록"
          className="w-full min-w-[960px] table-fixed border-collapse"
        >
          <thead>
            <tr className="bg-muted border-border text-secondary border-t text-left text-[11px]">
              {COLUMNS.map((column, index) => (
                <th
                  key={column.label}
                  scope="col"
                  className={`${column.width} px-[14px] py-[9px] font-medium ${index === 0 ? 'pl-[22px]' : ''}`}
                >
                  {column.label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <RevealChangeRow key={row.changeId} row={row} />
            ))}
          </tbody>
        </table>
      </div>
      <MetadataPagination
        label="공개 회차 변경 목록 페이지"
        page={data.page.page}
        onPageChange={setPage}
        totalItems={data.page.totalCount}
        countLabel={formatCountLine(
          data.page.page,
          data.page.size,
          rows.length,
          data.page.totalCount,
          ACTIVITY_MESSAGES.revealSortNote,
        )}
      />
    </div>
  )
}

/** 사유 칸 — 사람의 사유, 없으면 고정을 푼 새 표기, 둘 다 없으면 「—」다. */
function describeReason(row: RevealActivityRow) {
  if (row.reason) return row.reason
  if (row.addedSurfaces.length > 0) {
    return `새 표기 ${row.addedSurfaces.join(' · ')}`
  }
  return '—'
}

function RevealChangeRow({ row }: { row: RevealActivityRow }) {
  return (
    <tr className="border-border border-t align-top text-[12.5px]">
      <td className="text-secondary px-[14px] py-[10px] pl-[22px] whitespace-nowrap">
        {formatTimestamp(row.createdAt)}
      </td>
      <td className="text-primary px-[14px] py-[10px]">
        {row.surface ?? row.nameKey}
      </td>
      <td className="px-[14px] py-[10px]">
        <span className={BADGE}>{describeRevealChange(row.changeKind)}</span>
      </td>
      <td className="text-primary px-[14px] py-[10px]">
        {describeRevealValue(row.before)}
        <span className="text-secondary mx-1">{' → '}</span>
        {describeRevealValue(row.after)}
      </td>
      <td className="text-primary px-[14px] py-[10px] whitespace-nowrap">
        {describeRevealActor(row.actor)}
      </td>
      <td className="text-secondary px-[14px] py-[10px] pr-[22px] whitespace-pre-wrap">
        {describeReason(row)}
      </td>
    </tr>
  )
}
