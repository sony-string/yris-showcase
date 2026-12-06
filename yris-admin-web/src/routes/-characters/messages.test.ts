import { describe, expect, it } from 'vitest'
import { ApiError } from '@/lib/fetch-client'
import { createMockCharacterList } from '@/mocks/characters-handlers'
import type { PendingDecision } from '@/schemas/characters'
import {
  describeCastPair,
  describePendingTitle,
  describeSplitBefore,
  describeSplitInto,
  describeSplitSource,
  describeSplitStripTitle,
  describeWriteFailure,
  withRo,
  withSubject,
} from './messages'

/**
 * 등장인물 탭 문구 — 대기 줄 값(SPEC §3.4) · 오류 표(§3.4) · 출연 목록 짝 칸(§3.2) · 조사.
 *
 * 리제로 목(`createMockCharacterList`)을 이름 사전으로 쓴다 — 대기 줄 값은 엔티티 id·출연 id를 그 목록에서
 * 이름으로 바꾼다.
 */

const LIST = createMockCharacterList()

function decision(
  commandType: string,
  overrides: Partial<PendingDecision> = {},
): PendingDecision {
  return {
    commandId: 'command-1',
    commandType,
    targetEntityId: '18:character:satella',
    castId: null,
    correction: null,
    reason: '사유',
    actorName: '손의현',
    createdAt: '2026-10-27T01:00:00Z',
    lastDigestFailure: null,
    ...overrides,
  }
}

function problem(type: string, detail?: string) {
  return new ApiError(409, type, { type, ...(detail ? { detail } : {}) })
}

describe('withRo', () => {
  it('받침 없음 · ㄹ 받침 · 라틴 끝은 「로」, 그 밖의 받침은 「으로」다', () => {
    expect(withRo('에밀리아')).toBe('에밀리아로')
    expect(withRo('가필')).toBe('가필로')
    expect(withRo('emilia')).toBe('emilia로')
    expect(withRo('렘')).toBe('렘으로')
  })
})

describe('withSubject', () => {
  it('받침이 있으면 「이」, 없으면 「가」다', () => {
    expect(withSubject('퍽')).toBe('퍽이')
    expect(withSubject('에밀리아')).toBe('에밀리아가')
  })
})

describe('describePendingTitle', () => {
  it('8종 결정을 「반영 대기 · 이름 → 값」으로 쓴다', () => {
    const lines = [
      decision('entity_merge', {
        correction: { into: '18:character:emilia' },
      }),
      decision('entity_unmerge'),
      decision('cast_designate', { correction: { cast_id: '88572' } }),
      decision('cast_designate', { correction: { cast_id: 'none' } }),
      decision('cast_designate_clear'),
      decision('portrait_reveal', {
        targetEntityId: null,
        castId: '88572',
        correction: { reveal_from: 3 },
      }),
      decision('portrait_reveal', {
        targetEntityId: null,
        castId: '88572',
        correction: { hidden: true },
      }),
      decision('portrait_reveal_clear', {
        targetEntityId: null,
        castId: '88572',
      }),
      decision('entity_split', { correction: { from_episode: 14 } }),
      decision('entity_split_clear'),
    ].map((item) => describePendingTitle(item, LIST))

    expect(lines).toStrictEqual([
      '반영 대기 · 인물 묶기 → 에밀리아로',
      '반영 대기 · 인물 묶음 풀기 → 사테라 떼기',
      '반영 대기 · 출연 목록 지정 → Emilia 행',
      '반영 대기 · 출연 목록 지정 → 해당 없음',
      '반영 대기 · 출연 목록 지정 해제 → 자동으로',
      '반영 대기 · 초상 공개 회차 → 3화부터',
      '반영 대기 · 초상 공개 회차 → 안 보임',
      '반영 대기 · 초상 공개 회차 해제 → 자동으로',
      '반영 대기 · 회차 기준 나누기 → 사테라 14화부터',
      '반영 대기 · 나누기 해제 → 사테라 원래대로',
    ])
  })

  it('목록에 없는 엔티티 · 출연 행은 id로 쓰고, 모르는 유형은 값 없이 슬러그 그대로다', () => {
    expect(
      describePendingTitle(
        decision('entity_merge', {
          correction: { into: '18:character:ram' },
        }),
        LIST,
      ),
    ).toBe('반영 대기 · 인물 묶기 → ram로')
    expect(
      describePendingTitle(
        decision('cast_designate', { correction: { cast_id: '99999' } }),
        LIST,
      ),
    ).toBe('반영 대기 · 출연 목록 지정 → 99999 행')
    expect(describePendingTitle(decision('future_kind'), LIST)).toBe(
      '반영 대기 · future_kind',
    )
  })
})

describe('describeWriteFailure', () => {
  it('슬러그마다 SPEC §3.4 표의 문구를 낸다 — detail은 그대로 붙는다', () => {
    expect(
      describeWriteFailure(
        new ApiError(400, 'invalid-request', {
          type: 'invalid-request',
          detail: '사유가 비었다',
        }),
      ),
    ).toStrictEqual({
      message: '요청이 올바르지 않습니다 — 사유가 비었다',
      reload: false,
      retryable: false,
    })
    expect(describeWriteFailure(problem('decision-pending'))).toStrictEqual({
      message:
        '이 인물에 반영 대기 중인 같은 종류 결정이 있습니다. 바꾸려면 그 결정을 먼저 취소합니다',
      reload: true,
      retryable: false,
    })
    expect(
      describeWriteFailure(problem('contract-rejected', '순환 — 같은 무리')),
    ).toStrictEqual({
      message: '확정할 수 없음 — 순환 — 같은 무리',
      reload: false,
      retryable: false,
    })
    expect(
      describeWriteFailure(
        new ApiError(404, 'not-found', { type: 'not-found' }),
      ),
    ).toStrictEqual({
      message: '그 결정을 찾을 수 없습니다 — 목록을 다시 읽었습니다',
      reload: true,
      retryable: false,
    })
  })

  it('늦은 취소는 거둔 결정의 반대 결정을 가리킨다', () => {
    const consumed = problem('command-consumed')
    expect(
      [
        'entity_merge',
        'entity_unmerge',
        'cast_designate',
        'cast_designate_clear',
        'portrait_reveal',
        'portrait_reveal_clear',
        'entity_split',
        'entity_split_clear',
      ].map((type) => describeWriteFailure(consumed, type).message),
    ).toStrictEqual([
      '이미 반영된 결정입니다 — 묶음 풀기를 씁니다',
      '이미 반영된 결정입니다 — 같은 사람으로 묶기를 씁니다',
      '이미 반영된 결정입니다 — 지정 해제를 씁니다',
      '이미 반영된 결정입니다 — 출연 목록 인물 지정을 씁니다',
      '이미 반영된 결정입니다 — 공개 회차 해제(「자동」)를 씁니다',
      '이미 반영된 결정입니다 — 초상 공개 회차를 씁니다',
      '이미 반영된 결정입니다 — 나누기 해제를 씁니다',
      '이미 반영된 결정입니다 — 회차 기준 나누기를 씁니다',
    ])
  })

  it('모르는 슬러그 · 5xx · 네트워크는 「저장하지 못했습니다」와 다시 시도다', () => {
    for (const error of [
      new ApiError(503, 'upstream-unavailable'),
      new ApiError(500, null),
      new TypeError('Failed to fetch'),
    ]) {
      expect(describeWriteFailure(error)).toStrictEqual({
        message: '저장하지 못했습니다',
        reload: false,
        retryable: true,
      })
    }
  })
})

describe('describeCastPair', () => {
  const emilia = LIST.characters[0]

  it('지금 짝 → 해당 없음 지정 → 짝 없음과 후보 → 출연 목록 없음 → 「—」 순으로 고른다', () => {
    expect(
      describeCastPair(
        { ...emilia, castMatch: { castId: '88572', kind: 'admin' } },
        LIST,
      ),
    ).toStrictEqual({ main: 'Emilia', sub: '어드민 지정' })
    expect(
      describeCastPair({ ...emilia, castDesignation: 'none' }, LIST),
    ).toStrictEqual({ main: '해당 없음', sub: '어드민 지정' })
    expect(describeCastPair(emilia, LIST)).toStrictEqual({
      main: '짝 없음',
      sub: '후보 2 — Emilia, Satella',
      isFlagged: true,
    })
    const quiet = {
      ...emilia,
      signals: { ...emilia.signals, castUnmatched: false },
    }
    expect(
      describeCastPair(quiet, { ...LIST, castAvailable: false }),
    ).toStrictEqual({ main: '출연 목록 없음', sub: null })
    expect(describeCastPair(quiet, LIST)).toStrictEqual({
      main: '—',
      sub: null,
    })
  })

  it('출연 목록에서 못 찾은 후보는 id 그대로 쓴다', () => {
    expect(
      describeCastPair({ ...emilia, castCandidates: ['88572', '404'] }, LIST)
        .sub,
    ).toBe('후보 2 — Emilia, 404')
  })
})

describe('나누기 표시', () => {
  it('나뉜 구성원 줄은 「N화부터 나뉨 → 새 인물」, 새 인물 행 줄은 「나눈 인물에서 N화부터 나뉜 인물」이다', () => {
    const [emilia] = LIST.characters
    const satella = emilia.members[1]
    const newcomer = LIST.characters.at(-1)

    expect(
      satella.split && describeSplitInto(satella.split, LIST.characters),
    ).toBe('14화부터 나뉨 → 사테라')
    expect(
      newcomer?.splitSource &&
        describeSplitSource(newcomer.splitSource, LIST.characters),
    ).toBe('사테라에서 14화부터 나뉜 인물')
  })

  it('띠 앞 칸은 「1~(N−1)화」이고 기준 회차가 2면 「1화」, 값이 아니면 자리표시다', () => {
    expect(describeSplitBefore(14)).toBe('1~13화')
    expect(describeSplitBefore(2)).toBe('1화')
    expect(describeSplitBefore(null)).toBe('1~(N−1)화')
  })

  it('띠 머리의 조사는 마지막 이름을 따른다', () => {
    expect(describeSplitStripTitle(['Satella'])).toBe(
      '나눈 뒤 「Satella」로 들어오는 사실이 가는 곳',
    )
    expect(describeSplitStripTitle(['Satella', '렘'])).toBe(
      '나눈 뒤 「Satella」 · 「렘」으로 들어오는 사실이 가는 곳',
    )
  })
})
