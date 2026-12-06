import { describe, expect, it } from 'vitest'
import type { Fact } from '@/schemas/fact-list'
import {
  battleRenumberNotice,
  requiredBlockWarnings,
  unitBlockers,
} from './fact-remove-model'

function fact(overrides: Partial<Fact> = {}): Fact {
  return {
    episode: 7,
    foldKey: 'eren',
    ordinal: 1,
    sameKeyCount: 1,
    kind: 'new',
    lane: 'canon',
    fillerArcId: null,
    payload: {},
    itemDigests: {},
    origin: { kind: 'extracted', version: 1, extractedAt: null },
    risk: {
      state: 'scored',
      forwardBleed: false,
      hallucination: false,
      hallucinationClaims: [],
    },
    editable: true,
    removable: { item: true, fact: true, subject: true },
    nonRemovableItemPaths: [],
    usage: {
      viewCount: 0,
      firstBoundary: null,
      useKinds: [],
      unknownViewCount: 0,
    },
    pendingCommands: [],
    ...overrides,
  }
}

const pendingFactRemoval = {
  commandId: 'c1',
  scope: 'fact',
  action: 'remove',
  factPath: null,
  correctedFields: null,
  actorName: 'admin-example2',
  createdAt: '2026-10-19T09:00:00Z',
  digestFailure: null,
}

describe('unitBlockers', () => {
  it('카드 머리에서 열면 항목 단위는 항목 줄에서 고르라고 막는다', () => {
    expect(
      unitBlockers({ fact: fact(), item: null, arrayLabel: null }),
    ).toStrictEqual({
      item: '항목 줄의 지우기에서 고릅니다',
      fact: null,
      subject: null,
    })
  })

  it('하한 항목은 배열 이름표로 더 큰 단위를 안내한다', () => {
    const blockers = unitBlockers({
      fact: fact({ nonRemovableItemPaths: ['characters.0'] }),
      item: { path: 'characters.0', title: '인물 1' },
      arrayLabel: '인물',
    })

    expect(blockers.item).toBe(
      '이 항목을 지우면 인물가 비어 사실이 껍데기가 됩니다 — 「이 회차 사실 전체」나 「이 대상 전체」로 지우세요',
    )
  })

  it('같은 키 사실은 대상 전체만, 재개전 키는 세 단위 모두 막는다', () => {
    const sameKey = unitBlockers({
      fact: fact({ removable: { item: false, fact: false, subject: true } }),
      item: { path: 'x.0', title: 'x' },
      arrayLabel: null,
    })
    const rematch = unitBlockers({
      fact: fact({
        foldKey: 'b#2',
        removable: { item: false, fact: false, subject: false },
      }),
      item: null,
      arrayLabel: null,
    })

    expect(sameKey.subject).toBe(null)
    expect(sameKey.item).not.toBe(null)
    expect(sameKey.fact).not.toBe(null)
    expect(
      Object.values(rematch).every((reason) => reason?.includes('다시 맞붙은')),
    ).toBe(true)
  })
})

describe('requiredBlockWarnings', () => {
  it('이미 삭제 대기인 사실은 다시 빼지 않고 남는 수가 0인 회차만 경고한다', () => {
    const warnings = requiredBlockWarnings(
      'subject',
      'character-graph',
      [
        fact({ episode: 3, pendingCommands: [pendingFactRemoval] }),
        fact({ episode: 7 }),
        fact({ episode: 12 }),
      ],
      {
        '3:character-graph': { active: 2, pendingRemoval: 1 },
        '7:character-graph': { active: 1, pendingRemoval: 0 },
        '12:character-graph': { active: 3, pendingRemoval: 0 },
      },
    )

    expect(warnings).toStrictEqual([
      '이 삭제로 7화 인물 관계도의 원천 사실이 하나도 남지 않습니다 — 그 회차 가이드에서 이 블록이 비게 됩니다(막지는 않습니다)',
    ])
  })

  it('항목 단위와 필수 블록이 아닌 회차는 경고하지 않는다', () => {
    expect(
      requiredBlockWarnings('item', 'character-graph', [fact()], {
        '7:character-graph': { active: 1, pendingRemoval: 0 },
      }),
    ).toStrictEqual([])
    expect(
      requiredBlockWarnings('fact', 'clue-board', [fact()], {}),
    ).toStrictEqual([])
  })
})

describe('battleRenumberNotice', () => {
  it('전투 기록의 항목·회차 사실 삭제에만 교전 번호 안내를 붙인다', () => {
    expect(battleRenumberNotice('battle-record', 'fact')).not.toBe(null)
    expect(battleRenumberNotice('battle-record', 'subject')).toBe(null)
    expect(battleRenumberNotice('clue-board', 'item')).toBe(null)
  })
})
