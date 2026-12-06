import { describe, expect, it } from 'vitest'
import { BLOCK_PAYLOADS } from '@/mocks/review-fixtures'
import { applyViewCorrection, userWebHiddenReason } from './user-web-check'

/** 사용자 웹 계약을 그대로 지키는 인물 관계도 — 이미지는 상세처럼 완성 주소로 내려온 값이다. */
const CHARACTER_GRAPH = {
  view: {
    animeTitle: '별빛 수집가',
    seasonId: 1,
    episodeId: 12,
    episodeAbsolute: 12,
    imageMode: 'image',
    relationType: [{ name: '항해 동료', color: '#2563eb' }],
    relationLine: [{ name: '호감', type: 'solid' }],
    characters: [
      {
        name: '리안',
        alias: '관측대장',
        image:
          'https://asset.yris.live/character/12/12:character:rian.3f9a.img',
        color: '#3b82f6',
        groupTag: ['관측대'],
        description: '사라진 항로를 쫓는 관측대의 대장.',
        subDescription: [],
        relations: [],
      },
    ],
  },
}

describe('applyViewCorrection', () => {
  it('지목한 자리 객체에 칸을 얕게 덮고 원본은 고치지 않는다', () => {
    const body = { battle: [{ title: '해협 교전', endEp: null }] }

    expect(applyViewCorrection(body, 'battle.0', { endEp: 11 })).toStrictEqual({
      battle: [{ title: '해협 교전', endEp: 11 }],
    })
    expect(body).toStrictEqual({
      battle: [{ title: '해협 교전', endEp: null }],
    })
  })

  it('빈 자리는 본문 최상위에 덮는다', () => {
    expect(
      applyViewCorrection({ note: '옛 안내', battle: [] }, '', {
        note: '새 안내',
      }),
    ).toStrictEqual({ note: '새 안내', battle: [] })
  })

  it('자리가 없거나 객체가 아니면 덮지 않는다', () => {
    const body = { battle: [{ title: '해협 교전' }] }

    expect(applyViewCorrection(body, 'battle.3', { title: 'x' })).toBe(
      undefined,
    )
    expect(applyViewCorrection(body, 'battle', { title: 'x' })).toBe(undefined)
  })
})

describe('userWebHiddenReason', () => {
  it('계약을 지키는 교정은 막지 않는다', () => {
    expect(
      userWebHiddenReason(
        'battle-record',
        BLOCK_PAYLOADS['battle-record'],
        'battle.1',
        { endEp: 12 },
      ),
    ).toBe(null)
  })

  it('형식이 어긋난 값은 그 경로와 사유를 밝힌다', () => {
    expect(
      userWebHiddenReason(
        'battle-record',
        BLOCK_PAYLOADS['battle-record'],
        'battle.1',
        { endEp: '' },
      ),
    ).toBe(
      '이 값이면 사용자 화면에서 이 블록 전체가 숨겨집니다 — battle.1.endEp: 숫자 값이어야 합니다 (지금은 문자열)',
    )
  })

  it('카드 배열을 비우면 최소 개수를 어긴다고 밝힌다', () => {
    expect(
      userWebHiddenReason(
        'episode-summary',
        BLOCK_PAYLOADS['episode-summary'],
        '',
        { summaryBase: [] },
      ),
    ).toBe(
      '이 값이면 사용자 화면에서 이 블록 전체가 숨겨집니다 — summaryBase: 항목이 1개 이상이어야 합니다',
    )
  })

  it('계약에 없는 칸을 더하면 그 키를 밝힌다', () => {
    expect(
      userWebHiddenReason('timeline', BLOCK_PAYLOADS.timeline, 'timeline.0', {
        summary: '요약',
      }),
    ).toBe(
      '이 값이면 사용자 화면에서 이 블록 전체가 숨겨집니다 — timeline.0: 계약에 없는 키입니다 · summary',
    )
  })

  it('완성 주소로 내려온 인물 이미지는 그대로 검사를 지난다', () => {
    expect(
      userWebHiddenReason('character-graph', CHARACTER_GRAPH, 'characters.0', {
        description: '관측대를 이끄는 대장.',
      }),
    ).toBe(null)
  })

  it('관계선 꼬리표를 하나로 줄이면 막는다', () => {
    expect(
      userWebHiddenReason('character-graph', CHARACTER_GRAPH, 'characters.0', {
        relations: [{ characterName: '세라', tag: ['호감'], description: '' }],
      }),
    ).toBe(
      '이 값이면 사용자 화면에서 이 블록 전체가 숨겨집니다 — characters.0.relations.0.tag: 항목이 2개 이상이어야 합니다',
    )
  })

  it('원본이 이미 어기던 것은 이 교정 탓으로 세지 않는다', () => {
    // 목의 추론 보드는 계약에 없는 제목·부제 키를 싣고 있다 — 원본부터 사용자 웹이 숨기는 본문이다.
    expect(
      userWebHiddenReason(
        'deduction-board',
        BLOCK_PAYLOADS['deduction-board'],
        'columns.fact.0',
        { title: '기록소는 12화에 열렸다 — 확인' },
      ),
    ).toBe(null)
  })

  it('사용자 웹 스키마가 없는 블록은 검사하지 않는다', () => {
    expect(
      userWebHiddenReason(
        'music-releases',
        BLOCK_PAYLOADS['music-releases'],
        'music.0',
        { title: 3 },
      ),
    ).toBe(null)
  })

  it('관계선 상대 이름을 인물 목록에 없는 이름으로 바꾸면 끊기는 선 수를 알려 막는다', () => {
    expect(
      userWebHiddenReason(
        'character-graph',
        BLOCK_PAYLOADS['character-graph'],
        'characters.0',
        {
          relations: [
            {
              characterName: '세라 사서',
              tag: ['항해 동료', '호감'],
              description: '기록소 열쇠를 두고 손을 잡는다.',
            },
          ],
        },
      ),
    ).toStrictEqual(
      '이 값이면 사용자 화면에서 관계선 1개가 끊깁니다 — 상대 인물 이름이 이 관계도의 인물 목록에 없습니다',
    )
  })

  it('관계선을 지우는 교정은 끊긴 선으로 세지 않는다', () => {
    expect(
      userWebHiddenReason(
        'character-graph',
        BLOCK_PAYLOADS['character-graph'],
        'characters.1',
        {
          relations: [
            {
              characterName: '리안',
              tag: ['항해 동료', '호감'],
              description: '관측대장의 판단을 믿고 봉인의 조건을 넘긴다.',
            },
          ],
        },
      ),
    ).toBeNull()
  })
})
