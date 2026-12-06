import { useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import {
  episodeMetadataListQueryOptions,
  sourceMappingListQueryOptions,
} from '@/api/anime-metadata'
import { AreaError } from '@/components/AreaError'
import type { SourceMappingRow as SourceMappingRowData } from '@/schemas/anime-metadata'
import { MetadataDisclosure } from './MetadataDisclosure'
import { MetadataPagination } from './MetadataPagination'
import { MetadataSection } from './MetadataSection'
import { SourceMappingRow } from './SourceMappingRow'
import {
  MAPPING_STATE_REVIEW_REQUIRED,
  METADATA_MESSAGES,
  formatCollapseLabel,
  formatSourceMappingCounts,
} from './messages'
import { clampPage, pageSlice } from '@/lib/pagination'

const SECTION_TITLE = '회차 제목 소스 매핑'

/**
 * 4열 + 조작 자리 — 마지막 열은 시안에 머리글이 없다(Figma `Row/Header`).
 *
 * 「소스가 준 값」 열의 머리글이 **정본이 아니라는 표시**를 진다 — 행마다 같은 문장을 반복하면
 * 정작 그 행에서 읽어야 할 방영일·실패 갈래가 묻힌다(§2 「제목의 정본이 아니라는 표시를 붙인다」).
 */
const COLUMNS = [
  { label: '소스 키', width: 'w-[108px]', isVisible: true },
  { label: METADATA_MESSAGES.sourceSnapshotColumn, width: '', isVisible: true },
  { label: '상태', width: 'w-[150px]', isVisible: true },
  { label: '통산 회차', width: 'w-[190px]', isVisible: true },
  { label: '확정', width: 'w-[106px]', isVisible: false },
]

/** 검수 필요·소화 대기 행이 처리 대상이다 — 자동으로 붙은 항목은 접힌다. */
function isPendingMapping(row: SourceMappingRowData) {
  return (
    row.mappingState === MAPPING_STATE_REVIEW_REQUIRED || row.commandPending
  )
}

/**
 * 소스 매핑 영역 — 회차 제목이 비는 근본 원인을 닫는 자리.
 *
 * 검수 필요 행을 위에 두고 자동으로 붙은 항목은 접어 둔다. 회차 후보는 회차 목록 조회의
 * 전량 건수에서 만든다 — 그 작품이 수집한 회차 축의 범위다(SPEC §3).
 */
export function SourceMappingTable({ animeId }: { animeId: string }) {
  const { data, isPending, isError, refetch } = useQuery(
    sourceMappingListQueryOptions(animeId),
  )
  const episodes = useQuery(episodeMetadataListQueryOptions(animeId))
  const [isAutoOpen, setAutoOpen] = useState(false)
  const [page, setPage] = useState(1)

  if (isPending) {
    return (
      <MappingShell>
        <p className="text-secondary px-[22px] pb-5 text-[13px]">
          {METADATA_MESSAGES.loading}
        </p>
      </MappingShell>
    )
  }

  if (isError) {
    return (
      <MappingShell>
        <div className="px-[22px] pb-5">
          <AreaError
            area={SECTION_TITLE}
            onRetry={() => {
              void refetch()
            }}
          />
        </div>
      </MappingShell>
    )
  }

  const pendingRows = data.items.filter(isPendingMapping)
  const autoCount = data.totalCount - pendingRows.length
  // 검수 필요가 위, 자동으로 붙은 항목이 아래다 — 손댈 행이 먼저 보여야 목록이 일이 된다.
  const visibleRows = isAutoOpen
    ? [...pendingRows, ...data.items.filter((row) => !isPendingMapping(row))]
    : pendingRows
  const currentPage = clampPage(page, visibleRows.length)
  const countLabel = formatSourceMappingCounts({
    totalCount: data.totalCount,
    reviewRequired: pendingRows.filter((row) => !row.commandPending).length,
    pendingConfirm: pendingRows.filter((row) => row.commandPending).length,
  })
  const ordinalOptions = Array.from(
    { length: episodes.data?.totalCount ?? 0 },
    (_, index) => ({ value: String(index + 1), label: `${index + 1}화` }),
  )

  return (
    <MappingShell countLabel={countLabel}>
      {data.totalCount === 0 ? (
        <p
          role="status"
          className="border-border text-secondary border-t py-10 text-center text-[13px]"
        >
          {METADATA_MESSAGES.emptySourceMappings}
        </p>
      ) : (
        <>
          <table
            aria-label="소스 매핑 목록"
            className="w-full table-fixed border-collapse"
          >
            <thead>
              <tr className="bg-muted border-border text-secondary border-t text-left text-[11px]">
                {COLUMNS.map((column, index) => (
                  <th
                    key={column.label}
                    scope="col"
                    className={`py-[9px] font-bold ${column.width} ${index === 0 ? 'pl-[22px]' : ''} ${index === COLUMNS.length - 1 ? 'pr-[22px]' : 'pr-[14px]'}`}
                  >
                    <span className={column.isVisible ? '' : 'sr-only'}>
                      {column.label}
                    </span>
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {pageSlice(visibleRows, currentPage).map((row) => (
                <SourceMappingRow
                  key={`${row.source}:${row.sourceKey}`}
                  animeId={animeId}
                  row={row}
                  ordinalOptions={ordinalOptions}
                />
              ))}
            </tbody>
          </table>

          {autoCount > 0 && (
            <MetadataDisclosure
              label={formatCollapseLabel(
                '자동으로 붙은 항목',
                autoCount,
                isAutoOpen,
              )}
              isOpen={isAutoOpen}
              onToggle={() => {
                setAutoOpen((open) => !open)
                setPage(1)
              }}
            />
          )}

          <MetadataPagination
            label="소스 매핑 목록 페이지"
            page={currentPage}
            onPageChange={setPage}
            totalItems={visibleRows.length}
            countLabel=""
          />
        </>
      )}
    </MappingShell>
  )
}

/** 로딩·오류·정상이 같은 머리를 쓴다 — 영역 이름과 꼬리표가 상태마다 달라지면 안 된다. */
function MappingShell({
  countLabel,
  children,
}: {
  countLabel?: string
  children: ReactNode
}) {
  return (
    <MetadataSection
      title={SECTION_TITLE}
      step={3}
      description={METADATA_MESSAGES.sourceMappingSectionDescription}
      timing={METADATA_MESSAGES.sourceMappingTiming}
      countLabel={countLabel}
    >
      {children}
    </MetadataSection>
  )
}
