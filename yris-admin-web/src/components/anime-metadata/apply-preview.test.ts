import { describe, expect, it } from 'vitest'
import type { EpisodeMetadataRow } from '@/schemas/anime-metadata'
import {
  applyTargetCount,
  isPendingEpisode,
  summarizeApply,
} from './apply-preview'

/** 반영 확인 재료 (SPEC-FDH-139-web 케이스 17 · ARCH §6 D-8). */

function row(episodeOrdinal: number, applyState: string): EpisodeMetadataRow {
  return {
    episodeOrdinal,
    collected: {
      en: { value: `Episode ${episodeOrdinal}`, provenance: 'collected' },
      ko: { value: `${episodeOrdinal}화`, provenance: 'collected' },
    },
    serving: { en: null, ko: null },
    applyState,
  }
}

const rows = [
  row(1, 'applied'),
  row(2, 'missing-in-serving'),
  row(3, 'missing-in-serving'),
  row(4, 'diverged'),
  row(5, 'episode-absent'),
]

describe('summarizeApply', () => {
  it('새로 채울 행·덮어쓸 행·반영 불가 건수를 상태별로 가른다', () => {
    const preview = summarizeApply(rows)

    expect(preview.fillRows.map((item) => item.episodeOrdinal)).toEqual([2, 3])
    expect(preview.overwriteRows.map((item) => item.episodeOrdinal)).toEqual([
      4,
    ])
    expect(preview.blockedCount).toBe(1)
  })
})

describe('applyTargetCount', () => {
  it('눌러서 실제로 바뀌는 행만 센다 — 반영 불가는 빠진다', () => {
    expect(applyTargetCount(summarizeApply(rows))).toBe(3)
  })
})

describe('isPendingEpisode', () => {
  it('반영이 끝난 행만 처리 대상에서 빠진다', () => {
    expect(isPendingEpisode(row(1, 'applied'))).toBe(false)
    expect(isPendingEpisode(row(6, 'source-mapping-unresolved'))).toBe(true)
  })
})
