import { useState } from 'react'
import { Link, createFileRoute } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { Badge } from '@astryxdesign/core'
import {
  mainBannerListQueryOptions,
  topRoomQueryOptions,
} from '@/api/main-banners'
import { AreaError } from '@/components/AreaError'
import type { BannerStatus, MainBanner } from '@/schemas/main-banners'
import { BUTTON } from './-cowatch-titles/ui'
import { MainBannerTabs } from './-main-banners/MainBannerTabs'
import {
  STATUS_BADGES,
  STATUS_LABELS,
  bannerTitle,
  linkText,
  periodText,
  placementTexts,
} from './-main-banners/display'

export const Route = createFileRoute('/main-banners/')({
  component: MainBannerListPage,
})

type Filter = 'ALL' | Exclude<BannerStatus, 'ALWAYS'>

const FILTERS: { value: Filter; label: string }[] = [
  { value: 'ALL', label: '전체' },
  { value: 'LIVE', label: '게시 중' },
  { value: 'SCHEDULED', label: '시작 예정' },
  { value: 'ENDED', label: '종료됨' },
]

const GRID =
  'grid grid-cols-[minmax(0,1fr)_110px_240px_300px] items-center gap-4 px-5'

/**
 * 메인 배너 목록 (SPEC-FDH-391 §5 · FR-8) — 배너마다 상태·게시 기간·들어간 칸과 순서.
 *
 * 1위 방 배너는 고칠 수 없어 행이 링크가 아니다 — 칸 넣고 빼기는 「배너 순서 설정」 탭에서 한다.
 */
function MainBannerListPage() {
  const list = useQuery(mainBannerListQueryOptions())
  const [filter, setFilter] = useState<Filter>('ALL')
  const banners = list.data ?? []

  const countOf = (value: Filter) =>
    value === 'ALL'
      ? banners.length
      : banners.filter((b) => b.status === value).length
  const shown =
    filter === 'ALL' ? banners : banners.filter((b) => b.status === filter)

  return (
    <div className="flex flex-col gap-5">
      <MainBannerTabs
        actions={
          <Link to="/main-banners/new" className={BUTTON.dark}>
            + 새 배너
          </Link>
        }
      />

      <div role="tablist" aria-label="상태" className="flex gap-1.5">
        {FILTERS.map(({ value, label }) => (
          <button
            key={value}
            type="button"
            role="tab"
            aria-selected={filter === value}
            onClick={() => setFilter(value)}
            className={`h-8 rounded-full border px-3 text-[13px] ${
              filter === value
                ? 'border-accent bg-accent text-on-accent font-bold'
                : 'border-border bg-surface text-primary'
            }`}
          >
            {label} {list.data ? countOf(value) : ''}
          </button>
        ))}
      </div>

      <section
        aria-label="배너 목록"
        className="border-border bg-surface overflow-hidden rounded-xl border"
      >
        <div
          className={`${GRID} border-border text-secondary border-b py-3 text-[12px]`}
        >
          <span>배너</span>
          <span>상태</span>
          <span>게시 기간</span>
          <span>들어간 칸 (순서)</span>
        </div>
        {list.isError ? (
          <AreaError area="배너 목록" onRetry={() => void list.refetch()} />
        ) : list.isPending ? (
          <p className="text-secondary px-5 py-10 text-center text-[13px]">
            불러오는 중…
          </p>
        ) : shown.length === 0 ? (
          <p className="text-secondary px-5 py-10 text-center text-[13px]">
            이 상태의 배너가 없어요
          </p>
        ) : (
          <ul>
            {shown.map((banner) => (
              <li
                key={banner.id}
                className="border-border border-b last:border-b-0"
              >
                <BannerRow banner={banner} />
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  )
}

function BannerRow({ banner }: { banner: MainBanner }) {
  const isTop = banner.kind === 'COWATCH_TOP'
  // 1위 방은 사진이 없다 — 지금 1위 방의 배너 그림을 빌려 보인다.
  const room = useQuery({ ...topRoomQueryOptions(), enabled: isTop })
  const imageUrl = isTop
    ? (room.data?.anime.bannerAssetUrl ??
      room.data?.anime.coverAssetUrl ??
      null)
    : banner.pcImageUrl
  const slots = placementTexts(banner)
  const cells = (
    <>
      <span className="flex min-w-0 items-center gap-3.5">
        {imageUrl ? (
          <img
            src={imageUrl}
            alt=""
            className="bg-muted h-11 w-[110px] shrink-0 rounded-md object-cover"
          />
        ) : (
          <span className="bg-muted h-11 w-[110px] shrink-0 rounded-md" />
        )}
        <span className="flex min-w-0 flex-col gap-[3px]">
          <span className="text-primary flex items-center gap-1.5 text-[15px] font-bold">
            <span className="truncate">{bannerTitle(banner)}</span>
            {isTop && <Badge variant="blue" label="자동" />}
          </span>
          <span className="text-secondary truncate text-[12px]">
            {isTop
              ? '지금 참가자가 가장 많은 공개방 · 방이 없으면 건너뜀'
              : linkText(banner.linkUrl)}
          </span>
        </span>
      </span>
      <span>
        <Badge
          variant={STATUS_BADGES[banner.status]}
          label={STATUS_LABELS[banner.status]}
        />
      </span>
      <span className="text-primary text-[13px]">{periodText(banner)}</span>
      <span className="flex flex-wrap gap-1">
        {slots.length === 0 ? (
          <span className="text-secondary text-[12px]">—</span>
        ) : (
          slots.map((text) => (
            <span
              key={text}
              className="border-border bg-muted text-primary rounded-md border px-[7px] py-[3px] text-[12px]"
            >
              {text}
            </span>
          ))
        )}
      </span>
    </>
  )

  return isTop ? (
    <div className={`${GRID} py-3.5`}>{cells}</div>
  ) : (
    <Link
      to="/main-banners/$bannerId"
      params={{ bannerId: String(banner.id) }}
      className={`${GRID} hover:bg-muted/60 py-3.5`}
    >
      {cells}
    </Link>
  )
}
