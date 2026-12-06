import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Badge } from '@astryxdesign/core'
import { animeProgressQueryOptions } from '@/api/anime-overview'
import { AreaError } from '@/components/AreaError'
import { describeJobStatus, formatJobType } from './job-display'
import { OVERVIEW_MESSAGES } from './messages'

function HeroSection({ children }: { children: ReactNode }) {
  return (
    <section aria-label="작품 요약" className="flex flex-col gap-3">
      {children}
    </section>
  )
}

/**
 * 히어로 — 표시명·진행 총합·이력 건수·최근 실행.
 *
 * 표시명은 서버가 폴백까지 끝낸 값이라 화면이 다시 조립하지 않는다. 진행은 1화부터 이어지는
 * 한 구간이라(발주가 회차를 건너뛸 수 없다) 끝 회차 하나로 "1–N화"가 결정된다.
 */
export function AnimeHero({ animeId }: { animeId: string }) {
  const { data, isPending, isError, refetch } = useQuery(
    animeProgressQueryOptions(animeId),
  )

  if (isPending) {
    return (
      <HeroSection>
        <p className="text-secondary text-[13px]">
          {OVERVIEW_MESSAGES.loading}
        </p>
      </HeroSection>
    )
  }

  if (isError) {
    return (
      <HeroSection>
        <AreaError
          area="작품 요약"
          onRetry={() => {
            void refetch()
          }}
        />
      </HeroSection>
    )
  }

  const latestJob = data.latestJob
  const latestStatus = latestJob && describeJobStatus(latestJob.status)

  return (
    <HeroSection>
      <div className="from-hero-from to-hero-to text-hero-text flex items-center justify-between gap-8 rounded-[16px] bg-linear-to-r px-8 py-7">
        <div className="flex min-w-0 flex-col gap-2">
          <p className="text-hero-text-muted text-[12px]">
            {`작품 워크스페이스 · 식별자 ${animeId}`}
          </p>
          <h1
            className="truncate text-[30px] font-bold"
            title={data.displayTitle}
          >
            {data.displayTitle}
          </h1>
          <p className="text-hero-text-muted text-[14px]">
            {data.progressedThrough == null
              ? OVERVIEW_MESSAGES.onboardingIncomplete
              : `진행 회차 총합 · 1–${data.progressedThrough}화`}
          </p>
          <p className="border-hero-border bg-hero-panel mt-1 w-fit rounded-full border px-3 py-1 text-[12px]">
            {`실행 이력 ${data.jobCount}건`}
          </p>
        </div>

        {latestJob && latestStatus && (
          <div className="border-hero-border bg-hero-panel flex w-[280px] shrink-0 flex-col justify-center gap-2 rounded-[12px] border px-4 py-3">
            <p className="text-hero-text-muted text-[12px]">최근 실행</p>
            <div className="flex items-center gap-2">
              <span className="font-mono text-[15px]">
                {formatJobType(latestJob.jobType)}
              </span>
              <Badge
                variant={latestStatus.variant}
                label={latestStatus.label}
                className={latestStatus.isWeakened ? 'opacity-70' : undefined}
              />
            </div>
            {latestJob.traceUrl && (
              <a
                href={latestJob.traceUrl}
                target="_blank"
                rel="noreferrer"
                className="text-hero-text-muted w-fit font-mono text-[12px] underline"
              >
                트레이스 열기
              </a>
            )}
          </div>
        )}
      </div>
    </HeroSection>
  )
}
