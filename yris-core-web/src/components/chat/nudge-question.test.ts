import { beforeAll, describe, expect, it } from 'vitest'
import { i18n } from '@/lib/i18n'
import { blockViewFixtures } from '@/mocks/block-views'
import type { GuideBlock } from '@/schemas/guide'
import { nudgePrompt, nudgeTemplates } from './nudge-question'

/**
 * 챗봇 첫 강조 질문 틀 (SPEC-FDH-306 §4 케이스 20) — 지금 보는 회차의 블록 데이터에서 이름 · 용어를 골라
 * 틀을 채우고, 조사는 앞말의 끝 글자로 고른다(es-hangul).
 */

const graph = blockViewFixtures['character-graph']
const [firstCharacter] = graph.characters

/** 관계도 블록 — 첫 인물 `a`의 첫 관계 상대가 `b`다. 관계가 없는 인물 하나를 앞에 세워 「관계 있는 첫 인물」을 본다. */
function graphBlock(a: string, b: string): GuideBlock {
  return {
    type: 'character-graph',
    view: {
      ...graph,
      characters: [
        { ...firstCharacter, name: '크발', relations: [] },
        {
          ...firstCharacter,
          name: a,
          relations: [{ ...firstCharacter.relations[0], characterName: b }],
        },
      ],
    },
    fillerOverlay: null,
  }
}

function memoBlock(term: string): GuideBlock {
  const memo = blockViewFixtures['world-memo']
  return {
    type: 'world-memo',
    view: { ...memo, worldMemo: [{ ...memo.worldMemo[0], title: term }] },
    fillerOverlay: null,
  }
}

function question(
  blockType: 'character-graph' | 'world-memo',
  blocks: GuideBlock[],
) {
  return nudgePrompt(blockType, nudgeTemplates(blocks), i18n.t)?.question
}

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

describe('첫 강조 질문 틀', () => {
  it.each([
    ['프리렌', '하이터', '프리렌이랑 하이터가 언제 처음 만났어?'],
    ['하이터', '힘멜', '하이터랑 힘멜이 언제 처음 만났어?'],
  ])(
    '케이스 20 — 인물 관계도는 관계가 있는 첫 인물과 그 첫 관계 상대로 묻는다 (%s · %s)',
    (a, b, expected) => {
      expect(question('character-graph', [graphBlock(a, b)])).toBe(expected)
    },
  )

  it.each([
    ['에라 유성군', '에라 유성군이 뭐야?'],
    ['마도서', '마도서가 뭐야?'],
  ])(
    '케이스 20 — 세계관 메모는 첫 항목의 제목으로 묻는다 (%s)',
    (term, expected) => {
      expect(question('world-memo', [memoBlock(term)])).toBe(expected)
    },
  )

  it('케이스 20 — 관계가 하나도 없는 관계도 · 항목이 없는 세계관 메모 · 읽지 못하는 블록 데이터는 틀이 없다', () => {
    const noRelations: GuideBlock = {
      type: 'character-graph',
      view: {
        ...graph,
        characters: graph.characters.map((character) => ({
          ...character,
          relations: [],
        })),
      },
      fillerOverlay: null,
    }
    const emptyMemo: GuideBlock = {
      type: 'world-memo',
      view: { ...blockViewFixtures['world-memo'], worldMemo: [] },
      fillerOverlay: null,
    }
    const broken: GuideBlock = {
      type: 'character-graph',
      view: { characters: 'none' },
      fillerOverlay: null,
    }

    expect(nudgeTemplates([noRelations, emptyMemo])).toStrictEqual({})
    expect(nudgeTemplates([broken])).toStrictEqual({})
    expect(
      nudgePrompt('character-graph', nudgeTemplates([noRelations]), i18n.t),
    ).toBeNull()
  })

  it('둘 다 없는 회차는 회차 공통 질문을 쓴다', () => {
    expect(nudgePrompt(null, {}, i18n.t)).toStrictEqual({
      blockType: null,
      line: '헷갈리는 게 있으면 물어보세요',
      question: '이번 화에서 무슨 일이 있었어?',
    })
  })

  it('영어 질문은 조사 없이 이름을 그대로 넣는다', async () => {
    await i18n.changeLanguage('en')
    expect(question('character-graph', [graphBlock('Frieren', 'Heiter')])).toBe(
      'When did Frieren and Heiter first meet?',
    )
    await i18n.changeLanguage('ko')
  })
})
