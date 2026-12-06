import { useState } from 'react'
import { AnimeHero } from './AnimeHero'
import { BlockingBanner } from './BlockingBanner'
import { JobHistoryCard } from './JobHistoryCard'
import { PendingCommandsCard } from './PendingCommandsCard'
import { RegistrationCard } from './RegistrationCard'

/**
 * 작품 개요 탭 — 영역 다섯을 배치하고 실행 이력의 펼침 상태를 소유한다.
 *
 * 다섯 영역은 각자 자기 조회 하나만 소비한다. 한 영역이 실패해도 나머지가 그대로 서는 것이
 * 이 구조의 목적이라, 로더에서 한꺼번에 받아 두지 않는다.
 */
export function OverviewTab({ animeId }: { animeId: string }) {
  const [expandedJobIds, setExpandedJobIds] = useState<Set<string>>(new Set())

  function handleJobToggle(jobId: string) {
    setExpandedJobIds((previous) => {
      const next = new Set(previous)
      if (next.has(jobId)) {
        next.delete(jobId)
      } else {
        next.add(jobId)
      }
      return next
    })
  }

  return (
    <div className="flex flex-col gap-5">
      <BlockingBanner animeId={animeId} />
      <AnimeHero animeId={animeId} />
      <RegistrationCard animeId={animeId} />
      <PendingCommandsCard animeId={animeId} />
      <JobHistoryCard
        animeId={animeId}
        expandedJobIds={expandedJobIds}
        onJobToggle={handleJobToggle}
      />
    </div>
  )
}
