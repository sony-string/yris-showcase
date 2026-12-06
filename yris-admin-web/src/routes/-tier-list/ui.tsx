import { useEffect, useId, useState } from 'react'
import { BUTTON } from '../-cowatch-titles/ui'
import { TIER_MESSAGES } from './messages'

/**
 * 티어리스트 설정 화면이 여러 탭에서 같이 쓰는 작은 부품 — 겉모양 값은 같이보기 화면 부품
 * (`-cowatch-titles/ui.tsx`)과 같은 토큰을 쓴다.
 */

/** 「삭제」 — 작은 테두리 단추에 글자만 빨강. 색 클래스 둘을 한 요소에 함께 걸지 않는다. */
export const DANGER_SMALL = BUTTON.small.replace(
  'text-primary',
  'text-red-vivid',
)

/** 마지막 입력 뒤 이만큼 멈추면 주소를 바꾼다(같이보기 작품 목록과 같은 간격). */
const SEARCH_DEBOUNCE_MS = 400

/**
 * 검색 칸 — 400ms 멈추면 `onChange`로 확정한다. 주소가 밖에서 바뀌면(뒤로 가기) 칸도 따라간다.
 * 빈 검색어는 `undefined`다.
 */
export function SearchField({
  label,
  placeholder,
  value,
  onChange,
}: {
  label: string
  placeholder: string
  value?: string
  onChange: (value: string | undefined) => void
}) {
  const [draft, setDraft] = useState(value ?? '')
  const [applied, setApplied] = useState(value)
  if (value !== applied) {
    setApplied(value)
    setDraft(value ?? '')
  }

  useEffect(() => {
    const next = draft.trim()
    if (next === (value ?? '')) return
    const timer = setTimeout(
      () => onChange(next === '' ? undefined : next),
      SEARCH_DEBOUNCE_MS,
    )
    return () => clearTimeout(timer)
  }, [draft, value, onChange])

  return (
    <input
      type="search"
      aria-label={label}
      placeholder={placeholder}
      value={draft}
      maxLength={100}
      onChange={(event) => setDraft(event.target.value)}
      className="border-border bg-surface text-primary placeholder:text-secondary/70 h-[39px] min-w-0 flex-1 rounded-[10px] border px-3.5 text-[12px] font-medium outline-none"
    />
  )
}

/** 앞뒤 공백을 뺀 코드 포인트 수 — 서버가 이렇게 센다(이모지 하나 = 1자). */
export function titleLength(value: string) {
  return [...value.trim()].length
}

/** 제목 칸 — 앞뒤 공백을 뺀 글자 수를 센다. `max`를 넘으면 숫자가 빨개지고 창이 보내기 단추를 끈다. */
export function TitleField({
  value,
  max,
  disabled,
  onChange,
}: {
  value: string
  max: number
  disabled: boolean
  onChange: (value: string) => void
}) {
  const inputId = useId()
  const length = titleLength(value)
  return (
    <div className="flex flex-col gap-2">
      <div className="flex justify-between text-[12px]">
        <label htmlFor={inputId} className="text-primary font-bold">
          제목
        </label>
        <span
          className={
            length > max ? 'text-red-vivid font-bold' : 'text-secondary'
          }
        >
          {`${length}/${max}`}
        </span>
      </div>
      <input
        id={inputId}
        type="text"
        value={value}
        disabled={disabled}
        onChange={(event) => onChange(event.target.value)}
        className="border-border-emphasized bg-surface text-primary h-[39px] rounded-[10px] border px-3.5 text-[13px] outline-none"
      />
    </div>
  )
}

/** 하나만 고르는 거르기 단추 묶음(시안 「전체 12 · 노출 10 · 보관 2」·「처리 대기 3 · 처리 끝」). */
export function SegmentedFilter<T extends string>({
  label,
  options,
  value,
  onChange,
}: {
  label: string
  options: { value: T; label: string }[]
  value: T
  onChange: (value: T) => void
}) {
  return (
    <div
      role="group"
      aria-label={label}
      className="border-border bg-surface flex shrink-0 gap-0.5 rounded-[10px] border p-[3px]"
    >
      {options.map((option) => {
        const isSelected = option.value === value
        return (
          <button
            key={option.value}
            type="button"
            aria-pressed={isSelected}
            onClick={() => onChange(option.value)}
            className={`rounded-[8px] px-3 py-[7px] text-[12px] font-bold whitespace-nowrap ${
              isSelected ? 'bg-accent text-on-accent' : 'text-primary'
            }`}
          >
            {option.label}
          </button>
        )
      })}
    </div>
  )
}

/**
 * 티어표 이름 — 사용자 웹 주소가 있으면 그 티어표를 새 탭으로 연다. 비어 있으면 글자만이다.
 * 주소는 부를 때 읽는다(빌드 때 인라인되는 값이라 테스트가 두 갈래를 다 본다).
 */
export function BoardLink({
  boardId,
  boardTitle,
}: {
  boardId: string
  boardTitle: string
}) {
  const base = import.meta.env.VITE_WEB_BASE_URL
  if (typeof base !== 'string' || base === '') return <>{boardTitle}</>
  return (
    <a
      href={`${base.replace(/\/$/, '')}/event/tierlists/${encodeURIComponent(boardId)}`}
      target="_blank"
      rel="noreferrer"
      className="text-primary underline underline-offset-2"
    >
      {boardTitle}
    </a>
  )
}

/** 작성자 — 이름(못 풀면 「이름 없음」) + 회원·비회원. */
export function AuthorName({
  name,
  member,
}: {
  name: string | null
  member: boolean
}) {
  return (
    <>
      <span className="text-primary font-bold">
        {name ?? TIER_MESSAGES.unnamed}
      </span>{' '}
      <span className="text-secondary text-[10px]">
        {member ? '회원' : '비회원'}
      </span>
    </>
  )
}

/** 「더 보기」 — 받은 수가 `total`보다 적을 때만 부르는 쪽이 세운다. */
export function LoadMoreButton({
  isFetching,
  onClick,
}: {
  isFetching: boolean
  onClick: () => void
}) {
  return (
    <div className="flex justify-center py-1">
      <button
        type="button"
        className={BUTTON.outline}
        disabled={isFetching}
        onClick={onClick}
      >
        {TIER_MESSAGES.loadMore}
      </button>
    </div>
  )
}
