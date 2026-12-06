import { useEffect, useId, useState } from 'react'
import type { KeyboardEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import { TextInput } from '@astryxdesign/core'
import { animeSearchQueryOptions } from '@/api/anime'
import type { AnimeSearchItem } from '@/schemas/anime'

/** 마지막 입력 뒤 이만큼 조용하면 한 번 조회한다. */
const SEARCH_DEBOUNCE_MS = 300

/** 제목·식별자 자동완성. 제안을 고르면 그 작품 워크스페이스로 이동한다. */
export function AnimeSearch() {
  const navigate = useNavigate()
  return (
    // jsdom이 아직 <search> 태그를 모른다 — 같은 역할을 role로 준다.
    <div role="search" className="w-[320px]">
      <AnimeSearchCombo
        label="작품 검색"
        placeholder="작품 검색 — 제목 · ID"
        onSelect={(item) =>
          void navigate({
            to: '/anime/$animeId',
            params: { animeId: String(item.animeId) },
          })
        }
      />
    </div>
  )
}

interface AnimeSearchComboProps {
  /** 칸의 접근 가능 이름(화면에는 숨긴다). */
  label: string
  placeholder: string
  /** 제안을 골랐다 — 칸은 비우고 닫는다. 그 뒤는 부르는 쪽 몫이다. */
  onSelect: (item: AnimeSearchItem) => void
  /** 맞는 작품이 없을 때 문구. */
  emptyText?: string
}

/**
 * 작품 검색 콤보 — 입력 · 300ms 디바운스 · 키보드 이동 · 제안 목록(`GET /v1/anime/search`).
 * 대시보드 검색과 챗봇 기록의 작품 필터가 같이 쓴다(ARCH-FDH-356 §6 D-4).
 */
export function AnimeSearchCombo({
  label,
  placeholder,
  onSelect,
  emptyText = '검색 결과 없음',
}: AnimeSearchComboProps) {
  // 한 화면에 콤보가 둘이어도 제안 목록 id가 겹치지 않게 한다.
  const panelId = useId()
  const optionId = (animeId: number) => `${panelId}-option-${animeId}`
  const [inputValue, setInputValue] = useState('')
  const [debouncedQuery, setDebouncedQuery] = useState('')
  const [isPanelOpen, setIsPanelOpen] = useState(false)
  // 하이라이트는 검색어에 매인 값이다 — 검색어가 바뀌면 계산으로 첫 제안에 돌아간다.
  const [highlight, setHighlight] = useState({ query: '', index: 0 })

  useEffect(() => {
    const timer = setTimeout(
      () => setDebouncedQuery(inputValue.trim()),
      SEARCH_DEBOUNCE_MS,
    )
    return () => clearTimeout(timer)
  }, [inputValue])

  const { data } = useQuery(animeSearchQueryOptions(debouncedQuery))

  const suggestions = data?.items
  const hasQuery = inputValue.trim().length > 0
  const isPanelVisible = isPanelOpen && hasQuery && suggestions != null
  const highlightedIndex =
    highlight.query === debouncedQuery ? highlight.index : 0

  function moveHighlight(index: number) {
    setHighlight({ query: debouncedQuery, index })
  }

  function select(item: AnimeSearchItem) {
    setInputValue('')
    setIsPanelOpen(false)
    onSelect(item)
  }

  function handleKeyDown(event: KeyboardEvent<HTMLElement>) {
    if (event.key === 'Escape') {
      setIsPanelOpen(false)
      return
    }
    if (!isPanelVisible || suggestions.length === 0) return

    if (event.key === 'ArrowDown') {
      event.preventDefault()
      moveHighlight(Math.min(highlightedIndex + 1, suggestions.length - 1))
    }
    if (event.key === 'ArrowUp') {
      event.preventDefault()
      moveHighlight(Math.max(highlightedIndex - 1, 0))
    }
    if (event.key === 'Enter') {
      event.preventDefault()
      select(suggestions[highlightedIndex])
    }
  }

  return (
    <div className="relative w-full">
      <TextInput
        label={label}
        isLabelHidden
        placeholder={placeholder}
        width="100%"
        value={inputValue}
        onChange={(value) => {
          setInputValue(value)
          setIsPanelOpen(true)
        }}
        onKeyDown={handleKeyDown}
        role="combobox"
        aria-expanded={isPanelVisible}
        aria-controls={panelId}
        aria-autocomplete="list"
        aria-activedescendant={
          isPanelVisible && suggestions.length > 0
            ? optionId(suggestions[highlightedIndex].animeId)
            : undefined
        }
      />

      {isPanelVisible && (
        <div
          id={panelId}
          className="border-border bg-surface absolute top-full right-0 left-0 z-10 mt-2 rounded-md border py-1.5 shadow-lg"
        >
          {suggestions.length === 0 ? (
            <p className="text-secondary px-4 py-2.5 text-[13px]">
              {emptyText}
            </p>
          ) : (
            <ul role="listbox" aria-label="작품 검색 제안">
              {suggestions.map((suggestion, index) => (
                <li
                  key={suggestion.animeId}
                  id={optionId(suggestion.animeId)}
                  role="option"
                  aria-selected={index === highlightedIndex}
                  tabIndex={-1}
                  className={`mx-1.5 flex cursor-pointer items-center justify-between gap-3 rounded-sm px-3 py-2.5 text-[13px] ${
                    index === highlightedIndex ? 'bg-muted' : ''
                  }`}
                  onClick={() => select(suggestion)}
                  onKeyDown={handleKeyDown}
                  onMouseEnter={() => moveHighlight(index)}
                >
                  <span
                    className="text-primary truncate"
                    title={suggestion.displayTitle}
                  >
                    {suggestion.displayTitle}
                  </span>
                  <span className="text-secondary shrink-0">
                    {suggestion.animeId}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </div>
  )
}
