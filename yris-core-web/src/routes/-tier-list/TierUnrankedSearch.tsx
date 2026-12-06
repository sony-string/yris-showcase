import { useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import type { TierSearchQuery } from './use-tier-search-query'

interface TierUnrankedSearchProps {
  query: TierSearchQuery
  isPhone: boolean
  /** 휴대폰 배치에서 키보드 위로 칸을 올릴지 정하려고 초점을 알린다. */
  onFocusChange: (isFocused: boolean) => void
}

/** 미선정 칸 검색칸 — 칸 머리 아래 한 줄(SPEC-FDH-392-board-web §3). */
export function TierUnrankedSearch({
  query,
  isPhone,
  onFocusChange,
}: TierUnrankedSearchProps) {
  const { t } = useTranslation()
  const inputRef = useRef<HTMLInputElement>(null)

  function clear() {
    query.setValue('')
    inputRef.current?.focus()
  }

  return (
    <search
      className={`border-border bg-surface flex h-10 items-center gap-1 rounded-md border pr-1 pl-3 ${isPhone ? 'mx-4' : 'w-full max-w-md'}`}
    >
      {/* 지우기 버튼은 label 밖에 둔다 — 안에 있으면 그 이름이 검색칸 이름에 섞인다. */}
      <label className="flex min-w-0 flex-1 items-center gap-2">
        <Icon icon="search" size="sm" />
        <span className="sr-only">{t('tierList.board.searchLabel')}</span>
        <input
          ref={inputRef}
          type="search"
          enterKeyHint="search"
          value={query.value}
          onChange={(event) => query.setValue(event.target.value)}
          onCompositionStart={() => query.setIsComposing(true)}
          onCompositionEnd={() => query.setIsComposing(false)}
          onFocus={() => onFocusChange(true)}
          onBlur={() => onFocusChange(false)}
          // 휴대폰에서 「검색」을 누르면 키보드를 내려 걸러진 작품을 바로 끌 수 있게 한다.
          onKeyDown={(event) => {
            if (event.key === 'Enter') event.currentTarget.blur()
            if (event.key === 'Escape' && query.value !== '') clear()
          }}
          placeholder={t('tierList.board.searchPlaceholder')}
          className="text-primary placeholder:text-secondary min-w-0 flex-1 bg-transparent text-base outline-none [&::-webkit-search-cancel-button]:hidden"
        />
      </label>
      {query.value !== '' && (
        <button
          type="button"
          aria-label={t('tierList.board.searchClear')}
          // 누를 때 초점을 뺏지 않는다 — 치던 중이면 키보드가 내려갔다 다시 올라오며 판이 출렁인다.
          onMouseDown={(event) => event.preventDefault()}
          onClick={clear}
          className="group flex size-8 shrink-0 items-center justify-center"
        >
          <span className="bg-secondary text-surface group-hover:bg-primary flex size-5 items-center justify-center rounded-full">
            <Icon icon="close" size="xsm" />
          </span>
        </button>
      )}
    </search>
  )
}
