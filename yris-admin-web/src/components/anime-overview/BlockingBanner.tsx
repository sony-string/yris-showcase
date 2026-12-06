import { useQuery } from '@tanstack/react-query'
import { Banner } from '@astryxdesign/core'
import { blockingSignalsQueryOptions } from '@/api/anime-overview'
import { AreaError } from '@/components/AreaError'

/**
 * 차단 배너 — 생성 잡을 막는 신호 2종을 건수와 함께 알린다.
 *
 * 둘 다 0이면 아무것도 그리지 않는다. 배너는 "막혀 있다"는 사실이 있을 때만 서는 물건이라
 * 로딩 표시도 두지 않는다 — 자리를 미리 잡으면 정상 작품에서 화면이 한 번 출렁인다.
 */
export function BlockingBanner({ animeId }: { animeId: string }) {
  const { data, isError, refetch } = useQuery(
    blockingSignalsQueryOptions(animeId),
  )

  if (isError) {
    return (
      <section aria-label="차단 신호">
        <AreaError
          area="차단 신호"
          onRetry={() => {
            void refetch()
          }}
        />
      </section>
    )
  }

  if (!data) return null

  const mappingCount = data.subtitleMappingUnresolvedCount
  const absenceCount = data.subtitleAbsenceUnconfirmedCount
  if (mappingCount === 0 && absenceCount === 0) return null

  return (
    <section aria-label="차단 신호">
      <Banner
        status="warning"
        title={`자막 축 차단 신호 — 자막 매핑 미해소 ${mappingCount}건 · 자막 부재 미확정 ${absenceCount}건`}
        endContent={
          // 매핑 확정 탭 라우트는 아직 레포에 없다(FDH-142). 라우터 <Link>는 등록된 경로만
          // 받으므로 그 탭이 생기기 전까지는 주소를 직접 적는다.
          <a
            href={`/anime/${animeId}/subtitles`}
            className="text-primary text-[13px] font-medium underline"
          >
            매핑 확정 탭에서 확인하기 →
          </a>
        }
      />
    </section>
  )
}
