import { describe, expect, it } from 'vitest'
import { nudgeTrigger } from './use-chat-nudge'

/**
 * 챗봇 첫 강조가 뜨는 때의 순수 판정 (SPEC-FDH-306 §4 케이스 17~19) — 화면 높이 800이면 세로 가운데 선은 400이다.
 * 실제 스크롤로 뜨는지는 e2e `chat-nudge.spec.ts`가 본다(jsdom에는 레이아웃이 없다).
 */

const VIEWPORT = 800

describe('첫 강조 — 뜨는 때', () => {
  it('케이스 17 — 인물 관계도가 세로 가운데 선에 걸리면 그 블록에서 띄우고, 닿기 전에는 띄우지 않는다', () => {
    const below = [{ type: 'character-graph' as const, top: 401 }]
    const onLine = [{ type: 'character-graph' as const, top: 400 }]

    expect(
      nudgeTrigger({ blocks: below, viewportHeight: VIEWPORT, progress: 0.3 }),
    ).toBeNull()
    expect(
      nudgeTrigger({ blocks: onLine, viewportHeight: VIEWPORT, progress: 0.3 }),
    ).toStrictEqual({ blockType: 'character-graph' })
  })

  it('케이스 18 — 세계관 메모가 인물 관계도보다 위에 있으면 세계관 메모에서 띄운다', () => {
    expect(
      nudgeTrigger({
        blocks: [
          { type: 'world-memo', top: 120 },
          { type: 'character-graph', top: 380 },
        ],
        viewportHeight: VIEWPORT,
        progress: 0.4,
      }),
    ).toStrictEqual({ blockType: 'world-memo' })
  })

  it('케이스 19 — 틀 있는 블록이 없으면 진행률 0.5에서 회차 공통 질문으로 띄우고, 블록이 있으면 0.5를 넘어도 블록 자리 전에는 띄우지 않는다', () => {
    expect(
      nudgeTrigger({ blocks: [], viewportHeight: VIEWPORT, progress: 0.49 }),
    ).toBeNull()
    expect(
      nudgeTrigger({ blocks: [], viewportHeight: VIEWPORT, progress: 0.5 }),
    ).toStrictEqual({ blockType: null })
    expect(
      nudgeTrigger({
        blocks: [{ type: 'world-memo', top: 900 }],
        viewportHeight: VIEWPORT,
        progress: 0.8,
      }),
    ).toBeNull()
  })
})
