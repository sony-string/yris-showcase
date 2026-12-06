import type { EpisodeRange } from '@/schemas/job-launch'

/**
 * 발주 폼이 진행 회차 하나에서 끌어내는 값들 — 프리필·시작 상한·겹침 안내·유형 파생.
 *
 * 계약이 「진행 총합 + 1」을 산식으로 못박아 두어 서버도 같은 규칙으로 거절한다. 그래서 이
 * 파일의 규칙이 서버 검증과 어긋나면 화면에서 성립한 발주가 서버에서 거부된다.
 */

/** 화면의 입력 모드. 발주 본문에는 실리지 않고 서버가 회차로 판별한다. */
export type JobType = 'onboarding' | 'incremental'

export interface RangeInput {
  start: string
  end: string
}

export interface RangeValidation {
  startError: string | null
  endError: string | null
  /** 두 값이 모두 성립할 때만 선다 — 발주 본문에 실을 수 있는 상태라는 뜻이다. */
  range: EpisodeRange | null
}

const EPISODE_FORMAT_MESSAGE = '회차는 1 이상의 정수로 입력하세요'
const REVERSED_RANGE_MESSAGE = '끝 회차는 시작 회차보다 앞설 수 없습니다'

/** 직접 지정의 끝 회차 초기값 폭. 작품 총 회차가 계약 어디에도 없어 임의로 잡은 분량이다. */
const PREFILL_SPAN = 9

/** 시작 회차 상한 — 만들어둔 마지막 회차의 바로 다음. 성공 이력이 없으면 1이다. */
export function startCap(progressedThrough: number | null) {
  return (progressedThrough ?? 0) + 1
}

export function startCapMessage(cap: number) {
  return `시작 회차는 ${cap}화까지입니다 — 회차를 건너뛰면 나중에 빈 회차를 메우며 이후 회차를 다시 만들어야 합니다`
}

/** 성공한 실행이 없는 작품은 온보딩으로 시작한다. */
export function deriveInitialJobType(
  progressedThrough: number | null,
): JobType {
  return progressedThrough == null ? 'onboarding' : 'incremental'
}

/**
 * 성공한 잡이 없는데 증분을 고른 상태 — 이어붙일 시작 회차가 없다.
 *
 * 서버는 이 요청을 온보딩으로 판별해 정상 실행하지만, 그러면 어드민은 증분을 낸 줄 알고
 * 화면을 떠난다. 실제로 도는 것과 냈다고 믿는 것이 갈리므로 화면이 먼저 막는다.
 */
export function needsOnboardingFirst(
  jobType: JobType,
  progressedThrough: number | null,
) {
  return jobType === 'incremental' && progressedThrough == null
}

export function prefillRange(
  jobType: JobType,
  progressedThrough: number | null,
): RangeInput {
  // 성공한 잡이 없는 작품에서 증분을 고르면 이어붙일 자리가 없다. 1화를 채워 주면 온보딩을
  // 증분으로 낸 것처럼 보이므로, 값을 지어내지 않고 비워 어드민이 직접 정하게 둔다.
  if (jobType === 'incremental' && progressedThrough == null) {
    return { start: '', end: '' }
  }
  const start = jobType === 'onboarding' ? 1 : startCap(progressedThrough)
  return { start: String(start), end: String(start + PREFILL_SPAN) }
}

function parseEpisode(text: string) {
  const trimmed = text.trim()
  if (!/^\d+$/.test(trimmed)) {
    return null
  }
  const episode = Number(trimmed)
  return episode >= 1 ? episode : null
}

export function validateRange(
  input: RangeInput,
  progressedThrough: number | null,
): RangeValidation {
  const start = parseEpisode(input.start)
  const end = parseEpisode(input.end)
  const cap = startCap(progressedThrough)

  const startError =
    start == null
      ? EPISODE_FORMAT_MESSAGE
      : start > cap
        ? startCapMessage(cap)
        : null
  const endError =
    end == null
      ? EPISODE_FORMAT_MESSAGE
      : start != null && end < start
        ? REVERSED_RANGE_MESSAGE
        : null

  if (start != null && end != null && startError == null && endError == null) {
    return { startError, endError, range: { start, end } }
  }
  return { startError, endError, range: null }
}

/**
 * 서버 판별식의 미러 — 미리보기의 파생 표시 전용이다.
 *
 * 증분을 고르고 시작을 1로 넣으면 서버는 온보딩으로 판별한다. 미리보기가 같은 산식을 쓰므로
 * 그 어긋남이 실행 전에 글자로 드러난다.
 */
export function resolveJobType(
  episodeRange: EpisodeRange | undefined,
  progressedThrough: number | null,
): JobType {
  if (episodeRange) {
    return episodeRange.start === 1 ? 'onboarding' : 'incremental'
  }
  return progressedThrough == null ? 'onboarding' : 'incremental'
}

/**
 * 지정 범위가 이미 만들어둔 구간과 겹치는지. 끝 회차는 언제나 1 이상이라 시작 회차만 보면
 * 교집합 여부가 갈린다. 자동 결정에는 지정 범위가 없어 늘 겹치지 않는다.
 */
export function overlapsCompleted(
  episodeRange: EpisodeRange | undefined,
  progressedThrough: number | null,
) {
  if (episodeRange == null || progressedThrough == null) {
    return false
  }
  return episodeRange.start <= progressedThrough
}

interface LaunchArgvInput {
  episodeRange: EpisodeRange | undefined
  commandScope: string[] | undefined
  progressedThrough: number | null
}

/** 발주 파라미터 미리보기. 서버가 준 값이 아니라 폼 상태로 화면이 조립한 문자열이다. */
export function buildLaunchArgv({
  episodeRange,
  commandScope,
  progressedThrough,
}: LaunchArgvInput) {
  const flags = [
    `--job-type ${resolveJobType(episodeRange, progressedThrough)}`,
  ]
  if (episodeRange) {
    flags.push(`--episode-range ${episodeRange.start}-${episodeRange.end}`)
  }
  if (commandScope && commandScope.length > 0) {
    flags.push(`--command-scope ${commandScope.join(',')}`)
  }
  return flags.join(' ')
}
