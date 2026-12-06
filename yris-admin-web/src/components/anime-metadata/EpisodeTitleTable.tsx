import { useState } from 'react'
import type { ReactNode } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import {
  animeMetadataSummaryQueryOptions,
  applyCollectedEpisodeTitles,
  episodeMetadataListQueryOptions,
} from '@/api/anime-metadata'
import { AreaError } from '@/components/AreaError'
import { ApplyConfirmDialog } from './ApplyConfirmDialog'
import { EpisodeTitleRow } from './EpisodeTitleRow'
import { MetadataDisclosure } from './MetadataDisclosure'
import { MetadataPagination } from './MetadataPagination'
import { MetadataSection } from './MetadataSection'
import { OUTLINE_BUTTON } from './controls'
import {
  applyTargetCount,
  isPendingEpisode,
  summarizeApply,
} from './apply-preview'
import {
  METADATA_MESSAGES,
  describeApplyFailure,
  formatApplyButton,
  formatApplyOutcome,
  formatCollapseLabel,
  formatEpisodeCounts,
} from './messages'
import { clampPage, pageSlice } from '@/lib/pagination'
import { useEpisodeDisplayLabel } from '@/lib/use-episode-display-label'
import { useMetadataRefresh } from './use-metadata-refresh'

const SECTION_TITLE = '회차 제목'

/**
 * 5열 — 마지막 열은 조작 자리라 시안에 머리글이 없다(Figma `Row/Header`).
 *
 * 이름 자체는 남긴다 — 화면에서 지워도 스크린 리더에는 열 이름이 있어야 「교정」 버튼이
 * 어느 열에 속하는지 읽힌다.
 */
const COLUMNS = [
  { label: '통산 회차', width: 'w-[92px]', isVisible: true },
  { label: 'EN 제목', width: '', isVisible: true },
  { label: 'KO 제목', width: '', isVisible: true },
  { label: '상태', width: 'w-[150px]', isVisible: true },
  { label: '교정', width: 'w-[164px]', isVisible: false },
]

/**
 * 회차 제목 영역 — 목록·칸 단위 교정·수집분 반영을 함께 진다.
 *
 * 「처리 대상만」이 기본이고, 쪽은 **지금 보이는 행**에서 나눈다(SPEC §2) — 서버가 전량을
 * 내리므로 쪽을 갈아 끼워도 재조회가 없다.
 */
export function EpisodeTitleTable({
  animeId,
  onGoToSourceMapping,
}: {
  animeId: string
  onGoToSourceMapping: () => void
}) {
  const { data, isPending, isError, refetch } = useQuery(
    episodeMetadataListQueryOptions(animeId),
  )
  const summary = useQuery(animeMetadataSummaryQueryOptions(animeId))
  const refresh = useMetadataRefresh(animeId)
  const displayLabelOf = useEpisodeDisplayLabel(animeId)
  const [isAppliedOpen, setAppliedOpen] = useState(false)
  const [page, setPage] = useState(1)
  const [isConfirmOpen, setConfirmOpen] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)

  const applyMutation = useMutation({
    mutationFn: () => applyCollectedEpisodeTitles(animeId),
    onSuccess: (result) => {
      setConfirmOpen(false)
      // 행별 결과가 최종 사실이다 — 확인 단계의 요약이 아니라 이 값을 그린다.
      setNotice(formatApplyOutcome(result.results))
      refresh()
    },
    onError: (error) => {
      setConfirmOpen(false)
      setNotice(describeApplyFailure(error))
      // 게시 전 거절이면 목록도 이미 바뀌었을 수 있다 — 서버 값으로 다시 세운다.
      refresh()
    },
  })

  if (isPending) {
    return (
      <EpisodeShell>
        <p className="text-secondary px-[22px] pb-5 text-[13px]">
          {METADATA_MESSAGES.loading}
        </p>
      </EpisodeShell>
    )
  }

  if (isError) {
    return (
      <EpisodeShell>
        <div className="px-[22px] pb-5">
          <AreaError
            area={SECTION_TITLE}
            onRetry={() => {
              void refetch()
            }}
          />
        </div>
      </EpisodeShell>
    )
  }

  const appliedCount = data.totalCount - data.pendingCount
  const visibleRows = isAppliedOpen
    ? data.items
    : data.items.filter(isPendingEpisode)
  const currentPage = clampPage(page, visibleRows.length)
  const preview = summarizeApply(data.items)

  return (
    <EpisodeShell
      action={
        summary.data?.applyAvailable === true ? (
          <button
            type="button"
            className={`${OUTLINE_BUTTON} font-bold`}
            disabled={applyTargetCount(preview) === 0}
            onClick={() => setConfirmOpen(true)}
          >
            {formatApplyButton(applyTargetCount(preview))}
          </button>
        ) : undefined
      }
    >
      {/* 반영 실행 수단을 아예 그리지 않는 대신 왜 없는지를 남긴다(ARCH §6 D-9). */}
      {summary.data?.applyAvailable === false && (
        <p className="text-secondary px-[22px] pb-3 text-[13px]">
          {METADATA_MESSAGES.applyLocked}
        </p>
      )}

      {notice && (
        <p
          role="status"
          className="border-border text-primary border-t px-[22px] py-2 text-[13px]"
        >
          {notice}
        </p>
      )}

      {data.totalCount === 0 ? (
        <p
          role="status"
          className="border-border text-secondary border-t py-10 text-center text-[13px]"
        >
          {METADATA_MESSAGES.emptyEpisodes}
        </p>
      ) : (
        <>
          <table
            aria-label="회차 제목 목록"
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
                <EpisodeTitleRow
                  key={row.episodeOrdinal}
                  animeId={animeId}
                  row={row}
                  displayLabel={displayLabelOf(row.episodeOrdinal)}
                  onSaved={refresh}
                  onGoToSourceMapping={onGoToSourceMapping}
                />
              ))}
            </tbody>
          </table>

          {appliedCount > 0 && (
            <MetadataDisclosure
              label={formatCollapseLabel(
                '반영이 끝난 회차',
                appliedCount,
                isAppliedOpen,
              )}
              isOpen={isAppliedOpen}
              onToggle={() => {
                setAppliedOpen((open) => !open)
                setPage(1)
              }}
            />
          )}

          <MetadataPagination
            label="회차 제목 목록 페이지"
            page={currentPage}
            onPageChange={setPage}
            totalItems={visibleRows.length}
            countLabel={formatEpisodeCounts(data)}
          />
        </>
      )}

      {isConfirmOpen && (
        <ApplyConfirmDialog
          preview={preview}
          isSubmitting={applyMutation.isPending}
          onConfirm={() => applyMutation.mutate()}
          onClose={() => setConfirmOpen(false)}
        />
      )}
    </EpisodeShell>
  )
}

/** 로딩·오류·정상이 같은 머리를 쓴다 — 영역 이름과 꼬리표가 상태마다 달라지면 안 된다. */
function EpisodeShell({
  action,
  children,
}: {
  action?: ReactNode
  children: ReactNode
}) {
  return (
    <MetadataSection
      title={SECTION_TITLE}
      step={2}
      description={METADATA_MESSAGES.episodeSectionDescription}
      timing={METADATA_MESSAGES.episodeTiming}
      action={action}
    >
      {children}
    </MetadataSection>
  )
}
