import { describe, expect, it } from 'vitest'
import {
  animeJobProgressSchema,
  animeRegistrationSchema,
  jobRowSchema,
  pendingCommandListSchema,
} from './anime-overview'

const jobRow = {
  jobId: 'job-1',
  jobType: 'incremental',
  status: 'failed',
  stageStates: {
    collect: {
      status: 'done',
      unitCount: 2,
      isolatedCount: 0,
      succeededCount: 2,
    },
  },
  failureReason: '보강 단계 격리 한도 초과',
  requestedRange: { start: 6, end: 7 },
  requestedIsEmpty: false,
  effectiveRange: null,
  effectiveIsEmpty: null,
  traceUrl: null,
  queuedAt: '2026-08-09T18:03:00Z',
  cancelRequestedAt: null,
  cancelRequestedBy: null,
}

describe('jobRowSchema', () => {
  it('계약에 없는 잡 상태·단계 상태 문자열도 그대로 통과시킨다', () => {
    const parsed = jobRowSchema.parse({
      ...jobRow,
      status: 'throttled',
      stageStates: {
        collect: {
          status: 'skipped',
          unitCount: 0,
          isolatedCount: 0,
          succeededCount: 0,
        },
      },
    })

    expect(parsed.status).toBe('throttled')
    expect(parsed.stageStates.collect.status).toBe('skipped')
  })

  it('구간 공집합을 null 구간과 다른 값으로 싣는다', () => {
    const parsed = jobRowSchema.parse({
      ...jobRow,
      requestedRange: null,
      requestedIsEmpty: true,
      effectiveRange: null,
      effectiveIsEmpty: true,
    })

    expect(parsed.requestedIsEmpty).toBe(true)
    expect(parsed.effectiveIsEmpty).toBe(true)
  })

  it('구간 표식이 빠진 응답이면 throw 한다', () => {
    const withoutFlag: Record<string, unknown> = { ...jobRow }
    delete withoutFlag.requestedIsEmpty

    expect(() => jobRowSchema.parse(withoutFlag)).toThrow()
  })
})

describe('animeJobProgressSchema', () => {
  it('성공한 실행이 없는 작품은 진행 총합이 null이다', () => {
    const parsed = animeJobProgressSchema.parse({
      displayTitle: '스파이 패밀리',
      jobCount: 0,
      progressedThrough: null,
      latestJob: null,
    })

    expect(parsed.progressedThrough).toBeNull()
  })

  it('표시명이 빠진 응답이면 throw 한다', () => {
    expect(() =>
      animeJobProgressSchema.parse({
        jobCount: 1,
        progressedThrough: 7,
        latestJob: null,
      }),
    ).toThrow()
  })
})

describe('animeRegistrationSchema', () => {
  it('AniList 매핑을 시즌별 배열로 받는다', () => {
    const parsed = animeRegistrationSchema.parse({
      wikiEntrypoint: 'https://namu.wiki/w/x',
      sourceToggles: { subs: true },
      anilistMediaIds: [
        { season: 1, mediaId: 153800 },
        { season: 2, mediaId: 167223 },
      ],
      tmdbSeriesId: null,
      blockSelection: ['summary', 'relationship'],
      musicSource: 'youtube',
      withdrawnAt: null,
      withdrawnBy: null,
    })

    expect(parsed.anilistMediaIds).toStrictEqual([
      { season: 1, mediaId: 153800 },
      { season: 2, mediaId: 167223 },
    ])
  })

  it('AniList 매핑이 단일 값으로 오면 throw 한다', () => {
    expect(() =>
      animeRegistrationSchema.parse({
        wikiEntrypoint: null,
        sourceToggles: {},
        anilistMediaIds: 153800,
        tmdbSeriesId: null,
        blockSelection: ['summary', 'relationship'],
        musicSource: 'youtube',
        withdrawnAt: null,
        withdrawnBy: null,
      }),
    ).toThrow()
  })
})

describe('pendingCommandListSchema', () => {
  it('계약에 없는 명령 종류도 그대로 통과시킨다', () => {
    const parsed = pendingCommandListSchema.parse({
      items: [
        {
          commandId: 'cmd-1',
          commandType: 'brand_new_command',
          targetLabel: '12화 · KO · 요약',
          createdAt: '2026-08-13T18:20:00Z',
        },
      ],
      hasActiveJob: false,
    })

    expect(parsed.items[0].commandType).toBe('brand_new_command')
  })
})
