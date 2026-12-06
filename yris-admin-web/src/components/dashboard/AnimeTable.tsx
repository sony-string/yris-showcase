import { useEffect } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import {
  Badge,
  InternationalizationProvider,
  Pagination,
} from '@astryxdesign/core'
import type { BadgeVariant } from '@astryxdesign/core'
import { animeWorkspacePageQueryOptions } from '@/api/anime'
import type { AnimeWorkspaceRow, JobStatus } from '@/schemas/anime'
import { AreaError } from '@/components/AreaError'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import { EpisodeCountChips } from './EpisodeCountChips'

interface AnimeTableProps {
  page: number
  onPageChange: (page: number) => void
}

interface StatusBadge {
  label: string
  variant: BadgeVariant
  /** 취소는 같은 회색이되 한 톤 약하게 — 철회됨과 눈으로 갈린다. */
  isWeakened?: boolean
}

const JOB_STATUS_BADGES: Record<JobStatus, StatusBadge> = {
  // 대기는 실행 중과 같은 파랑 계열의 옅은 톤 — 회색 무리(취소·철회됨)와 갈린다.
  queued: { label: '대기', variant: 'cyan' },
  running: { label: '실행 중', variant: 'blue' },
  succeeded: { label: '성공', variant: 'green' },
  failed: { label: '실패', variant: 'red' },
  canceled: { label: '취소', variant: 'neutral', isWeakened: true },
}

/** Astryx 기본 문구가 영어라 이 화면에서 쓰는 조작 이름만 한국어로 덮는다. */
const PAGINATION_MESSAGES = {
  ko: {
    '@astryx.pagination.label': '작품 목록 페이지',
    '@astryx.pagination.previous': '이전 페이지',
    '@astryx.pagination.next': '다음 페이지',
    '@astryx.pagination.goToPage': '{page, number}페이지',
  },
}

function requestedRangeText(row: AnimeWorkspaceRow) {
  return row.requestedRange
    ? `누적 요청 ${row.requestedRange.start}–${row.requestedRange.end}화`
    : '요청 이력 없음'
}

/** 작품 워크스페이스 목록 — 행 필드·회차 칩·마지막 검수·번호 페이징·빈 상태를 그린다. */
export function AnimeTable({ page, onPageChange }: AnimeTableProps) {
  const { data, isPending, isError, refetch } = useQuery(
    animeWorkspacePageQueryOptions(page),
  )

  const lastPage = data
    ? Math.max(1, Math.ceil(data.totalCount / data.size))
    : 1
  // 폴링으로 전체 건수가 줄어 지금 페이지가 범위 밖이 되면 마지막 페이지로 되돌린다.
  // 전량이 사라진 경우도 같은 계산으로 1페이지에 서고, 화면은 빈 상태를 먼저 그린다.
  const isOutOfRange = data != null && page > lastPage

  useEffect(() => {
    if (isOutOfRange) {
      onPageChange(lastPage)
    }
  }, [isOutOfRange, lastPage, onPageChange])

  if (isPending) {
    return (
      <p className="text-secondary py-16 text-center text-[13px]">
        불러오는 중
      </p>
    )
  }

  if (isError) {
    return (
      <AreaError
        area="작품 목록"
        onRetry={() => {
          void refetch()
        }}
      />
    )
  }

  if (data.totalCount === 0) {
    return (
      <div
        role="status"
        className="flex flex-col items-center gap-5 py-24 text-center"
      >
        <p className="text-secondary text-[13px]">
          등록된 작품이 없습니다. 작품을 등록하면 파이프라인 현황이 여기에
          표시됩니다.
        </p>
        <Link
          to="/anime/manage/new"
          className="bg-accent text-on-accent rounded-full px-4 py-2 text-[13px] font-bold"
        >
          작품 등록
        </Link>
      </div>
    )
  }

  const firstItemNumber = (data.page - 1) * data.size + 1
  const lastItemNumber = firstItemNumber + data.items.length - 1

  return (
    <div className="flex flex-col gap-4">
      {/* 열 이름은 화면에 두지 않는다(시안) — 스크린리더에는 남겨 표의 뜻이 사라지지 않게 한다. */}
      <table
        aria-label="작품 워크스페이스 목록"
        className="w-full border-collapse"
      >
        <thead className="sr-only">
          <tr>
            <th scope="col">작품</th>
            <th scope="col">마지막 검수</th>
            <th scope="col">검수 대기 뷰</th>
          </tr>
        </thead>
        <tbody>
          {data.items.map((row) => {
            const status =
              row.latestJobStatus && JOB_STATUS_BADGES[row.latestJobStatus]

            return (
              // 행 어디를 눌러도 이동하도록 제목 링크를 행 전체로 늘린다 — 그 기준점이다.
              <tr key={row.animeId} className="border-border relative border-b">
                <td className="py-3.5 pr-4">
                  <div className="flex items-center gap-2">
                    <Link
                      to="/anime/$animeId"
                      params={{ animeId: String(row.animeId) }}
                      className="text-primary max-w-[420px] truncate text-[15px] font-bold after:absolute after:inset-0 after:content-['']"
                      // 표시명이 길면 잘리므로 전체 값을 툴팁으로 남긴다.
                      title={row.displayTitle}
                    >
                      {row.displayTitle}
                    </Link>
                    {row.isWithdrawn && (
                      <Badge variant="neutral" label="철회됨" />
                    )}
                    {status && (
                      <Badge
                        variant={status.variant}
                        label={status.label}
                        className={status.isWeakened ? 'opacity-70' : undefined}
                      />
                    )}
                    <EpisodeCountChips seasons={row.episodeSeasons} />
                  </div>
                  <p className="text-secondary mt-1 text-[12px]">
                    {`anime_id ${row.animeId} · 실행 이력 ${row.jobCount}건 · ${requestedRangeText(row)}`}
                  </p>
                </td>
                {/* 검수 이력이 없으면 칸을 비운다 — 대시·안내 문구를 두지 않는다. */}
                <td className="w-[150px] py-3.5 pr-4 align-middle">
                  {row.lastReview && (
                    <>
                      <p className="text-primary text-[13px] font-bold">
                        {row.lastReview.actorName}
                      </p>
                      <p className="text-secondary text-[11px]">
                        {`마지막 검수 · ${formatShortTimestamp(row.lastReview.occurredAt)}`}
                      </p>
                    </>
                  )}
                </td>
                <td className="w-[120px] py-3.5 text-right align-middle">
                  <p className="text-primary text-[17px] font-bold">
                    {row.pendingReviewViewCount}
                  </p>
                  <p className="text-secondary text-[11px]">검수 대기 뷰</p>
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>

      <div className="flex items-center justify-between gap-4">
        <p className="text-secondary text-[13px]">
          {`${firstItemNumber}–${lastItemNumber} / 전체 ${data.totalCount}개`}
        </p>
        <InternationalizationProvider
          locale="ko"
          overrides={PAGINATION_MESSAGES}
        >
          <Pagination
            page={page}
            onChange={onPageChange}
            totalItems={data.totalCount}
            pageSize={data.size}
          />
        </InternationalizationProvider>
      </div>
    </div>
  )
}
