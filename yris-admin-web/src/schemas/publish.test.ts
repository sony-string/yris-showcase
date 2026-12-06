import { describe, expect, it } from 'vitest'
import {
  boundaryPublishResultSchema,
  publishAxisSchema,
  publishEpisodeRowSchema,
} from './publish'

/**
 * 스키마 = API 계약이라 여기서 보는 것은 «어긋난 응답이 조용히 통과하지 않는가» 하나다
 * (SPEC-FDH-146-publish-web 케이스 64·65).
 */

const AXIS = {
  meta: { publishedAt: '2026-08-08T05:20:00Z', loadedEpisodeCount: 12 },
  boundary: { selected: 12, max: 12, episodeId: 812 },
  episodeVisibility: 'opened',
  metrics: { generatedViews: 20, published: 10, pending: 6 },
  rows: [
    {
      blockType: 'episode-summary',
      status: 'approved',
      signalCount: 2,
      currentPublished: { version: 2, publishedAt: '2026-07-24T09:41:00Z' },
    },
  ],
  pendingItems: [{ viewKey: '21:12:ko:episode-summary', version: 3 }],
  excludedIsolated: { count: 1, reasons: ['oversize_400kb'] },
}

describe('publishAxisSchema', () => {
  it('값이 없는 필드가 생략된 응답은 parse가 실패한다', () => {
    // 회차 0건이면 서버가 `null`을 «싣는다» — 키를 빼는 것이 아니다(형제 SPEC §3.2 1항).
    const boundaryWithoutMax = {
      selected: AXIS.boundary.selected,
      episodeId: AXIS.boundary.episodeId,
    }

    expect(() =>
      publishAxisSchema.parse({ ...AXIS, boundary: boundaryWithoutMax }),
    ).toThrow()
  })

  it('회차 0건 응답은 경계 3칸과 공개 상태가 null인 채로 통과한다', () => {
    const parsed = publishAxisSchema.parse({
      ...AXIS,
      boundary: { selected: null, max: null, episodeId: null },
      episodeVisibility: null,
      metrics: { generatedViews: 0, published: 0, pending: 0 },
      rows: [],
      pendingItems: [],
      excludedIsolated: { count: 0, reasons: [] },
    })

    expect(parsed.boundary.max).toBe(null)
    expect(parsed.episodeVisibility).toBe(null)
  })

  it('게시 이력이 없는 행은 현재 게시본이 null인 채로 통과한다', () => {
    const parsed = publishAxisSchema.parse({
      ...AXIS,
      rows: [{ ...AXIS.rows[0], currentPublished: null }],
    })

    expect(parsed.rows[0].currentPublished).toBe(null)
  })

  it('표에 설 수 없는 상태가 섞이면 parse가 실패한다', () => {
    expect(() =>
      publishAxisSchema.parse({
        ...AXIS,
        rows: [{ ...AXIS.rows[0], status: 'validated' }],
      }),
    ).toThrow()
  })
})

describe('publishEpisodeRowSchema', () => {
  const ROW = {
    episodeId: 812,
    absoluteNumber: 12,
    seasonNumber: 1,
    episodeNumber: 12,
    title: null,
    overridden: false,
    publishStatus: 'closed',
  }

  it('회차 공개 상태 어휘 밖의 값은 parse가 실패한다', () => {
    expect(() =>
      publishEpisodeRowSchema.parse({ ...ROW, publishStatus: 'OPENED' }),
    ).toThrow()
  })

  it('publishStatus가 빠진 응답은 parse가 실패한다', () => {
    const withoutStatus = {
      episodeId: ROW.episodeId,
      absoluteNumber: ROW.absoluteNumber,
      seasonNumber: ROW.seasonNumber,
      episodeNumber: ROW.episodeNumber,
      title: ROW.title,
      overridden: ROW.overridden,
    }

    expect(() => publishEpisodeRowSchema.parse(withoutStatus)).toThrow()
  })
})

describe('boundaryPublishResultSchema', () => {
  it('상한 반영이 실패한 응답은 publishedCeiling이 null인 채로 통과한다', () => {
    const parsed = boundaryPublishResultSchema.parse({
      published: ['21:12:ko:episode-summary'],
      failed: [{ viewKey: '21:meta', reason: 'ceiling-upload-failed' }],
      publishedCeiling: null,
    })

    expect(parsed.publishedCeiling).toBe(null)
  })

  it('published가 객체 배열로 오면 parse가 실패한다', () => {
    // 서버는 뷰 키 **문자열**의 배열을 낸다(`List<String> published`) — `failed[]`와 모양이
    // 대칭이 아니다. 이 어긋남은 게시가 전부 성공한 **뒤에** 브라우저에서 터진다.
    expect(() =>
      boundaryPublishResultSchema.parse({
        published: [{ viewKey: '21:12:ko:episode-summary' }],
        failed: [],
        publishedCeiling: 12,
      }),
    ).toThrow()
  })

  it('계약에 없는 실패 사유는 parse가 실패한다', () => {
    expect(() =>
      boundaryPublishResultSchema.parse({
        published: [],
        failed: [{ viewKey: '21:12:ko:timeline', reason: 'unknown' }],
        publishedCeiling: 12,
      }),
    ).toThrow()
  })
})
