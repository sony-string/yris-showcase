import { useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import { Link, useNavigate } from '@tanstack/react-router'
import { Banner, Button, RadioList, RadioListItem } from '@astryxdesign/core'
import { plotBasisQueryOptions } from '@/api/anime'
import { describeLaunchFailure, launchJob } from '@/api/job-launch'
import type { JobLaunchRequest } from '@/schemas/job-launch'
import type { RegisteredAnime } from '@/schemas/registered-anime'
import { CommandScopeSection } from './CommandScopeSection'
import type { CommandMode } from './CommandScopeSection'
import { EpisodeRangeSection } from './EpisodeRangeSection'
import type { RangeMode } from './EpisodeRangeSection'
import { FormSection } from './FormSection'
import { LaunchBlockBanner } from './LaunchBlockBanner'
import { RunAnimeCard } from './RunAnimeCard'
import { describeIncompleteReason } from './incomplete-reasons'
import {
  buildLaunchArgv,
  deriveInitialJobType,
  needsOnboardingFirst,
  prefillRange,
  validateRange,
} from './job-launch-rules'
import type { JobType } from './job-launch-rules'
import { RADIO_HIT_AREA_CLASS } from '@/components/radio-hit-area'

interface JobLaunchFormProps {
  anime: RegisteredAnime
}

/** 유형 택일은 두 갈래를 나란한 상자로 세운다 — 고른 쪽 테두리가 짙어지고, 상자 전체가 눌린다. */
const JOB_TYPE_OPTION_CLASS = `${RADIO_HIT_AREA_CLASS} border-border has-[input:checked]:border-accent-bg flex-1 rounded-[10px] border px-3 py-2.5`

/**
 * 발주 폼 — 유형·회차 범위·명령 범위를 정하고 잡을 낸다.
 *
 * 폼 상태는 전부 이 컴포넌트 안에 산다. 작품이 바뀌면 부모가 이 컴포넌트를 새로 마운트해
 * 프리필부터 다시 시작한다 — 앞 작품에서 손댄 값이 다음 작품에 따라붙지 않게 하기 위해서다.
 */
export function JobLaunchForm({ anime }: JobLaunchFormProps) {
  const navigate = useNavigate()
  const initialJobType = deriveInitialJobType(anime.progressedThrough)
  const [jobType, setJobType] = useState<JobType>(initialJobType)
  const [rangeMode, setRangeMode] = useState<RangeMode>('auto')
  const [rangeInput, setRangeInput] = useState(() =>
    prefillRange(initialJobType, anime.progressedThrough),
  )
  const [commandMode, setCommandMode] = useState<CommandMode>('all')
  const [selectedCommandIds, setSelectedCommandIds] = useState<string[]>([])
  const launch = useMutation({
    mutationFn: (request: JobLaunchRequest) =>
      launchJob(anime.animeId, request),
  })
  // 줄거리 원천은 보이기만 한다 — 조회가 실패해도 발주 판정에 끼지 않는다(SPEC-FDH-135-plot-basis-ui §2).
  const plotBasis = useQuery(plotBasisQueryOptions(anime.animeId))

  const validation = validateRange(rangeInput, anime.progressedThrough)
  const episodeRange =
    rangeMode === 'manual' ? (validation.range ?? undefined) : undefined
  const commandScope =
    jobType === 'incremental' &&
    commandMode === 'specific' &&
    selectedCommandIds.length > 0
      ? selectedCommandIds
      : undefined

  const ineligibleReasons = [
    ...(anime.isWithdrawn ? ['철회됨'] : []),
    ...anime.incompleteReasons.map(describeIncompleteReason),
  ]
  const isIneligible = ineligibleReasons.length > 0
  const isOnboardingFirst = needsOnboardingFirst(
    jobType,
    anime.progressedThrough,
  )
  const isRangeReady = rangeMode === 'auto' || validation.range != null
  const canLaunch =
    !isIneligible &&
    !anime.hasActiveJob &&
    !isOnboardingFirst &&
    isRangeReady &&
    !launch.isPending

  function handleJobTypeChange(value: string) {
    const nextJobType: JobType =
      value === 'onboarding' ? 'onboarding' : 'incremental'
    setJobType(nextJobType)
    // 유형이 바뀌면 시작 회차의 뜻 자체가 달라져 손댄 값을 이어받을 수 없다.
    setRangeInput(prefillRange(nextJobType, anime.progressedThrough))
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    launch.mutate(
      { episodeRange, commandScope },
      {
        onSuccess: () => {
          void navigate({
            to: '/anime/$animeId',
            params: { animeId: String(anime.animeId) },
          })
        },
      },
    )
  }

  return (
    <form onSubmit={handleSubmit} className="flex flex-col gap-4">
      <header className="flex items-start justify-between gap-4">
        <div className="flex flex-col gap-1">
          <p className="text-brand-coral text-[10px] font-bold tracking-[1.5px]">
            RUN TASK
          </p>
          <h2 className="text-primary text-[18px] font-bold">
            파이프라인 잡 실행
          </h2>
          <p className="text-secondary text-[11px]">
            작품 설정은 유지하고 이번 실행에 필요한 값만 지정합니다.
          </p>
        </div>
        <Link
          to="/anime/manage/$animeId"
          params={{ animeId: String(anime.animeId) }}
          className="border-border text-primary shrink-0 rounded-[8px] border px-3 py-1.5 text-[11px]"
        >
          작품 설정 보기
        </Link>
      </header>

      {isIneligible && (
        <LaunchBlockBanner
          title="발주할 수 없는 작품"
          reasons={ineligibleReasons}
          manageAnimeId={anime.animeId}
        />
      )}
      {anime.hasActiveJob && (
        <LaunchBlockBanner
          title="실행 중 잡 있음"
          reasons={['실행 중인 잡이 있어 발주할 수 없습니다']}
        />
      )}
      {launch.isError && (
        <Banner status="error" title={describeLaunchFailure(launch.error)} />
      )}

      <RunAnimeCard
        anime={anime}
        plotBasis={plotBasis.data}
        plotBasisError={plotBasis.isError}
      />

      <FormSection
        chip="화면 모드"
        tone="accent"
        title="잡 유형 — 발주 본문에 실리지 않고 서버가 회차로 판별"
      >
        <RadioList
          label="잡 유형"
          isLabelHidden
          orientation="horizontal"
          value={jobType}
          onChange={handleJobTypeChange}
        >
          <RadioListItem
            label="Onboarding"
            value="onboarding"
            description="작품을 처음부터 만들거나 중단된 생성을 재개합니다"
            className={JOB_TYPE_OPTION_CLASS}
          />
          <RadioListItem
            label="Incremental"
            value="incremental"
            description="신규 회차를 이어 붙이거나 검수 명령을 반영합니다"
            className={JOB_TYPE_OPTION_CLASS}
          />
        </RadioList>
      </FormSection>

      <EpisodeRangeSection
        animeId={anime.animeId}
        jobType={jobType}
        progressedThrough={anime.progressedThrough}
        mode={rangeMode}
        onModeChange={setRangeMode}
        input={rangeInput}
        onInputChange={setRangeInput}
        validation={validation}
        episodeRange={episodeRange}
        plotBasis={plotBasis.data}
        plotBasisError={plotBasis.isError}
      />

      <CommandScopeSection
        animeId={anime.animeId}
        jobType={jobType}
        mode={commandMode}
        onModeChange={setCommandMode}
        selectedCommandIds={selectedCommandIds}
        onSelectedCommandIdsChange={setSelectedCommandIds}
      />

      {isRangeReady && (
        <div
          role="group"
          aria-label="발주 파라미터 미리보기"
          className="flex flex-col gap-2"
        >
          <p className="text-secondary text-[11px]">
            발주 파라미터 미리보기 — 화면 조립 · --job-type은 서버 판별식 미러
          </p>
          <pre className="bg-accent-bg text-on-accent overflow-x-auto rounded-[12px] px-5 py-4 font-mono text-[12px]">
            {/* 발주가 잠긴 상태에서는 나갈 요청이 없다 — 온보딩 미러를 그리면 증분 발주로 착각하기 쉽다. */}
            {isOnboardingFirst
              ? '발주 잠김 — 온보딩을 먼저 실행하면 파라미터가 조립됩니다'
              : buildLaunchArgv({
                  episodeRange,
                  commandScope,
                  progressedThrough: anime.progressedThrough,
                })}
          </pre>
        </div>
      )}

      <div className="flex items-center justify-between gap-4">
        <FooterNote
          isIneligible={isIneligible}
          hasActiveJob={anime.hasActiveJob}
          isOnboardingFirst={isOnboardingFirst}
        />
        <Button
          type="submit"
          variant="primary"
          label="발주 실행"
          isDisabled={!canLaunch}
          isLoading={launch.isPending}
        />
      </div>
    </form>
  )
}

function FooterNote({
  isIneligible,
  hasActiveJob,
  isOnboardingFirst,
}: {
  isIneligible: boolean
  hasActiveJob: boolean
  isOnboardingFirst: boolean
}) {
  if (hasActiveJob) {
    return (
      <p className="text-error text-[11px]">
        실행 중 잡이 끝나면 발주할 수 있습니다
      </p>
    )
  }
  if (isIneligible) {
    return (
      <p className="text-error text-[11px]">
        작품 관리에서 등록을 고치면 발주할 수 있습니다
      </p>
    )
  }
  if (isOnboardingFirst) {
    return <p className="text-error text-[11px]">온보딩을 먼저 실행하세요</p>
  }
  return (
    <p className="text-secondary text-[11px]">
      성공하면 그 작품의 개요 탭으로 이동합니다
    </p>
  )
}
