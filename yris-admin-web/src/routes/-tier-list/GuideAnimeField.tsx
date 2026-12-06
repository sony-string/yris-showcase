import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { animeSearchQueryOptions } from '@/api/anime'
import type { AnimeSearchItem } from '@/schemas/anime'
import { BUTTON } from '../-cowatch-titles/ui'
import { TIER_MESSAGES } from './messages'

/** 마지막 입력 뒤 이만큼 조용하면 한 번 찾는다 — 큐레이션 작품 검색과 같은 간격이다. */
const SEARCH_DEBOUNCE_MS = 300

/**
 * 「가이드 작품에서 가져오기」(선택, 시안 AdminItemModal) — 대시보드 자동완성(`GET /v1/anime/search`)을
 * 그대로 쓴다. 고르면 창이 제목을 그 이름으로 채우고 `animeId`를 둔다. 「연결 해제」는 참조만 지운다.
 */
export function GuideAnimeField({
  selected,
  disabled,
  onPick,
  onClear,
}: {
  selected: AnimeSearchItem | null
  disabled: boolean
  onPick: (anime: AnimeSearchItem) => void
  onClear: () => void
}) {
  const [input, setInput] = useState('')
  const [query, setQuery] = useState('')

  useEffect(() => {
    const timer = setTimeout(() => setQuery(input.trim()), SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [input])

  const search = useQuery({
    ...animeSearchQueryOptions(query),
    enabled: selected === null && query.length > 0,
  })
  const results = search.data?.items ?? []

  return (
    <div
      role="group"
      aria-label="가이드 작품에서 가져오기"
      className="flex flex-col gap-2"
    >
      <p className="text-primary text-[12px] font-bold">
        가이드 작품에서 가져오기{' '}
        <span className="text-secondary font-normal">(선택)</span>
      </p>
      {selected === null ? (
        <>
          <input
            type="search"
            aria-label="가이드 작품 검색"
            placeholder="가이드 작품 이름이나 ID로 찾기"
            value={input}
            disabled={disabled}
            onChange={(event) => setInput(event.target.value)}
            className="border-border bg-surface text-primary placeholder:text-secondary/70 h-[39px] rounded-[10px] border px-3.5 text-[12px] outline-none"
          />
          {query !== '' &&
            search.data !== undefined &&
            results.length === 0 && (
              <p className="text-secondary text-[11px]">
                맞는 가이드 작품이 없어요
              </p>
            )}
          {results.length > 0 && (
            <ul
              aria-label="가이드 작품 검색 결과"
              className="flex max-h-[180px] flex-col gap-1 overflow-y-auto"
            >
              {results.map((anime) => (
                <li key={anime.animeId}>
                  <button
                    type="button"
                    aria-label={`${anime.displayTitle} 가져오기`}
                    disabled={disabled}
                    onClick={() => onPick(anime)}
                    className="hover:bg-muted flex w-full items-center gap-2 rounded-[8px] px-2.5 py-1.5 text-left text-[12px]"
                  >
                    <span className="text-primary font-bold">
                      {anime.displayTitle}
                    </span>
                    <span className="text-secondary">#{anime.animeId}</span>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </>
      ) : (
        <div className="border-border flex items-center gap-2.5 rounded-[10px] border py-2 pr-2 pl-3">
          {selected.coverUrl === null ? (
            <span className="bg-muted h-10 w-7 shrink-0 rounded-[3px]" />
          ) : (
            <img
              src={selected.coverUrl}
              alt=""
              className="h-10 w-7 shrink-0 rounded-[3px] object-cover"
            />
          )}
          <p className="text-primary min-w-0 flex-1 text-[12px]">
            {selected.displayTitle}{' '}
            <span className="text-secondary">#{selected.animeId}</span>
          </p>
          <button
            type="button"
            className={BUTTON.small}
            disabled={disabled}
            onClick={onClear}
          >
            연결 해제
          </button>
        </div>
      )}
      <p className="text-secondary text-[11px]">{TIER_MESSAGES.guideNote}</p>
    </div>
  )
}
