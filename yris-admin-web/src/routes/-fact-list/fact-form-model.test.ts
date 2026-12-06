import { describe, expect, it } from 'vitest'
import { FACT_FIELD_RULES } from '@/mocks/fact-fixtures'
import type { Fact, FactPendingCommand } from '@/schemas/fact-list'
import {
  buildCorrectionRequest,
  dirtyItems,
  initialControls,
  listFormItems,
  sameValue,
  seedForm,
  validateDirty,
} from './fact-form-model'
import { indexFieldRules } from './field-rows'

const index = indexFieldRules(FACT_FIELD_RULES)
const DIGEST = 'a'.repeat(64)

function command(overrides: Partial<FactPendingCommand>): FactPendingCommand {
  return {
    commandId: 'c1',
    scope: 'item',
    action: 'correct',
    factPath: 'characters.0.relations.0',
    correctedFields: {},
    actorName: 'admin-example2',
    createdAt: '2026-10-19T09:00:00Z',
    digestFailure: null,
    ...overrides,
  }
}

function characterFact(pendingCommands: FactPendingCommand[] = []): Fact {
  return {
    episode: 7,
    foldKey: 'eren',
    ordinal: 1,
    sameKeyCount: 1,
    kind: 'strengthen',
    lane: 'canon',
    fillerArcId: null,
    payload: {
      characters: [
        {
          alias: 'Titan',
          groupTag: ['Corps'],
          description: 'Boy',
          relations: [
            {
              characterEntityId: 'mikasa',
              description: 'Sister',
              typeTag: ['family', 'guardian'],
              lineTag: 'Affinity',
            },
            {
              characterEntityId: 'reiner',
              description: 'Squad',
              typeTag: ['colleague'],
            },
          ],
        },
      ],
    },
    itemDigests: {
      'characters.0': DIGEST,
      'characters.0.relations.0': DIGEST,
      'characters.0.relations.1': DIGEST,
    },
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
    pendingCommands,
  }
}

function setup(fact: Fact) {
  const items = listFormItems('character-graph', fact, index, {})
  const seed = seedForm(items, fact)
  const controls = initialControls(items, seed)
  return { items, seed, controls }
}

describe('listFormItems', () => {
  it('루트와 지문 경로가 항목이고 부모는 항목인 가장 긴 앞 경로다', () => {
    const { items } = setup(characterFact())

    expect(items.map((item) => [item.path, item.parent])).toStrictEqual([
      ['', null],
      ['characters.0', ''],
      ['characters.0.relations.0', 'characters.0'],
      ['characters.0.relations.1', 'characters.0'],
    ])
    expect(items[2].rules.map((rule) => rule.field)).toStrictEqual([
      'characterEntityId',
      'description',
      'typeTag',
      'lineTag',
    ])
  })

  it('규칙 없는 중간 객체 아래 항목도 루트에 붙는다', () => {
    const fact = {
      ...characterFact(),
      payload: { scope: 'S', columns: { fact: [{ title: 'F' }] } },
      itemDigests: { 'columns.fact.0': DIGEST },
    }

    const items = listFormItems('deduction-board', fact, index, {})

    expect(
      items.map((item) => [item.path, item.parent, item.title]),
    ).toStrictEqual([
      ['', null, '사실 자체 필드'],
      ['columns.fact.0', '', '사실 1'],
    ])
  })
})

describe('seedForm', () => {
  it('대기 항목 고치기를 생성 순으로 합쳐 시작값에 얹는다', () => {
    const fact = characterFact([
      command({
        commandId: 'later',
        createdAt: '2026-10-19T10:00:00Z',
        correctedFields: { lineTag: 'Mixed' },
      }),
      command({
        commandId: 'earlier',
        createdAt: '2026-10-19T08:00:00Z',
        correctedFields: { lineTag: 'Hostility', description: 'Rival' },
      }),
      command({
        commandId: 'old',
        scope: 'subject',
        correctedFields: { lineTag: 'Neutral' },
      }),
    ])

    const { seed } = setup(fact)

    expect(seed.start['characters.0.relations.0']).toStrictEqual({
      characterEntityId: 'mikasa',
      description: 'Rival',
      typeTag: ['family', 'guardian'],
      lineTag: 'Mixed',
    })
    expect(seed.active['characters.0.relations.0'].lineTag).toBe('Affinity')
  })
})

describe('sameValue', () => {
  it('여럿 고르기는 집합으로, 없는 칸은 종류의 빈 값으로 본다', () => {
    expect(sameValue('closed_many', ['a', 'b'], ['b', 'a'])).toBe(true)
    expect(sameValue('closed_many', ['a'], ['a', 'b'])).toBe(false)
    expect(sameValue('text', undefined, '')).toBe(true)
    expect(sameValue('text_list', undefined, [])).toBe(true)
    expect(sameValue('flag', undefined, false)).toBe(true)
  })
})

describe('dirtyItems', () => {
  it('바꾼 항목만, 바꾼 칸과 그 경로 대기 칸을 폼 값으로 보낸다', () => {
    const fact = characterFact([
      command({ correctedFields: { description: 'Rival' } }),
    ])
    const { items, seed, controls } = setup(fact)
    controls['characters.0.relations.0'].lineTag = 'Hostility'

    expect(dirtyItems(items, controls, seed)).toStrictEqual([
      {
        path: 'characters.0.relations.0',
        fields: { lineTag: 'Hostility', description: 'Rival' },
        changed: ['lineTag'],
        isRevert: false,
      },
    ])
  })

  it('순서만 바꾼 여럿 고르기는 바뀐 것이 아니고, 보낼 때는 시작 배열을 그대로 보낸다', () => {
    const fact = characterFact([
      command({ correctedFields: { typeTag: ['family', 'guardian'] } }),
    ])
    const { items, seed, controls } = setup(fact)
    controls['characters.0.relations.0'].typeTag = ['guardian', 'family']
    controls['characters.0.relations.0'].lineTag = 'Mixed'

    const [dirty] = dirtyItems(items, controls, seed)

    expect(dirty.changed).toStrictEqual(['lineTag'])
    expect(dirty.fields.typeTag).toStrictEqual(['family', 'guardian'])
  })

  it('보낼 칸이 전부 지금 값과 같으면 되돌림이다', () => {
    const fact = characterFact([
      command({ correctedFields: { lineTag: 'Hostility' } }),
    ])
    const { items, seed, controls } = setup(fact)
    controls['characters.0.relations.0'].lineTag = 'Affinity'

    expect(dirtyItems(items, controls, seed)[0].isRevert).toBe(true)
  })

  it('원소에 없던 칸은 채울 때만 보낸다', () => {
    const { items, seed, controls } = setup(characterFact())

    expect(dirtyItems(items, controls, seed)).toStrictEqual([])

    controls['characters.0.relations.1'].lineTag = 'Neutral'
    expect(dirtyItems(items, controls, seed)[0].fields).toStrictEqual({
      lineTag: 'Neutral',
    })
  })
})

describe('validateDirty', () => {
  it('한글·빈 글·개수·목록 밖 값을 칸마다 잡는다', () => {
    const { items, seed, controls } = setup(characterFact())
    controls['characters.0'].description = '소년'
    controls['characters.0'].alias = '  '
    controls['characters.0.relations.0'].typeTag = []
    controls['characters.0.relations.1'].lineTag = 'Furious'

    expect(
      validateDirty(items, dirtyItems(items, controls, seed)),
    ).toStrictEqual({
      'characters.0|description': '원천 사실은 영어로 적어 주세요',
      'characters.0|alias': '빈 값은 넣을 수 없습니다',
      'characters.0.relations.0|typeTag': '1개 이상이어야 합니다',
      'characters.0.relations.1|lineTag':
        '목록 밖 값 Furious를 빼야 저장할 수 있습니다',
    })
  })

  it('글 목록은 한 줄에 하나로 읽고 빈 줄은 버린다', () => {
    const { items, seed, controls } = setup(characterFact())
    controls['characters.0'].groupTag = 'Corps\n\nScouts'

    expect(dirtyItems(items, controls, seed)[0].fields).toStrictEqual({
      groupTag: ['Corps', 'Scouts'],
    })
  })
})

describe('buildCorrectionRequest', () => {
  it('항목마다 경로·지문·칸을 싣고 루트는 지문 없이, 빈 사유는 싣지 않는다', () => {
    const fact = characterFact()

    expect(
      buildCorrectionRequest(
        'character-graph',
        fact,
        [
          {
            path: '',
            fields: { note: 'x' },
            changed: ['note'],
            isRevert: false,
          },
          {
            path: 'characters.0',
            fields: { alias: 'A' },
            changed: ['alias'],
            isRevert: false,
          },
        ],
        '  ',
      ),
    ).toStrictEqual({
      fact: {
        episode: 7,
        block: 'character-graph',
        foldKey: 'eren',
        ordinal: 1,
      },
      items: [
        { path: '', fields: { note: 'x' } },
        { path: 'characters.0', digest: DIGEST, fields: { alias: 'A' } },
      ],
    })
  })
})
