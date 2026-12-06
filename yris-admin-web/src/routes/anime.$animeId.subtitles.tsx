import { createFileRoute } from '@tanstack/react-router'
import { SubtitleMappingTable } from '@/components/subtitle-mapping/SubtitleMappingTable'

/**
 * `자막 매핑` 탭 (SPEC-FDH-142-web) — 표 하나가 본문의 전부다.
 *
 * 식별자 검증·헤더는 부모 레이아웃이 이미 지므로 여기서 반복하지 않는다(`episodes` 전례).
 * 경로 문자열·탭 라벨의 소유는 FDH-134다 — 이 파일은 목적지의 본문만 바꾼다.
 */
export const Route = createFileRoute('/anime/$animeId/subtitles')({
  component: AnimeSubtitlesPage,
})

function AnimeSubtitlesPage() {
  const { animeId } = Route.useParams()

  return <SubtitleMappingTable animeId={animeId} />
}
