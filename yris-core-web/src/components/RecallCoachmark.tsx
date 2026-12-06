import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import type { CSSProperties, RefObject } from 'react'
import { useTranslation } from 'react-i18next'
import { CoachmarkBubble, CoachmarkTail } from '@/components/Coachmark'

/** 꼬리 끝 ↔ 「장면으로 찾기」 탭 윗변(Figma S8 — 링 바깥 10 + 2). */
const TAB_GAP = 12
/** 꼬리 길이(아래 꼬리 높이 · 오른쪽 꼬리 폭). */
const TAIL = 8
/** 창 위에 띄울 때 화면 윗변과 띄울 최소 간격 — 이만큼도 없으면 표지 칸 위로 옮긴다(DESIGN 3). */
const EDGE_GAP = 8
/** 아래 꼬리 가운데 ↔ 말풍선 오른쪽 끝(Figma S8 PC — 꼬리 줄 여백 20 + 꼬리 반폭 8). */
const TAIL_FROM_RIGHT = 28
/** 말풍선 ↔ 창 좌우 가장자리 최소 간격(Figma S8 모바일 x 16). */
const DIALOG_INSET = 16
/** 오른쪽 꼬리 끝 ↔ 탭 줄 왼쪽 끝(Figma S8-PC-LOW). */
const SIDE_GAP = 11
/** 탭이 표지 오른쪽에 서는 배치(Tailwind `sm`) — 그보다 좁으면 표지가 위에 있어 늘 표지 위에 띄운다. */
const WIDE_QUERY = '(min-width: 40rem)'

type Placement = 'above' | 'side'

interface Spot {
  /** 지금 그린 문구·자리. 처음 한 번은 재기만 하고 보이지 않는다(`isPlaced` 거짓). */
  placement: Placement
  isPlaced: boolean
  top: number
  left: number
  /** 꼬리 가운데 — 위에 띄우면 말풍선 왼쪽에서 가로, 옆에 띄우면 위에서 세로 거리. */
  tail: number
  /** 좁은 화면에서 창 폭 안에 들게 하는 최대 폭. */
  maxWidth: number | null
}

const UNPLACED: Spot = {
  placement: 'above',
  isPlaced: false,
  top: 0,
  left: 0,
  tail: 0,
  maxWidth: null,
}

interface RecallCoachmarkProps {
  /** 가리킬 「장면으로 찾기」 탭. */
  anchorRef: RefObject<HTMLElement | null>
  /** 탭 줄 — 옆에 띄울 때 세로 기준이다. */
  tablistRef: RefObject<HTMLElement | null>
  titleId: string
  hintId: string
  onDismiss: () => void
}

/**
 * 「장면으로 찾기」 첫 방문 안내 말풍선(core-web #244 · Figma S8 `5917:398`) — 모양은 #180 `180/Coachmark` 그대로다.
 *
 * **자리** — PC는 탭 줄 위, 창 윗변 밖(어두운 배경 위)에 띄우고 꼬리가 아래로 탭 가운데를 가리킨다. 창 위 실제 빈
 * 자리가 말풍선 높이 + 간격보다 작으면 왼쪽 표지 칸 위로 옮기고 꼬리를 오른쪽(탭 줄 쪽)으로 돌린다 — 이때 보조 줄은
 * 탭 이름을 넣은 문구다. 판단은 화면 높이 상수가 아니라 말풍선을 그려 잰 높이와 창 위 빈 자리로 한다. 모바일은 표지가
 * 위라 늘 표지 위(창 안)에 띄운다.
 *
 * **창 밖에 그리는 법** — Astryx `Dialog`는 네이티브 `<dialog>`의 `showModal()`이라 창이 top layer에 오르고 창 밖은
 * 전부 inert다. 그래서 body 포털은 배경 아래에 깔리고 눌리지도 않는다. 말풍선은 창 **안**(탭 줄 옆)에 두고
 * `position: fixed`로 화면 좌표에 놓는다 — 창의 `overflow` 자르기는 고정 위치 자손에 닿지 않고(창에 transform이 없을
 * 때), top layer 안이라 배경 위에 보이며 inert도 아니다. 창은 「누른 곳이 `<dialog>` 자신(=배경)일 때만」 닫으므로
 * 말풍선·그 ✕를 눌러도 닫히지 않는다.
 *
 * 창이 열리며 도는 확대 애니메이션 동안은 창에 transform이 걸려 고정 위치의 기준이 창이 된다 — 애니메이션이 끝난 뒤에
 * 재고 보인다(움직임 줄이기면 애니메이션이 없어 바로 보인다). 화면·탭 크기가 바뀌면 다시 잰다.
 */
export function RecallCoachmark({
  anchorRef,
  tablistRef,
  titleId,
  hintId,
  onDismiss,
}: RecallCoachmarkProps) {
  const { t } = useTranslation()
  const bubbleRef = useRef<HTMLDivElement>(null)
  // 위에 띄우는 문구의 말풍선 높이 — 옆에 띄운 동안에도 「위에 자리가 생겼나」를 이 값으로 판단한다.
  const aboveHeightRef = useRef<number | null>(null)
  const [isReady, setIsReady] = useState(false)
  const [layoutTick, setLayoutTick] = useState(0)
  const [spot, setSpot] = useState<Spot>(UNPLACED)

  // 창의 확대 애니메이션이 끝나면 재기 시작하고, 그 뒤로 화면·창·탭·말풍선 크기가 바뀌면 다시 잰다.
  useEffect(() => {
    const anchor = anchorRef.current
    const dialog = anchor?.closest('dialog') ?? null
    let isActive = true
    // 창을 여는 `showModal()`은 부모(Dialog)의 효과라 이 효과보다 늦게 돈다 — 한 박자 뒤에 애니메이션을 찾는다.
    void Promise.resolve()
      .then(() =>
        Promise.allSettled(
          (dialog?.getAnimations?.() ?? []).map((a) => a.finished),
        ),
      )
      .then(() => {
        if (isActive) setIsReady(true)
      })
    function handleLayoutChange() {
      setLayoutTick((tick) => tick + 1)
    }
    const observer = new ResizeObserver(handleLayoutChange)
    for (const element of [
      dialog,
      tablistRef.current,
      anchor,
      bubbleRef.current,
    ]) {
      if (element) observer.observe(element)
    }
    window.addEventListener('resize', handleLayoutChange)
    return () => {
      isActive = false
      observer.disconnect()
      window.removeEventListener('resize', handleLayoutChange)
    }
  }, [anchorRef, tablistRef])

  // 렌더마다 자리를 다시 계산한다 — 문구가 바뀌어야 하면(위 ↔ 옆) 먼저 그 문구로 다시 그린 뒤 잰다. 값이 같으면
  // 상태를 건드리지 않아 멈춘다. 그리기 전에 끝나 깜빡이지 않는다.
  useLayoutEffect(() => {
    if (!isReady) return
    const next = measureSpot(spot, {
      anchor: anchorRef.current,
      tablist: tablistRef.current,
      bubble: bubbleRef.current,
      aboveHeightRef,
    })
    if (next !== null && !isSameSpot(next, spot)) setSpot(next)
  }, [isReady, layoutTick, spot, anchorRef, tablistRef])

  const isSide = spot.placement === 'side'
  const style: CSSProperties = {
    top: spot.top,
    left: spot.left,
    maxWidth: spot.maxWidth ?? undefined,
    visibility: spot.isPlaced ? undefined : 'hidden',
  }

  // 닫으면 ✕가 사라진다 — 초점이 말풍선 안에 있었으면 가리키던 탭으로 옮겨 창 처음으로 튀지 않게 한다.
  function handleDismiss() {
    const hadFocus = bubbleRef.current?.contains(document.activeElement)
    onDismiss()
    if (hadFocus) anchorRef.current?.focus()
  }

  return (
    // 폭은 자리와 무관하게 글 길이로 정한다(`w-max`) — 오른쪽 끝에 붙어도 줄어들지 않아 잰 값이 흔들리지 않는다.
    <div ref={bubbleRef} style={style} className="fixed z-10 w-max">
      <CoachmarkBubble
        titleId={titleId}
        hintId={hintId}
        title={t('recall.coachmark.title')}
        hint={t(isSide ? 'recall.coachmark.hintSide' : 'recall.coachmark.hint')}
        closeLabel={t('recall.coachmark.close')}
        onDismiss={handleDismiss}
        className="relative max-w-full"
        textClassName={isSide ? 'max-w-32 break-keep' : 'max-w-66'}
      >
        {isSide ? (
          <CoachmarkTail
            direction="right"
            className="left-full -translate-y-1/2"
            style={{ top: spot.tail }}
          />
        ) : (
          <CoachmarkTail
            direction="down"
            className="top-full -translate-x-1/2"
            style={{ left: spot.tail }}
          />
        )}
      </CoachmarkBubble>
    </div>
  )
}

interface MeasureInput {
  anchor: HTMLElement | null
  tablist: HTMLElement | null
  bubble: HTMLElement | null
  aboveHeightRef: { current: number | null }
}

/** 지금 그린 말풍선과 탭·창의 화면 좌표로 다음 자리를 정한다. 잴 것이 없으면 null. */
function measureSpot(
  current: Spot,
  { anchor, tablist, bubble, aboveHeightRef }: MeasureInput,
): Spot | null {
  const dialog = anchor?.closest('dialog')
  if (!anchor || !tablist || !bubble || !dialog) return null
  const tab = anchor.getBoundingClientRect()
  const strip = tablist.getBoundingClientRect()
  const frame = dialog.getBoundingClientRect()
  const isWide = window.matchMedia(WIDE_QUERY).matches
  if (current.placement === 'above' && current.maxWidth === null) {
    aboveHeightRef.current = bubble.offsetHeight
  }
  const aboveHeight = aboveHeightRef.current ?? bubble.offsetHeight
  const fitsAbove =
    !isWide || tab.top - TAB_GAP - TAIL - aboveHeight >= EDGE_GAP
  const placement: Placement = fitsAbove ? 'above' : 'side'
  // 좁은 화면은 창 폭 안에 든다. 창이 아직 배치되지 않았으면(크기 0) 제한하지 않는다.
  const maxWidth =
    isWide || frame.width === 0 ? null : frame.width - DIALOG_INSET * 2
  // 문구·최대 폭이 바뀌면 먼저 그렇게 다시 그린다 — 크기는 그 다음 렌더에서 잰다.
  if (placement !== current.placement || maxWidth !== current.maxWidth) {
    return { ...current, placement, maxWidth }
  }
  const width = bubble.offsetWidth
  const height = bubble.offsetHeight
  if (placement === 'side') {
    return {
      placement,
      maxWidth,
      isPlaced: true,
      top: strip.top,
      left: strip.left - SIDE_GAP - TAIL - width,
      tail: strip.height / 2,
    }
  }
  const tabCenter = tab.left + tab.width / 2
  const left = Math.max(
    frame.left + DIALOG_INSET,
    Math.min(
      tabCenter + TAIL_FROM_RIGHT - width,
      frame.right - DIALOG_INSET - width,
    ),
  )
  return {
    placement,
    maxWidth,
    isPlaced: true,
    top: tab.top - TAB_GAP - TAIL - height,
    left,
    tail: tabCenter - left,
  }
}

function isSameSpot(a: Spot, b: Spot): boolean {
  return (
    a.placement === b.placement &&
    a.isPlaced === b.isPlaced &&
    a.maxWidth === b.maxWidth &&
    Math.round(a.top) === Math.round(b.top) &&
    Math.round(a.left) === Math.round(b.left) &&
    Math.round(a.tail) === Math.round(b.tail)
  )
}
