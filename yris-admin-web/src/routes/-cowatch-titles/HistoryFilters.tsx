import { useEffect, useId, useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { cowatchTitlePageQueryOptions } from '@/api/cowatch-titles'
import type { CowatchTitleRow } from '@/schemas/cowatch-titles'
import { titleName } from './display'
import { COWATCH_MESSAGES, HISTORY_ACTIONS } from './messages'

/** 작품 고르기 검색 간격 — 우리 작품 검색과 같은 300ms다(web §3.5 변경 이력). */
const SEARCH_DEBOUNCE_MS = 300

/** 시안 230.5 select — 높이 39 · 둥글기 10 · 글자 11 Medium, 끝에 9px 「▾」. */
const SELECT_BOX =
  'border-border bg-surface text-primary relative flex h-[39px] items-center gap-2 rounded-[10px] border px-3.5 text-[11px] font-medium'
const CARET = 'text-secondary/70 pointer-events-none ml-auto text-[9px]'

interface HistoryFiltersProps {
  titleId?: number
  titleLabel: string | null
  action?: string
  onTitleChange: (titleId: number | undefined) => void
  onActionChange: (action: string | undefined) => void
}

/**
 * 이력 조건 줄의 두 칸 — 작품과 한 일(시안 230.5 filter-row 순서). 줄의 나머지(건수·「목록으로」)는
 * 이력 쪽이 붙인다. 바꾸면 1쪽으로 간다.
 *
 * 시안은 두 칸 모두 드롭다운이다. 작품은 목록 API의 `query` 검색으로 골라야 하므로(web §3.5)
 * 겉은 같은 드롭다운 칸으로 두고, 누르면 검색칸과 결과가 펼쳐진다.
 */
export function HistoryFilters({
  titleId,
  titleLabel,
  action,
  onTitleChange,
  onActionChange,
}: HistoryFiltersProps) {
  return (
    <>
      <TitlePicker
        titleId={titleId}
        titleLabel={titleLabel}
        onChange={onTitleChange}
      />
      <div className={`${SELECT_BOX} w-[200px]`}>
        <select
          aria-label="한 일"
          value={action ?? ''}
          onChange={(event) =>
            onActionChange(
              event.target.value === '' ? undefined : event.target.value,
            )
          }
          className="absolute inset-0 cursor-pointer appearance-none bg-transparent px-3.5 pr-7 text-[11px] font-medium"
        >
          <option value="">한 일 전체</option>
          {HISTORY_ACTIONS.map((row) => (
            <option key={row.action} value={row.action}>
              {row.label}
            </option>
          ))}
        </select>
        <span aria-hidden className={CARET}>
          ▾
        </span>
      </div>
    </>
  )
}

interface TitlePickerProps {
  titleId?: number
  titleLabel: string | null
  onChange: (titleId: number | undefined) => void
}

/**
 * 작품 드롭다운 — 닫혀 있으면 시안의 「작품 전체 ▾」 칸이고, 열면 이름 검색칸·「작품 전체」·결과가
 * 아래에 뜬다. 바깥을 누르거나 초점이 밖으로 나가거나 Esc면 닫는다.
 */
function TitlePicker({ titleId, titleLabel, onChange }: TitlePickerProps) {
  const [open, setOpen] = useState(false)
  const [input, setInput] = useState('')
  const [query, setQuery] = useState('')
  const rootRef = useRef<HTMLDivElement>(null)
  const triggerRef = useRef<HTMLButtonElement>(null)
  const inputRef = useRef<HTMLInputElement>(null)
  const panelId = useId()

  function close(restoreFocus = false) {
    setOpen(false)
    setInput('')
    setQuery('')
    if (restoreFocus) triggerRef.current?.focus()
  }

  useEffect(() => {
    const timer = setTimeout(() => setQuery(input.trim()), SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [input])

  const titles = useQuery({
    ...cowatchTitlePageQueryOptions({ query, page: 1 }),
    enabled: open && query !== '',
  })

  // 열려 있는 동안만 문서 전체의 누름·초점·Esc를 듣는다.
  useEffect(() => {
    if (!open) return
    inputRef.current?.focus()
    function closeIfOutside(event: Event) {
      if (!rootRef.current?.contains(event.target as Node)) close()
    }
    function closeOnEscape(event: KeyboardEvent) {
      if (event.key === 'Escape') close(true)
    }
    document.addEventListener('pointerdown', closeIfOutside)
    document.addEventListener('focusin', closeIfOutside)
    document.addEventListener('keydown', closeOnEscape)
    return () => {
      document.removeEventListener('pointerdown', closeIfOutside)
      document.removeEventListener('focusin', closeIfOutside)
      document.removeEventListener('keydown', closeOnEscape)
    }
  }, [open])

  function pick(id: number | undefined) {
    close(true)
    onChange(id)
  }

  const current =
    titleId === undefined ? '작품 전체' : (titleLabel ?? `작품 #${titleId}`)

  return (
    <div ref={rootRef} className="relative">
      <button
        ref={triggerRef}
        type="button"
        aria-label={`작품 거르기: ${current}`}
        aria-expanded={open}
        aria-controls={open ? panelId : undefined}
        onClick={() => (open ? close() : setOpen(true))}
        className={`${SELECT_BOX} max-w-[240px] min-w-[120px] cursor-pointer`}
      >
        <span className="truncate">{current}</span>
        <span aria-hidden className={CARET}>
          ▾
        </span>
      </button>

      {open && (
        <div
          id={panelId}
          className="border-border bg-surface absolute top-[calc(100%+4px)] left-0 z-20 flex w-[280px] flex-col gap-1 rounded-[10px] border p-2 shadow-lg"
        >
          <input
            ref={inputRef}
            type="search"
            aria-label="작품 고르기"
            placeholder="작품 이름으로 고르기"
            value={input}
            onChange={(event) => setInput(event.target.value)}
            className="border-border text-primary placeholder:text-secondary/70 mb-1 h-[34px] rounded-[8px] border px-3 text-[11px] font-medium"
          />
          {titleId !== undefined && (
            <OptionButton onClick={() => pick(undefined)}>
              작품 전체
            </OptionButton>
          )}
          {query !== '' && (
            <PickResults
              state={
                titles.isError
                  ? 'error'
                  : titles.data === undefined
                    ? 'loading'
                    : 'ready'
              }
              rows={titles.data?.items ?? []}
              selectedId={titleId}
              onPick={pick}
            />
          )}
        </div>
      )}
    </div>
  )
}

function PickResults({
  state,
  rows,
  selectedId,
  onPick,
}: {
  state: 'loading' | 'error' | 'ready'
  rows: CowatchTitleRow[]
  selectedId?: number
  onPick: (id: number) => void
}) {
  if (state !== 'ready') {
    return (
      <p className="text-secondary/70 px-2.5 py-2 text-[11px]">
        {state === 'error'
          ? COWATCH_MESSAGES.loadFailed
          : COWATCH_MESSAGES.loading}
      </p>
    )
  }
  return (
    <ul
      aria-label="작품 고르기 결과"
      className="flex max-h-[240px] flex-col overflow-y-auto"
    >
      {rows.length === 0 ? (
        <li className="text-secondary/70 px-2.5 py-2 text-[11px]">
          검색 결과 없음
        </li>
      ) : (
        rows.map((row) => (
          <li key={row.cowatchTitleId}>
            <OptionButton
              selected={row.cowatchTitleId === selectedId}
              onClick={() => onPick(row.cowatchTitleId)}
            >
              {titleName(row)}
            </OptionButton>
          </li>
        ))
      )}
    </ul>
  )
}

function OptionButton({
  selected = false,
  onClick,
  children,
}: {
  selected?: boolean
  onClick: () => void
  children: string
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className={`text-primary hover:bg-muted/50 w-full truncate rounded-[6px] px-2.5 py-2 text-left text-[11px] ${selected ? 'font-bold' : 'font-medium'}`}
    >
      {children}
    </button>
  )
}
