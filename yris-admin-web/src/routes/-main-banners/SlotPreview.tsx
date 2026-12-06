import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { SegmentedControl, SegmentedControlItem } from '@astryxdesign/core'
import { topRoomQueryOptions } from '@/api/main-banners'
import type { MainBanner, TopRoom } from '@/schemas/main-banners'
import { Dots, PcStack, PhoneFrame } from './BannerPreview'
import type { SlideContent } from './BannerPreview'
import { COWATCH_EYEBROW, NO_ROOM_NOTICE, imageUrlOf } from './display'
import type { Slot } from './display'

/**
 * 그 칸의 언어 문구·기기 사진으로 그린다. 1위 방은 지금 실제 1위 방으로 — 방이 없으면 사용자에게 빠지므로
 * 장을 만들지 않는다.
 */
function slideOf(
  banner: MainBanner,
  slot: Slot,
  room: TopRoom | null | undefined,
): SlideContent | null {
  if (banner.kind === 'COWATCH_TOP') {
    if (!room) return null
    return {
      key: banner.id,
      imageUrl: room.anime.bannerAssetUrl ?? room.anime.coverAssetUrl,
      eyebrow: COWATCH_EYEBROW,
      title: room.title,
    }
  }
  return {
    key: banner.id,
    imageUrl: imageUrlOf(banner, slot.device),
    ...banner.text[slot.lang],
  }
}

/**
 * 순서 설정 미리보기 (SPEC-FDH-391 §5 순서 설정 · US-5 3) — 고른 칸의 기기 모양으로, 저장 전 순서 그대로 그린다.
 *
 * 「지금 보이는 것만」은 시작 예정을 뺀다. 왼쪽에서 고른 항목이 앞 장이고 나머지는 순서대로 뒤에 깔린다.
 */
export function SlotPreview({
  slot,
  items,
  selectedId,
  isSpotlightOn,
}: {
  slot: Slot
  items: MainBanner[]
  selectedId: number | null
  isSpotlightOn: boolean
}) {
  const [scope, setScope] = useState<'live' | 'all'>('live')
  const room = useQuery(topRoomQueryOptions())
  const hasTop = items.some((b) => b.kind === 'COWATCH_TOP')

  const visible = items.filter(
    (b) => scope === 'all' || b.status !== 'SCHEDULED',
  )
  const shown = visible.flatMap((banner) => {
    const slide = slideOf(banner, slot, room.data)
    return slide ? [slide] : []
  })
  const frontIndex = Math.max(
    0,
    shown.findIndex((slide) => slide.key === selectedId),
  )
  const rotated = [...shown.slice(frontIndex), ...shown.slice(0, frontIndex)]

  return (
    <section
      aria-label="미리보기"
      className="flex min-w-0 flex-1 flex-col gap-2.5"
    >
      <div className="flex items-center justify-between gap-3">
        <span className="text-primary text-[14px] font-bold">
          미리보기 — {slot.label}
        </span>
        <SegmentedControl
          label="미리보기 범위"
          size="sm"
          value={scope}
          onChange={(value) => setScope(value as 'live' | 'all')}
        >
          <SegmentedControlItem value="live" label="지금 보이는 것만" />
          <SegmentedControlItem value="all" label="시작 예정 포함" />
        </SegmentedControl>
      </div>

      {isSpotlightOn && (
        <p
          role="status"
          className="border-brand-coral-soft bg-flag-surface text-flag-text rounded-lg border px-3 py-2.5 text-[13px]"
        >
          지금은 캐러셀에 같이보기 인기순 1~5위 방이 나가고 있어서, 아래 배너는
          공개방이 하나도 없을 때만 보여요. 오른쪽 위 스위치를 끄면 바로 배너로
          바뀌어요.
        </p>
      )}

      <div className="border-border bg-muted/50 flex flex-col items-center gap-3 rounded-[10px] border p-6">
        {slot.device === 'pc' ? (
          <>
            <PcStack slides={rotated} className="w-full max-w-[560px]" />
            <Dots total={shown.length} index={frontIndex} />
          </>
        ) : (
          <PhoneFrame
            slide={rotated[0]}
            total={shown.length}
            index={frontIndex}
          />
        )}
        <span className="text-secondary text-[12px]">
          {shown.length === 0
            ? '보일 배너가 없어 사용자에게는 캐러셀째 빠져요'
            : `사용자에게 ${shown.length}장 보여요${scope === 'all' ? ' (시작 예정 포함)' : ''}`}
        </span>
        {hasTop && room.isError && (
          <span className="text-error text-[12px]">
            1위 방을 불러오지 못해 그 장은 빼고 그렸어요
          </span>
        )}
        {hasTop && room.data === null && (
          <span className="text-secondary text-[12px]">{NO_ROOM_NOTICE}</span>
        )}
      </div>
      <p className="text-secondary text-[12px]">
        왼쪽 항목을 누르면 그 장을 앞에 놓고 봐요. 1위 방은 지금 실제 1위 방으로
        보여요.
      </p>
    </section>
  )
}
