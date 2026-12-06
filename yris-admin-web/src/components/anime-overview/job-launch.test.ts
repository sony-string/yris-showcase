import { describe, expect, it } from 'vitest'
import type { JobRow } from '@/schemas/anime-overview'
import {
  assembleRetryRequest,
  hasLaterSuccess,
  isRetryRangeConsumed,
} from './job-launch'

function failedJob(overrides: Partial<JobRow> = {}): JobRow {
  return {
    jobId: 'job-40',
    jobType: 'incremental',
    status: 'failed',
    stageStates: {},
    failureReason: '보강 단계 격리 한도 초과',
    requestedRange: { start: 10, end: 20 },
    requestedIsEmpty: false,
    effectiveRange: null,
    effectiveIsEmpty: null,
    traceUrl: null,
    queuedAt: '2026-08-09T18:03:00Z',
    cancelRequestedAt: null,
    cancelRequestedBy: null,
    ...overrides,
  }
}

describe('assembleRetryRequest', () => {
  it('진행 총합 다음 회차를 시작으로, 실패 잡의 요청 끝을 끝으로 조립한다', () => {
    const request = assembleRetryRequest(failedJob(), 14)

    expect(request).toStrictEqual({ episodeRange: { start: 15, end: 20 } })
  })

  it('진행이 없는 온보딩 실패는 1화부터 다시 요청한다', () => {
    const request = assembleRetryRequest(
      failedJob({
        jobType: 'onboarding',
        requestedRange: { start: 1, end: 12 },
      }),
      null,
    )

    expect(request).toStrictEqual({ episodeRange: { start: 1, end: 12 } })
  })

  it('구간 없이 나갔던 잡은 본문을 생략한 발주로 재시도한다', () => {
    const request = assembleRetryRequest(
      failedJob({ requestedRange: null, requestedIsEmpty: true }),
      7,
    )

    expect(request).toBeUndefined()
  })

  // 끝점 보존으로는 「13~12」가 되어 만들 구간이 없다 — 다시 접는 것이 목적인 잡이다.
  it('반영 잡(증분·1화 시작)은 반영 실행과 같은 본문으로 재시도한다', () => {
    const request = assembleRetryRequest(
      failedJob({ requestedRange: { start: 1, end: 12 } }),
      12,
    )

    expect(request).toStrictEqual({ jobType: 'incremental' })
  })
})

describe('isRetryRangeConsumed', () => {
  it('실패 잡의 요청 끝까지 이미 만들어졌으면 참이다', () => {
    expect(
      isRetryRangeConsumed(
        failedJob({ requestedRange: { start: 6, end: 12 } }),
        12,
      ),
    ).toBe(true)
  })

  it('아직 만들지 못한 회차가 남아 있으면 거짓이다', () => {
    expect(
      isRetryRangeConsumed(
        failedJob({ requestedRange: { start: 6, end: 12 } }),
        11,
      ),
    ).toBe(false)
  })

  it('반영 잡은 진행이 요청 끝에 닿아도 잠그지 않는다', () => {
    expect(
      isRetryRangeConsumed(
        failedJob({ requestedRange: { start: 1, end: 12 } }),
        12,
      ),
    ).toBe(false)
  })

  it('1화부터의 온보딩 실패는 반영 잡이 아니라 완료 구간이면 잠근다', () => {
    expect(
      isRetryRangeConsumed(
        failedJob({
          jobType: 'onboarding',
          requestedRange: { start: 1, end: 12 },
        }),
        12,
      ),
    ).toBe(true)
  })

  it('구간 없는 잡은 잠글 근거가 없어 거짓이다', () => {
    expect(isRetryRangeConsumed(failedJob({ requestedRange: null }), 99)).toBe(
      false,
    )
  })
})

describe('hasLaterSuccess', () => {
  const failedReflection = failedJob({
    jobId: 'job-50',
    requestedRange: { start: 1, end: 12 },
    queuedAt: '2026-09-29T07:41:00Z',
  })

  it('뒤에 발주된 잡이 유형과 상관없이 성공했으면 참이다', () => {
    const laterOnboarding = failedJob({
      jobId: 'job-51',
      jobType: 'onboarding',
      status: 'succeeded',
      queuedAt: '2026-09-29T07:42:00Z',
    })

    expect(
      hasLaterSuccess(failedReflection, [laterOnboarding, failedReflection]),
    ).toBe(true)
  })

  it('뒤의 잡이 실패뿐이거나 성공이 앞에만 있으면 거짓이다', () => {
    const laterFailure = failedJob({
      jobId: 'job-52',
      queuedAt: '2026-09-30T01:00:00Z',
    })
    const earlierSuccess = failedJob({
      jobId: 'job-49',
      status: 'succeeded',
      queuedAt: '2026-09-28T01:00:00Z',
    })

    expect(
      hasLaterSuccess(failedReflection, [
        laterFailure,
        failedReflection,
        earlierSuccess,
      ]),
    ).toBe(false)
  })
})

describe('assembleRetryRequest — 사실만 반영', () => {
  it('사실만 반영 잡의 재시도는 같은 유형으로 발주한다', () => {
    const job = failedJob({ jobType: 'fact_apply', requestedRange: null })

    expect(assembleRetryRequest(job, 24)).toStrictEqual({
      jobType: 'fact_apply',
    })
  })
})

describe('hasLaterSuccess — 사실만 반영', () => {
  const failedReflection = failedJob({
    jobId: 'job-60',
    requestedRange: { start: 1, end: 12 },
    queuedAt: '2026-10-01T00:00:00Z',
  })
  const laterFactApply = failedJob({
    jobId: 'job-61',
    jobType: 'fact_apply',
    status: 'succeeded',
    requestedRange: null,
    queuedAt: '2026-10-02T00:00:00Z',
  })

  it('뒤 성공이 사실만 반영뿐이면 반영 잡 재시도를 잠그지 않는다', () => {
    expect(
      hasLaterSuccess(failedReflection, [laterFactApply, failedReflection]),
    ).toBe(false)
  })

  it('사실만 반영 실패 뒤에는 어떤 유형이든 성공하면 잠근다', () => {
    const failedFactApply = failedJob({
      jobId: 'job-62',
      jobType: 'fact_apply',
      requestedRange: null,
      queuedAt: '2026-10-01T00:00:00Z',
    })
    const laterIncremental = failedJob({
      jobId: 'job-63',
      status: 'succeeded',
      queuedAt: '2026-10-03T00:00:00Z',
    })

    expect(
      hasLaterSuccess(failedFactApply, [laterIncremental, failedFactApply]),
    ).toBe(true)
  })
})
