import { describe, expect, it } from 'vitest'
import { FACT_FIELD_RULES } from '@/mocks/fact-fixtures'
import {
  buildFieldRows,
  describeFieldValue,
  indexFieldRules,
  schemaPathOf,
} from './field-rows'

const index = indexFieldRules(FACT_FIELD_RULES)
const names = {
  eren: { en: 'Eren Yeager', ko: '엘런 예거' },
  armin: { en: 'Armin Arlert', ko: null },
}

describe('schemaPathOf', () => {
  it('숫자 마디를 빼 규칙 경로로 만든다', () => {
    expect(schemaPathOf('characters.0.relations.2')).toBe(
      'characters.relations',
    )
    expect(schemaPathOf('')).toBe('')
  })
})

describe('describeFieldValue', () => {
  const relationRule = (field: string) =>
    index.get(`character-graph|characters.relations|${field}`)

  it('닫힌 값은 영어 코드와 한국어 이름표, 목록 밖 값은 목록 밖이라 적는다', () => {
    expect(
      describeFieldValue('Hostility', relationRule('lineTag'), names),
    ).toBe('Hostility (적대)')
    expect(describeFieldValue('Furious', relationRule('lineTag'), names)).toBe(
      'Furious (목록 밖)',
    )
    expect(
      describeFieldValue(['family', 'rival'], relationRule('typeTag'), names),
    ).toBe('family (가족), rival (목록 밖)')
  })

  it('참조 값은 등록 이름, 없으면 이름 없음과 식별자다', () => {
    const rule = relationRule('characterEntityId')
    expect(describeFieldValue('eren', rule, names)).toBe(
      'Eren Yeager (엘런 예거)',
    )
    expect(describeFieldValue('armin', rule, names)).toBe('Armin Arlert')
    expect(describeFieldValue('x-9', rule, names)).toBe('이름 없음 · x-9')
  })

  it('글·글 목록·참거짓·모르는 종류를 각자 그린다', () => {
    expect(
      describeFieldValue('', index.get('battle-record||note'), names),
    ).toBe('(비어 있음)')
    expect(
      describeFieldValue(
        ['a', 'b'],
        index.get('battle-record|battle|aftermath'),
        names,
      ),
    ).toBe('a, b')
    expect(
      describeFieldValue(true, index.get('battle-record|battle|fought'), names),
    ).toBe('예')
    expect(describeFieldValue({ x: 1 }, undefined, names)).toBe('{"x":1}')
  })
})

describe('buildFieldRows', () => {
  it('규칙 있는 칸을 규칙 순으로, 규칙 없는 칸을 이름순 원래 이름으로 뒤에 세운다', () => {
    const rows = buildFieldRows(
      'battle-record',
      { zeta: 1, battle: [], note: 'n', alpha: 'a' },
      index,
      names,
    )

    expect(rows.map((row) => row.label)).toStrictEqual([
      '비고',
      '전투',
      'alpha',
      'zeta',
    ])
  })

  it('항목 배열은 항목마다 실제 경로와 제목을 달고 하위 배열까지 내려간다', () => {
    const rows = buildFieldRows(
      'character-graph',
      {
        characters: [
          {
            alias: 'A',
            relations: [
              { characterEntityId: 'eren', lineTag: 'Affinity' },
              { lineTag: 'Neutral' },
            ],
          },
        ],
      },
      index,
      names,
    )

    const characters = rows[0]
    if (characters.kind !== 'items') throw new Error('items row expected')
    expect(characters.items[0].title).toBe('인물 1')
    const relations = characters.items[0].cells.find(
      (cell) => cell.kind === 'items',
    )
    if (relations?.kind !== 'items') throw new Error('nested items expected')
    expect(
      relations.items.map((item) => [item.path, item.title]),
    ).toStrictEqual([
      ['characters.0.relations.0', 'Eren Yeager (엘런 예거)'],
      ['characters.0.relations.1', '관계 2'],
    ])
  })

  it('주제 칸이 있는 항목은 그 값을 제목으로 쓴다', () => {
    const rows = buildFieldRows(
      'clue-board',
      { clue: [{ description: 'd', title: 'Key' }] },
      index,
      names,
    )

    expect(rows[0].kind === 'items' && rows[0].items[0].title).toBe('Key')
  })

  it('규칙 없는 중간 객체는 내려가 그 안의 규칙 칸을 같은 목록에 세운다', () => {
    const rows = buildFieldRows(
      'deduction-board',
      {
        scope: 'S',
        columns: {
          suspicion: [{ title: 'X' }],
          fact: [{ title: 'F', detail: '' }],
        },
      },
      index,
      names,
    )

    expect(rows.map((row) => [row.label, row.path])).toStrictEqual([
      ['대상', 'scope'],
      ['사실', 'columns.fact'],
      ['의심', 'columns.suspicion'],
    ])
  })

  it('코드가 채우는 값은 흐리게 그릴 칸으로 표시한다', () => {
    const rows = buildFieldRows(
      'music-releases',
      { music: [{ title: 'T', lastEpisode: 13 }] },
      index,
      names,
    )

    const music = rows[0]
    if (music.kind !== 'items') throw new Error('items row expected')
    expect(music.items[0].cells).toContainEqual({
      kind: 'field',
      label: 'lastEpisode',
      value: '13',
      path: 'music.0.lastEpisode',
      isMuted: true,
    })
  })

  it('규칙을 못 읽었으면 전부 원래 필드 이름으로 그린다', () => {
    const rows = buildFieldRows(
      'clue-board',
      { clue: [{ title: 'Key' }] },
      indexFieldRules(undefined),
      names,
    )

    expect(rows[0].label).toBe('clue')
  })
})
