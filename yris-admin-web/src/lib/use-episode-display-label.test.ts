import { describe, expect, it } from 'vitest'
import {
  buildEpisodeDisplayLabels,
  formatEpisodeDisplayLabel,
} from './use-episode-display-label'

/** 통산 회차 → 보이는 번호 라벨 표 (SPEC-FDH-371-admin-web 케이스 9). */
describe('episode display label', () => {
  it('시즌과 표시 번호로 `S2 · 0화` 꼴을 만든다', () => {
    expect(formatEpisodeDisplayLabel(2, 0)).toBe('S2 · 0화')
    expect(formatEpisodeDisplayLabel(1, 23)).toBe('S1 · 23화')
  })

  it('서버가 준 표시 번호로 통산 회차마다 라벨을 매기고, 없는 회차는 비운다', () => {
    const labels = buildEpisodeDisplayLabels([
      {
        seasonNumber: 1,
        displayStartNumber: 1,
        episodes: [
          { absoluteNumber: 1, episodeNumber: 1, displayEpisodeNumber: 1 },
          { absoluteNumber: 23, episodeNumber: 23, displayEpisodeNumber: 23 },
        ],
      },
      {
        seasonNumber: 2,
        displayStartNumber: 0,
        episodes: [
          { absoluteNumber: 24, episodeNumber: 1, displayEpisodeNumber: 0 },
          { absoluteNumber: 26, episodeNumber: 3, displayEpisodeNumber: 2 },
        ],
      },
    ])

    expect(labels.get(1)).toBe('S1 · 1화')
    expect(labels.get(24)).toBe('S2 · 0화')
    expect(labels.get(26)).toBe('S2 · 2화')
    expect(labels.get(27)).toBeUndefined()
  })

  it('시즌이 없으면 빈 표다', () => {
    expect(buildEpisodeDisplayLabels([]).size).toBe(0)
  })
})
