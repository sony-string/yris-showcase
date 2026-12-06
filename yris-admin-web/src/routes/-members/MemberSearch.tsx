import { useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { MEMBER_SEARCH_BYS } from '@/schemas/members'
import type { MemberSearchBy } from '@/schemas/members'
import {
  MEMBER_MESSAGES,
  SEARCH_BY_LABELS,
  SEARCH_PLACEHOLDERS,
} from './messages'
import { BUTTON, fieldClass } from './ui'

interface MemberSearchProps {
  /** 스토어의 지금 조건 — 칸은 이 값이 바뀔 때마다 다시 맞춘다. */
  by: MemberSearchBy
  q: string
  onSubmit: (by: MemberSearchBy, q: string) => void
  /** 「✕」 — 칸을 비우고 기본 조건으로 되돌린다. */
  onClear: () => void
}

/**
 * 검색 줄 — 기준 선택 · 검색어 · 「✕」 · 「검색」 · 도움말(SPEC-FDH-294-admin-fe §2 검색).
 *
 * 조회는 제출(Enter·「검색」)로만 나간다. 기준만 바꾸거나 글자를 칠 때마다 조회하지 않는다 —
 * 이메일·회원 식별번호는 전체가 같아야 찾으므로 치는 중간값은 늘 0건이다.
 *
 * 형식(이메일·UUID)은 화면이 검사하지 않는다. 틀린 값은 서버가 0건으로 준다(US-1.3·1.4).
 */
export function MemberSearch({ by, q, onSubmit, onClear }: MemberSearchProps) {
  const [draftBy, setDraftBy] = useState(by)
  const [draftQ, setDraftQ] = useState(q)
  const inputRef = useRef<HTMLInputElement>(null)

  /**
   * 스토어 조건이 밖에서 바뀌면 칸도 따라간다 — 「검색 초기화」, `invalid-request` 되돌림, 세션
   * 종료가 그 경우다. 놔두면 목록은 전체인데 칸만 검색이 걸린 것처럼 보인다.
   * 제출 직후에는 두 값이 같아 아무 일도 하지 않는다(렌더 중 조정 — `-inquiries/InquiryFilters`).
   */
  const [applied, setApplied] = useState({ by, q })
  if (applied.by !== by || applied.q !== q) {
    setApplied({ by, q })
    setDraftBy(by)
    setDraftQ(q)
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    onSubmit(draftBy, draftQ)
  }

  function handleClear() {
    setDraftQ('')
    onClear()
    // 누른 버튼이 사라지므로 포커스를 칸으로 돌려 둔다.
    inputRef.current?.focus()
  }

  return (
    <form
      role="search"
      onSubmit={handleSubmit}
      className="flex flex-wrap items-center gap-2"
    >
      <select
        aria-label={MEMBER_MESSAGES.searchByLabel}
        value={draftBy}
        onChange={(event) => setDraftBy(event.target.value as MemberSearchBy)}
        className={`${fieldClass()} w-[136px] shrink-0`}
      >
        {MEMBER_SEARCH_BYS.map((value) => (
          <option key={value} value={value}>
            {SEARCH_BY_LABELS[value]}
          </option>
        ))}
      </select>

      <span className="relative w-[420px] max-w-full">
        <input
          ref={inputRef}
          type="text"
          aria-label={MEMBER_MESSAGES.searchQueryLabel}
          value={draftQ}
          placeholder={SEARCH_PLACEHOLDERS[draftBy]}
          onChange={(event) => setDraftQ(event.target.value)}
          className={`${fieldClass()} w-full pr-9`}
        />
        {draftQ !== '' && (
          <button
            type="button"
            aria-label={MEMBER_MESSAGES.searchClearLabel}
            onClick={handleClear}
            className="text-secondary hover:text-primary absolute top-1/2 right-2.5 flex size-6 -translate-y-1/2 items-center justify-center text-[12px]"
          >
            {MEMBER_MESSAGES.searchClear}
          </button>
        )}
      </span>

      <button type="submit" className={BUTTON.dark}>
        {MEMBER_MESSAGES.searchSubmit}
      </button>

      <p className="text-secondary/70 ml-auto text-[10px]">
        {MEMBER_MESSAGES.searchHelp}
      </p>
    </form>
  )
}
