import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Badge, Button, TextInput } from '@astryxdesign/core'
import { animeSearchQueryOptions } from '@/api/anime'
import type { AnimeSearchItem } from '@/schemas/anime'
import { CURATION_MESSAGES } from './messages'

interface ItemPickerProps {
  existingAnimeIds: number[]
  onAdd: (candidate: AnimeSearchItem) => void
}

/** 마지막 입력 뒤 이만큼 조용하면 한 번 조회한다 — 대시보드 검색과 같은 간격이다. */
const SEARCH_DEBOUNCE_MS = 300

/**
 * 작품 추가 검색. 대시보드가 소유한 자동완성을 그대로 공유한다 — 두 화면이 하는 질문이
 * 같아서, 계약을 나누면 매칭·표시명 규칙이 두 벌이 된다.
 *
 * 결과 행에도 미노출 배지를 실어 추가하기 전에 "이건 메인에서 빠진다"가 보이게 한다.
 */
export function ItemPicker({ existingAnimeIds, onAdd }: ItemPickerProps) {
  const [inputValue, setInputValue] = useState('')
  const [debouncedQuery, setDebouncedQuery] = useState('')

  useEffect(() => {
    const timer = setTimeout(
      () => setDebouncedQuery(inputValue.trim()),
      SEARCH_DEBOUNCE_MS,
    )
    return () => clearTimeout(timer)
  }, [inputValue])

  const { data } = useQuery(animeSearchQueryOptions(debouncedQuery))
  const results = data?.items ?? []
  const isPanelOpen = inputValue.trim().length > 0 && data != null

  function handleAdd(candidate: AnimeSearchItem) {
    onAdd(candidate)
    setInputValue('')
    setDebouncedQuery('')
  }

  return (
    <div className="relative flex items-center gap-2">
      <TextInput
        label="작품 검색"
        isLabelHidden
        size="sm"
        width="100%"
        placeholder="작품명 또는 anime_id 검색"
        value={inputValue}
        onChange={setInputValue}
      />
      <Button
        variant="secondary"
        size="sm"
        label="작품 추가"
        isDisabled={results.length === 0}
        onClick={() => handleAdd(results[0])}
      />

      {isPanelOpen && (
        <div className="border-border bg-surface absolute top-full left-0 z-10 mt-1 w-[420px] rounded-md border py-1.5 shadow-lg">
          {results.length === 0 ? (
            <p className="text-secondary px-4 py-2.5 text-[13px]">
              검색 결과 없음
            </p>
          ) : (
            <ul aria-label="작품 검색 결과">
              {results.map((result) => {
                const isDuplicate = existingAnimeIds.includes(result.animeId)
                return (
                  <li key={result.animeId}>
                    <button
                      type="button"
                      aria-label={`${result.displayTitle} 추가`}
                      onClick={() => handleAdd(result)}
                      className="mx-1.5 flex w-[calc(100%-12px)] flex-col gap-0.5 rounded-sm px-3 py-2 text-left"
                    >
                      <span className="flex items-center gap-2">
                        <span className="text-primary truncate text-[13px]">
                          {result.displayTitle}
                        </span>
                        {!result.isOpened && (
                          <Badge
                            variant="orange"
                            label={CURATION_MESSAGES.hiddenBadge}
                          />
                        )}
                      </span>
                      {isDuplicate && (
                        <span className="text-secondary text-[11px]">
                          {CURATION_MESSAGES.duplicateItem}
                        </span>
                      )}
                    </button>
                  </li>
                )
              })}
            </ul>
          )}
        </div>
      )}
    </div>
  )
}
