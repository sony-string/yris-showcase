import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { animeSearchQueryOptions } from '@/api/anime'
import { BUTTON, Pill } from './ui'

/** 마지막 입력 뒤 이만큼 조용하면 한 번 조회한다 — 큐레이션 작품 검색과 같은 간격이다. */
const SEARCH_DEBOUNCE_MS = 300

/** 카드 안 진한 중간 버튼(시안 btn/메타 DB 검색 — 9/14 여백). `BUTTON`에 없는 크기라 여기 둔다. */
const DARK_MD =
  'bg-accent text-on-accent inline-flex items-center justify-center gap-1 rounded-[10px] px-[14px] py-[9px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50'

/** 시안 btn/선택됨 — 초록 바탕의 중간 버튼. */
const SELECTED_MD =
  'bg-green-subtle text-green-vivid inline-flex items-center justify-center rounded-[10px] px-[14px] py-[9px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50'

interface AnimePickerProps {
  /** 처음 값 = 같이보기 작품 이름(web §3.5 ③). */
  initialQuery: string
  /** 지금 이은 우리 작품 — 결과에서 「선택됨」으로 보인다(시안 230.3A). */
  selectedAnimeId: number | null
  onPick: (animeId: number) => void
}

/**
 * ③ 우리 작품 고르기(시안 230.3A) — 대시보드 자동완성(`GET /v1/anime/search`)을 그대로 쓴다(ARCH §3).
 * 입력은 멈추면 바로 찾고, 「메타 DB 검색」·Enter는 기다리지 않고 찾는다. 서버가 숫자 검색어를 작품
 * ID로도 찾는다.
 *
 * 결과 카드는 이름과 작품 번호만 있다 — 검색 응답에 커버·영어 이름·등록일·시즌·회차 수·가이드
 * 게시가 없다(§3.7).
 */
export function AnimePicker({
  initialQuery,
  selectedAnimeId,
  onPick,
}: AnimePickerProps) {
  const [input, setInput] = useState(initialQuery)
  const [query, setQuery] = useState(initialQuery.trim())

  useEffect(() => {
    const timer = setTimeout(() => setQuery(input.trim()), SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [input])

  const search = useQuery(animeSearchQueryOptions(query))
  const results = search.data?.items ?? []

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setQuery(input.trim())
  }

  return (
    <div className="flex flex-col gap-4">
      <form
        role="search"
        onSubmit={handleSubmit}
        className="flex flex-wrap items-center gap-2"
      >
        <input
          type="text"
          aria-label="우리 작품 검색"
          value={input}
          onChange={(event) => setInput(event.target.value)}
          className="border-primary text-primary bg-surface w-[420px] max-w-full rounded-[10px] border px-[14px] py-[11px] text-[12px] font-medium"
        />
        <button type="submit" className={DARK_MD}>
          메타 DB 검색
        </button>
        <p className="text-secondary/70 ml-auto text-[10px]">
          작품 ID로도 찾을 수 있다
        </p>
      </form>

      {query !== '' && search.data !== undefined && results.length === 0 && (
        <p className="text-secondary text-[11px]">검색 결과 없음</p>
      )}
      {results.length > 0 && (
        <ul aria-label="우리 작품 검색 결과" className="flex flex-col gap-2.5">
          {results.map((result) => {
            const isSelected = result.animeId === selectedAnimeId
            return (
              <li
                key={result.animeId}
                className={`flex items-center gap-[14px] rounded-[12px] border px-4 py-[14px] ${
                  isSelected
                    ? 'border-brand-coral bg-brand-coral-tint/30'
                    : 'border-border bg-surface'
                }`}
              >
                <div className="flex min-w-0 flex-col gap-[5px]">
                  <p className="text-primary text-[13px] font-bold">
                    {result.displayTitle}
                  </p>
                  <div className="flex flex-wrap gap-1.5">
                    <Pill tone="gray">{`anime_id ${result.animeId}`}</Pill>
                  </div>
                </div>
                <button
                  type="button"
                  aria-label={`${result.displayTitle} ${isSelected ? '선택됨' : '선택'}`}
                  onClick={() => onPick(result.animeId)}
                  className={`ml-auto ${isSelected ? SELECTED_MD : BUTTON.outlineMd}`}
                >
                  {isSelected ? '선택됨' : '이 작품 선택'}
                </button>
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}
