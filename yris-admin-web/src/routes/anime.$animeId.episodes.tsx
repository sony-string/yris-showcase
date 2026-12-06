import { useRef, useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { animeMetadataSummaryQueryOptions } from '@/api/anime-metadata'
import { AnimeTitleSection } from '@/components/anime-metadata/AnimeTitleSection'
import { EpisodeTitleTable } from '@/components/anime-metadata/EpisodeTitleTable'
import { SeasonDisplaySection } from '@/components/anime-metadata/SeasonDisplaySection'
import { SourceMappingTable } from '@/components/anime-metadata/SourceMappingTable'
import {
  METADATA_MESSAGES,
  formatPendingBar,
} from '@/components/anime-metadata/messages'

/**
 * `작품 회차 메타` 탭 — 영역 넷을 배치하고 잔량 바를 그린다.
 *
 * 시즌 표시 번호가 맨 위다(PRD-FDH-371 SD-2). 잔량 바는 아래 세 영역의 요약이라 그 셋 바로 위에 둔다.
 *
 * 식별자 검증·헤더 프리페치는 부모 레이아웃이 이미 지므로 여기서 반복하지 않는다.
 * 영역별 조회를 로더에서 한꺼번에 받아 두지 않는 이유는 영역 격리다 — 로더가 한 번에
 * 기다리면 실패도 한 번에 온다.
 */
export const Route = createFileRoute('/anime/$animeId/episodes')({
  component: AnimeEpisodesPage,
})

function AnimeEpisodesPage() {
  const { animeId } = Route.useParams()

  return <AnimeMetadataTab animeId={animeId} />
}

function AnimeMetadataTab({ animeId }: { animeId: string }) {
  const { data } = useQuery(animeMetadataSummaryQueryOptions(animeId))
  const sourceMappingRef = useRef<HTMLDivElement>(null)
  const [viewEpoch, setViewEpoch] = useState(0)

  function handleGoToSourceMapping() {
    // jsdom에는 이 메서드가 없다 — 이동은 조형이고 화면의 뜻은 영역이 같은 페이지에 있다는 것이다.
    sourceMappingRef.current?.scrollIntoView?.({ block: 'start' })
  }

  return (
    <div className="flex flex-col gap-5">
      <SeasonDisplaySection animeId={animeId} />

      {data && (
        <div className="bg-brand-coral-tint border-brand-coral-soft text-brand-coral flex items-center justify-between gap-4 rounded-[12px] border px-[18px] py-3">
          <p role="status" className="text-[13px] font-medium">
            {formatPendingBar(data.pending)}
          </p>
          {/* 펼침 상태를 영역이 각자 들고 있어, 되돌리기는 영역을 다시 세우는 것으로 한다 —
           * 「처리 대상만」이 곧 영역의 첫 상태라 별도의 되돌리기 경로를 만들 이유가 없다.
           * 조회는 캐시에 있어 다시 세워도 서버를 부르지 않는다. */}
          <button
            type="button"
            className="shrink-0 text-[12.5px] font-bold"
            onClick={() => setViewEpoch((epoch) => epoch + 1)}
          >
            {METADATA_MESSAGES.pendingBarAction}
          </button>
        </div>
      )}

      <AnimeTitleSection key={`title-${viewEpoch}`} animeId={animeId} />
      <EpisodeTitleTable
        key={`episodes-${viewEpoch}`}
        animeId={animeId}
        onGoToSourceMapping={handleGoToSourceMapping}
      />
      <div ref={sourceMappingRef}>
        <SourceMappingTable key={`mappings-${viewEpoch}`} animeId={animeId} />
      </div>
    </div>
  )
}
