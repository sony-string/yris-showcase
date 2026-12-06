import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  closestCenter,
  DndContext,
  DragOverlay,
  getFirstCollision,
  KeyboardSensor,
  MeasuringStrategy,
  MouseSensor,
  pointerWithin,
  rectIntersection,
  TouchSensor,
  useSensor,
  useSensors,
  type CollisionDetection,
  type DragEndEvent,
  type DragOverEvent,
  type DragStartEvent,
  type SensorDescriptor,
  type SensorOptions,
  type UniqueIdentifier,
} from '@dnd-kit/core'
import { arrayMove, sortableKeyboardCoordinates } from '@dnd-kit/sortable'
import { TIERS, type Lane, type Tier, type TierItem } from '@/schemas/tier-list'
import {
  keyForDrop,
  locate,
  moveEntry,
  type LaneEntry,
} from './tier-board-state'
import {
  laneOfDropId,
  TierRow,
  UnrankedTray,
  type TierPanel,
} from './TierLanes'
import { TierItemFace, type TierItemSize } from './TierItemCard'
import { TierPlaceSheet } from './TierPlaceSheet'
import { TierPlaceToast, type PlaceNotice } from './TierPlaceToast'
import { TierMoveToast } from './TierMoveToast'
import { TierPromoBanner } from './TierPromoBanner'
import { TierZoomView } from './TierZoomView'
import { useTierPromo } from './use-tier-promo'
import { useTierNoticeSnackbar } from './use-tier-notice-snackbar'
import { useTierDndAnnouncements } from './use-tier-dnd-announcements'
import { useMoveNotice } from './use-move-notice'
import { useSlideOnRemoteMove } from './use-slide-on-remote-move'
import type { TierBoardLive } from './use-tier-board-live'

/** 드래그 중 표시를 다시 보내는 간격 — 초당 4회 이하(SPEC-FDH-392-board-web §2). */
const DRAG_KEEPALIVE_MS = 1000

/** 잠긴 판은 끌기를 시작하지 못한다. */
const NO_SENSORS: SensorDescriptor<SensorOptions>[] = []

interface DragState {
  itemId: number
  origin: { lane: Lane; index: number }
  /** 지금 놓일 줄과 자리 — 줄이 바뀔 때만 옮긴다(줄 안 순서는 정렬이 미리 보여 준다). */
  lane: Lane
  index: number
}

interface TierBoardDndProps {
  live: TierBoardLive
  items: readonly TierItem[]
  size: TierItemSize
  /** 마지막 이동 줄이 화면에 보인다 — 보이면 같은 내용을 위에 또 띄우지 않는다. */
  isActivityLineOnScreen: boolean
  /** 주인까지 모두 옮기지 못한다 — 서버도 거절한다. */
  isLocked: boolean
  panel: TierPanel
  /** 끌기를 시작·끝냈을 때 — 휴대폰 머리줄 아래 설문 공지 띠(#237)를 끄는 동안 가린다. */
  onDraggingChange?: (isDragging: boolean) => void
}

/**
 * 줄 다섯 개 + 미선정 칸의 드래그(LD-8). PC는 마우스 4px, 터치는 250ms 누른 채 8px 안, 키보드도 된다.
 *
 * 놓으면 지금 그려진 순서의 앞뒤 키 사이로 키를 만들어 보낸다. 키를 못 만들거나 보내지 못하면 아무것도 하지 않아
 * 작품이 원래 자리로 돌아간다(알림 없음 — R-2).
 */
export function TierBoardDnd({
  live,
  items,
  size,
  isActivityLineOnScreen,
  isLocked,
  panel,
  onDraggingChange,
}: TierBoardDndProps) {
  const [drag, setDrag] = useState<DragState | null>(null)
  const [zoomTier, setZoomTier] = useState<Tier | null>(null)
  const [isTrayExpanded, setIsTrayExpanded] = useState(false)
  const [placeNotice, setPlaceNotice] = useState<PlaceNotice | null>(null)
  const clearPlaceNotice = useCallback(() => setPlaceNotice(null), [])
  const keepaliveRef = useRef<ReturnType<typeof setInterval> | null>(null)
  const lastOverId = useRef<UniqueIdentifier | null>(null)
  const containerRef = useRef<HTMLDivElement>(null)
  const sensors = useSensors(
    useSensor(MouseSensor, { activationConstraint: { distance: 4 } }),
    useSensor(TouchSensor, {
      activationConstraint: { delay: 250, tolerance: 8 },
    }),
    useSensor(KeyboardSensor, {
      coordinateGetter: sortableKeyboardCoordinates,
    }),
  )
  const poolOrder = useMemo(
    () => new Map(items.map((item, index) => [item.id, index])),
    [items],
  )
  const lanes =
    drag === null
      ? live.lanes
      : moveEntry(live.lanes, drag.itemId, drag.lane, drag.index, poolOrder)
  const { label, accessibility, endMessage } = useTierDndAnnouncements(lanes)
  useSlideOnRemoteMove(containerRef, live.slide, live.lanes)
  const moveNotice = useMoveNotice(live.remoteMove)
  const isBoardCovered = zoomTier !== null || isTrayExpanded
  const promo = useTierPromo(containerRef, items)

  useEffect(
    () => () => {
      if (keepaliveRef.current !== null) clearInterval(keepaliveRef.current)
    },
    [],
  )

  const activeItem =
    drag === null
      ? null
      : (items.find((item) => item.id === drag.itemId) ?? null)

  /** 놓을 자리 찾기 — 포인터 아래를 먼저 보고, 작품이 있는 줄이면 그 줄에서 가장 가까운 작품으로 좁힌다. */
  const collisionDetection: CollisionDetection = (args) => {
    // 크게 보기는 다른 줄을 가린다 — 그 줄 작품끼리만 순서를 바꾼다.
    if (zoomTier !== null) {
      const ids = new Set<UniqueIdentifier>(
        lanes[zoomTier].map((e) => e.item.id),
      )
      return closestCenter({
        ...args,
        droppableContainers: args.droppableContainers.filter((c) =>
          ids.has(c.id),
        ),
      })
    }
    const within = pointerWithin(args)
    const hits = within.length > 0 ? within : rectIntersection(args)
    let overId = getFirstCollision(hits, 'id')
    if (overId != null) {
      const lane = laneOfDropId(overId)
      if (lane !== null && lane !== 'U' && lanes[lane].length > 0) {
        const ids = new Set<UniqueIdentifier>(lanes[lane].map((e) => e.item.id))
        overId =
          closestCenter({
            ...args,
            droppableContainers: args.droppableContainers.filter((c) =>
              ids.has(c.id),
            ),
          })[0]?.id ?? overId
      }
      lastOverId.current = overId
      return [{ id: overId }]
    }
    return lastOverId.current == null ? [] : [{ id: lastOverId.current }]
  }

  function laneOf(id: UniqueIdentifier): Lane | null {
    return laneOfDropId(id) ?? locate(lanes, Number(id))?.lane ?? null
  }

  function finishDrag() {
    if (keepaliveRef.current !== null) clearInterval(keepaliveRef.current)
    keepaliveRef.current = null
    lastOverId.current = null
    setDrag(null)
    live.sendDrag(null)
    onDraggingChange?.(false)
  }

  function handleDragStart({ active }: DragStartEvent) {
    promo.hide()
    const itemId = Number(active.id)
    const origin = locate(live.lanes, itemId)
    if (origin === null) return
    setDrag({ itemId, origin, lane: origin.lane, index: origin.index })
    onDraggingChange?.(true)
    live.sendDrag(itemId)
    keepaliveRef.current = setInterval(
      () => live.sendDrag(itemId),
      DRAG_KEEPALIVE_MS,
    )
  }

  /** 다른 줄 위로 왔을 때 놓일 자리 — 작품 위면 그 작품 앞(가운데를 넘었으면 뒤), 줄 빈 곳이면 끝. */
  function crossLaneTarget(
    active: DragOverEvent['active'],
    over: NonNullable<DragOverEvent['over']>,
    current: DragState,
  ): { lane: Lane; index: number } | null {
    const lane = laneOf(over.id)
    if (lane === null || lane === current.lane) return null
    const overIndex = lanes[lane].findIndex((e) => e.item.id === over.id)
    if (overIndex < 0) return { lane, index: lanes[lane].length }
    const dragged = active.rect.current.translated
    const isAfter =
      dragged !== null && dragged.left > over.rect.left + over.rect.width / 2
    return { lane, index: overIndex + (isAfter ? 1 : 0) }
  }

  function handleDragOver({ active, over }: DragOverEvent) {
    if (drag === null || over === null) return
    const target = crossLaneTarget(active, over, drag)
    if (target !== null) setDrag({ ...drag, ...target })
  }

  /**
   * 이동 보내기 — `entries`는 놓은 뒤 그려질 줄이다. 키를 못 만들거나 보내지 못하면 `false`이고 작품은 제자리다.
   * 자리가 그대로면 보낼 것이 없다. 끄는 도중에 잠겼으면 보내지 않고 제자리로 돌린다.
   */
  function commitMove(
    itemId: number,
    origin: { lane: Lane; index: number },
    lane: Lane,
    entries: readonly LaneEntry[],
  ): boolean {
    if (isLocked) return false
    const index = entries.findIndex((e) => e.item.id === itemId)
    // 미선정은 순서가 없어 줄이 같으면 자리도 같다.
    if (lane === origin.lane && (lane === 'U' || index === origin.index)) {
      return true
    }
    const key = lane === 'U' ? null : keyForDrop(entries, itemId)
    if (lane !== 'U' && key === null) return false
    const isSent = live.move(itemId, lane, key)
    promo.promote(itemId, 'drop')
    return isSent
  }

  function handleDragEnd({ active, over }: DragEndEvent) {
    const settled = drag
    finishDrag()
    if (settled === null || over === null) return
    // 마지막 줄 바뀜이 아직 그려지지 않았으면 여기서 반영한다.
    const target = crossLaneTarget(active, over, settled)
    const current = target === null ? settled : { ...settled, ...target }
    const { itemId, origin, lane } = current
    let entries =
      target === null
        ? lanes[lane]
        : moveEntry(live.lanes, itemId, lane, current.index, poolOrder)[lane]
    const activeIndex = entries.findIndex((e) => e.item.id === itemId)
    const overIndex = entries.findIndex((e) => e.item.id === over.id)
    if (activeIndex >= 0 && overIndex >= 0 && activeIndex !== overIndex) {
      entries = arrayMove(entries, activeIndex, overIndex)
    }
    commitMove(itemId, origin, lane, entries)
  }

  /** 휴대폰 줄 고르기 — 그 줄 끝에 놓는다. 드래그 놓기와 같은 길로 보낸다. */
  function handlePlace(itemId: number, lane: Lane) {
    const origin = locate(live.lanes, itemId)
    if (origin === null) return
    const entries = moveEntry(
      live.lanes,
      itemId,
      lane,
      live.lanes[lane].length,
      poolOrder,
    )[lane]
    const isPlaced = commitMove(itemId, origin, lane, entries)
    setPlaceNotice({
      id: (placeNotice?.id ?? 0) + 1,
      message: endMessage(itemId, isPlaced ? lane : null),
      lane: isPlaced ? lane : null,
      posterUrl: items.find((item) => item.id === itemId)?.posterUrl ?? null,
    })
  }

  // 설문 공지 카드(#237) — PC는 왼쪽 아래, 끄는 동안 숨기고 홍보 띠가 뜨면 그 위로 올린다.
  useTierNoticeSnackbar({
    size,
    isDragging: drag !== null,
    isPromoShown: promo.target !== null && drag === null,
  })
  const banner =
    promo.target === null || drag !== null ? null : (
      <TierPromoBanner
        key={promo.target.key}
        target={promo.target}
        autoHide={size === 'phone'}
        onHide={promo.hide}
        onDismiss={promo.dismiss}
      />
    )

  return (
    <DndContext
      sensors={isLocked ? NO_SENSORS : sensors}
      collisionDetection={collisionDetection}
      measuring={{ droppable: { strategy: MeasuringStrategy.Always } }}
      accessibility={accessibility}
      onDragStart={handleDragStart}
      onDragOver={handleDragOver}
      onDragEnd={handleDragEnd}
      onDragCancel={finishDrag}
    >
      {/* PC 넓은 창은 줄 | 미선정 패널 두 칸이다 — 미선정이 200개를 넘어 줄 아래에 두면 댓글이 몇 화면 밑으로 밀린다.
          패널 폭은 카드 세 장(104×3 + 간격 8×2 + 안쪽 여백 16×2 = 360px)이다 — 남는 폭은 줄이 쓴다. */}
      <div
        ref={containerRef}
        className={`flex flex-col gap-4 ${size === 'desktop' ? 'lg:grid lg:grid-cols-[minmax(0,1fr)_22.5rem] lg:items-start' : ''} ${isLocked ? '[&_[data-tier-item]]:cursor-default' : ''}`}
      >
        <div className="min-w-0">
          {moveNotice.move !== null && (
            <TierMoveToast
              move={moveNotice.move}
              items={items}
              size={size}
              isVisible={
                moveNotice.isOpen &&
                (!isActivityLineOnScreen || isBoardCovered) &&
                drag === null &&
                placeNotice === null
              }
            />
          )}
          <section
            aria-label={label}
            className={`flex flex-col ${size === 'phone' ? 'gap-1.5' : 'bg-surface overflow-clip rounded-lg'}`}
          >
            {TIERS.map((tier) => (
              <TierRow
                key={tier}
                tier={tier}
                entries={lanes[tier]}
                size={size}
                dragMarks={live.dragMarks}
                isLocked={isLocked}
                isTarget={drag !== null && drag.lane === tier}
                isZoomed={zoomTier === tier}
                onZoom={size === 'phone' ? setZoomTier : undefined}
              />
            ))}
          </section>
        </div>
        <UnrankedTray
          lanes={lanes}
          size={size}
          dragMarks={live.dragMarks}
          isDragging={drag !== null}
          banner={size === 'phone' ? banner : null}
          onExpandedChange={setIsTrayExpanded}
          panel={panel}
        />
        {zoomTier !== null && (
          <TierZoomView
            tier={zoomTier}
            entries={lanes[zoomTier]}
            dragMarks={live.dragMarks}
            onClose={() => setZoomTier(null)}
          />
        )}
      </div>
      <DragOverlay>
        {activeItem === null || drag === null ? null : (
          // 칸 안 카드는 크고 끌 때는 작다 — 사본 틀은 집은 카드 크기라 가운데에 둔다. 크게 보기는 약간만 줄인다.
          <div className="flex size-full items-center justify-center">
            <div
              className={
                size === 'desktop'
                  ? undefined
                  : zoomTier !== null
                    ? 'animate-tier-grab scale-92 motion-reduce:animate-none'
                    : drag.origin.lane === 'U'
                      ? 'animate-tier-grab [--tier-grab-from:2] motion-reduce:animate-none'
                      : undefined
              }
            >
              <TierItemFace
                item={activeItem}
                size={zoomTier !== null ? 'phoneLarge' : size}
                isOverlay
              />
            </div>
          </div>
        )}
      </DragOverlay>
      {size === 'phone' && (
        <>
          {!isLocked && (
            <TierPlaceSheet
              containerRef={containerRef}
              lanes={live.lanes}
              onPlace={handlePlace}
            />
          )}
          <div role="status">
            {placeNotice !== null && (
              <TierPlaceToast
                key={placeNotice.id}
                notice={placeNotice}
                onDone={clearPlaceNotice}
              />
            )}
          </div>
        </>
      )}
      {size === 'desktop' && banner !== null && (
        <div className="pointer-events-none fixed inset-x-0 bottom-6 z-30 flex justify-center px-4">
          <div className="pointer-events-auto w-full max-w-md">{banner}</div>
        </div>
      )}
    </DndContext>
  )
}
