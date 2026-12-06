import {
  Fragment,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react'
import { useDroppable } from '@dnd-kit/core'
import { rectSortingStrategy, SortableContext } from '@dnd-kit/sortable'
import { useTranslation } from 'react-i18next'
import { useVisualViewport } from '@/hooks/use-visual-viewport'
import { TIERS, type Lane, type Tier } from '@/schemas/tier-list'
import type { LaneEntry, Lanes } from './tier-board-state'
import { TierPanelTabs } from './TierPanelTabs'
import {
  SortableTierItem,
  TapTierItem,
  TierItemFace,
  type TierItemSize,
} from './TierItemCard'
import { ZoomInIcon } from './TierListIcons'
import { TrayEraTabs, TrayPager, TrayYearChips } from './TierTrayNav'
import { TierUnrankedSearch } from './TierUnrankedSearch'
import { matchesTierQuery } from './tier-search'
import {
  selectTrayView,
  TRAY_CARD_GAP,
  TRAY_CARD_STEP,
  trayAnchor,
  trayWindow,
  type TrayEra,
  type TraySelection,
  type TrayView,
} from './tier-tray-groups'
import { useLockPageScroll } from './use-lock-page-scroll'
import { useTierSearchQuery } from './use-tier-search-query'
import { useTraySheet } from './use-tray-sheet'
import type { TierPanelTab } from './use-tier-chat'

/** 줄 머리 색 — 모드와 무관한 고정 팔레트(`styles.css` `--color-tier-*`). */
export const TIER_BG: Record<Tier, string> = {
  S: 'bg-tier-s',
  A: 'bg-tier-a',
  B: 'bg-tier-b',
  C: 'bg-tier-c',
  D: 'bg-tier-d',
}

/** @dnd-kit 놓을 자리 ID — 작품 ID(숫자)와 겹치지 않게 문자열이다. */
export function laneDropId(lane: Lane): string {
  return `lane:${lane}`
}

export function laneOfDropId(id: unknown): Lane | null {
  if (typeof id !== 'string' || !id.startsWith('lane:')) return null
  const lane = id.slice('lane:'.length)
  return lane === 'S' ||
    lane === 'A' ||
    lane === 'B' ||
    lane === 'C' ||
    lane === 'D' ||
    lane === 'U'
    ? lane
    : null
}

/** 미선정 칸은 순서를 바꿀 수 없다 — 끄는 동안 다른 작품을 비켜 세우지 않는다(LD-5). */
const keepOrderStrategy = () => null

interface TierRowProps {
  tier: Tier
  entries: LaneEntry[]
  size: TierItemSize
  dragMarks: ReadonlyMap<number, string | null>
  isLocked: boolean
  /** 끄는 작품이 지금 이 줄 위에 있다. */
  isTarget: boolean
  /** 이 줄을 크게 보는 중 — 작품은 `TierZoomView`가 끌 수 있게 그리고, 여기는 자리만 지키는 그림이다. */
  isZoomed?: boolean
  /** 휴대폰 줄 크게 보기를 연다. */
  onZoom?: (tier: Tier) => void
}

export function TierRow({
  tier,
  entries,
  size,
  dragMarks,
  isLocked,
  isTarget,
  isZoomed = false,
  onZoom,
}: TierRowProps) {
  const { t } = useTranslation()
  const { setNodeRef } = useDroppable({ id: laneDropId(tier) })
  const isPhone = size === 'phone'

  return (
    <div
      className={`bg-surface flex overflow-clip ${isPhone ? 'min-h-20 rounded-md' : 'border-border min-h-40.5 border-b last:border-b-0'} ${isTarget ? 'ring-brand-coral ring-2 ring-inset' : ''}`}
    >
      {/* 줄 글자는 첫 줄 높이 가운데에 두고 줄이 길면 화면 위에 붙어 따라온다 — 줄 가운데에 두면 긴 줄에서 글자가
          화면 밖(휴대폰은 바닥 판 뒤)으로 숨는다. 그래서 줄은 overflow-hidden이 아니라 clip이다(hidden이면 붙지 않는다). */}
      <div
        className={`${TIER_BG[tier]} text-on-tier flex shrink-0 justify-center font-bold ${isPhone ? 'w-11 text-2xl' : 'w-24 text-4xl'}`}
      >
        <div
          className={`sticky flex flex-col items-center self-start ${isPhone ? 'top-14 pt-1' : 'top-0 pt-15.25'}`}
        >
          <span aria-hidden>{tier}</span>
          {onZoom && (
            <button
              type="button"
              aria-label={t('tierList.board.zoomOpen', { tier })}
              onClick={() => onZoom(tier)}
              className="focus-visible:outline-accent flex h-9 w-11 items-center justify-center rounded-md focus-visible:outline-2"
            >
              <ZoomInIcon className="size-5" />
            </button>
          )}
        </div>
      </div>
      <SortableContext
        id={laneDropId(tier)}
        items={isZoomed ? [] : entries.map((entry) => entry.item.id)}
        strategy={rectSortingStrategy}
      >
        <div
          ref={setNodeRef}
          role="group"
          aria-label={t('tierList.board.row', { tier })}
          className={`flex min-w-0 flex-1 flex-wrap content-center items-center ${isPhone ? 'gap-1.5 p-1.5' : 'gap-2 p-2'}`}
        >
          {entries.map((entry) =>
            isZoomed ? (
              <TierItemFace key={entry.item.id} item={entry.item} size={size} />
            ) : (
              <SortableTierItem
                key={entry.item.id}
                item={entry.item}
                lane={tier}
                size={size}
                mover={dragMarks.get(entry.item.id)}
              />
            ),
          )}
          {entries.length === 0 && !isPhone && !isLocked && (
            <span className="text-secondary pl-2 text-sm">
              {t('tierList.board.dropHere')}
            </span>
          )}
        </div>
      </SortableContext>
    </div>
  )
}

/** 미선정 칸 자리를 같이 쓰는 채팅 — 탭으로 칸 전체를 바꾼다. */
export interface TierPanel {
  tab: TierPanelTab
  onTabChange: (tab: TierPanelTab) => void
  unread: number
  /** 휴대폰 배치에서 키보드 위로 칸을 올리려고 입력칸 초점을 받는다. */
  renderChat: (onFocusChange: (isFocused: boolean) => void) => ReactNode
}

interface UnrankedTrayProps {
  /** 줄 전부 — 미선정 칸은 `U`를 그리고, 검색어에 맞는 줄 작품은 「줄에 있음」으로 알린다. */
  lanes: Lanes
  size: TierItemSize
  dragMarks: ReadonlyMap<number, string | null>
  /** 휴대폰 배치에서 드래그 중이면 작품 대신 놓기 안내만 보인다(시안 BoardMobileDrag). */
  isDragging: boolean
  /** 휴대폰 배치에서 칸 바로 위에 띄우는 홍보 띠. */
  banner?: ReactNode
  /** 휴대폰 칸이 화면을 가득 덮었는지 알린다. */
  onExpandedChange?: (isExpanded: boolean) => void
  panel: TierPanel
}

/** 「줄에 있음」에 이름을 적는 작품 수 — 넘으면 「외 n개」다. */
const PLACED_NAMES_MAX = 3

/** 지금 보기를 한 줄로 — 칸 머리의 전체 개수와 별개로 무엇을 보고 있는지 알린다. */
function useTrayViewLine(view: TrayView, era: TrayEra): string {
  const { t, i18n } = useTranslation()
  const total = view.total.toLocaleString(i18n.language)
  const eraName = t(`tierList.board.era.${era}`)
  if (view.kind === 'search') return t('tierList.board.viewSearch', { total })
  if (view.kind === 'popular') return t('tierList.board.viewPopular', { total })
  if (view.kind === 'year') {
    return t('tierList.board.viewYear', { year: view.year, total })
  }
  return t(
    view.kind === 'era' ? 'tierList.board.viewEra' : 'tierList.board.viewOlder',
    { era: eraName, total },
  )
}

/**
 * 미선정 칸 — PC는 넓은 창(lg)이면 줄 오른쪽에 화면을 따라오는 패널, 좁으면 줄 아래(약 3줄 반 높이)이고 작품은
 * 칸 안에서 세로로 스크롤하며 쪽으로 나눈다. 휴대폰 배치는 바닥에 붙은 판이고, 큰 카드 한 행을 가로로 민다(보이는
 * 근처만 그린다). 위로 밀면 화면 가득 펼쳐져 세로로 보고, 끌 곳이 가려지므로 눌러서 줄 고르기만 된다. 아래로 밀면
 * 탭만 남고 닫혀 줄을 넓게 본다(놓을 곳으로는 그대로다). 그리는 카드는
 * 탭·연도로 고른 것뿐이고
 * (`tier-tray-groups.ts`), 검색칸에 입력하면 탭과 상관없이 미선정 전체에서 찾는다(SPEC-FDH-392-board-web §2
 * 「미선정 칸 검색」). 휴대폰에서 검색칸에 초점이 있으면 판을 키보드 위로 올린다 — 창 높이에서 보이는 화면의 아래
 * 끝까지가 키보드 자리다.
 */
export function UnrankedTray({
  lanes,
  size,
  dragMarks,
  isDragging,
  banner,
  onExpandedChange,
  panel,
}: UnrankedTrayProps) {
  const { t, i18n } = useTranslation()
  const { setNodeRef, isOver } = useDroppable({ id: laneDropId('U') })
  const query = useTierSearchQuery()
  const viewport = useVisualViewport()
  const [isSearchFocused, setIsSearchFocused] = useState(false)
  const [selection, setSelection] = useState<TraySelection>({
    era: 'popular',
    year: null,
    page: 0,
  })
  const [anchor, setAnchor] = useState(0)
  const [prevQuery, setPrevQuery] = useState(query.value)
  if (query.value !== prevQuery) {
    setPrevQuery(query.value)
    setSelection({ ...selection, page: 0 })
  }
  const listRef = useRef<HTMLDivElement>(null)
  const sheetRef = useRef<HTMLElement | null>(null)
  const peekRef = useRef<HTMLDivElement>(null)
  const tray = useTraySheet(sheetRef, peekRef)
  const isPhone = size === 'phone'
  const isExpanded = isPhone && tray.position === 'full'
  useLockPageScroll(isExpanded)
  useEffect(
    () => onExpandedChange?.(isExpanded),
    [isExpanded, onExpandedChange],
  )
  // 닫힌 칸에서는 채팅을 못 보니 읽는 중이 아니다 — 새 메시지가 탭에 개수로 쌓이게 탭을 돌려놓는다.
  const { onTabChange } = panel
  useEffect(() => {
    if (!tray.isBodyShown) onTabChange('tray')
  }, [tray.isBodyShown, onTabChange])
  const entries = lanes.U
  const view = useMemo(
    () => selectTrayView(entries, selection, query.value, !isPhone),
    [entries, selection, query.value, isPhone],
  )
  const viewLine = useTrayViewLine(view, selection.era)
  const isFiltering = view.kind === 'search'
  const shown = view.sections.flatMap((section) => section.entries)
  // 연도 보기는 분기 소제목이 끼어 칸 폭이 일정하지 않고, 많아야 140장대라 전부 그린다.
  const isWindowed = isPhone && !isExpanded && view.year === null
  const { first, end } = isWindowed
    ? trayWindow(anchor, shown.length, window.innerWidth)
    : { first: 0, end: shown.length }
  const mounted = shown.slice(first, end)
  const placed = isFiltering
    ? TIERS.flatMap((tier) =>
        lanes[tier]
          .filter((entry) => matchesTierQuery(entry.item.title, query.value))
          .map((entry) => `${entry.item.title}(${tier})`),
      )
    : []
  const keyboardInset =
    isPhone && isSearchFocused && viewport !== null
      ? Math.max(0, window.innerHeight - (viewport.top + viewport.height))
      : 0

  // 쪽을 넘겨도 카드만 갈리므로 스크롤은 제자리에 남는다 — 새 쪽은 처음부터 본다.
  useEffect(() => {
    if (listRef.current === null) return
    listRef.current.scrollTop = 0
    listRef.current.scrollLeft = 0
    setAnchor(0)
  }, [selection.era, view.kind, view.year, view.pager?.index, query.value])

  const count = (value: number) => value.toLocaleString(i18n.language)
  const tabs = (
    <TierPanelTabs
      tab={panel.tab}
      unread={panel.unread}
      onChange={(tab) => {
        panel.onTabChange(tab)
        tray.reveal()
      }}
      unrankedCount={
        isFiltering
          ? t('tierList.board.unrankedFiltered', {
              shown: count(view.total),
              total: count(entries.length),
            })
          : count(entries.length)
      }
    />
  )
  const chat = panel.renderChat(setIsSearchFocused)
  // 검색 결과가 없으면 아래 없음 문구가 같은 말을 한다.
  const viewNote = !isFiltering || view.total > 0 ? viewLine : null
  const pager = view.pager && (
    <TrayPager
      pager={view.pager}
      onChange={(page) => setSelection({ ...selection, page })}
    />
  )
  const nav = !isFiltering && (
    <div
      className={`flex flex-col gap-2 ${isPhone && isDragging ? 'invisible' : ''}`}
    >
      <TrayEraTabs
        era={selection.era}
        isPhone={isPhone}
        onChange={(era) => setSelection({ era, year: null, page: 0 })}
      />
      {view.years.length > 0 && (
        <TrayYearChips
          year={view.year}
          years={view.years}
          isPhone={isPhone}
          onChange={(year) => setSelection({ ...selection, year, page: 0 })}
        />
      )}
    </div>
  )
  const search = (
    <TierUnrankedSearch
      query={query}
      isPhone={isPhone}
      onFocusChange={setIsSearchFocused}
    />
  )
  const notes = isFiltering && (placed.length > 0 || view.total === 0) && (
    <div
      className={`text-secondary flex flex-col gap-0.5 text-sm ${isPhone ? `px-4 ${isDragging ? 'invisible' : ''}` : ''}`}
    >
      {view.total === 0 && (
        <p>{t('tierList.board.searchEmpty', { query: query.value.trim() })}</p>
      )}
      {placed.length > 0 && (
        <p>
          {t('tierList.board.searchPlaced', {
            list: placed.slice(0, PLACED_NAMES_MAX).join(' · '),
          })}
          {placed.length > PLACED_NAMES_MAX &&
            ` ${t('tierList.board.searchPlacedMore', { count: placed.length - PLACED_NAMES_MAX })}`}
        </p>
      )}
    </div>
  )
  const renderCard = (entry: LaneEntry) =>
    isExpanded ? (
      <TapTierItem
        key={entry.item.id}
        item={entry.item}
        mover={dragMarks.get(entry.item.id)}
      />
    ) : (
      <SortableTierItem
        key={entry.item.id}
        item={entry.item}
        lane="U"
        size={isPhone ? 'phoneLarge' : size}
        mover={dragMarks.get(entry.item.id)}
      />
    )
  const list = (
    <SortableContext
      id={laneDropId('U')}
      items={isExpanded ? [] : mounted.map((entry) => entry.item.id)}
      strategy={keepOrderStrategy}
    >
      <div
        ref={listRef}
        role="group"
        aria-label={t('tierList.board.unranked')}
        onScroll={
          isWindowed
            ? (event) => setAnchor(trayAnchor(event.currentTarget.scrollLeft))
            : undefined
        }
        // PC 위 여백은 끄는 사람 이름표(카드 위로 10px 나옴)가 첫 줄에서 잘리지 않을 자리다.
        className={
          isExpanded
            ? 'grid min-h-0 flex-1 grid-cols-[repeat(auto-fill,6rem)] content-start justify-between gap-y-2 overflow-y-auto overscroll-contain px-4'
            : isPhone
              ? `flex min-h-34 [scrollbar-width:none] gap-2 overflow-x-auto overscroll-x-contain px-4 ${isDragging ? 'invisible' : ''}`
              : 'flex max-h-135 flex-wrap content-start gap-2 overflow-x-hidden overflow-y-auto pt-2.5 lg:max-h-none lg:min-h-0 lg:flex-1'
        }
      >
        {isWindowed ? (
          <>
            {/* 안 그린 카드 자리 — 스크롤 길이가 작품 수 그대로여야 끝까지 밀린다. 폭은 매번 달라 인라인이다. */}
            {first > 0 && (
              <span
                aria-hidden
                className="shrink-0"
                style={{ width: first * TRAY_CARD_STEP - TRAY_CARD_GAP }}
              />
            )}
            {mounted.map(renderCard)}
            {end < shown.length && (
              <span
                aria-hidden
                className="shrink-0"
                style={{
                  width: (shown.length - end) * TRAY_CARD_STEP - TRAY_CARD_GAP,
                }}
              />
            )}
          </>
        ) : (
          view.sections.map((section) => (
            <Fragment key={section.quarter ?? 'none'}>
              {view.year !== null && (
                <h3
                  className={`text-primary text-sm font-bold ${isExpanded ? 'col-span-full' : isPhone ? 'shrink-0 self-center' : 'basis-full'}`}
                >
                  {section.quarter === null
                    ? t('tierList.board.quarterUnknown')
                    : t('tierList.board.quarter', { quarter: section.quarter })}
                </h3>
              )}
              {section.entries.map(renderCard)}
            </Fragment>
          ))
        )}
      </div>
    </SortableContext>
  )

  if (!isPhone) {
    // 넓은 창에서 패널은 줄 높이만큼이되 화면보다 길지 않다 — 감싼 상자는 제 높이가 0이라 행 높이를 정하지 않고 줄
    // 높이만큼 늘어나며, 패널은 그 안에서 화면 위에 붙는다. 그래서 댓글이 줄 바로 아래에 온다.
    return (
      <div className="lg:flex lg:h-0 lg:min-h-full lg:flex-col">
        <section
          ref={setNodeRef}
          aria-label={t('tierList.board.unranked')}
          className={`bg-surface flex flex-col gap-3 rounded-lg p-4 lg:sticky lg:top-4 lg:max-h-[calc(100dvh-2rem)] lg:min-h-0 lg:flex-1 ${isOver ? 'ring-brand-coral ring-2' : ''}`}
        >
          {tabs}
          {panel.tab === 'chat' ? (
            <div className="flex h-112 min-h-0 flex-col lg:h-auto lg:flex-1">
              {chat}
            </div>
          ) : (
            <>
              {search}
              {nav}
              {viewNote !== null && (
                <p className="text-secondary text-sm">{viewNote}</p>
              )}
              {notes}
              {list}
              {pager}
            </>
          )}
        </section>
      </div>
    )
  }
  return (
    <section
      ref={(node) => {
        setNodeRef(node)
        sheetRef.current = node
      }}
      aria-label={t('tierList.board.unranked')}
      className={`bg-surface border-border fixed inset-x-0 bottom-0 z-20 flex flex-col gap-2 pb-[calc(1.5rem+env(safe-area-inset-bottom))] ${isExpanded ? 'top-0 pt-[env(safe-area-inset-top)]' : 'rounded-t-2xl border-t'} ${isOver ? 'ring-brand-coral ring-2' : ''}`}
      // 키보드가 떠 있으면 그 높이만큼 올린다(보이는 화면 아래 끝) — 값이 화면마다 달라 인라인이다.
      style={keyboardInset > 0 ? { bottom: keyboardInset } : undefined}
    >
      {banner && !isExpanded && (
        <div className="absolute inset-x-3 bottom-full mb-2">{banner}</div>
      )}
      <button
        type="button"
        aria-expanded={isExpanded}
        aria-label={t(
          {
            closed: 'tierList.board.trayOpen',
            open: 'tierList.board.trayExpand',
            full: 'tierList.board.trayCollapse',
          }[tray.position],
        )}
        onClick={tray.toggle}
        className="-mb-2 flex h-6 shrink-0 touch-none items-center justify-center"
        {...tray.handlers}
      >
        <span className="bg-border-strong h-1 w-10 rounded-full" />
      </button>
      {tray.position === 'open' && (
        <button type="button" className="sr-only" onClick={tray.close}>
          {t('tierList.board.trayClose')}
        </button>
      )}
      {/* 끄는 동안에는 칸 내용을 감추기만 한다(display: none 금지) — 미선정에서 집은 작품이 크기를 잃으면 손가락을
          따라가는 사본(DragOverlay)이 0×0으로 그려진다. 안내는 칸 위에 겹친다(시안 BoardMobileDrag). */}
      <div
        ref={peekRef}
        className={`shrink-0 touch-none px-4 ${isDragging ? 'invisible' : ''}`}
        {...tray.handlers}
      >
        {tabs}
      </div>
      {tray.isBodyShown &&
        (panel.tab === 'chat' ? (
          <div
            className={`flex min-h-0 flex-col px-4 ${isExpanded ? 'flex-1' : 'h-60'} ${isDragging ? 'invisible' : ''}`}
          >
            {chat}
          </div>
        ) : (
          <>
            <div className={isDragging ? 'invisible' : undefined}>{search}</div>
            {nav}
            {/* 휴대폰 칸은 세로 자리가 모자라 눈으로는 탭이 대신한다. */}
            {viewNote !== null && <p className="sr-only">{viewNote}</p>}
            {notes}
            {list}
          </>
        ))}
      {isDragging && (
        <p className="text-secondary absolute inset-0 flex items-center justify-center px-4 text-center text-sm">
          {t('tierList.board.dropHint')}
        </p>
      )}
    </section>
  )
}
