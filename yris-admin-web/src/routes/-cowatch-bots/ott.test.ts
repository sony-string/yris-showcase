import { describe, expect, it } from 'vitest'
import type { EpisodeLink } from '@/schemas/cowatch-titles'
import {
  DEFAULT_PROVIDER,
  keepIfLinked,
  linkCountOf,
  linkName,
  ottRuntimeSec,
} from './ott'

/**
 * 편성·봇 창의 OTT 칸 공용 규칙 (SPEC-FDH-409-admin §3.6·§3.11, §4 W20).
 *
 * 회차는 시험 장면 「주술회전」 1기 1·2화 꼴 — 넷플릭스 링크(길이 없음) · TVING 링크 1,446초, 회차 러닝타임
 * 1,560초(TMDB 24분 + 2분).
 */

function link(
  provider: string,
  videoId: string | null,
  runtimeSec: number | null = null,
): EpisodeLink {
  return {
    provider,
    videoId,
    titleId: provider === 'TVING' ? 'P001336142' : '81234500',
    linkSource: videoId === null ? null : 'AUTO',
    goneVideoId: videoId === null ? 'E000000000' : null,
    runtimeSec,
  }
}

function episode(
  cowatchEpisodeId: number,
  links: EpisodeLink[],
  runtimeSec: number | null = 1560,
) {
  return { cowatchEpisodeId, links, runtimeSec }
}

const BOTH = episode(4127, [
  link('NETFLIX', '81234567'),
  link('TVING', 'E003278306', 1446),
])
const NETFLIX_ONLY = episode(4128, [link('NETFLIX', '81234568')])
const TVING_GONE = episode(4129, [
  link('NETFLIX', '81234569'),
  link('TVING', null, 1440),
])
const TVING_ONLY = episode(4152, [link('TVING', 'E004100001', 1436)])

describe('W20 — OTT 이름', () => {
  it('「{OTT} 링크」 — NETFLIX는 「넷플릭스」, 모르는 값 「WAVVE」는 원문 그대로', () => {
    expect(linkName('NETFLIX')).toBe('넷플릭스 링크')
    expect(linkName('TVING')).toBe('TVING 링크')
    expect(linkName('WAVVE')).toBe('WAVVE 링크')
  })

  it('새로 만들 때 기본 OTT는 넷플릭스다', () => {
    expect(DEFAULT_PROVIDER).toBe('NETFLIX')
  })
})

describe('OTT를 바꿀 때 고른 회차', () => {
  const episodes = [BOTH, NETFLIX_ONLY, TVING_GONE, TVING_ONLY]

  it('새 OTT 링크가 있으면 두고, 없거나 사라졌으면 비운다', () => {
    expect(keepIfLinked(episodes, 4127, 'TVING')).toBe(4127)
    expect(keepIfLinked(episodes, 4128, 'TVING')).toBeNull()
    expect(keepIfLinked(episodes, 4129, 'TVING')).toBeNull()
    expect(keepIfLinked(episodes, 4152, 'NETFLIX')).toBeNull()
    expect(keepIfLinked(episodes, 4152, 'TVING')).toBe(4152)
  })

  it('비어 있거나 작품 회차를 아직 못 받았으면 그대로 둔다', () => {
    expect(keepIfLinked(episodes, null, 'TVING')).toBeNull()
    expect(keepIfLinked(undefined, 4128, 'TVING')).toBe(4128)
  })

  it('링크 수는 그 OTT의 볼 수 있는 링크만 센다', () => {
    expect(linkCountOf(episodes, 'NETFLIX')).toBe(3)
    expect(linkCountOf(episodes, 'TVING')).toBe(2)
  })
})

describe('OTT 길이 (SD-16)', () => {
  it('TVING은 TVING 링크 초, 넷플릭스는 회차 러닝타임', () => {
    expect(ottRuntimeSec(BOTH, 'TVING')).toBe(1446)
    expect(ottRuntimeSec(BOTH, 'NETFLIX')).toBe(1560)
  })

  it('TVING 링크 초가 없으면 회차 러닝타임, 그것도 없으면 null', () => {
    const noLinkSec = episode(4130, [link('TVING', 'E003300004', null)])
    expect(ottRuntimeSec(noLinkSec, 'TVING')).toBe(1560)
    expect(
      ottRuntimeSec({ ...noLinkSec, runtimeSec: null }, 'TVING'),
    ).toBeNull()
    expect(ottRuntimeSec(NETFLIX_ONLY, 'TVING')).toBe(1560)
  })
})
