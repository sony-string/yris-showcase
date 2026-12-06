import { describe, expect, it } from 'vitest'
import { BLOCK_PAYLOADS, cardTargetsOf } from '@/mocks/review-fixtures'
import { cardTargetSchema } from '@/schemas/review'
import type { CardTarget } from '@/schemas/review'
import { withFallbackCardTargets } from './card-targets'
import { buildPreviewModel } from './renderers/block-renderers'

/** 목이 내는 그 블록의 지목 행 — 화면과 같이 계약 스키마를 지난 모양이다. */
function fixtureTargetsOf(blockType: string): CardTarget[] {
  return cardTargetSchema.array().parse(cardTargetsOf(blockType))
}

function augment(
  blockType: string,
  cardTargets: CardTarget[] = fixtureTargetsOf(blockType),
) {
  const payload = BLOCK_PAYLOADS[blockType]
  return withFallbackCardTargets(
    cardTargets,
    payload,
    buildPreviewModel(blockType, payload),
  )
}

function fieldsByPath(rows: CardTarget[]) {
  return Object.fromEntries(
    rows.map((row) => [row.viewPath, row.editableFields]),
  )
}

const TIMELINE_FIELDS = [
  'title',
  'description',
  'seasonNumber',
  'episodeNumber',
]

describe('withFallbackCardTargets', () => {
  it('지목 행이 없는 타임라인은 카드마다 본문의 모든 키로 행을 세운다', () => {
    const rows = augment('timeline')

    expect(fieldsByPath(rows)).toStrictEqual({
      'timeline.0': TIMELINE_FIELDS,
      'timeline.1': TIMELINE_FIELDS,
      'timeline.2': TIMELINE_FIELDS,
      'timeline.3': TIMELINE_FIELDS,
    })
  })

  it('새로 세운 행은 근원 축이 없어 이 뷰만 고치기만 열린다', () => {
    const [first] = augment('season-summary')

    expect(first).toStrictEqual({
      viewPath: 'season.0',
      editableFields: [
        'summaryTitle',
        'summaryDescription',
        'seasonNum',
        'startEpNum',
        'endEpNum',
      ],
      foldKey: null,
      factPath: null,
      episodeOrdinal: null,
      factCardCount: 1,
      sourceEditable: false,
      removable: false,
      sources: null,
    })
  })

  it('좁은 칸 목록은 받은 순서를 앞에 두고 나머지 키를 뒤에 붙여 넓힌다', () => {
    const rows = augment('character-graph')
    const first = rows.find((row) => row.viewPath === 'characters.0')

    expect(first?.editableFields).toStrictEqual([
      'alias',
      'description',
      'color',
      'groupTag',
      'subDescription',
      'relations',
    ])
  })

  it('넓혀도 상세가 준 근원 축은 그대로 지킨다', () => {
    const rows = augment('clue-board')
    const given = fixtureTargetsOf('clue-board')[0]

    expect(rows[0]).toStrictEqual({
      ...given,
      editableFields: ['title', 'description', 'seasonNumber', 'episodeNumber'],
    })
  })

  it('칸이 빈 행도 그 카드 객체의 모든 키로 넓힌다', () => {
    const rows = augment('episode-summary')

    expect(fieldsByPath(rows)['summaryBase.2']).toStrictEqual([
      'title',
      'description',
    ])
  })

  it('리드 문장 자리는 본문 최상위 행으로 서고 그 문장을 낸 키가 맨 앞에 선다', () => {
    const rows = augment('episode-summary')

    expect(fieldsByPath(rows)['']).toStrictEqual([
      'synopsisText',
      'epTitle',
      'epNum',
    ])
  })

  it('원시 값을 가리키는 행은 부모 자리와 그 칸 하나로 바꾼다', () => {
    const rows = augment('battle-record', [
      cardTargetSchema.parse({ viewPath: 'note', editableFields: [] }),
    ])
    const paths = rows.map((row) => row.viewPath)

    expect(paths).not.toContain('note')
    expect(fieldsByPath(rows)['']).toStrictEqual(['note'])
  })

  it('원시 값 행을 부모로 옮기면 근원 축을 버린다', () => {
    const rows = augment('battle-record', [
      cardTargetSchema.parse({
        viewPath: 'note',
        editableFields: [],
        foldKey: 'battle-record-note',
        removable: true,
      }),
    ])
    const top = rows.find((row) => row.viewPath === '')

    expect(top?.foldKey).toBe(null)
    expect(top?.removable).toBe(false)
  })

  it('중첩 자리의 원시 값은 상세가 준 부모 카드 행에 칸으로 합치고 그 행의 근원 축을 지킨다', () => {
    const given = fixtureTargetsOf('battle-record')
    const rows = augment('battle-record', [
      cardTargetSchema.parse({
        viewPath: 'battle.1.place',
        editableFields: [],
      }),
      ...given,
    ])
    const parent = rows.find((row) => row.viewPath === 'battle.1')

    expect(parent?.foldKey).toBe('battle-record-battle-1')
    expect(parent?.editableFields.slice(0, 7)).toStrictEqual([
      'title',
      'titleSub',
      'place',
      'cause',
      'result',
      'aftermath',
      'sidesLabel',
    ])
  })

  it('이미지·이름 칸은 보강으로 넓히지 않는다', () => {
    const rows = augment('character-graph')
    const fields = rows.flatMap((row) => row.editableFields)

    expect(fields).not.toContain('image')
    expect(fields).not.toContain('name')
  })

  it('관계선 자리를 넓힐 때 상대 인물 이름 칸은 넣지 않는다', () => {
    const rows = augment('character-graph', [
      cardTargetSchema.parse({
        viewPath: 'characters.1.relations.0',
        editableFields: [],
      }),
    ])

    expect(fieldsByPath(rows)['characters.1.relations.0']).toStrictEqual([
      'description',
      'tag',
    ])
  })

  it('능력 정리의 사용자 이름 칸은 보강으로 넓히지 않는다', () => {
    const rows = augment('ability-table', [])

    expect(fieldsByPath(rows)['rows.0']).toStrictEqual([
      'ability',
      'description',
    ])
  })

  it('상세가 준 이미지·이름 칸은 그대로 둔다', () => {
    const rows = augment('character-graph', [
      cardTargetSchema.parse({
        viewPath: 'characters.0',
        editableFields: ['name', 'image'],
      }),
    ])

    expect(fieldsByPath(rows)['characters.0'].slice(0, 3)).toStrictEqual([
      'name',
      'image',
      'alias',
    ])
  })

  it('본문 최상위 행은 상세가 준 칸이어도 카드 배열 키를 뺀다', () => {
    const rows = augment('episode-summary', [
      cardTargetSchema.parse({
        viewPath: '',
        editableFields: ['summaryBase', 'synopsisText'],
      }),
    ])

    expect(fieldsByPath(rows)['']).toStrictEqual([
      'synopsisText',
      'epTitle',
      'epNum',
    ])
  })

  it('원소가 따로 행으로 서는 안쪽 배열 칸은 상세가 준 칸이어도 뺀다', () => {
    const rows = augment('character-graph', [
      cardTargetSchema.parse({
        viewPath: 'characters.0',
        editableFields: ['description', 'relations'],
      }),
      cardTargetSchema.parse({
        viewPath: 'characters.0.relations.0',
        editableFields: ['description'],
      }),
    ])

    expect(fieldsByPath(rows)['characters.0']).not.toContain('relations')
    expect(fieldsByPath(rows)['characters.0'][0]).toBe('description')
  })

  it('열 보드의 본문 최상위 행은 열 묶음 키를 빼고 캡션 키와 원시 값 칸만 연다', () => {
    const rows = augment('deduction-board')

    expect(fieldsByPath(rows)['']).toStrictEqual(['sub', 'title', 'scope'])
  })

  it('새로 세운 행은 문자열 값 칸이 숫자 칸보다 먼저 선다', () => {
    const rows = augment('season-summary')

    expect(fieldsByPath(rows)['season.1'][0]).toBe('summaryTitle')
  })

  it('화면 문구로 굳힌 캡션은 본문 최상위 행을 만들지 않는다', () => {
    const rows = augment('season-summary')

    expect(rows.map((row) => row.viewPath)).toStrictEqual([
      'season.0',
      'season.1',
    ])
  })

  it('삽입곡 블록은 보강하지 않고 받은 행을 그대로 돌려준다', () => {
    const given = fixtureTargetsOf('music-releases')

    expect(augment('music-releases', given)).toStrictEqual(given)
  })

  it('렌더러가 없는 블록은 그린 카드가 없어 행을 만들지 않는다', () => {
    const payload = { view: { note: '외전 메모' } }

    expect(
      withFallbackCardTargets(
        [],
        payload,
        buildPreviewModel('spinoff-notes', payload),
      ),
    ).toStrictEqual([])
  })
})
