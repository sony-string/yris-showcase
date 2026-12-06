import { useEffect } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { ZodError } from 'zod'
import { cowatchSpotlightQueryOptions } from '@/api/cowatch-rooms'
import { mainBannersQueryOptions } from '@/api/main-banners'
import { CowatchBanner } from '@/components/CowatchBanner'
import { TrendingRanking } from '@/components/trending/TrendingRanking'
import { isApiError } from '@/lib/api-client'
import {
  LobbyActionsContext,
  useCowatchActions,
} from '@/lib/cowatch-lobby-actions'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { deviceKind } from '@/lib/device-kind'
import {
  reportCowatchSpotlightFailure,
  reportMainBannerFailure,
} from '@/lib/observability'
import type { MainBannerItem } from '@/schemas/main-banners'
import { MainBannerCarousel, type BannerSlide } from './MainBannerCarousel'

/**
 * 메인 맨 위 — 공지 배너(SPEC-FDH-391 §6). 넓은 화면(xl)에서는 지금 많이 보는 가이드가 창 오른쪽 끝 자리에
 * 따로 선다(SPEC-FDH-401 §7 — 흐름 밖이라 배너 폭에 끼어들지 않는다).
 */
export function MainTop() {
  // 배너가 없으면(조회 실패) 빈 틀이 메인 섹션 사이 간격을 하나 더 만들지 않게 숨긴다.
  return (
    <>
      <div className="hidden has-[>:not(:empty)]:block">
        <MainBanner />
      </div>
      <TrendingRanking variant="compact" openFrom="trending_main" />
    </>
  )
}

/**
 * 공지 배너 — 배너 조회 결과로 무엇을 그릴지 고른다.
 *
 * 대기 중에는 캐러셀 높이 스켈레톤, 실패하면 아무것도 그리지 않는다(나머지 섹션은 그대로 — NFR-3).
 * 같이보기 섹션 스위치가 켜져 있으면 캐러셀의 장이 같이보기 인기순 1~5위 방으로 바뀐다(공개 스위치가
 * 꺼진 배포는 준비중 배너).
 */
function MainBanner() {
  const query = useQuery(mainBannersQueryOptions(deviceKind()))

  useReportFailure(query, reportMainBannerFailure)

  if (query.isPending) return <BannerSkeleton />
  if (query.isError) return null
  if (query.data.spotlightOn && !isCowatchEnabled()) return <CowatchBanner />
  return (
    <MainBannerSection
      items={query.data.items}
      isSpotlightOn={query.data.spotlightOn}
    />
  )
}

/**
 * 배너 캐러셀 칸 — 같이보기 섹션 스위치가 켜져 있으면 장 전체가 같이보기 스포트라이트 조회의 1~5위
 * 방이다(기다리는 동안 스켈레톤). 방이 0개거나 그 조회가 실패하면 칸에 넣은 배너를 그대로 보인다.
 *
 * 칸에 넣은 배너의 1위 방 배너는 그 조회의 첫 방으로 채운다. 방이 없거나 같이보기가 꺼졌거나 그 조회가
 * 실패하면 그 장만 빼고(US-2 3), 아직이면 그 자리에 같은 크기 자리표시를 둔다. 남은 장이 0이면 섹션째 뺀다.
 */
function MainBannerSection({
  items,
  isSpotlightOn,
}: {
  items: MainBannerItem[]
  isSpotlightOn: boolean
}) {
  const hasCowatchTop =
    isCowatchEnabled() && items.some((item) => item.kind === 'COWATCH_TOP')
  const spotlight = useQuery({
    ...cowatchSpotlightQueryOptions(),
    enabled: isSpotlightOn || hasCowatchTop,
  })
  const rooms = spotlight.data
  const topRoom = rooms?.[0]
  useReportFailure(spotlight, reportCowatchSpotlightFailure)
  // 메인 loader가 스위치와 무관하게 미리 받아 두므로 방이 있어도 스위치가 켜졌을 때만 장으로 쓴다.
  const rankingSlides = (isSpotlightOn ? (rooms ?? []) : []).map(
    (room, i): BannerSlide => ({
      kind: 'room',
      key: `room-${room.roomId}`,
      room,
      rank: i + 1,
    }),
  )
  const bannerSlides = items.flatMap((item): BannerSlide[] => {
    const key = String(item.id)
    if (item.kind === 'IMAGE') return [{ kind: 'image', key, banner: item }]
    if (!hasCowatchTop || spotlight.isError) return []
    if (spotlight.data === undefined) return [{ kind: 'pending', key }]
    return topRoom === undefined ? [] : [{ kind: 'room', key, room: topRoom }]
  })
  const isRankingPending =
    isSpotlightOn && rooms === undefined && !spotlight.isError
  const slides = rankingSlides.length > 0 ? rankingSlides : bannerSlides
  // 방 장을 그릴 때만 확장을 확인한다 — 같이보기 로비와 같은 입장 흐름이다.
  const actions = useCowatchActions(
    'main',
    slides.some((slide) => slide.kind === 'room'),
  )

  if (isRankingPending) return <BannerSkeleton />
  if (slides.length === 0) return null

  return (
    <LobbyActionsContext value={actions}>
      <MainBannerCarousel slides={slides} />
    </LobbyActionsContext>
  )
}

/** 조회가 실패하면 상태(HTTP · 응답 없음 0 · 계약 어긋남 `'schema'`)를 한 번 남긴다. */
function useReportFailure(
  { isError, error }: { isError: boolean; error: unknown },
  report: (status: number | 'schema') => void,
) {
  useEffect(() => {
    if (!isError) return
    report(
      error instanceof ZodError
        ? 'schema'
        : isApiError(error)
          ? error.status
          : 0,
    )
  }, [isError, error, report])
}

/** 캐러셀 높이 자리 — 앞 장(lg 이상 폭 × 0.8893, 5:2 · 미만 4:3)과 점 표시 줄. */
function BannerSkeleton() {
  const { t } = useTranslation()
  return (
    <div
      role="status"
      aria-label={t('mainBanner.loading')}
      className="flex flex-col gap-3.5"
    >
      <div className="bg-border aspect-[4/3] w-full rounded-[12px] lg:aspect-[5/2] lg:w-[88.93%]" />
      <div className="h-7" />
    </div>
  )
}
