import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react'
import { useInfiniteQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Icon } from '@astryxdesign/core/Icon'
import { usePopover } from '@astryxdesign/core/Popover'
import { cowatchTitleSearchInfiniteOptions } from '@/api/cowatch-titles'
import { CowatchGuideTag } from '@/components/CowatchGuideTag'
import { useAnimeTitle } from '@/lib/anime-title'
import type { PickedAnime } from '@/hooks/use-create-room-form'
import type { CowatchTitleSummary } from '@/schemas/cowatch'
import { AnimeOptions } from './AnimeOptions'
import { FieldLabel } from './FieldLabel'

const DEBOUNCE_MS = 300
/** 서버가 받는 검색어 상한 — 입력 자체를 막는다(UTF-16 단위라 코드 포인트로는 넘을 수 없다). */
const QUERY_MAX_LENGTH = 100

interface AnimePickerProps {
  value: PickedAnime | null
  onChange: (value: PickedAnime | null) => void
  /** 고른 작품의 이은 우리 가이드 작품 — 있으면 칸 아래에 가이드 태그와 안내를 둔다. */
  guideAnimeId: number | null
  /** 고른 작품이 지원 목록에서 빠졌을 때의 안내 — 있으면 칸이 오류 상태다. */
  error?: string
  isDisabled?: boolean
  /** 닫힌 칸 버튼을 받는다 — 부모가 빠진 작품 안내 때 포커스를 옮긴다. */
  onTriggerMount?: (element: HTMLButtonElement | null) => void
}

/**
 * 작품 선택 — 같이보기가 지원하는 작품 목록에서만 고른다.
 *
 * 닫힌 칸은 고른 작품명을 보이는 선택 칸이고, 누르면 칸 아래에 목록이 열린다: 맨 위 검색 입력(열 때
 * 포커스), 작품 목록(가이드 태그), 맨 아래 지원 작품 안내. 입력이 300ms 멈추면 검색하고, 검색어가 비면
 * 작품명 순 첫 목록을 보인다. 목록 끝에 닿으면 다음 페이지를 부른다. 고른 작품의 이름은 표시 언어를
 * 따라 다시 고른다 — 복원한 작품도 요청 없이 바뀐다.
 *
 * Astryx Typeahead·Selector를 쓰지 않는 이유: 그 검색 소스는 목록 끝에서 다음 페이지를 부르거나 목록
 * 안에 실패 줄과 「다시 시도」를 두지 못하고, 결과를 조회 캐시(TanStack Query) 밖에 따로 들고 있다.
 */
export function AnimePicker({
  value,
  onChange,
  guideAnimeId,
  error,
  isDisabled = false,
  onTriggerMount,
}: AnimePickerProps) {
  const { t } = useTranslation()
  const id = useId()
  const labelId = `${id}-label`
  const listId = `${id}-list`
  const errorId = `${id}-error`
  const pickedTitle = useAnimeTitle(value?.title ?? { ko: null, en: null })
  const innerTriggerRef = useRef<HTMLButtonElement | null>(null)
  const searchRef = useRef<HTMLInputElement>(null)
  const [buffer, setBuffer] = useState('')
  const [query, setQuery] = useState('')
  const [isComposing, setIsComposing] = useState(false)
  const [activeIndex, setActiveIndex] = useState(-1)
  // 목록은 칸과 같은 폭이다 — 여는 순간 칸 폭을 잰다(앵커 크기 CSS는 브라우저마다 달라 쓰지 않는다).
  const [triggerWidth, setTriggerWidth] = useState<number>()
  const popover = usePopover({
    role: 'none',
    hasAutoFocus: false,
    hasCloseButton: false,
    hasSurface: false,
    onShow: () => {
      setTriggerWidth(innerTriggerRef.current?.offsetWidth)
      requestAnimationFrame(() => searchRef.current?.focus())
    },
    onHide: () => {
      setBuffer('')
      setQuery('')
      setActiveIndex(-1)
    },
  })
  const search = useInfiniteQuery({
    ...cowatchTitleSearchInfiniteOptions(query),
    enabled: popover.isOpen,
  })
  const items = search.data?.pages.flatMap((page) => page.items) ?? []

  // IME 조합 중에는 올리지 않는다 — 조합 중간의 낱자모가 검색어로 나간다.
  useEffect(() => {
    if (isComposing) return
    const timer = setTimeout(() => setQuery(buffer.trim()), DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [buffer, isComposing])

  function close() {
    popover.hide()
    innerTriggerRef.current?.focus()
  }

  // 다시 시도 버튼은 불러오는 중 표시로 바뀌며 사라진다 — 포커스를 목록을 다루는 검색 입력으로 돌린다.
  function handleRetry() {
    void search.refetch()
    searchRef.current?.focus()
  }

  function handlePick(item: CowatchTitleSummary) {
    close()
    onChange({
      cowatchTitleId: item.cowatchTitleId,
      title: item.title,
      coverAssetUrl: item.coverAssetUrl ?? null,
    })
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === 'Escape') {
      // 목록만 닫는다 — 모달까지 닫히면 입력을 잃는다.
      event.preventDefault()
      event.stopPropagation()
      close()
      return
    }
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault()
      const step = event.key === 'ArrowDown' ? 1 : -1
      setActiveIndex((index) =>
        Math.min(Math.max(index + step, 0), items.length - 1),
      )
      return
    }
    if (event.key === 'Enter') {
      // 목록은 포털 없이 만들기 폼 안에 그려진다 — 막지 않으면 Enter가 폼을 암묵 제출해 방이 만들어진다.
      // 강조한 항목이 있을 때만 고르고, 한글 조합을 끝내는 Enter는 고르지 않는다.
      event.preventDefault()
      const active = items[activeIndex]
      if (active !== undefined && !event.nativeEvent.isComposing) {
        handlePick(active)
      }
    }
  }

  return (
    <div className="flex flex-col gap-2">
      <FieldLabel id={labelId}>{t('cowatch.create.anime.label')}</FieldLabel>
      <button
        ref={(element) => {
          innerTriggerRef.current = element
          popover.triggerRef(element)
          onTriggerMount?.(element)
        }}
        type="button"
        role="combobox"
        aria-labelledby={labelId}
        aria-haspopup="listbox"
        aria-expanded={popover.isOpen}
        aria-controls={listId}
        aria-invalid={error !== undefined || undefined}
        aria-describedby={error === undefined ? undefined : errorId}
        disabled={isDisabled}
        onClick={() => popover.toggle()}
        className={`bg-surface text-primary hover:bg-overlay-hover flex h-11 w-full items-center justify-between gap-2 rounded-md border pr-3 pl-3.5 text-base font-medium disabled:opacity-40 ${
          error === undefined ? 'border-border' : 'border-error border-[1.5px]'
        }`}
      >
        <span className={`truncate ${value === null ? 'text-secondary' : ''}`}>
          {value === null ? t('cowatch.create.anime.choose') : pickedTitle}
        </span>
        <Icon icon="chevronDown" size="sm" />
      </button>
      {popover.render(
        <div
          className="border-border bg-surface flex flex-col gap-0.5 rounded-md border p-2 shadow-[0_4px_16px_rgba(0,0,0,0.12)]"
          style={{ width: triggerWidth }}
        >
          <div className="bg-body text-secondary focus-within:inset-ring-accent mb-0.5 flex h-10 items-center gap-2 rounded-sm px-3 focus-within:inset-ring">
            <Icon icon="search" size="sm" />
            <input
              ref={searchRef}
              type="text"
              value={buffer}
              maxLength={QUERY_MAX_LENGTH}
              autoComplete="off"
              placeholder={t('cowatch.create.anime.placeholder')}
              aria-label={t('cowatch.create.anime.placeholder')}
              aria-controls={listId}
              aria-activedescendant={
                activeIndex >= 0 ? `${listId}-${activeIndex}` : undefined
              }
              onChange={(event) => {
                setBuffer(event.target.value)
                setActiveIndex(-1)
              }}
              onKeyDown={handleKeyDown}
              onCompositionStart={() => setIsComposing(true)}
              onCompositionEnd={() => setIsComposing(false)}
              className="text-primary placeholder:text-secondary min-w-0 flex-1 bg-transparent text-base font-medium outline-none"
            />
          </div>
          <AnimeOptions
            listId={listId}
            search={search}
            items={items}
            activeIndex={activeIndex}
            pickedId={value?.cowatchTitleId ?? null}
            onPick={handlePick}
            onRetry={handleRetry}
          />
          <div className="text-secondary px-3 py-2 text-sm font-medium">
            <p>{t('cowatch.create.anime.notice')}</p>
            <p>{t('cowatch.create.anime.noticeRequest')}</p>
          </div>
        </div>,
        { placement: 'below', alignment: 'start' },
      )}
      {error !== undefined && (
        <p id={errorId} className="text-error text-sm font-medium">
          {error}
        </p>
      )}
      {value !== null && guideAnimeId !== null && (
        <p className="flex items-center gap-1.5">
          <CowatchGuideTag hasGuide text={t('cowatch.create.anime.guide')} />
          <span className="text-secondary text-sm font-medium">
            {t('cowatch.create.anime.guideHint')}
          </span>
        </p>
      )}
    </div>
  )
}
