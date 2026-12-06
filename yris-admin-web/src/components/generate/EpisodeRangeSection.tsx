import { RadioList, RadioListItem, TextInput } from '@astryxdesign/core'
import type { PlotBasis } from '@/schemas/anime'
import type { EpisodeRange } from '@/schemas/job-launch'
import { FormSection } from './FormSection'
import { PLOT_BASIS_LOAD_FAILED, RangePlotBasis } from './RangePlotBasis'
import { needsOnboardingFirst, overlapsCompleted } from './job-launch-rules'
import { RADIO_HIT_AREA_CLASS } from '@/components/radio-hit-area'
import type { JobType, RangeInput, RangeValidation } from './job-launch-rules'

export type RangeMode = 'auto' | 'manual'

interface EpisodeRangeSectionProps {
  animeId: number
  jobType: JobType
  progressedThrough: number | null
  mode: RangeMode
  onModeChange: (mode: RangeMode) => void
  input: RangeInput
  onInputChange: (input: RangeInput) => void
  validation: RangeValidation
  /** 지정된 구간. 자동 결정이거나 입력이 성립하지 않으면 없다. */
  episodeRange: EpisodeRange | undefined
  /** 이 작품의 회차 원천 조회 — 받는 중이면 없다. */
  plotBasis?: PlotBasis
  plotBasisError?: boolean
}

const AUTO_GUIDES: Record<JobType, { title: string; body: string }> = {
  incremental: {
    title: '증분 시작점 자동 산출',
    body: '시작점은 파이프라인이 자동 산출합니다 — 신규 회차가 없어도 명령 소화는 가능합니다',
  },
  onboarding: {
    title: '온보딩 전체 실행',
    body: '1화부터 전체 회차를 실행합니다',
  },
}

const OVERLAP_GUIDE =
  '이미 만들어둔 회차는 건너뛰고, 아직 만들지 못했거나 입력이 바뀐 부분만 다시 만듭니다'

/**
 * 성공한 잡이 없는 작품에서 증분을 고른 상태의 안내. 이어붙일 자리가 없다는 사실을 말할 뿐
 * 실행을 막지는 않는다 — 자동 결정으로 내면 서버가 온보딩으로 판별해 정상 발주가 된다.
 */
const ONBOARDING_FIRST_GUIDE = {
  title: '온보딩을 먼저 실행하세요.',
  body: '이 작품에는 성공한 잡이 없어 이어붙일 시작 회차를 알 수 없습니다. 직접 지정 값도 비워 둡니다.',
}

function prefillHint(jobType: JobType, progressedThrough: number | null) {
  if (jobType === 'onboarding') {
    return '온보딩은 1화에서 시작합니다 — 끝 회차만 정합니다'
  }
  return needsOnboardingFirst(jobType, progressedThrough)
    ? ONBOARDING_FIRST_GUIDE.body
    : `프리필 — 진행 ${progressedThrough}화 다음 회차부터 열 편`
}

/**
 * 회차 범위 구획 — 자동 결정이 기본이고, 직접 지정에만 입력·검증이 붙는다.
 *
 * 화면이 막는 것과 서버가 거절하는 것이 같은 규칙이다. 겹침 안내를 잡 유형이 아니라 이 자리에
 * 두는 이유는, 완료분을 건너뛰는 동작이 잡 종류를 가리지 않기 때문이다 — 한쪽에만 붙이면
 * 다른 쪽은 기존 회차를 다시 만든다는 반대 오해를 낳는다.
 */
export function EpisodeRangeSection({
  animeId,
  jobType,
  progressedThrough,
  mode,
  onModeChange,
  input,
  onInputChange,
  validation,
  episodeRange,
  plotBasis,
  plotBasisError = false,
}: EpisodeRangeSectionProps) {
  const isOnboardingFirst = needsOnboardingFirst(jobType, progressedThrough)
  const autoGuide = isOnboardingFirst
    ? ONBOARDING_FIRST_GUIDE
    : AUTO_GUIDES[jobType]
  const isOnboarding = jobType === 'onboarding'

  return (
    <FormSection chip="선택" title="회차 범위" contractName="episode_range">
      <RadioList
        label="회차 범위 모드"
        isLabelHidden
        orientation="horizontal"
        value={mode}
        onChange={(value) =>
          onModeChange(value === 'manual' ? 'manual' : 'auto')
        }
      >
        <RadioListItem
          label="자동 결정"
          value="auto"
          className={RADIO_HIT_AREA_CLASS}
        />
        <RadioListItem
          label="직접 지정"
          value="manual"
          className={RADIO_HIT_AREA_CLASS}
        />
      </RadioList>

      {mode === 'auto' ? (
        <div
          className={`flex flex-col gap-1 rounded-[8px] px-4 py-3 ${
            isOnboardingFirst ? 'bg-warning-muted' : 'bg-muted'
          }`}
        >
          <p className="text-primary text-[12px] font-bold">
            {autoGuide.title}
          </p>
          <p className="text-secondary text-[11px]">{autoGuide.body}</p>
        </div>
      ) : (
        <div className="flex items-start gap-4">
          <TextInput
            label="시작 회차"
            width="120px"
            value={input.start}
            isDisabled={isOnboarding}
            // 온보딩은 시작이 1로 고정이라 입력 자체를 열지 않는다.
            onChange={(value) => onInputChange({ ...input, start: value })}
            status={
              validation.startError
                ? { type: 'error', message: validation.startError }
                : undefined
            }
          />
          <TextInput
            label="끝 회차"
            width="120px"
            value={input.end}
            onChange={(value) => onInputChange({ ...input, end: value })}
            status={
              validation.endError
                ? { type: 'error', message: validation.endError }
                : undefined
            }
          />
          <p className="text-secondary pt-6 text-[11px]">
            {prefillHint(jobType, progressedThrough)}
          </p>
        </div>
      )}

      {overlapsCompleted(episodeRange, progressedThrough) && (
        <p className="text-secondary text-[11px]">{OVERLAP_GUIDE}</p>
      )}

      {/* 자막 보충이 켜진 작품만 이번 범위의 원천을 보인다 — 꺼진 작품은 전부 위키라 보일 것이 없다. */}
      {plotBasisError ? (
        <p className="text-secondary text-[11px]">{PLOT_BASIS_LOAD_FAILED}</p>
      ) : (
        plotBasis?.useSubtitle && (
          <RangePlotBasis
            animeId={animeId}
            plotBasis={plotBasis}
            progressedThrough={progressedThrough}
            episodeRange={episodeRange}
            isManual={mode === 'manual'}
          />
        )
      )}
    </FormSection>
  )
}
