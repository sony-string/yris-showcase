import { useSortable } from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import { useTranslation } from 'react-i18next'
import type { Lane, TierItem } from '@/schemas/tier-list'

/**
 * 작품 카드 크기 — PC 104×146(배율 1 화면에서도 제목이 읽히는 크기), 휴대폰 배치 48×68(시안 BoardMobile), 휴대폰
 * 크게 보기 96×136(면적 4배 — 미선정 칸·줄 크게 보기). 바꾸면 이 크기에 맞춘 줄 최소 높이·줄 글자 위치·미선정 칸
 * 높이(TierLanes)와 PC 미선정 패널 폭(TierBoardDnd)도 같이 바꾼다.
 */
export type TierItemSize = 'desktop' | 'phone' | 'phoneLarge'

const SIZE_CLASS: Record<TierItemSize, string> = {
  desktop: 'h-36.5 w-26',
  phone: 'h-17 w-12',
  phoneLarge: 'h-34 w-24',
}

/** 제목 글자 — 자르기는 여백 없는 글자에만 건다. 여백 있는 칸에 걸면 다음 줄 윗부분이 아래 여백에 비친다. */
const TITLE_CLASS: Record<TierItemSize, string> = {
  desktop: 'line-clamp-2 text-base leading-tight font-bold',
  phone: 'line-clamp-3 text-xs leading-tight font-medium',
  phoneLarge: 'line-clamp-3 text-base leading-tight font-bold',
}

interface TierItemFaceProps {
  item: TierItem
  size: TierItemSize
  /** 다른 사람이 끌고 있으면 그 이름(없으면 null). 아무도 끌지 않으면 `undefined`. */
  mover?: string | null
  /** 내가 끄는 중인 작품의 원래 자리. */
  isPlaceholder?: boolean
  /** 손가락·포인터를 따라다니는 사본. */
  isOverlay?: boolean
}

/** 작품 한 장 — 포스터(없으면 어두운 자리표시) 위 아래쪽에 제목을 얹는다. */
export function TierItemFace({
  item,
  size,
  mover,
  isPlaceholder = false,
  isOverlay = false,
}: TierItemFaceProps) {
  const { t } = useTranslation()
  const isMoving = mover !== undefined
  const tone = isPlaceholder
    ? 'opacity-40'
    : isMoving
      ? 'opacity-55 outline-2 outline-offset-0 outline-brand-coral outline-dashed'
      : ''
  const lift = isOverlay ? '-rotate-4 shadow-xl' : ''
  const title = (
    <span
      className={`text-on-cover-under-text break-keep ${TITLE_CLASS[size]}`}
    >
      {item.title}
    </span>
  )

  return (
    <div className="relative">
      <div
        className={`bg-cover-under-text relative overflow-hidden rounded-md select-none ${SIZE_CLASS[size]} ${tone} ${lift}`}
      >
        {item.posterUrl !== null && (
          <img
            src={item.posterUrl}
            alt=""
            // 미선정 칸이 수백 장이라 화면·칸 스크롤 근처에 온 포스터만 받는다.
            loading="lazy"
            draggable={false}
            className="absolute inset-0 size-full object-cover"
          />
        )}
        {/* 큰 카드는 글자 뒤를 진하게 깔고 그 위 14px만 흐린다 — 줄마다 포스터 그림이 아니라 띠 위에 얹힌다. */}
        {size !== 'phone' ? (
          <div className="absolute inset-x-0 bottom-0">
            <div
              aria-hidden
              className="from-cover-veil/80 h-3.5 bg-linear-to-t to-transparent"
            />
            <div className="bg-cover-veil/80 px-1.25 pb-1.25">{title}</div>
          </div>
        ) : (
          <div className="from-cover-veil/70 absolute inset-x-0 bottom-0 bg-linear-to-t to-transparent p-1">
            {title}
          </div>
        )}
      </div>
      {isMoving && (
        <span className="bg-brand-coral text-surface absolute -top-2.5 left-1/2 z-10 -translate-x-1/2 rounded-full px-2 py-0.5 text-xs font-bold whitespace-nowrap">
          {t('tierList.board.movingBy', {
            name: mover ?? t('tierList.board.someone'),
          })}
        </span>
      )}
    </div>
  )
}

interface TapTierItemProps {
  item: TierItem
  mover?: string | null
}

/**
 * 끌 수 없는 작품 — 펼친 미선정 칸은 놓을 줄이 가려져 있어 눌러서 줄 고르기만 된다. 수백 장을 그려도 드래그 측정에
 * 들어가지 않게 @dnd-kit을 걸지 않는다. 누름은 `TierPlaceSheet`가 `data-tier-item`으로 받는다.
 */
export function TapTierItem({ item, mover }: TapTierItemProps) {
  return (
    <button
      type="button"
      data-tier-item={item.id}
      aria-label={item.title}
      className="focus-visible:outline-accent touch-manipulation rounded-md focus-visible:outline-2 focus-visible:outline-offset-2"
    >
      <TierItemFace item={item} size="phoneLarge" mover={mover} />
    </button>
  )
}

interface SortableTierItemProps {
  item: TierItem
  lane: Lane
  size: TierItemSize
  mover?: string | null
}

/** 끌 수 있는 작품 — 줄 안 순서는 @dnd-kit 정렬(LD-8)이 미리 보여 준다. */
export function SortableTierItem({
  item,
  lane,
  size,
  mover,
}: SortableTierItemProps) {
  const {
    attributes,
    listeners,
    setNodeRef,
    transform,
    transition,
    isDragging,
  } = useSortable({ id: item.id, data: { lane } })

  return (
    <div
      ref={setNodeRef}
      data-tier-item={item.id}
      // 끄는 동안의 위치는 매 프레임 바뀌는 값이라 유틸리티 클래스로 줄 수 없다.
      style={{ transform: CSS.Translate.toString(transform), transition }}
      className="focus-visible:outline-accent shrink-0 cursor-grab touch-manipulation rounded-md focus-visible:outline-2 focus-visible:outline-offset-2"
      aria-label={item.title}
      // PC 제목은 2줄에서 잘린다 — 마우스를 올리면 전체 제목이 뜬다.
      title={size === 'desktop' ? item.title : undefined}
      {...attributes}
      {...listeners}
    >
      <TierItemFace
        item={item}
        size={size}
        mover={isDragging ? undefined : mover}
        isPlaceholder={isDragging}
      />
    </div>
  )
}
