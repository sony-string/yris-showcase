import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { tierTmdbPostersQueryOptions } from '@/api/tier-list'
import type { PosterNotice } from '@/components/poster/use-poster-crop'
import type { TierTmdbPoster } from '@/schemas/tier-list'

/** 마지막 입력 뒤 이만큼 멈추면 TMDB를 찾는다. */
const SEARCH_DEBOUNCE_MS = 400

interface TmdbPosterFieldProps {
  /** 칸에 보일 포스터 — 잘라 만든 대기 포스터, 없으면 지금 포스터. */
  shownUrl: string | null
  isPending: boolean
  /** 마지막으로 잘라 둔 TMDB 원본 주소 — 격자에서 「고름」으로 보인다. */
  pickedUrl: string | null
  /** 원본 받기·읽기 중 안내. */
  status: string | null
  notice: PosterNotice | null
  disabled: boolean
  onPick: (poster: TierTmdbPoster) => void
}

/**
 * 「포스터 (TMDB)」 칸(시안 AdminItemModal) — 검색어로 `GET /v1/tier-list/tmdb-posters`의 썸네일을 격자로
 * 보이고, 고르면 창이 원본을 받아 2:3 자르기로 넘긴다(`components/poster/`의 흐름 그대로).
 */
export function TmdbPosterField({
  shownUrl,
  isPending,
  pickedUrl,
  status,
  notice,
  disabled,
  onPick,
}: TmdbPosterFieldProps) {
  const [input, setInput] = useState('')
  const [query, setQuery] = useState('')

  useEffect(() => {
    const timer = setTimeout(() => setQuery(input.trim()), SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [input])

  const search = useQuery(tierTmdbPostersQueryOptions(query))
  const posters = search.data?.posters ?? []

  return (
    <div
      role="group"
      aria-label="포스터 (TMDB)"
      className="flex flex-col gap-2.5"
    >
      <p className="text-primary text-[12px] font-bold">포스터 (TMDB)</p>
      <div className="flex items-center gap-3">
        {shownUrl === null ? (
          <span className="border-border text-secondary flex h-[60px] w-10 shrink-0 items-center justify-center rounded-[4px] border border-dashed text-[10px]">
            없음
          </span>
        ) : (
          <img
            src={shownUrl}
            alt={isPending ? '올릴 포스터' : '지금 포스터'}
            className="h-[60px] w-10 shrink-0 rounded-[4px] object-cover"
          />
        )}
        <input
          type="search"
          aria-label="TMDB 검색"
          placeholder="TMDB에서 작품 이름으로 찾기"
          value={input}
          maxLength={100}
          disabled={disabled}
          onChange={(event) => setInput(event.target.value)}
          className="border-border bg-surface text-primary placeholder:text-secondary/70 h-[39px] min-w-0 flex-1 rounded-[10px] border px-3.5 text-[12px] outline-none"
        />
      </div>
      {posters.length > 0 && (
        <ul
          aria-label="TMDB 포스터"
          className="grid max-h-[300px] grid-cols-6 gap-2.5 overflow-y-auto"
        >
          {posters.map((poster, index) => {
            const isPicked = poster.url === pickedUrl
            return (
              <li key={poster.url}>
                <button
                  type="button"
                  aria-pressed={isPicked}
                  aria-label={`${poster.name} 포스터 ${index + 1}`}
                  disabled={disabled}
                  onClick={() => onPick(poster)}
                  className={`block w-full overflow-hidden rounded-[6px] border-2 ${
                    isPicked ? 'border-brand-coral' : 'border-transparent'
                  }`}
                >
                  <img
                    src={poster.thumbnailUrl}
                    alt=""
                    loading="lazy"
                    className="bg-muted aspect-[2/3] w-full object-cover"
                  />
                </button>
              </li>
            )
          })}
        </ul>
      )}
      <FieldStatus
        query={query}
        isLoading={search.isFetching}
        isError={search.isError}
        count={posters.length}
        status={status}
        notice={notice}
        isPending={isPending}
      />
    </div>
  )
}

function FieldStatus({
  query,
  isLoading,
  isError,
  count,
  status,
  notice,
  isPending,
}: {
  query: string
  isLoading: boolean
  isError: boolean
  count: number
  status: string | null
  notice: PosterNotice | null
  isPending: boolean
}) {
  if (status !== null) {
    return (
      <p role="status" className="text-secondary text-[11px]">
        {status}
      </p>
    )
  }
  if (notice !== null) {
    return (
      <p role="alert" className="text-red-vivid text-[11px]">
        {`${notice.title} — ${notice.detail}`}
      </p>
    )
  }
  if (isError) {
    return (
      <p role="alert" className="text-red-vivid text-[11px]">
        TMDB 포스터를 받지 못했어요. 잠시 뒤 다시 찾아 주세요.
      </p>
    )
  }
  const searchLine =
    query === ''
      ? null
      : isLoading
        ? '불러오는 중'
        : count === 0
          ? 'TMDB에 맞는 포스터가 없어요'
          : `TMDB 「${query}」 포스터 ${count}장`
  const pendingLine = isPending ? '이 포스터를 함께 올려요' : null
  const line = [searchLine, pendingLine].filter(Boolean).join(' · ')
  return line === '' ? null : (
    <p role="status" className="text-secondary text-[11px]">
      {line}
    </p>
  )
}
