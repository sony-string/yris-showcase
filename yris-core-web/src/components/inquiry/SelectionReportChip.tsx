import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
} from 'react'
import type { RefObject } from 'react'
import { useTranslation } from 'react-i18next'
import { FlagIcon } from '@/components/FlagIcon'
import { chipPosition, type Position } from '@/components/inquiry/chip-position'
import { buildQuote } from '@/components/inquiry/selection-quote'
import type { ReportIntent } from '@/components/inquiry/report-intent'

/**
 * 본문을 긁으면 뜨는 「오류 신고」 칩 — 신고의 **보조 진입**이다.
 *
 * 정본 진입은 히어로 버튼이다. 칩은 포인터로 읽다가 이상한 문장을 발견한 사람이 그 자리에서
 * 신고하게 해 주는 지름길이고, 그래서 키보드·스크린리더로는 닿지 않아도 된다 — 같은 모달에
 * 히어로 버튼으로 닿는다.
 *
 * 뜨는 조건이 좁다: 블록 본문 안이고, 두 글자 이상이고, 입력 요소가 아닐 때다. 조건을 넓히면
 * 제목을 긁거나 복사하려던 사람 앞에 버튼이 튀어나온다.
 */

/** 이보다 짧은 선택은 신고의 대상을 짚지 못한다 — 글자 하나로는 어느 문장인지 알 수 없다. */
const MIN_SELECTION_LENGTH = 2

interface Anchor {
  blockType: string | null
  quote: string
  position: Position
  /** 터치 선택인가 — 네이티브 복사·공유 메뉴를 피해 선택 위에 선다. */
  preferAbove: boolean
  /** 뷰포트 좌표의 선택 사각형 — 칩 크기를 잰 뒤 위치를 다시 잡는 데 쓴다. */
  rect: { top: number; bottom: number; right: number }
}

export function SelectionReportChip({
  containerRef,
  blockTypes,
  onReport,
}: {
  /** 감시 범위 — 이 안의 선택만 칩을 띄운다. */
  containerRef: RefObject<HTMLElement | null>
  /** 그 페이지에 그려진 블록 타입 — 선택이 어느 블록에서 시작했는지 판정하는 기준이다. */
  blockTypes: string[]
  onReport: (intent: ReportIntent) => void
}) {
  const { t } = useTranslation()
  const chipRef = useRef<HTMLButtonElement>(null)
  const [anchor, setAnchor] = useState<Anchor | null>(null)

  const hide = useCallback(() => setAnchor(null), [])

  /**
   * 선택이 풀렸는지만 본다.
   *
   * 브라우저는 드래그하는 **내내** `selectionchange`를 낸다. 여기에 표시 경로를 걸면 선택이
   * 자라는 동안 칩이 손끝을 따라다닌다 — 칩이 서는 시점은 포인터를 뗀 순간 하나다.
   */
  const hideIfCollapsed = useCallback(() => {
    const selection = window.getSelection()
    if (
      selection === null ||
      selection.isCollapsed ||
      selection.rangeCount === 0
    ) {
      hide()
    }
  }, [hide])

  const detect = useCallback(
    (fromTouch: boolean) => {
      const selection = window.getSelection()
      if (
        selection === null ||
        selection.isCollapsed ||
        selection.rangeCount === 0
      ) {
        hide()
        return
      }
      const quote = buildQuote(selection.toString())
      if (quote.length < MIN_SELECTION_LENGTH) {
        hide()
        return
      }

      const range = selection.getRangeAt(0)
      const start = elementOf(range.startContainer)
      if (start === null || containerRef.current?.contains(start) !== true) {
        hide()
        return
      }
      // 입력 안의 선택은 글을 쓰는 중이지 읽는 중이 아니다.
      if (
        start.closest('input, textarea, select, [contenteditable]') !== null
      ) {
        hide()
        return
      }
      // 선택이 두 블록에 걸치면 **시작한 블록**을 잡는다 — 사용자가 짚기 시작한 자리다.
      const blockType = blockTypeOf(start, blockTypes)
      if (blockType === null) {
        hide()
        return
      }

      const rects = range.getClientRects()
      const last =
        rects.length > 0
          ? rects[rects.length - 1]
          : range.getBoundingClientRect()
      const rect = { top: last.top, bottom: last.bottom, right: last.right }
      setAnchor({
        blockType,
        quote,
        rect,
        // 터치로 고른 선택 아래에는 네이티브 복사·공유 메뉴가 뜬다 — 겹치지 않게 위에 세운다.
        preferAbove: fromTouch,
        position: chipPosition(
          rect,
          { width: 0, height: 0 },
          viewport(),
          fromTouch,
        ),
      })
    },
    [blockTypes, containerRef, hide],
  )

  // 칩을 그린 뒤 실제 크기로 위치를 다시 잡는다 — 뒤집기와 가장자리 밀기가 칩 크기를 알아야
  // 성립하는데, 그 크기는 표시 언어에 따라 달라져 상수로 둘 수 없다.
  useLayoutEffect(() => {
    if (anchor === null || chipRef.current === null) return
    const { width, height } = chipRef.current.getBoundingClientRect()
    const next = chipPosition(
      anchor.rect,
      { width, height },
      viewport(),
      anchor.preferAbove,
    )
    if (
      next.left === anchor.position.left &&
      next.top === anchor.position.top
    ) {
      return
    }
    setAnchor({ ...anchor, position: next })
  }, [anchor])

  useEffect(() => {
    // 포인터·터치가 끝난 뒤에 본다 — 드래그 중에 띄우면 선택이 자라는 동안 칩이 따라다닌다.
    document.addEventListener('mouseup', handleMouseUp)
    document.addEventListener('touchend', handleTouchEnd)
    // 선택이 풀리는 것은 `selectionchange`로만 알 수 있다(바깥 클릭·키보드 이동 포함).
    document.addEventListener('selectionchange', hideIfCollapsed)
    document.addEventListener('mousedown', handleMouseDown)
    // 스크롤하면 칩과 선택이 떨어진다 — 따라다니게 하는 대신 없앤다.
    window.addEventListener('scroll', hide, true)
    document.addEventListener('keydown', handleEscape)
    return () => {
      document.removeEventListener('mouseup', handleMouseUp)
      document.removeEventListener('touchend', handleTouchEnd)
      document.removeEventListener('selectionchange', hideIfCollapsed)
      document.removeEventListener('mousedown', handleMouseDown)
      window.removeEventListener('scroll', hide, true)
      document.removeEventListener('keydown', handleEscape)
    }

    function handleMouseUp() {
      detect(false)
    }

    function handleTouchEnd() {
      detect(true)
    }

    /**
     * 새 선택이 시작되면 칩을 걷는다. 다만 **칩 자신을 누른 경우는 예외**다 — 여기서 걷으면
     * 칩이 언마운트되어 뒤이을 click 이 아무 데도 닿지 않고, 눌러도 아무 일이 없는 버튼이 된다.
     */
    function handleMouseDown(event: MouseEvent) {
      if (chipRef.current?.contains(event.target as Node) === true) return
      hide()
    }

    function handleEscape(event: KeyboardEvent) {
      if (event.key === 'Escape') hide()
    }
  }, [detect, hide, hideIfCollapsed])

  if (anchor === null) return null

  return (
    <button
      ref={chipRef}
      type="button"
      // 초점을 뺏지 않는다 — 초점이 옮겨 가면 선택이 풀리고, 풀린 선택은 곧 칩을 없앤다.
      onMouseDown={(event) => event.preventDefault()}
      onClick={() =>
        onReport({ blockType: anchor.blockType, quote: anchor.quote })
      }
      style={{ left: anchor.position.left, top: anchor.position.top }}
      /* 히어로의 「오류 신고」와 같은 모양이다(시안) — 같은 모달을 여는 두 자리라 생김새가
         갈리면 사용자가 다른 기능으로 읽는다. 본문 위에 뜨므로 면을 띄우는 것은 그림자다. */
      className="bg-surface text-primary absolute z-10 flex h-8 items-center gap-1.5 rounded-full px-3 text-xs font-medium shadow-[0_2px_8px_0_var(--color-shadow)]"
    >
      <FlagIcon aria-hidden className="size-3.5" />
      {t('guide.report.open')}
    </button>
  )
}

function viewport() {
  return {
    width: window.innerWidth,
    height: window.innerHeight,
    scrollX: window.scrollX,
    scrollY: window.scrollY,
  }
}

function elementOf(node: Node): Element | null {
  return node.nodeType === Node.ELEMENT_NODE
    ? (node as Element)
    : node.parentElement
}

/**
 * 선택이 시작된 블록. 블록 래퍼의 `id`가 곧 블록 타입이라는 것이 가이드 화면의 앵커 계약이고,
 * 이 함수가 그 계약의 유일한 소비처다.
 */
function blockTypeOf(start: Element, blockTypes: string[]): string | null {
  let node: Element | null = start
  while (node !== null) {
    if (node.id !== '' && blockTypes.includes(node.id)) return node.id
    node = node.parentElement
  }
  return null
}
