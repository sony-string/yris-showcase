import { describe, expect, it } from 'vitest'
import {
  compareEpisodes,
  countQuestionChars,
  evidenceChipBlocks,
  gaugePercent,
  resolveBasis,
} from '@/components/chatbot/chat-rules'

/** 패널 판정 규칙 (SPEC-FDH-12-fe-panel §2 · §7 작업 4). */

describe('resolveBasis', () => {
  const current = { season: 1, episode: 12 }

  it('고른 회차도 답변 기준도 없으면 지금 보는 회차 · view다', () => {
    expect(resolveBasis(current, undefined, null)).toStrictEqual({
      season: 1,
      episode: 12,
      kind: 'view',
    })
  })

  it('케이스 11 — 답변 기준이 더 뒤면 그 회차 · view다', () => {
    expect(
      resolveBasis(current, undefined, { season: 1, episode: 15 }),
    ).toStrictEqual({ season: 1, episode: 15, kind: 'view' })
  })

  it('케이스 13 — 직접 고른 회차가 가장 뒤면 그 회차 · manual이다', () => {
    expect(
      resolveBasis(
        current,
        { season: 1, episode: 16, source: 'manual' },
        { season: 1, episode: 15 },
      ),
    ).toStrictEqual({ season: 1, episode: 16, kind: 'manual' })
  })

  it('케이스 14 — 「내가 본 곳까지」로 고른 회차가 실효 기준이면 progress다', () => {
    expect(
      resolveBasis(
        current,
        { season: 1, episode: 18, source: 'progress' },
        null,
      ),
    ).toStrictEqual({ season: 1, episode: 18, kind: 'progress' })
  })

  it('고른 회차가 지금 보는 회차나 답변 기준에 밀리면 view다', () => {
    expect(
      resolveBasis(
        { season: 2, episode: 1 },
        { season: 1, episode: 18, source: 'progress' },
        null,
      ),
    ).toStrictEqual({ season: 2, episode: 1, kind: 'view' })
  })

  it('비교는 시즌이 먼저다 — 시즌 2 · 1화가 시즌 1 · 12화보다 뒤다', () => {
    expect(
      compareEpisodes({ season: 2, episode: 1 }, { season: 1, episode: 12 }),
    ).toBeGreaterThan(0)
    expect(
      resolveBasis(current, undefined, { season: 2, episode: 1 }),
    ).toMatchObject({ season: 2, episode: 1 })
  })
})

describe('countQuestionChars', () => {
  it('NFC 정규화 뒤 코드포인트로 센다 — 풀어 쓴 한글과 이모지가 한 글자다', () => {
    expect(countQuestionChars('한')).toBe(1)
    expect(countQuestionChars('한'.normalize('NFD'))).toBe(1)
    expect(countQuestionChars('😀')).toBe(1)
  })

  it('앞뒤 공백은 세지 않는다', () => {
    expect(countQuestionChars('  검은 어디에?\n')).toBe(7)
    expect(countQuestionChars('   ')).toBe(0)
  })
})

describe('evidenceChipBlocks', () => {
  const current = { season: 1, episode: 12 }

  it('케이스 21 — 지금 보는 회차의 층 1만, 같은 블록은 하나로 남긴다', () => {
    expect(
      evidenceChipBlocks(
        [
          { layer: 1, season: 1, episode: 12, blockType: 'episode-summary' },
          { layer: 1, season: 1, episode: 12, blockType: 'world-memo' },
          { layer: 1, season: 1, episode: 12, blockType: 'world-memo' },
          { layer: 1, season: 1, episode: 9, blockType: 'timeline' },
          { layer: 2, season: 1, episode: 12 },
        ],
        current,
      ),
    ).toStrictEqual(['episode-summary', 'world-memo'])
  })

  it('케이스 22 — 층 2와 다른 회차의 층 1뿐이면 칩이 없다', () => {
    expect(
      evidenceChipBlocks(
        [
          { layer: 2, season: 1, episode: 12 },
          { layer: 1, season: 1, episode: 9, blockType: 'timeline' },
          { layer: 1, season: 1, episode: 12, blockType: null },
        ],
        current,
      ),
    ).toStrictEqual([])
  })
})

describe('gaugePercent', () => {
  it('내림한 정수로 보이고 0~100을 벗어나지 않는다', () => {
    expect(gaugePercent(0.62)).toBe(62)
    expect(gaugePercent(0.629)).toBe(62)
    expect(gaugePercent(0.29)).toBe(29)
    expect(gaugePercent(1)).toBe(100)
    expect(gaugePercent(-0.2)).toBe(0)
    expect(gaugePercent(1.4)).toBe(100)
  })
})
