import { describe, expect, it } from 'vitest'
import { datadogLogsUrl } from './datadog'
import {
  evidenceLine,
  formatCost,
  formatCount,
  formatKstShort,
  formatSeconds,
  tokenParts,
} from './format'

describe('자세히 보기 값', () => {
  // SPEC 케이스 9.
  it('토큰 다섯 몫·합계·비용·응답 시간을 표시 규칙대로 쓴다', () => {
    const parts = tokenParts({
      prompt: 6120,
      cached: 3840,
      completion: 312,
      reasoning: 640,
      embedding: 48,
    })

    expect(
      parts.map((part) => `${part.label} ${formatCount(part.value)}`),
    ).toStrictEqual([
      '입력 2,280',
      '캐시된 입력 3,840',
      '출력 312',
      '추론 640',
      '임베딩 48',
    ])
    expect(formatCount(7120)).toBe('7,120')
    expect(formatCost(14102)).toBe('$0.0141')
    expect(formatSeconds(1800)).toBe('1.8초')
    expect(formatSeconds(6400)).toBe('6.4초')
    expect(formatSeconds(null)).toBe('기록 없음')
  })

  it('행 시각은 브라우저 시간대와 무관하게 KST다', () => {
    expect(formatKstShort('2026-10-26T12:44:00Z')).toBe('10-26 21:44')
  })

  it('근거를 층마다 한 줄로 쓰고, 모양이 다르면 JSON 한 줄이다', () => {
    expect(
      evidenceLine({
        layer: 2,
        episode: 3,
        source: 'subtitle',
        sourceKey: 's1e3-0412',
      }),
    ).toBe('3화 · subtitle · s1e3-0412')
    expect(
      evidenceLine({ layer: 1, episode: 2, blockType: 'clue-board' }),
    ).toBe('2화 · 가이드 · clue-board')
    expect(
      evidenceLine({ layer: 1, season: 2, episode: 3, blockType: 'map' }),
    ).toBe('시즌 2 · 3화 · 가이드 · map')
    expect(
      evidenceLine({ layer: 1, absoluteNumber: 28, blockType: 'map' }),
    ).toBe('28화 · 가이드 · map')
    expect(evidenceLine({ kind: 'legacy' })).toBe('{"kind":"legacy"}')
    expect(evidenceLine({ layer: 2, episode: 3 })).toBe(
      '{"layer":2,"episode":3}',
    )
  })
})

describe('datadogLogsUrl', () => {
  // SPEC 케이스 10 — 접수 5분 전부터 접수 + 답 시간 + 10분까지.
  it('추적 ID 검색에 시간 범위를 유닉스 밀리초로 붙인다', () => {
    const traceId = 'be258cf369d037ae148be259cf369d04'
    const createdAt = '2026-10-26T21:44:00+09:00'

    const url = new URL(
      datadogLogsUrl({ traceId, createdAt, durationMs: 6400 }),
    )

    expect(`${url.origin}${url.pathname}`).toBe(
      'https://app.datadoghq.com/logs',
    )
    expect(url.search).toContain(`query=%40traceId%3A${traceId}`)
    expect(url.searchParams.get('from_ts')).toBe(
      String(Date.parse('2026-10-26T21:39:00+09:00')),
    )
    expect(url.searchParams.get('to_ts')).toBe(
      String(Date.parse('2026-10-26T21:54:06.400+09:00')),
    )
    expect(url.searchParams.get('live')).toBe('false')
  })

  it('답 시간이 없으면 접수 + 10분까지다', () => {
    const url = new URL(
      datadogLogsUrl({
        traceId: 'a',
        createdAt: '2026-10-26T21:44:00+09:00',
        durationMs: null,
      }),
    )
    expect(url.searchParams.get('to_ts')).toBe(
      String(Date.parse('2026-10-26T21:54:00+09:00')),
    )
  })
})
