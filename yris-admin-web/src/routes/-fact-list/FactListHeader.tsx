import { Link } from '@tanstack/react-router'
import { Banner } from '@astryxdesign/core/Banner'
import { Button } from '@astryxdesign/core/Button'
import { useInfiniteQuery } from '@tanstack/react-query'
import { factListQueryOptions } from '@/api/fact-list'
import { FACT_LIST_MESSAGES, songsHiddenNotice } from './messages'
import type { FactSearch } from './search-schema'

/** 머리 — 블록 뷰로 돌아가는 링크와, 목록에서 빠진 수집 삽입곡 수의 안내(삽입곡 링크 탭으로). */
export function FactListHeader({
  animeId,
  search,
}: {
  animeId: number
  search: FactSearch
}) {
  const list = useInfiniteQuery(factListQueryOptions(animeId, search))
  const hiddenSongs = list.data?.pages[0]?.summary.readOnlyHiddenCount ?? 0
  const animeIdParam = String(animeId)

  return (
    <div className="flex flex-wrap items-center gap-3">
      <h1 className="sr-only">{FACT_LIST_MESSAGES.pageTitle}</h1>
      <Link
        to="/anime/$animeId/blocks/views"
        params={{ animeId: animeIdParam }}
        className="text-brand-coral text-[13px] font-bold"
      >
        {FACT_LIST_MESSAGES.backToViews}
      </Link>
      {hiddenSongs > 0 && (
        <p className="text-secondary text-[12.5px]">
          {songsHiddenNotice(hiddenSongs)}{' '}
          <Link
            to="/anime/$animeId/song-links"
            params={{ animeId: animeIdParam }}
            search={{ filter: 'all', q: '' }}
            className="text-brand-coral font-bold"
          >
            삽입곡 링크 탭
          </Link>
        </p>
      )}
    </div>
  )
}

/** 필드 규칙을 못 읽었을 때의 배너 — 목록은 원래 필드 이름으로 그대로 선다. */
export function FactRulesBanner({ onRetry }: { onRetry: () => void }) {
  return (
    <Banner
      status="warning"
      title={FACT_LIST_MESSAGES.rulesFailed}
      endContent={
        <Button
          variant="secondary"
          size="sm"
          label="다시 시도"
          aria-label="필드 이름표 다시 시도"
          onClick={onRetry}
        />
      }
    />
  )
}
