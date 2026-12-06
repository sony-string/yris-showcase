import { createFileRoute } from '@tanstack/react-router'
import { OverviewTab } from '@/components/anime-overview/OverviewTab'

/**
 * `작품 개요` 탭의 목적지 — 개요 본문(영역 다섯)을 앉힌다.
 *
 * 식별자 검증·헤더 프리페치는 부모 레이아웃이 이미 지므로 여기서 반복하지 않는다.
 * 영역별 조회를 로더에서 한꺼번에 받아 두지 않는 이유는 영역 격리다 — 로더가 한 번에
 * 기다리면 실패도 한 번에 온다.
 */
export const Route = createFileRoute('/anime/$animeId/overviews')({
  component: AnimeOverviewsPage,
})

function AnimeOverviewsPage() {
  const { animeId } = Route.useParams()

  return <OverviewTab animeId={animeId} />
}
