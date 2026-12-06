import { useQuery } from '@tanstack/react-query'
import { Badge, Button } from '@astryxdesign/core'
import { curationReleasesQueryOptions } from '@/api/curation'
import { AreaError } from '@/components/AreaError'
import type { CurationReleaseEvent } from '@/schemas/curation'
import { CURATION_MESSAGES, formatTimestamp } from './messages'

interface ReleaseHistoryCardProps {
  onLoadComposition: (event: CurationReleaseEvent) => void
}

/** 서버가 내려 주는 최근 이력의 상한 — 이만큼 차 있으면 그 위가 더 있다는 뜻이다. */
const RELEASE_CAP = 20

function describeComposition(event: CurationReleaseEvent) {
  if (event.composition.length === 0) return '게시 구성 없음'
  return event.composition
    .map((entry, index) => `${index + 1}. ${entry.titleKo}`)
    .join(' · ')
}

/**
 * 게시 이력 카드 — 언제 누가 무엇을 내보냈는지와, 그 구성을 다시 쓰는 자리.
 *
 * 자기 조회를 스스로 들고 있어 이 영역이 실패해도 저작·반영은 그대로 돌아간다.
 */
export function ReleaseHistoryCard({
  onLoadComposition,
}: ReleaseHistoryCardProps) {
  const { data, isPending, isError, refetch } = useQuery(
    curationReleasesQueryOptions,
  )
  const events = data?.items ?? []

  return (
    <section
      aria-label="게시 이력"
      className="border-border bg-surface flex flex-col gap-4 rounded-lg border px-6 py-5"
    >
      <div className="flex items-start justify-between gap-6">
        <div className="flex flex-col gap-1">
          <h2 className="text-primary text-[15px] font-bold">게시 이력</h2>
          <p className="text-secondary text-[12px]">
            「게시 구성 반영」을 실행할 때마다 시각·행위자·적용된 구성이
            기록됩니다. 「이 구성 불러오기」로 그때 구성을 보류 상태로 되살릴 수
            있습니다.
          </p>
        </div>
        {!isPending && !isError && (
          <p className="text-secondary shrink-0 text-[11px]">
            {events.length}건
            {events.length >= RELEASE_CAP
              ? ` · ${CURATION_MESSAGES.releaseCap}`
              : ''}
          </p>
        )}
      </div>

      {isPending && (
        <p className="text-secondary py-8 text-center text-[13px]">
          {CURATION_MESSAGES.loading}
        </p>
      )}

      {isError && (
        <AreaError
          area="게시 이력"
          onRetry={() => {
            void refetch()
          }}
        />
      )}

      {!isPending && !isError && events.length === 0 && (
        <p className="text-secondary py-8 text-center text-[13px]">
          {CURATION_MESSAGES.emptyReleases}
        </p>
      )}

      {/* 상한(20건)까지 쌓이면 카드가 화면을 통째로 차지한다 — 대여섯 행에서 멈추고
          안에서 스크롤한다. 반쯤 걸친 다음 행이 «더 있다»의 표지다. */}
      {!isPending && !isError && events.length > 0 && (
        <ul className="flex max-h-80 flex-col gap-2 overflow-y-auto pr-1">
          {events.map((event) => (
            <li
              key={event.eventId}
              className="border-border flex items-center justify-between gap-6 rounded-[10px] border px-4 py-3"
            >
              <div className="flex min-w-0 flex-col gap-1">
                <div className="flex items-center gap-2">
                  <span className="text-primary text-[13px] font-bold">
                    {formatTimestamp(event.appliedAt)}
                  </span>
                  <Badge variant="neutral" label={event.actorName} />
                  <span className="text-secondary text-[12px]">
                    {event.composition.length}개 섹션
                  </span>
                </div>
                <p className="text-secondary truncate text-[11px]">
                  {describeComposition(event)}
                </p>
              </div>
              <Button
                variant="ghost"
                size="sm"
                label="이 구성 불러오기"
                aria-label={`이 구성 불러오기 — ${formatTimestamp(event.appliedAt)}`}
                onClick={() => onLoadComposition(event)}
              />
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
