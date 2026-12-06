import type { TierItem } from '@/schemas/tier-list'
import type { RemoteMove } from './tier-live'
import { MoveSentence } from './TierBoardMeta'
import type { TierItemSize } from './TierItemCard'
import { LaneChip } from './TierPlaceToast'

interface TierMoveToastProps {
  move: RemoteMove
  items: readonly TierItem[]
  size: TierItemSize
  isVisible: boolean
}

/**
 * 다른 사람의 이동을 화면 위에 띄운다 — 마지막 이동 줄이 스크롤로 나가도 누가 무엇을 하는지 보인다. 읽어 주는 일은
 * 그 줄(`role="status"`)이 하므로 여기는 가린다. 터치·클릭은 막지 않는다.
 *
 * PC는 높이 0으로 줄 칸 위에 붙어 칸 가운데에 뜨고, 휴대폰은 머리 줄 바로 아래다. 글이 바뀌어도 폭이 흔들리지 않게
 * 폭을 고정하고, 앞 작품 포스터가 남지 않게 작품마다 그림을 새로 그린다.
 */
export function TierMoveToast({
  move,
  items,
  size,
  isVisible,
}: TierMoveToastProps) {
  const item = items.find((candidate) => candidate.id === move.itemId)
  if (item === undefined) return null

  const isPhone = size !== 'desktop'
  return (
    <div
      aria-hidden
      data-testid="tier-move-toast"
      data-visible={isVisible}
      className={`pointer-events-none z-40 ${isPhone ? 'fixed inset-x-3 top-16' : 'sticky top-3 flex h-0 items-start justify-center'}`}
    >
      <div
        className={`bg-surface border-border flex w-full items-stretch overflow-hidden rounded-lg border shadow-xl transition duration-200 ease-out motion-reduce:transition-none starting:-translate-y-2.5 starting:opacity-0 ${isPhone ? 'h-14.5' : 'h-14 max-w-160'} ${isVisible ? '' : '-translate-y-2.5 opacity-0'}`}
      >
        <LaneChip
          lane={move.lane}
          className={`text-2xl ${isPhone ? 'w-10' : 'w-12'}`}
        />
        {item.posterUrl !== null && (
          <img
            key={item.id}
            src={item.posterUrl}
            alt=""
            className="w-10 shrink-0 object-cover"
          />
        )}
        <p
          key={move.seq}
          className="animate-tier-move-flash text-primary flex min-w-0 flex-1 items-center px-3 py-2 text-base leading-snug wrap-anywhere break-keep motion-reduce:animate-none"
        >
          <span className="line-clamp-2">
            <MoveSentence by={move.by} title={item.title} lane={move.lane} />
          </span>
        </p>
      </div>
    </div>
  )
}
