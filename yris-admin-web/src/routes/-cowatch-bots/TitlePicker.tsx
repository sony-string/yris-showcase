import { useId, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { cowatchTitlePageQueryOptions } from '@/api/cowatch-titles'
import { BUTTON } from '../-cowatch-titles/ui'
import { BOT_MESSAGES } from './messages'

interface TitlePickerProps {
  /** 고른 작품 이름 — 없으면 검색 칸을 연다. */
  selectedName: string | null
  /** 「바꾸기」 뒤 검색 칸을 연 상태로 둘 때. */
  onSelect: (cowatchTitleId: number) => void
  invalid: boolean
  describedBy?: string
}

/**
 * 같이보기 작품 고르기 — 공개 작품만 보인다(SPEC-FDH-307-admin-fe §2 봇 추가 ②, US-2.4).
 *
 * 검색은 같이보기 작품 목록 API(FDH-230)의 `query` 그대로다. 공개 여부는 그 응답 `published`로 거른다.
 */
export function TitlePicker({
  selectedName,
  onSelect,
  invalid,
  describedBy,
}: TitlePickerProps) {
  const [isOpen, setIsOpen] = useState(selectedName === null)
  const [input, setInput] = useState('')
  const [query, setQuery] = useState('')
  const searchId = useId()
  const page = useQuery({
    ...cowatchTitlePageQueryOptions({ query: query || undefined, page: 1 }),
    enabled: isOpen,
  })
  const published = (page.data?.items ?? []).filter((title) => title.published)

  if (!isOpen && selectedName !== null) {
    return (
      <div
        aria-describedby={describedBy}
        className={`border-border bg-surface flex items-center justify-between gap-3 rounded-[10px] border px-3.5 py-2.5 ${
          invalid ? 'border-red-vivid' : ''
        }`}
      >
        <span className="text-primary text-[12px] font-bold">
          {selectedName}
        </span>
        <button
          type="button"
          className={BUTTON.small}
          onClick={() => setIsOpen(true)}
        >
          {BOT_MESSAGES.titleChange}
        </button>
      </div>
    )
  }

  return (
    <div className="flex flex-col gap-2" aria-describedby={describedBy}>
      <form
        role="search"
        className="flex gap-2"
        onSubmit={(event) => {
          event.preventDefault()
          setQuery(input.trim())
        }}
      >
        <label htmlFor={searchId} className="sr-only">
          {BOT_MESSAGES.titleSearchLabel}
        </label>
        <input
          id={searchId}
          type="search"
          value={input}
          placeholder={BOT_MESSAGES.titleSearchLabel}
          onChange={(event) => setInput(event.target.value)}
          className="border-border bg-surface text-primary min-w-0 flex-1 rounded-[10px] border px-3 py-2 text-[12px]"
        />
        <button type="submit" className={BUTTON.outlineMd}>
          {BOT_MESSAGES.titleSearch}
        </button>
      </form>
      <ul
        aria-label="공개 작품"
        className="border-border flex max-h-[220px] flex-col overflow-y-auto rounded-[10px] border"
      >
        {page.isPending ? (
          <li className="text-secondary px-3 py-2 text-[11px]">불러오는 중…</li>
        ) : published.length === 0 ? (
          <li className="text-secondary px-3 py-2 text-[11px]">
            {BOT_MESSAGES.titleNoResult}
          </li>
        ) : (
          published.map((title) => {
            const name =
              title.titleKo ?? title.titleEn ?? `작품 ${title.cowatchTitleId}`
            return (
              <li
                key={title.cowatchTitleId}
                className="border-border flex items-center justify-between gap-3 border-b px-3 py-2 last:border-b-0"
              >
                <span className="text-primary text-[12px]">{name}</span>
                <button
                  type="button"
                  className={BUTTON.small}
                  aria-label={`${name} ${BOT_MESSAGES.titleSelect}`}
                  onClick={() => {
                    onSelect(title.cowatchTitleId)
                    setIsOpen(false)
                  }}
                >
                  {BOT_MESSAGES.titleSelect}
                </button>
              </li>
            )
          })
        )}
      </ul>
    </div>
  )
}
