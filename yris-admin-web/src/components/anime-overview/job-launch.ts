import { FACT_APPLY_REQUEST, REFLECTION_REQUEST } from '@/api/job-launch'
import type { JobRow } from '@/schemas/anime-overview'
import type { JobLaunchRequest } from '@/schemas/job-launch'
import { FACT_APPLY_JOB_TYPE } from './job-display'

/**
 * 반영 잡인가 — 유형이 증분이면서 요청 시작이 1화.
 *
 * 자동 이어붙이기 증분은 시작이 진행 총합 + 1이라 늘 2화 이상이고, 발주 폼에서 1화부터 내면
 * 온보딩으로 판별된다. 그래서 이 조합으로 남는 것은 반영 실행(과 같은 뜻으로 명령줄에서 낸
 * 1화부터의 증분)뿐이다.
 */
export function isReflectionJob(job: JobRow) {
  return job.jobType === 'incremental' && job.requestedRange?.start === 1
}

/**
 * 재시도 발주의 본문 조립 — 끝점 보존.
 *
 * 자동 산정은 시작만 기억하고 끝을 기억하지 않아(생략 발주의 끝 = 소스 최신) 구간을 끊어 도는
 * 운영에서 초과 실행이 된다. 그래서 시작만 진행 총합 다음으로 밀고 끝은 실패 잡이 요청했던
 * 끝을 그대로 쓴다.
 */
export function assembleRetryRequest(
  job: JobRow,
  progressedThrough: number | null,
): JobLaunchRequest | undefined {
  // 「사실만 반영」은 범위가 없어 아래 갈래로 가면 빈 본문 — 증분 잡으로 발주된다. 같은 유형으로.
  if (job.jobType === FACT_APPLY_JOB_TYPE) return FACT_APPLY_REQUEST
  // 반영 잡은 끝이 진행 총합과 같아 끝점 보존으로는 만들 구간이 남지 않는다 — 다시 접는 것이
  // 목적이므로 반영 실행과 같은 본문으로 다시 낸다.
  if (isReflectionJob(job)) return REFLECTION_REQUEST
  // 구간 없이 나갔던 잡(생략 발주·명령 소화 전용)은 재시도도 그대로 생략 발주다.
  if (!job.requestedRange) return undefined
  return {
    episodeRange: {
      start: (progressedThrough ?? 0) + 1,
      end: job.requestedRange.end,
    },
  }
}

/**
 * 실패 잡이 요청했던 끝까지 진행이 이미 도달했으면 재시도로 만들 구간이 남지 않는다 —
 * 화면이 먼저 막고, 서버도 같은 검증으로 400 거절한다(이중 방어).
 *
 * 반영 잡은 잠그지 않는다. 그 잡의 끝은 언제나 진행 총합이라 이 산식으로는 늘 잠기는데, 만든
 * 회차를 다시 접는 것이 그 잡의 목적이다.
 */
export function isRetryRangeConsumed(
  job: JobRow,
  progressedThrough: number | null,
) {
  if (isReflectionJob(job)) return false
  if (!job.requestedRange) return false
  return (progressedThrough ?? 0) + 1 > job.requestedRange.end
}

/**
 * 이 잡보다 나중에 발주된 잡 중 성공한 것이 있는가 — 재시도를 잠그는 근거다.
 *
 * 그 뒤에 성공한 실행이 있으면 지나간 실패를 다시 낼 이유가 없고(다시 반영할 일은 「반영 실행」이
 * 같은 발주를 한다), 잠그지 않으면 실패 행마다 눌리는 재시도가 남아 「아직 처리할 실패」로 읽힌다.
 * 선후는 목록 순서가 아니라 발주 시각으로 가른다.
 *
 * 뒤 성공이 「사실만 반영」이면 반영 잡은 잠그지 않는다 — 뷰를 다시 만들지 않는 실행이라 반영
 * 잡이 할 일을 대신하지 않는다. 「사실만 반영」 실패는 어떤 유형이든 뒤 성공이 그 명령을 소화한다.
 */
export function hasLaterSuccess(job: JobRow, jobs: readonly JobRow[]) {
  const queuedAt = Date.parse(job.queuedAt)
  const isFactApply = job.jobType === FACT_APPLY_JOB_TYPE
  return jobs.some(
    (other) =>
      other.status === 'succeeded' &&
      Date.parse(other.queuedAt) > queuedAt &&
      (isFactApply || other.jobType !== FACT_APPLY_JOB_TYPE),
  )
}
