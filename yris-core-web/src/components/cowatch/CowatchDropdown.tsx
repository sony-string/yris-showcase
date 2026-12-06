import {
  useId,
  useRef,
  useState,
  type KeyboardEvent,
  type ReactNode,
} from 'react'
import { Icon } from '@astryxdesign/core/Icon'
import { usePopover } from '@astryxdesign/core/Popover'

/**
 * 같이보기 드롭다운 — 로비의 작품 선택·정렬과 방 만들기의 시즌·회차 선택이 같이 쓰는 한 컴포넌트
 * (시안 CW/Dropdown).
 *
 * 목록은 listbox·option이고 위·아래 화살표로 옮기며 Enter나 클릭으로 고른다. 고르면 닫고 트리거로
 * 포커스를 돌린 뒤 값을 알린다. Esc와 바깥 누름은 값을 바꾸지 않고 닫는다 — Esc는 목록만 닫고 바깥
 * 모달까지 올리지 않는다.
 *
 * 트리거 이름은 두 방식이다. 로비는 숨긴 라벨 + 보이는 지금 값이 이름인 버튼이고, 방 만들기의 칸은
 * 이름이 라벨뿐이고 지금 값을 내용으로 읽는 선택 칸(combobox)이다 — 칸 라벨이 따로 보이거나 숨긴
 * 라벨로 이름만 준다.
 *
 * 목록 안 검색칸은 요청을 보내지 않고 후보만 좁힌다 — 포커스는 검색칸에 둔 채 화살표로 후보를 옮긴다.
 * 목록을 닫으면 검색칸을 비운다. Astryx `Selector`의 검색은 결과 없음 문구가 영어로 박혀 있고 목록
 * 아래 안내를 둘 자리가 없으며, 칸이 오류 문구를 따로 가리킬 수 없어(`aria-describedby`) 쓰지 않는다.
 */

export interface CowatchDropdownOption {
  value: string
  label: string
  /** 라벨 오른쪽에 붙일 표시(작품의 가이드 태그). */
  tag?: ReactNode
}

interface CowatchDropdownProps {
  /** 이름 — 로비는 숨긴 라벨, 방 만들기 칸은 칸의 접근 이름. */
  label: string
  /** 트리거에 보이는 글씨 — 지금 값의 이름, 아직 없으면 자리표시 글씨. */
  triggerText: string
  options: readonly CowatchDropdownOption[]
  /** 고른 값 — 아직 없으면 null. */
  value: string | null
  onChange: (value: string) => void
  /** `button`은 숨긴 라벨 + 지금 값이 이름, `field`는 라벨이 이름이고 지금 값이 내용인 선택 칸. */
  nameMode?: 'button' | 'field'
  /** 목록 위 검색칸. 있으면 늘 남길 맨 앞 후보 수를 함께 준다. */
  search?: {
    placeholder: string
    emptyText: string
    /** 검색과 무관하게 늘 남기는 맨 앞 후보 수(「작품 전체」). */
    pinnedCount: number
  }
  /** 목록 맨 아래 안내. */
  notice?: string
  /** 목록 폭 — 없으면 트리거 폭 이상. */
  listWidth?: number
  /** 트리거 폭 — 없으면 글자 폭. */
  triggerWidthClass?: string
  isDisabled?: boolean
  /** 오류 칸 — 테두리를 오류색으로 두고 `aria-invalid`를 단다. */
  isInvalid?: boolean
  /** 칸 아래 안내·오류 문구의 ID. */
  describedBy?: string
  /** 값이 아직 없을 때 트리거 글씨를 보조색으로 둔다. */
  isPlaceholder?: boolean
  /** 목록을 트리거의 어느 끝에 맞출지 — 줄 오른쪽 끝의 트리거는 `end`라야 목록이 격자 밖으로 안 나간다. */
  alignment?: 'start' | 'end'
}

/** 검색칸 입력과 후보 라벨을 같은 규칙으로 맞춘다 — 앞뒤 공백 걷기 → NFC → 소문자. */
function normalizeForMatch(text: string): string {
  return text.trim().normalize('NFC').toLocaleLowerCase()
}

export function CowatchDropdown({
  label,
  triggerText,
  options,
  value,
  onChange,
  nameMode = 'button',
  search,
  notice,
  listWidth,
  triggerWidthClass = 'shrink-0',
  isDisabled = false,
  isInvalid = false,
  describedBy,
  isPlaceholder = false,
  alignment = 'start',
}: CowatchDropdownProps) {
  const listId = useId()
  const triggerRef = useRef<HTMLButtonElement | null>(null)
  const listRef = useRef<HTMLUListElement>(null)
  const searchRef = useRef<HTMLInputElement>(null)
  const [query, setQuery] = useState('')
  const [activeIndex, setActiveIndex] = useState(0)
  // 목록은 트리거 폭 이상이다 — 여는 순간 트리거 폭을 잰다(앵커 크기 CSS는 브라우저마다 달라 쓰지 않는다).
  const [triggerWidth, setTriggerWidth] = useState<number>()

  const normalizedQuery = normalizeForMatch(query)
  const visibleOptions =
    search === undefined || normalizedQuery === ''
      ? options
      : options.filter(
          (option, index) =>
            index < search.pinnedCount ||
            normalizeForMatch(option.label).includes(normalizedQuery),
        )
  const hasNoMatch =
    search !== undefined && visibleOptions.length <= search.pinnedCount
  const clampedActive = Math.min(activeIndex, visibleOptions.length - 1)
  const activeOption = visibleOptions[clampedActive]
  const optionId = (index: number) => `${listId}-option-${index}`

  const popover = usePopover({
    role: 'none',
    hasAutoFocus: false,
    hasCloseButton: false,
    hasSurface: false,
    onShow: () => {
      setTriggerWidth(triggerRef.current?.offsetWidth)
      const selectedIndex = options.findIndex(
        (option) => option.value === value,
      )
      setActiveIndex(Math.max(0, selectedIndex))
      // 레이어가 그려진 뒤에 포커스를 옮긴다 — 열리는 렌더에서는 아직 요소가 없다.
      requestAnimationFrame(() => {
        ;(searchRef.current ?? listRef.current)?.focus()
      })
    },
    onHide: () => setQuery(''),
  })

  function close() {
    popover.hide()
    triggerRef.current?.focus()
  }

  function select(option: CowatchDropdownOption) {
    close()
    if (option.value !== value) onChange(option.value)
  }

  function handleKeyDown(event: KeyboardEvent) {
    if (event.key === 'ArrowDown') {
      event.preventDefault()
      setActiveIndex(Math.min(clampedActive + 1, visibleOptions.length - 1))
    } else if (event.key === 'ArrowUp') {
      event.preventDefault()
      setActiveIndex(Math.max(clampedActive - 1, 0))
    } else if (event.key === 'Enter') {
      // 목록은 포털 없이 그 자리에 그려진다 — 폼 안에서도 Enter가 폼을 제출하지 않게 늘 막는다.
      event.preventDefault()
      if (activeOption !== undefined) select(activeOption)
    } else if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      close()
    }
  }

  const activeDescendant =
    activeOption === undefined ? undefined : optionId(clampedActive)
  const isField = nameMode === 'field'

  return (
    <>
      <button
        ref={(element) => {
          triggerRef.current = element
          popover.triggerRef(element)
        }}
        type="button"
        role={isField ? 'combobox' : undefined}
        aria-label={isField ? label : undefined}
        aria-haspopup="listbox"
        aria-expanded={popover.isOpen}
        aria-controls={listId}
        aria-invalid={isInvalid || undefined}
        aria-describedby={describedBy}
        disabled={isDisabled}
        onClick={() => popover.toggle()}
        className={`bg-surface text-primary hover:bg-overlay-hover flex h-11 items-center justify-between gap-1 rounded-md border pr-3 pl-3.5 text-base font-medium disabled:opacity-40 ${
          isInvalid ? 'border-error border-[1.5px]' : 'border-border'
        } ${triggerWidthClass}`}
      >
        {!isField && (
          <>
            {/* 숨긴 라벨과 보이는 글씨 사이의 공백은 따로 둔다 — 라벨 안 끝 공백은 이름 계산에서 걷힌다. */}
            <span className="sr-only">{label}</span>{' '}
          </>
        )}
        <span className={`truncate ${isPlaceholder ? 'text-secondary' : ''}`}>
          {triggerText}
        </span>
        <Icon icon="chevronDown" size="sm" />
      </button>
      {popover.render(
        <div
          className="border-border bg-surface flex flex-col gap-0.5 rounded-md border p-2 shadow-[0_4px_16px_rgba(0,0,0,0.12)]"
          style={{ width: listWidth, minWidth: listWidth ?? triggerWidth }}
        >
          {search !== undefined && (
            <div className="bg-body text-secondary focus-within:inset-ring-accent mb-0.5 flex h-10 items-center gap-2 rounded-sm px-3 focus-within:inset-ring">
              <Icon icon="search" size="sm" />
              <input
                ref={searchRef}
                type="text"
                value={query}
                onChange={(event) => {
                  setQuery(event.target.value)
                  setActiveIndex(0)
                }}
                onKeyDown={handleKeyDown}
                placeholder={search.placeholder}
                aria-label={search.placeholder}
                aria-controls={listId}
                aria-activedescendant={activeDescendant}
                className="text-primary placeholder:text-secondary min-w-0 flex-1 bg-transparent text-base font-medium outline-none"
              />
            </div>
          )}
          <ul
            ref={listRef}
            id={listId}
            role="listbox"
            aria-label={label}
            tabIndex={-1}
            aria-activedescendant={
              search === undefined ? activeDescendant : undefined
            }
            onKeyDown={search === undefined ? handleKeyDown : undefined}
            className="m-0 flex max-h-80 list-none flex-col overflow-y-auto p-0 outline-none"
          >
            {visibleOptions.map((option, index) => {
              const isSelected = option.value === value
              return (
                // 후보는 포커스를 받지 않는다 — 키보드는 포커스를 쥔 검색칸·목록이 활성 후보를 옮겨
                // 고른다(aria-activedescendant). 여기 클릭은 마우스 선택 몫이다.
                // eslint-disable-next-line jsx-a11y/click-events-have-key-events -- 위 설명과 같다
                <li
                  key={option.value}
                  id={optionId(index)}
                  role="option"
                  aria-selected={isSelected}
                  data-active={index === clampedActive || undefined}
                  onClick={() => select(option)}
                  onMouseEnter={() => setActiveIndex(index)}
                  className={`text-primary data-active:bg-overlay-hover flex cursor-pointer items-center gap-2 rounded-sm px-3 py-2.5 text-base leading-[18px] ${
                    isSelected ? 'bg-body font-bold' : 'font-medium'
                  }`}
                >
                  <span className="min-w-0 flex-1 truncate">
                    {option.label}
                  </span>
                  {option.tag}
                  {isSelected && <Icon icon="check" size="sm" />}
                </li>
              )
            })}
          </ul>
          {hasNoMatch && search !== undefined && (
            <p className="text-secondary px-3 py-2.5 text-base font-medium">
              {search.emptyText}
            </p>
          )}
          {notice !== undefined && (
            <p className="text-secondary px-3 py-2 text-sm font-medium">
              {notice}
            </p>
          )}
        </div>,
        { placement: 'below', alignment },
      )}
    </>
  )
}
