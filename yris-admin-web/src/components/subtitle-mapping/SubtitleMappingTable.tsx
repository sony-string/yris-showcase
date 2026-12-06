import { useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { subtitleMappingsQueryOptions } from '@/api/subtitle-mapping'
import { AreaError } from '@/components/AreaError'
// 회차 메타 탭의 쪽 나누기 줄을 그대로 쓴다 — 산식(`lib/pagination`)과 조형 모두 같은 표 계열이다.
import { MetadataPagination } from '@/components/anime-metadata/MetadataPagination'
import { clampPage, pageSlice } from '@/lib/pagination'
import { SubtitleMappingRow } from './SubtitleMappingRow'
import { SUBTITLE_MESSAGES, formatSummary } from './messages'

/** 4열 — 마지막 열은 행 인라인 주소 입력이라 시안에 머리글이 없다(Figma 04.4A). */
const COLUMNS = [
  { label: '회차', width: 'w-[72px]', isVisible: true },
  { label: '상태', width: 'w-[110px]', isVisible: true },
  { label: '붙은 자막', width: '', isVisible: true },
  { label: '주소 매핑', width: 'w-[360px]', isVisible: false },
]

/**
 * 자막 매핑 표 — 회차 축 전량을 받아 쪽 나누기는 화면이 한다(ARCH §6 D-4).
 *
 * 행 상태를 화면이 판정하지 않는다 — 표면 대조·상태 산출은 서버 한 곳의 몫이고(ARCH §6 D-1),
 * 화면 상태는 서버 응답이 전부다(클라이언트 스토어 없음 — ARCH §3).
 */
export function SubtitleMappingTable({ animeId }: { animeId: string }) {
  const { data, isPending, isError, refetch } = useQuery(
    subtitleMappingsQueryOptions(animeId),
  )
  const [page, setPage] = useState(1)

  if (isPending) {
    return (
      <MappingShell>
        <p className="text-secondary px-[22px] pb-5 text-[13px]">
          {SUBTITLE_MESSAGES.loading}
        </p>
      </MappingShell>
    )
  }

  if (isError) {
    return (
      <MappingShell>
        <div className="px-[22px] pb-5">
          <AreaError
            area={SUBTITLE_MESSAGES.sectionTitle}
            onRetry={() => {
              void refetch()
            }}
          />
        </div>
      </MappingShell>
    )
  }

  const currentPage = clampPage(page, data.rows.length)
  const summary = formatSummary(data.source, data.unmappedCount, data.axisSize)

  return (
    <MappingShell summary={summary}>
      {data.axisSize === 0 ? (
        /* 방영 축이 아직 없는 작품 — 오류가 아니라 빈 상태다(US-1.8). */
        <p
          role="status"
          className="border-border text-secondary border-t py-10 text-center text-[13px]"
        >
          {SUBTITLE_MESSAGES.emptyAxis}
        </p>
      ) : (
        <>
          <table
            aria-label="자막 매핑 목록"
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
              {pageSlice(data.rows, currentPage).map((row) => (
                <SubtitleMappingRow
                  key={row.episodeOrdinal}
                  animeId={animeId}
                  row={row}
                />
              ))}
            </tbody>
          </table>

          <MetadataPagination
            label={SUBTITLE_MESSAGES.paginationLabel}
            page={currentPage}
            onPageChange={setPage}
            totalItems={data.rows.length}
            countLabel=""
          />
        </>
      )}
    </MappingShell>
  )
}

/** 로딩·오류·정상이 같은 머리를 쓴다 — 영역 이름과 요약이 상태마다 달라지면 안 된다(SPEC §2). */
function MappingShell({
  summary,
  children,
}: {
  summary?: string
  children: ReactNode
}) {
  return (
    <section
      aria-label={SUBTITLE_MESSAGES.sectionTitle}
      className="border-border bg-surface flex flex-col overflow-hidden rounded-[16px] border"
    >
      <header className="flex items-start justify-between gap-4 px-[22px] pt-[18px] pb-[14px]">
        <div className="flex min-w-0 flex-col gap-[3px]">
          <h2 className="text-primary text-[16px] font-black">
            {SUBTITLE_MESSAGES.sectionTitle}
          </h2>
          <p className="text-secondary text-[12.5px]">
            {SUBTITLE_MESSAGES.sectionDescription}
          </p>
        </div>
        {summary && (
          <p className="text-secondary shrink-0 text-[12px]">{summary}</p>
        )}
      </header>
      {children}
    </section>
  )
}
