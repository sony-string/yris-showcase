import {
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type FocusEvent,
  type KeyboardEvent,
} from 'react'

/** 선택란과 목록 사이 틈 — 목록의 `calc(100% + 4px)`와 같은 값이다. */
const LIST_GAP = 4
/** 목록과 그 자리(패널 · 대화 상자) 끝 사이에 남기는 여백. */
const LIST_MARGIN = 8
/** 자리가 아무리 좁아도 두 줄은 보이게 한다. */
const LIST_MIN_HEIGHT = 80

/**
 * 목록을 어느 쪽으로 얼마나 높이 펼지 정한다. 아래에 `wanted`만큼 자리가 없고 위가 더 넓으면 위로 편다.
 * 높이는 고른 쪽에 남은 자리에 맞춰 줄인다(넘치는 항목은 목록 안에서 스크롤한다).
 */
export function placeListbox(
  field: { top: number; bottom: number },
  bounds: { top: number; bottom: number },
  wanted: number,
): { up: boolean; maxHeight: number } {
  const below = bounds.bottom - field.bottom - LIST_GAP - LIST_MARGIN
  const above = field.top - bounds.top - LIST_GAP - LIST_MARGIN
  const up = below < wanted && above > below
  return {
    up,
    maxHeight: Math.max(LIST_MIN_HEIGHT, Math.min(wanted, up ? above : below)),
  }
}

/**
 * 눌러 여는 목록(버튼 + `listbox`)의 열림 상태 · 초점 · 키보드. 언어 선택란과 챗봇 「회차 변경」의
 * 선택란이 쓴다. 네이티브 `<select>` 대신이다 — 그 펼침 목록은 페이지가 아니라 OS가 그려서(맥은 시스템
 * 메뉴) 패널 테마가 아닌 OS 테마를 따른다. 패널만 다크 모드면 밝은 목록이 뜬다.
 *
 * 열리면 고른 항목에 초점을 둔다. 목록 밖을 누르거나 초점이 나가면 닫힌다. Esc는 목록만 닫는다 —
 * 바깥(설정 패널 · 대화 상자)이 document에서 듣는 Esc까지 올라가지 않는다. 위아래 화살표는 고를 수
 * 있는 항목 사이만 옮긴다. 항목은 `role="option"` 버튼으로 그리고, 고르면 `close()`를 부른다.
 *
 * `fit`을 주면 열릴 때 목록을 `bounds`가 돌려준 자리(화면 좌표의 위 · 아래 끝) 안에 맞춘다 — 방향은
 * 목록의 `data-up` 속성으로, 높이는 `max-height`로 건다(`placeListbox`). `fullHeight`는 한 번에 보일
 * 최대 높이다. `bounds`는 렌더마다 같은 함수여야 한다(모듈에 둔다).
 */
export function useListbox(fit?: {
  bounds(field: HTMLElement): { top: number; bottom: number }
  fullHeight: number
}) {
  const [open, setOpen] = useState(false)
  const trigger = useRef<HTMLButtonElement>(null)
  const list = useRef<HTMLDivElement>(null)
  const bounds = fit?.bounds
  const fullHeight = fit?.fullHeight

  useLayoutEffect(() => {
    const field = trigger.current
    const popup = list.current
    if (!open || !field || !popup) return
    if (bounds === undefined || fullHeight === undefined) return
    const { up, maxHeight } = placeListbox(
      field.getBoundingClientRect(),
      bounds(field),
      // scrollHeight에는 테두리(위아래 1px)가 들지 않는다.
      Math.min(fullHeight, popup.scrollHeight + 2),
    )
    popup.style.maxHeight = `${maxHeight}px`
    popup.toggleAttribute('data-up', up)
  }, [open, bounds, fullHeight])

  useEffect(() => {
    if (!open) return
    list.current
      ?.querySelector<HTMLElement>('[role="option"][aria-selected="true"]')
      ?.focus()
  }, [open])

  /** 목록을 닫고 초점을 여는 버튼으로 돌린다. */
  function close() {
    setOpen(false)
    trigger.current?.focus()
  }

  return {
    open,
    close,
    /** 버튼과 목록을 함께 감싼 요소에 건다. */
    rootProps: {
      onBlur(event: FocusEvent<HTMLElement>) {
        if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false)
      },
    },
    triggerProps: {
      ref: trigger,
      type: 'button' as const,
      'aria-haspopup': 'listbox' as const,
      'aria-expanded': open,
      onClick: () => setOpen(!open),
      onKeyDown(event: KeyboardEvent<HTMLButtonElement>) {
        if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return
        event.preventDefault()
        setOpen(true)
      },
    },
    listProps: {
      ref: list,
      role: 'listbox' as const,
      tabIndex: -1,
      onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
        if (event.key === 'Escape') {
          event.stopPropagation()
          close()
          return
        }
        if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return
        event.preventDefault()
        const options = [
          ...event.currentTarget.querySelectorAll<HTMLElement>(
            '[role="option"]:not(:disabled)',
          ),
        ]
        const at = options.indexOf(document.activeElement as HTMLElement)
        options[at + (event.key === 'ArrowDown' ? 1 : -1)]?.focus()
      },
    },
  }
}
