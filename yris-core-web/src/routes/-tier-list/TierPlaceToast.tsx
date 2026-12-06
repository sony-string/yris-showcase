import { useEffect } from 'react'
import { Icon } from '@astryxdesign/core/Icon'
import type { Lane } from '@/schemas/tier-list'
import { TIER_BG } from './TierLanes'

/** 알림 애니메이션(`--animate-tier-place-toast`)과 같은 길이다. */
const TOAST_MS = 2600

export interface PlaceNotice {
  /** 같은 작품을 연달아 옮겨도 다시 뜨게 하는 번호. */
  id: number
  message: string
  /** 놓인 줄 — 놓지 못했으면 null이다. */
  lane: Lane | null
  posterUrl: string | null
}

interface LaneChipProps {
  lane: Lane
  className: string
}

/** 줄 색 칸 — 어느 줄로 갔는지 글을 읽지 않아도 보인다. 미선정은 아래 화살표다. */
export function LaneChip({ lane, className }: LaneChipProps) {
  return (
    <span
      className={`flex shrink-0 items-center justify-center font-bold ${className} ${lane === 'U' ? 'bg-cover-under-text text-on-cover-under-text' : `${TIER_BG[lane]} text-on-tier`}`}
    >
      {lane === 'U' ? <Icon icon="arrowDown" /> : lane}
    </span>
  )
}

interface TierPlaceToastProps {
  notice: PlaceNotice
  onDone: () => void
}

/**
 * 눌러서 줄을 고른 뒤의 알림 — 펼친 미선정 칸이나 줄 크게 보기에서는 대상 줄이 보이지 않으므로, 줄 색 칸과 포스터로
 * 어디로 갔는지 화면 위에 크게 보여 준다. 시트가 닫힌 뒤에 뜨고 크게 보기 위에 놓인다.
 */
export function TierPlaceToast({ notice, onDone }: TierPlaceToastProps) {
  useEffect(() => {
    const timer = setTimeout(onDone, TOAST_MS)
    return () => clearTimeout(timer)
  }, [notice.id, onDone])

  const { lane, message, posterUrl } = notice
  return (
    <div className="animate-tier-place-toast bg-surface border-border pointer-events-none fixed inset-x-3 top-[calc(0.75rem+env(safe-area-inset-top))] z-40 flex items-stretch overflow-hidden rounded-xl border shadow-xl motion-reduce:animate-none">
      {lane !== null && <LaneChip lane={lane} className="w-14 text-3xl" />}
      {posterUrl !== null && (
        <img
          src={posterUrl}
          alt=""
          className="h-16 w-11 shrink-0 object-cover"
        />
      )}
      <p className="text-primary flex min-w-0 flex-1 items-center px-3 py-2 text-base leading-snug font-bold break-keep">
        {message}
      </p>
    </div>
  )
}
