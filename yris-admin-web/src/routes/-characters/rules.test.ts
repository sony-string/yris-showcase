import { describe, expect, it } from 'vitest'
import type {
  CastRow,
  CharacterList,
  CharacterRow,
  PendingDecision,
} from '@/schemas/characters'
import {
  CHARACTER_SIGNALS,
  candidateCast,
  cardBlockers,
  castPartners,
  countBySignal,
  countPendingDecisions,
  matchesName,
  narrowCharacters,
  portraitDecision,
  portraitTarget,
  searchCast,
} from './rules'

/**
 * 등장인물 탭의 판정 한 벌 (SPEC-FDH-355-identity-ui §5 — 신호 판정 · 카드 열림 · 초상 대상 · SD-6 겹침 ·
 * 이름 검색).
 *
 * 칩 계수와 좁히기가 **같은 함수**를 쓰는지가 이 파일의 첫 주제다. 두 벌이면 칩에 적힌 숫자와 그 칩을
 * 눌렀을 때 나오는 행 수가 어긋난다.
 */

const NO_SIGNALS = {
  castUnmatched: false,
  castDropped: false,
  portraitGap: false,
  suspicionReasons: [],
}

function character(
  slug: string,
  overrides: Partial<CharacterRow> = {},
): CharacterRow {
  const entityId = `18:character:${slug}`
  return {
    rootEntityId: entityId,
    confident: true,
    nameClass: null,
    displayKo: null,
    factCount: 10,
    members: [
      {
        entityId,
        names: [
          { surface: slug, revealEpisode: 1, isRealName: true, maskOf: null },
        ],
        displayKo: null,
        mergeOrigin: null,
        mergeLocked: false,
        factCount: 10,
        split: null,
      },
    ],
    castDesignation: null,
    castMatch: null,
    castCandidates: [],
    signals: NO_SIGNALS,
    portrait: null,
    pending: [],
    splitSource: null,
    ...overrides,
  }
}

function cast(castId: string, overrides: Partial<CastRow> = {}): CastRow {
  return {
    castId,
    nameFull: `Cast ${castId}`,
    nameNative: null,
    role: null,
    altNames: [],
    altSpoilerNames: [],
    portraitUrl: null,
    portraitEnabled: true,
    identitySuspect: false,
    revealFrom: null,
    hidden: false,
    pending: [],
    ...overrides,
  }
}

function decision(overrides: Partial<PendingDecision> = {}): PendingDecision {
  return {
    commandId: 'command-1',
    commandType: 'cast_designate',
    targetEntityId: '18:character:emilia',
    castId: null,
    correction: { cast_id: '88572' },
    reason: '사유',
    actorName: '손의현',
    createdAt: '2026-10-27T01:00:00Z',
    lastDigestFailure: null,
    ...overrides,
  }
}

function listOf(
  characters: CharacterRow[],
  castRows: CastRow[] = [],
): CharacterList {
  return {
    castAvailable: true,
    observedAt: null,
    characters,
    cast: castRows,
  }
}

const ALL = { q: '', signal: 'all', pending: false } as const

/** 신호 셋 · 없음 둘 — 에밀리아는 두 신호가 함께 걸린다. */
const SIGNALED = listOf([
  character('emilia', {
    signals: { ...NO_SIGNALS, castUnmatched: true, portraitGap: true },
  }),
  character('subaru'),
  character('puck', {
    signals: { ...NO_SIGNALS, suspicionReasons: ['모호한 병합'] },
  }),
  character('felt', { signals: { ...NO_SIGNALS, castDropped: true } }),
  character('reinhard'),
])

const slugs = (rows: CharacterRow[]) =>
  rows.map((row) => row.rootEntityId.split(':')[2])

describe('narrowCharacters', () => {
  it('「신호 있는 인물」은 네 신호 중 하나라도 걸린 행만 서버 순서대로 남긴다', () => {
    expect(
      slugs(narrowCharacters(SIGNALED, { ...ALL, signal: 'any' })),
    ).toStrictEqual(['emilia', 'puck', 'felt'])
  })

  it('정합 의심은 사유가 하나라도 있을 때만 걸린다', () => {
    expect(
      slugs(narrowCharacters(SIGNALED, { ...ALL, signal: 'suspicion' })),
    ).toStrictEqual(['puck'])
  })

  it('신호 · 검색어 · 반영 대기 세 축이 함께 걸린다', () => {
    const list = listOf([
      character('emilia', {
        signals: { ...NO_SIGNALS, castUnmatched: true },
        pending: [decision()],
      }),
      character('emily', { signals: { ...NO_SIGNALS, castUnmatched: true } }),
      character('puck', { pending: [decision({ commandId: 'command-2' })] }),
    ])

    expect(
      slugs(
        narrowCharacters(list, {
          q: 'EMI',
          signal: 'castUnmatched',
          pending: true,
        }),
      ),
    ).toStrictEqual(['emilia'])
  })

  it('「반영 대기 결정만」은 초상 대상 출연 행에만 실린 초상 결정도 그 행의 대기로 본다', () => {
    const portrait = decision({
      commandId: 'command-portrait',
      commandType: 'portrait_reveal',
      targetEntityId: null,
      castId: '88572',
      correction: { reveal_from: 1 },
    })
    const list = listOf(
      [
        character('emilia', { castMatch: { castId: '88572', kind: 'real' } }),
        character('subaru'),
      ],
      [cast('88572', { pending: [portrait] })],
    )

    expect(
      slugs(narrowCharacters(list, { ...ALL, pending: true })),
    ).toStrictEqual(['emilia'])
  })
})

describe('countBySignal', () => {
  it('칩마다 그 칩으로 좁힌 행 수와 같다 — 검색어 · 반영 대기가 걸려 있어도 같다', () => {
    for (const filter of [
      ALL,
      { q: 'e', signal: 'all', pending: false } as const,
      { q: '', signal: 'portraitGap', pending: true } as const,
    ]) {
      const counts = countBySignal(SIGNALED, filter)
      for (const signal of CHARACTER_SIGNALS) {
        expect(counts[signal]).toBe(
          narrowCharacters(SIGNALED, { ...filter, signal }).length,
        )
      }
    }
    expect(countBySignal(SIGNALED, ALL)).toStrictEqual({
      all: 5,
      any: 3,
      castUnmatched: 1,
      castDropped: 1,
      portraitGap: 1,
      suspicion: 1,
    })
  })
})

describe('matchesName', () => {
  const emilia = character('emilia', {
    displayKo: '에밀리아',
    members: [
      ...character('emilia').members,
      {
        entityId: '18:character:satella',
        names: [
          {
            surface: 'Satella',
            revealEpisode: 1,
            isRealName: false,
            maskOf: null,
          },
        ],
        displayKo: '사테라',
        mergeOrigin: 'admin',
        mergeLocked: true,
        factCount: 3,
        split: null,
      },
    ],
  })

  it('무리의 모든 이름 · 한국어 표기 · 엔티티 id에 대소문자 무시 부분 일치로 걸린다', () => {
    for (const q of [
      'satella',
      'SATELLA',
      '사테라',
      '에밀',
      '18:character:sat',
    ]) {
      expect(matchesName(emilia, q)).toBe(true)
    }
    expect(matchesName(emilia, 'puck')).toBe(false)
  })

  it('비었거나 공백뿐인 검색어는 모든 행에 걸린다', () => {
    expect(matchesName(emilia, '')).toBe(true)
    expect(matchesName(emilia, '   ')).toBe(true)
  })
})

describe('portraitTarget', () => {
  const pendingDesignation = decision({ correction: { cast_id: '88573' } })

  it('붙은 초상 → 지금 짝 → 사람이 정한 짝 → 반영 대기 출연 지정 순으로 처음 나온 AniList id다', () => {
    const full = character('emilia', {
      portrait: {
        castId: '1',
        url: 'x',
        revealEpisode: null,
        overridden: false,
        hidden: false,
      },
      castMatch: { castId: '2', kind: 'real' },
      castDesignation: '3',
      pending: [pendingDesignation],
    })

    expect(portraitTarget(full)).toBe('1')
    expect(portraitTarget({ ...full, portrait: null })).toBe('2')
    expect(portraitTarget({ ...full, portrait: null, castMatch: null })).toBe(
      '3',
    )
    expect(
      portraitTarget({
        ...full,
        portrait: null,
        castMatch: null,
        castDesignation: null,
      }),
    ).toBe('88573')
  })

  it('「해당 없음」 지정 · 「해당 없음」 대기 지정 · 다른 종류의 대기는 대상이 아니다', () => {
    expect(
      portraitTarget(
        character('emilia', {
          castDesignation: 'none',
          pending: [
            decision({ correction: { cast_id: 'none' } }),
            decision({
              commandId: 'command-2',
              commandType: 'entity_merge',
              correction: { into: '18:character:subaru' },
            }),
          ],
        }),
      ),
    ).toBeNull()
  })

  it('대기 지정의 숫자 cast_id도 받는다', () => {
    expect(
      portraitTarget(
        character('emilia', {
          pending: [decision({ correction: { cast_id: 88572 } })],
        }),
      ),
    ).toBe('88572')
  })
})

describe('cardBlockers', () => {
  it('묶기 · 나누기는 늘 열리고, 풀기는 구성원 둘 이상 · 지정은 출연 목록이 있을 때 · 초상은 대상 그림이 있을 때 열린다', () => {
    expect(cardBlockers(character('subaru'), false)).toStrictEqual({
      merge: null,
      unmerge: '묶인 인물이 없습니다',
      cast: '이 작품은 출연 목록이 없습니다',
      portrait: '출연 목록 짝이 없어 초상이 없습니다 — 먼저 출연 목록 지정',
      split: null,
    })

    const bound = character('emilia', {
      members: [
        ...character('emilia').members,
        ...character('satella').members,
      ],
      castMatch: { castId: '88572', kind: 'real' },
    })
    expect(cardBlockers(bound, true)).toStrictEqual({
      merge: null,
      unmerge: null,
      cast: null,
      portrait: null,
      split: null,
    })
  })
})

describe('castPartners', () => {
  it('고른 행을 지금 짝이나 사람이 정한 짝으로 가진 다른 인물 행을 찾고 자기 행은 뺀다', () => {
    const emilia = character('emilia', {
      castMatch: { castId: '88572', kind: 'real' },
    })
    const satella = character('satella', { castDesignation: '88572' })
    const puck = character('puck', {
      castMatch: { castId: '88575', kind: 'real' },
    })
    const characters = [emilia, satella, puck]

    expect(slugs(castPartners('88572', emilia, characters))).toStrictEqual([
      'satella',
    ])
    expect(slugs(castPartners('88572', puck, characters))).toStrictEqual([
      'emilia',
      'satella',
    ])
    expect(castPartners('99999', puck, characters)).toStrictEqual([])
  })
})

describe('candidateCast', () => {
  it('후보 행은 자동 대조가 찾은 순서대로이고 AniList id가 없거나 목록에 없는 id는 뺀다', () => {
    const rows = [cast('88572'), cast('88573'), cast('r0')]
    const emilia = character('emilia', {
      castCandidates: ['88573', 'r0', '404', '88572'],
    })

    expect(candidateCast(emilia, rows).map((row) => row.castId)).toStrictEqual([
      '88573',
      '88572',
    ])
  })
})

describe('searchCast', () => {
  it('본명 · 원어 이름 · 별칭에 부분 일치로 걸리고 AniList id가 없는 행과 빈 검색어는 뺀다', () => {
    const rows = [
      cast('88572', { nameFull: 'Emilia', altNames: ['Satella'] }),
      cast('88576', { nameFull: 'Rem', nameNative: 'レム' }),
      cast('r0', { nameFull: 'Witch Cultist' }),
    ]

    expect(searchCast(rows, 'satel').map((row) => row.castId)).toStrictEqual([
      '88572',
    ])
    expect(searchCast(rows, 'レム').map((row) => row.castId)).toStrictEqual([
      '88576',
    ])
    expect(searchCast(rows, 'cultist')).toStrictEqual([])
    expect(searchCast(rows, '  ')).toStrictEqual([])
  })
})

describe('portraitDecision', () => {
  const AUTO = { choice: 'auto', revealFrom: null } as const

  it('「N화부터」 1은 revealFrom 1로, 「안 보임」은 hidden true로, 「자동」은 해제로 보낸다', () => {
    expect(portraitDecision('88572', AUTO, 'from', '1')).toStrictEqual({
      commandType: 'portrait_reveal',
      castId: '88572',
      revealFrom: 1,
    })
    expect(portraitDecision('88572', AUTO, 'hidden', '')).toStrictEqual({
      commandType: 'portrait_reveal',
      castId: '88572',
      hidden: true,
    })
    expect(
      portraitDecision('88572', { choice: 'from', revealFrom: 3 }, 'auto', '3'),
    ).toStrictEqual({ commandType: 'portrait_reveal_clear', castId: '88572' })
  })

  it('회차가 0 · 빈 값 · 1.5 · 글자면 값이 아니라 null이다', () => {
    for (const text of ['0', '', '1.5', '-1', 'abc']) {
      expect(portraitDecision('88572', AUTO, 'from', text)).toBeNull()
    }
  })

  it('지금 값에서 바뀌지 않았으면 null이다', () => {
    expect(portraitDecision('88572', AUTO, 'auto', '')).toBeNull()
    expect(
      portraitDecision('88572', { choice: 'from', revealFrom: 3 }, 'from', '3'),
    ).toBeNull()
    expect(
      portraitDecision(
        '88572',
        { choice: 'hidden', revealFrom: null },
        'hidden',
        '',
      ),
    ).toBeNull()
  })
})

describe('countPendingDecisions', () => {
  it('인물 행과 출연 행에 함께 실린 결정은 한 번만 센다', () => {
    const portrait = decision({
      commandId: 'command-portrait',
      commandType: 'portrait_reveal',
    })
    const list = listOf(
      [character('emilia', { pending: [decision(), portrait] })],
      [cast('88572', { pending: [portrait] })],
    )

    expect(countPendingDecisions(list)).toBe(2)
  })
})
