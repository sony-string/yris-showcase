import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { animeSearchQueryOptions } from '@/api/anime'
import { AnimeSearchCombo } from '@/components/dashboard/AnimeSearch'
import { TURN_RESULTS } from '@/schemas/chatbot'
import type { AnimeSearchItem } from '@/schemas/anime'
import { RESULT_LABELS } from './format'
import { PeriodFilter } from './PeriodFilter'
import { presetPeriod } from './period'
import type { ChatbotSearch } from './search-schema'
import { CARD, FIELD, MESSAGES } from './ui'

const OWNER_INPUT_ID = 'chatbot-owner-filter'

/**
 * 필터 띠(`FDH356/Filter Bar` 5168:102900) — 작품 · 사용자 식별번호 · 처리 결과 · 필터 지우기 · 기간.
 *
 * 값은 전부 주소에 있다. 칸에 친 글(작품 검색어·사용자 칸)만 지역 상태이고, 주소가 바뀌면 처음으로
 * 돌아간다. 처리 결과 칸은 턴 탭에서만 보인다 — 대화 탭에서는 숨기되 주소 값은 남겨 둔다(FR-2).
 */
export function ChatbotFilterBar({
  search,
  onChange,
}: {
  search: ChatbotSearch
  onChange: (next: Partial<ChatbotSearch>) => void
}) {
  const isTurnTab = search.tab !== 'conversations'

  function clearFilters() {
    onChange({
      animeId: undefined,
      ownerId: undefined,
      result: undefined,
      range: '7d',
      ...presetPeriod('7d'),
    })
  }

  return (
    <section
      aria-label="챗봇 기록 필터"
      className={`${CARD} flex flex-col gap-3 px-3 pt-3 pb-3.5`}
    >
      <div className="flex flex-wrap items-end gap-2.5">
        <div className="flex w-[260px] flex-col gap-1.5">
          <span className="text-secondary text-[12px]">작품</span>
          <AnimeFilter
            animeId={search.animeId}
            onChange={(animeId) => onChange({ animeId })}
          />
        </div>
        <div className="flex w-[300px] flex-col gap-1.5">
          <label
            htmlFor={OWNER_INPUT_ID}
            className="text-secondary text-[12px]"
          >
            사용자 식별번호
          </label>
          <OwnerInput
            ownerId={search.ownerId}
            onCommit={(ownerId) => onChange({ ownerId })}
          />
        </div>
        {isTurnTab && (
          <label className="flex w-[120px] flex-col gap-1.5">
            <span className="text-secondary text-[12px]">처리 결과</span>
            <select
              value={search.result ?? ''}
              onChange={(event) =>
                onChange({
                  result:
                    event.target.value === ''
                      ? undefined
                      : (event.target.value as ChatbotSearch['result']),
                })
              }
              className={FIELD}
            >
              <option value="">전체</option>
              {TURN_RESULTS.map((result) => (
                <option key={result} value={result}>
                  {RESULT_LABELS[result]}
                </option>
              ))}
            </select>
          </label>
        )}
        <button
          type="button"
          onClick={clearFilters}
          className="text-primary ml-auto pb-2 text-[13px] underline underline-offset-2"
        >
          필터 지우기
        </button>
      </div>
      <div className="border-border border-t pt-3">
        <PeriodFilter search={search} onChange={onChange} />
      </div>
    </section>
  )
}

/**
 * 작품 칸 — 고르기 전에는 검색 콤보, 고른 뒤에는 이름과 ✕(ARCH §6 D-4).
 *
 * 주소에 번호만 있을 때(새로 고침·공유한 주소) 이름은 같은 검색을 번호로 불러 맞는 항목에서 얻는다.
 * 없으면 `#{animeId}`다.
 */
function AnimeFilter({
  animeId,
  onChange,
}: {
  animeId: number | undefined
  onChange: (animeId: number | undefined) => void
}) {
  const [picked, setPicked] = useState<AnimeSearchItem | null>(null)
  const pickedTitle =
    picked !== null && picked.animeId === animeId ? picked.displayTitle : null
  const lookup = useQuery({
    ...animeSearchQueryOptions(String(animeId ?? '')),
    enabled: animeId !== undefined && pickedTitle === null,
  })

  if (animeId === undefined) {
    return (
      <AnimeSearchCombo
        label="작품"
        placeholder="전체 작품 · 이름이나 ID로 검색"
        emptyText={MESSAGES.animeEmpty}
        onSelect={(item) => {
          setPicked(item)
          onChange(item.animeId)
        }}
      />
    )
  }

  const title =
    pickedTitle ??
    lookup.data?.items.find((item) => item.animeId === animeId)?.displayTitle ??
    `#${animeId}`
  return (
    <div className={`${FIELD} flex items-center justify-between gap-2`}>
      <span className="truncate">{title}</span>
      <button
        type="button"
        aria-label="작품 필터 지우기"
        onClick={() => onChange(undefined)}
        className="text-secondary hover:text-primary text-[12px]"
      >
        ✕
      </button>
    </div>
  )
}

/** 사용자 칸 — Enter를 누르거나 칸을 벗어나면 앞뒤 공백을 뺀 값을 주소에 넣는다. 빈 값이면 필터를 지운다. */
function OwnerInput({
  ownerId,
  onCommit,
}: {
  ownerId: string | undefined
  onCommit: (ownerId: string | undefined) => void
}) {
  const [draft, setDraft] = useState(ownerId ?? '')
  const [applied, setApplied] = useState(ownerId)
  if (applied !== ownerId) {
    setApplied(ownerId)
    setDraft(ownerId ?? '')
  }

  function commit() {
    const next = draft.trim() === '' ? undefined : draft.trim()
    if (next !== ownerId) onCommit(next)
  }

  return (
    <input
      id={OWNER_INPUT_ID}
      type="text"
      value={draft}
      placeholder="식별번호 전체를 붙여 넣기 (정확히 일치)"
      onChange={(event) => setDraft(event.target.value)}
      onBlur={commit}
      onKeyDown={(event) => {
        if (event.key === 'Enter') commit()
      }}
      className={FIELD}
    />
  )
}
