import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import {
  Badge,
  InternationalizationProvider,
  Pagination,
  Skeleton,
} from '@astryxdesign/core'
import { publishEpisodeListQueryOptions } from '@/api/publish'
import { AreaError } from '@/components/AreaError'
import { useEpisodeDisplayLabel } from '@/lib/use-episode-display-label'
import { PUBLISH_MESSAGES } from './messages'
import { useEpisodeVisibility } from './use-episode-visibility'

/** Astryx 기본 문구가 영어라 이 목록에서 쓰는 조작 이름만 한국어로 덮는다. */
const PAGINATION_MESSAGES = {
  ko: {
    '@astryx.pagination.label': '회차 공개 상태 페이지',
    '@astryx.pagination.previous': '이전 페이지',
    '@astryx.pagination.next': '다음 페이지',
    '@astryx.pagination.goToPage': '{page, number}페이지',
  },
}

/**
 * 회차 공개 목록 (FR-14 · US-5.1·5.3).
 *
 * **페이지네이션이다** — 계약이 `page&size`이고 200화·4,000화가 실제 규모다(ARCH §2). 무한
 * 스크롤이면 토글 뒤 무효화에서 누적분 전량을 다시 받는다(§2 공개 8-1항).
 *
 * 줄 자체가 토글 버튼이고 확인을 받지 않는다 — 훑으며 여닫는 자리이기 때문이다(§2 공개 11-1항).
 * **낙관적으로 미리 뒤집지 않는다**: 응답 전에는 pill이 그대로다(§2 공개 13항).
 */
export function EpisodeVisibilityList({ animeId }: { animeId: number }) {
  const [page, setPage] = useState(1)
  const { data, isPending, isError, refetch } = useQuery(
    publishEpisodeListQueryOptions(animeId, page),
  )
  const episode = useEpisodeVisibility(animeId)
  const displayLabelOf = useEpisodeDisplayLabel(animeId)

  if (isPending) return <Skeleton height={240} radius={2} />

  if (isError) {
    return (
      <AreaError
        area="회차 공개 상태"
        onRetry={() => {
          void refetch()
        }}
      />
    )
  }

  if (data.totalCount === 0) {
    return (
      <p role="status" className="text-secondary py-14 text-center text-[13px]">
        {PUBLISH_MESSAGES.episodeAxisEmpty}
      </p>
    )
  }

  return (
    <div className="flex flex-col gap-3">
      <ul className="border-border bg-surface flex flex-col rounded-[12px] border">
        {data.items.map((row) => {
          const isOpened = row.publishStatus === 'opened'
          const displayLabel = displayLabelOf(row.absoluteNumber)
          return (
            <li
              key={row.episodeId}
              className="border-border border-b last:border-b-0"
            >
              <button
                type="button"
                className="flex w-full items-center justify-between gap-3 px-3.5 py-2.5 text-left"
                // 한 화면에 200줄이 서므로 이름에 회차를 실어 고유하게 만든다.
                aria-label={`${row.absoluteNumber}화 ${isOpened ? '가리기' : '공개'}`}
                disabled={episode.pendingEpisodeId === row.episodeId}
                onClick={() =>
                  episode.toggleEpisode(
                    row.episodeId,
                    isOpened ? 'closed' : 'opened',
                  )
                }
              >
                {/* 회차 축은 통산이다 — 사용자에게 보이는 번호는 대조용으로 옆에 작게 붙인다(PRD-FDH-371 SD-5). */}
                <span className="text-primary text-[13px] font-bold">
                  {`${row.absoluteNumber}화`}
                  {displayLabel && (
                    <span className="text-secondary ml-2 text-[12px] font-normal">
                      {displayLabel}
                    </span>
                  )}
                </span>
                <Badge
                  variant={isOpened ? 'green' : 'red'}
                  label={row.publishStatus}
                />
              </button>
            </li>
          )
        })}
      </ul>

      {episode.failure && (
        <p role="alert" className="text-brand-coral text-[12px]">
          {episode.failure}
        </p>
      )}

      <div className="flex items-center justify-between gap-4">
        <p className="text-secondary text-[12px]">
          {`전체 ${data.totalCount}화`}
        </p>
        <InternationalizationProvider
          locale="ko"
          overrides={PAGINATION_MESSAGES}
        >
          <Pagination
            page={page}
            onChange={setPage}
            totalItems={data.totalCount}
            pageSize={data.size}
          />
        </InternationalizationProvider>
      </div>
    </div>
  )
}
